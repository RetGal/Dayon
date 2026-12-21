package mpo.dayon.assisted.capture;

import java.awt.*;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.Adler32;

import mpo.dayon.common.capture.Capture;
import mpo.dayon.common.capture.CaptureEngineConfiguration;
import mpo.dayon.common.capture.CaptureTile;
import mpo.dayon.common.capture.Gray8Bits;
import mpo.dayon.common.concurrent.RunnableEx;
import mpo.dayon.common.configuration.ReConfigurable;
import mpo.dayon.common.event.Listeners;
import mpo.dayon.common.capture.Position;
import mpo.dayon.common.log.Log;
import mpo.dayon.common.utils.UnitUtilities;

import static java.lang.Math.min;
import static java.lang.String.format;

public class CaptureEngine implements ReConfigurable<CaptureEngineConfiguration> {

    private static final Dimension TILE_DIMENSION = new Dimension(32, 32);

    private static final int TICK_STEP = 10;
    private static final int MIN_SHRINK_HEADROOM = 30;
    private static final int MAX_TICK_FACTOR = 5;

    private final Dimension captureDimension;

    private final CaptureFactory captureFactory;

    private final Listeners<CaptureEngineListener> listeners = new Listeners<>();

    /**
     * I keep only the checksum as I do not want to keep the references to the
     * byte[] of the previous captureS.
     */
    private long[] previousCapture;

    private long[] previousCaptureBands;

    private final Adler32 checksum = new Adler32();

    private final Object reconfigurationLOCK = new Object();

    private CaptureEngineConfiguration configuration;

    private final AtomicBoolean reconfigured = new AtomicBoolean();

    private final Thread thread;

    private final AtomicBoolean running = new AtomicBoolean();

    private final AtomicInteger pendingMerges = new AtomicInteger();

    public CaptureEngine(CaptureFactory captureFactory) {
        this.captureFactory = captureFactory;
        this.captureDimension = captureFactory.getDimension();
        final int x = (captureDimension.width + TILE_DIMENSION.width -1) / TILE_DIMENSION.width;
        final int y = (captureDimension.height + TILE_DIMENSION.height -1) / TILE_DIMENSION.height;
        this.previousCapture = new long[x * y];
        resetPreviousCapture();

        this.thread = new Thread(new CaptureLoop(), "CaptureEngine");
    }

    @Override
    public void configure(CaptureEngineConfiguration configuration) {
        synchronized (reconfigurationLOCK) {
            this.configuration = configuration;
            this.reconfigured.set(true);
        }
    }

    @Override
    public void reconfigure(CaptureEngineConfiguration configuration) {
        configure(configuration);
    }

    public void addListener(CaptureEngineListener listener) {
        listeners.add(listener);
        // We're keeping locally a previous state, so we must be sure to send at
        // least once the previous capture state to the new listener.
        synchronized (reconfigurationLOCK) {
            if (configuration != null) {
                this.reconfigured.set(true);
            }
        }
    }

    public void start() {
        Log.debug("CaptureEngine start");
        running.set(true);
        thread.start();
    }

    public void stop() {
        Log.debug("CaptureEngine stop");
        running.set(false);
        if (thread != null) {
            thread.interrupt();
        }
        try {
            if (thread != null) {
                thread.join();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public void onCaptureMerged() {
        pendingMerges.incrementAndGet();
    }

    final class CaptureLoop extends RunnableEx {
        private Gray8Bits quantization;
        private boolean captureColors;
        private int tick = -1;
        private int configuredTick = -1;
        private long nextCaptureNanos = -1L;
        private int captureId;
        private int skipped;
        private boolean reset;

        @Override
        protected void doRun() {
            while (running.get()) {
                reconfigureIfNeeded();
                if (!capture()) {
                    break;
                }
                awaitNextCapture();
            }
            Log.info("The capture engine has been stopped!");
        }

        private void reconfigureIfNeeded() {
            if (!reconfigured.compareAndSet(true, false)) {
                return;
            }
            synchronized (reconfigurationLOCK) {
                // assuming everything has changed (!)
                quantization = configuration.getCaptureQuantization();
                captureColors = configuration.isCaptureColors();
                tick = configuration.getCaptureTick();
                configuredTick = tick;
                nextCaptureNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(tick);
                skipped = 0;
                pendingMerges.set(0);
                resetPreviousCapture();
                // I'm using a flag to tag the capture as a RESET - it is then easier
                // to handle the reset message until the assistant without having to
                // change anything (e.g., merging mechanism in the compressor engine).
                reset = true;
                Log.info(format("Capture engine has been reconfigured [capture:%d]%s", captureId, configuration));
            }
        }

        private boolean capture() {
            final byte[] pixels = captureFactory.captureScreen(captureColors ? null : quantization);
            if (pixels == null) {
                // testing purpose (!)
                Log.info("CaptureFactory has finished!");
                return false;
            }

            ++captureId;

            fireOnRawCaptured(captureId, pixels); // debugging purpose (!)
            final CaptureTile[] dirty = computeDirtyTiles(pixels, captureColors ? 4 : 1);

            if (dirty != null) {
                final boolean resetCapture = reset;
                reset = false;
                final Capture capture = new Capture(captureId, resetCapture, skipped, 0,
                        captureDimension.width, captureDimension.height, TILE_DIMENSION.width, TILE_DIMENSION.height, dirty);
                fireOnCaptured(capture); // might update the capture (i.e., merging with previous not sent yet)
                updatePreviousCapture(dirty);
            }
            return true;
        }

        private void awaitNextCapture() {
            final int merges = pendingMerges.getAndSet(0);
            skipped = 0;
            if (merges > 0) {
                // compressor could not keep up: slow down before capturing again
                tick = increasedTick(tick, configuredTick, merges);
                Log.debug(format("Increased capture tick to %d after %d merged capture(s)", tick, merges));
                sleep(TimeUnit.MILLISECONDS.toNanos(tick));
                nextCaptureNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(tick);
                return;
            }
            final long pauseNanos = nextCaptureNanos - System.nanoTime();
            final long pause = TimeUnit.NANOSECONDS.toMillis(pauseNanos);
            if (pauseNanos < 0L) {
                // late: capture again right away instead of idling until the next slot
                skipped = (int) (-pause / tick);
                if (skipped > 0) {
                    Log.warn(format("Skipping %d capture(s) after (%s) %s", skipped, captureId, UnitUtilities.toElapsedTime(-pause)));
                    captureId += skipped;
                }
                tick = increasedTick(tick, configuredTick, 1);
                Log.debug("Increased capture tick to " + tick);
            } else {
                sleep(pauseNanos);
                // shrink only if this capture would have met the smaller tick including tolerance as well
                final int newTick = tickAfterFastCapture(tick, configuredTick, pause);
                if (newTick == tick) {
                    nextCaptureNanos += TimeUnit.MILLISECONDS.toNanos(tick);
                    return;
                }
                tick = newTick;
                Log.debug("Decreased capture tick to " + tick);
            }
            // re-anchor the schedule on the new tick
            nextCaptureNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(tick);
        }

        private void updatePreviousCapture(CaptureTile[] dirtyTiles) {
            final int dirtyLength = dirtyTiles.length;
            for (int idx = 0; idx < dirtyLength; idx++) {
                final CaptureTile dirtyTile = dirtyTiles[idx];
                if (dirtyTile != null) {
                    previousCapture[idx] = dirtyTile.getChecksum();
                }
            }
        }

        private CaptureTile[] computeDirtyTiles(byte[] capture, int pixelSize) {
            final int x = (captureDimension.width + TILE_DIMENSION.width - 1) / TILE_DIMENSION.width;
            final int y = (captureDimension.height + TILE_DIMENSION.height - 1) / TILE_DIMENSION.height;
            final int length = x * y;
            // change in screen resolution?
            if (length != previousCapture.length) {
                previousCapture = new long[length];
                resetPreviousCapture();
            }
            if (previousCaptureBands == null || previousCaptureBands.length != y) {
                previousCaptureBands = new long[y];
                Arrays.fill(previousCaptureBands, Long.MIN_VALUE);
            }
            final int screenRowBytes = captureDimension.width * pixelSize;
            CaptureTile[] dirtyTiles = null;
            int tileId = 0;
            int band = 0;
            for (int ty = 0; ty < captureDimension.height; ty += TILE_DIMENSION.height, ++band) {
                final int th = min(captureDimension.height - ty, TILE_DIMENSION.height);
                checksum.reset();
                checksum.update(capture, ty * screenRowBytes, th * screenRowBytes);
                final long bandChecksum = checksum.getValue();
                if (bandChecksum == previousCaptureBands[band]) {
                    tileId += x;
                    continue;
                }
                previousCaptureBands[band] = bandChecksum;
                for (int tx = 0; tx < captureDimension.width; tx += TILE_DIMENSION.width) {
                    final int tw = min(captureDimension.width - tx, TILE_DIMENSION.width);
                    final byte[] tileData = createTile(capture, captureDimension.width, tw, th, tx, ty, pixelSize);
                    checksum.reset();
                    checksum.update(tileData, 0, tileData.length);
                    final long cs = checksum.getValue();
                    if (cs != previousCapture[tileId]) {
                        if (dirtyTiles == null) {
                            dirtyTiles = new CaptureTile[length];
                        }
                        dirtyTiles[tileId] = new CaptureTile(tileId, cs, new Position(tx, ty), tw, th, tileData);
                    }
                    ++tileId;
                }
            }
            return dirtyTiles;
        }

        private void fireOnCaptured(Capture capture) {
            listeners.getListeners().forEach(listener -> listener.onCaptured(capture));
        }

        private void fireOnRawCaptured(int id, byte[] grays) {
            listeners.getListeners().forEach(listener -> listener.onRawCaptured(id, grays));
        }
    }

    static int increasedTick(int tick, int configuredTick, int merges) {
        final int cap = Math.max(tick, configuredTick * MAX_TICK_FACTOR);
        return Math.min(cap, tick + TICK_STEP * merges);
    }

    static int tickAfterFastCapture(int tick, int configuredTick, long pauseMillis) {
        // shrink only if this capture would have met the smaller tick including tolerance as well
        if (pauseMillis < MIN_SHRINK_HEADROOM || tick <= configuredTick) {
            return tick;
        }
        final int excess = tick - configuredTick;
        final int decrease = TICK_STEP * Math.max(1, excess / (10 * TICK_STEP));
        return Math.max(configuredTick, tick - decrease);
    }

    private static void sleep(long nanos) {
        try {
            TimeUnit.NANOSECONDS.sleep(nanos);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void resetPreviousCapture() {
        Arrays.fill(previousCapture, Long.MIN_VALUE);
        if (previousCaptureBands != null) {
            Arrays.fill(previousCaptureBands, Long.MIN_VALUE);
        }
    }

    /**
     * Screen-rectangle buffer to tile-rectangle buffer. Use pixelSize 4 for colored and 1 for gray pixels.
     */
    private static byte[] createTile(byte[] capture, int width, int tw, int th, int tx, int ty, int pixelSize) {
        final int tileRowBytes = tw * pixelSize;
        final byte[] tile = new byte[tileRowBytes * th];
        final int screenRowBytes = width * pixelSize;
        int srcPos = ty * screenRowBytes + tx * pixelSize;
        for (int row = 0; row < th; row++) {
            System.arraycopy(capture, srcPos, tile, row * tileRowBytes, tileRowBytes);
            srcPos += screenRowBytes;
        }
        return tile;
    }
}
