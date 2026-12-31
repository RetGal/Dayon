package mpo.dayon.assisted.compressor;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import mpo.dayon.assisted.capture.CaptureEngineListener;
import mpo.dayon.common.buffer.MemByteBuffer;
import mpo.dayon.common.capture.Capture;
import mpo.dayon.common.capture.CaptureTile;
import mpo.dayon.common.compressor.CompressorEngineConfiguration;
import mpo.dayon.common.concurrent.DefaultThreadFactoryEx;
import mpo.dayon.common.concurrent.Executable;
import mpo.dayon.common.configuration.ReConfigurable;
import mpo.dayon.common.event.Listeners;
import mpo.dayon.common.log.Log;
import mpo.dayon.common.squeeze.CompressionMethod;
import mpo.dayon.common.squeeze.Compressor;
import mpo.dayon.common.squeeze.NullTileCache;
import mpo.dayon.common.squeeze.RegularTileCache;
import mpo.dayon.common.squeeze.TileCache;

public class CompressorEngine implements ReConfigurable<CompressorEngineConfiguration>, CaptureEngineListener {
	private static final long RESET_DRAIN_TIMEOUT_MS = 2_000L;

	// raw tile bytes per message: on slow links the mouse location must not wait behind capture data
	private static final int MAX_CHUNK_BYTES = 256 * 1024;

	private final Listeners<CompressorEngineListener> listeners = new Listeners<>();

	private final AtomicReference<Runnable> onCaptureMerged = new AtomicReference<>();

	private ThreadPoolExecutor executor;

	private TileCache cache;

	private int chunkStart;

	private final AtomicReference<CompressorEngineConfiguration> configuration = new AtomicReference<>();

	private final AtomicBoolean reconfigured = new AtomicBoolean();

	private final AtomicReference<Compressor> compressor = new AtomicReference<>();

	private final Object resetLock = new Object();

	// Hold captures until a fresh full capture is ready after reconnect.
	private boolean resetPending;

	private boolean acceptingResetCapture;

	@Override
	public void configure(CompressorEngineConfiguration configuration) {
		this.configuration.set(configuration);
		this.reconfigured.set(true);
		this.compressor.set(Compressor.get(configuration.getMethod()));
	}

	@Override
	public void reconfigure(CompressorEngineConfiguration configuration) {
		configure(configuration);
	}

	public void reset() {
		final CountDownLatch drained = new CountDownLatch(1);
		final ThreadPoolExecutor currentExecutor;
		synchronized (resetLock) {
			resetPending = true;
			acceptingResetCapture = false;
			reconfigured.set(true);
			currentExecutor = executor;
			if (currentExecutor == null || currentExecutor.isShutdown()) {
				// nothing can be in flight if the engine was never started or is stopped
				return;
			}
			// discard queued captures from the old session, then wait behind any
			// capture already being compressed before allowing reconnect to proceed.
			currentExecutor.getQueue().clear();
			try {
				currentExecutor.execute(drained::countDown);
			} catch (RejectedExecutionException ex) {
				// shut down concurrently - nothing left to drain
				return;
			}
		}
		awaitDrained(drained);
	}

	/**
	 * Waits for the compressor to finish the capture that was in flight when the
	 * session was interrupted. The wait is bounded so that a wedged compressor
	 * (e.g., blocked while sending over a dead socket) cannot block the assisted
	 * side's reconnect forever.
	 */
	@SuppressWarnings("squid:S2142") // the reconnect thread's teardown interrupt is intentionally swallowed
	private static void awaitDrained(CountDownLatch drained) {
		final long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(RESET_DRAIN_TIMEOUT_MS);
		boolean interrupted = false;
		try {
			while (drained.getCount() > 0) {
				final long remaining = deadline - System.nanoTime();
				if (remaining <= 0) {
					Log.warn("Compressor did not drain within " + RESET_DRAIN_TIMEOUT_MS + "ms - continuing");
					return;
				}
				try {
					if (drained.await(remaining, TimeUnit.NANOSECONDS)) {
						return;
					}
				} catch (InterruptedException ex) {
					// connection teardown may interrupt this thread; the barrier must
					// still complete (or time out) before the next session starts.
					interrupted = true;
				}
			}
		} finally {
			if (interrupted) {
				// do not carry the teardown interrupt into the reconnect code.
				Thread.interrupted();
			}
		}
	}

	public void resumeAfterReset() {
		synchronized (resetLock) {
			// onCaptured will now accept only the capture engine's full reset frame.
			acceptingResetCapture = true;
		}
	}

	public void addListener(CompressorEngineListener listener) {
		listeners.add(listener);
	}

	/**
	 * The listener must be fast and non-blocking: it is invoked while holding the reset lock.
	 */
	public void setOnCaptureMerged(Runnable onCaptureMerged) {
		this.onCaptureMerged.set(onCaptureMerged);
	}

	public void start(int queueSize) {
		// THREAD = 1
		//
		// The parallel processing is within the compressor itself - here we
		// want
		// to ensure a certain order of processing - if need more than one
		// thread
		// then have a look how the compressed data are sent over the network
		// (!)

		// QUEUESIZE = 1
		//
		// Do we need more than one here ?
		//
		// - queue full because we could not compress the last capture when a
		// new
		// one is available => too many captures (!)
		//
		// - we could not send the last compressed capture over the network as
		// the
		// network queue is full => too many capture (!)
		Log.debug("CompressorEngine start");

		executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(queueSize));

		executor.setThreadFactory(new DefaultThreadFactoryEx("CompressorEngine"));

		executor.setRejectedExecutionHandler((runnable, poolExecutor) -> {
            if (!poolExecutor.isShutdown()) {
                final List<Runnable> pendings = new ArrayList<>();
                // pendings : oldest first (!)
                poolExecutor.getQueue().drainTo(pendings);
                final MyExecutable newer = (MyExecutable) runnable;
                if (!pendings.isEmpty()) {
                    final Capture[] cpendings = new Capture[pendings.size()];
					for (int pos = 0, idx = pendings.size() - 1; idx > -1; pos ++, idx--) {
                        cpendings[pos] = ((MyExecutable) pendings.get(idx)).getCapture();
                    }
                    newer.getCapture().mergeDirtyTiles(cpendings);
                    // must be fast and non-blocking!
                    fireCaptureMerged();
                }
                poolExecutor.execute(newer);
            }
        });
	}

	/**
	 * Must not block.
	 * <p/>
	 * Each capture is posted in the right order (according to its capture-id)
	 * from a SINGLE thread. Have a look to the rejection execution handler =>
	 * between the poll() and re-execute() another thread must not execute
	 * during the rejection processing to keep the right order of the captures
	 * in the queue.
	 * <p/>
	 * Note that the current implementation should never block and never throw
	 * any rejected exception.
	 */
	@Override
	public void onCaptured(Capture capture) {
		synchronized (resetLock) {
			if (resetPending) {
				if (!acceptingResetCapture || !capture.isReset()) {
					return;
				}
				resetPending = false;
				acceptingResetCapture = false;
			}
			executor.execute(new MyExecutable(capture));
		}
	}

	@Override
	public void onRawCaptured(int id, byte[] grays) {
		// debugging purpose (!)
	}

    public void stop() {
		Log.debug("CompressorEngine stop");
		executor.shutdown();
    }

    private class MyExecutable extends Executable {
		private final Capture capture;

		MyExecutable(Capture capture) {
			super(executor);
			this.capture = capture;
		}

		@Override
		protected void execute() throws IOException {
			Capture chunk = capture;
			while (chunk != null) {
				final Capture rest = chunk.splitDirtyTiles(chunkStart, MAX_CHUNK_BYTES);
				compress(chunk);
				chunk = rest == null ? null : takeOver(rest);
			}
		}

		// a queued capture takes over the remaining tiles, its own tiles being fresher
		private Capture takeOver(Capture rest) {
			chunkStart = firstTile(rest, chunkStart);
			synchronized (resetLock) {
				if (resetPending || executor.isShutdown()) {
					return null;
				}
				for (Iterator<Runnable> pendings = executor.getQueue().iterator(); pendings.hasNext(); ) {
					final Runnable pending = pendings.next();
					if (pending instanceof MyExecutable) {
						pendings.remove();
						final Capture newer = ((MyExecutable) pending).getCapture();
						newer.mergeDirtyTiles(new Capture[] { rest });
						fireCaptureMerged();
						return newer;
					}
				}
				return rest;
			}
		}

		private void compress(Capture chunk) throws IOException {
			try {
				CompressorEngineConfiguration xconfiguration = configuration.get();
				boolean xreconfigured = reconfigured.getAndSet(false) || chunk.isReset();
				Compressor xcompressor = compressor.get();
				if (xreconfigured) {
					xconfiguration = configuration.get();
					cache = xconfiguration.useCache() ? new RegularTileCache(xconfiguration.getCacheMaxSize(), xconfiguration.getCachePurgeSize())
								: new NullTileCache();
				}
				final MemByteBuffer compressed = xcompressor.compress(cache, chunk);

				// Possibly blocking - no problem as we'll replace (and merge) in our queue
				// the oldest capture (if any) until we can compress it and send it to the next
				// stage of processing.
				if (!xreconfigured) {
					fireOnCompressed(chunk.getId(), xcompressor.getMethod(), null, compressed);
				} else {
					// we have to send the whole configuration => de-compressor synchronization (!)
					fireOnCompressed(chunk.getId(), xcompressor.getMethod(), xconfiguration, compressed);
				}
				cache.onCaptureProcessed();
			} catch (RuntimeException ex) {
				// malformed capture or configuration must end the session, not the process
				throw new IOException("Capture compression failed", ex);
			}
		}

		private void fireOnCompressed(int captureId, CompressionMethod compressionMethod, CompressorEngineConfiguration compressionConfiguration,
									  MemByteBuffer compressed) {
			listeners.getListeners().forEach(listener -> listener.onCompressed(captureId, compressionMethod, compressionConfiguration, compressed));
		}

		Capture getCapture() {
			return capture;
		}
	}

	private void fireCaptureMerged() {
		final Runnable listener = onCaptureMerged.get();
		if (listener != null) {
			listener.run();
		}
	}

	private static int firstTile(Capture capture, int from) {
		final CaptureTile[] tiles = capture.getDirtyTiles();
		for (int i = 0; i < tiles.length; i++) {
			final int idx = (from + i) % tiles.length;
			if (tiles[idx] != null) {
				return idx;
			}
		}
		return 0;
	}

}
