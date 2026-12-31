package mpo.dayon.assisted.compressor;

import mpo.dayon.common.buffer.MemByteBuffer;
import mpo.dayon.common.capture.Capture;
import mpo.dayon.common.capture.CaptureTile;
import mpo.dayon.common.compressor.CompressorEngineConfiguration;
import mpo.dayon.common.gui.common.Position;
import mpo.dayon.common.squeeze.CompressionMethod;
import mpo.dayon.common.squeeze.Compressor;
import mpo.dayon.common.squeeze.NullTileCache;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.awt.Dimension;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class CompressorEngineTest {

    private static final int SIZE = 32;

    private CompressorEngine engine;

    @AfterEach
    void tearDown() {
        if (engine != null) {
            engine.stop();
            engine = null;
        }
    }

    private static Capture capture(int id) {
        return capture(id, true);
    }

    private static Capture capture(int id, boolean reset) {
        final byte[] data = new byte[SIZE * SIZE];
        Arrays.fill(data, (byte) (id % 2 == 0 ? 1 : 2));
        final CaptureTile tile = new CaptureTile(0, id, new Position(0, 0), SIZE, SIZE, data);
        return new Capture(id, reset, 0, 0, new Dimension(SIZE, SIZE), new Dimension(SIZE, SIZE), new CaptureTile[] { tile });
    }

    @Test
    void compressesCapturesAndSendsTheConfigurationAfterAReconfiguration() throws Exception {
        // given
        engine = new CompressorEngine();
        final List<Integer> captureIds = new CopyOnWriteArrayList<>();
        final List<CompressorEngineConfiguration> configurations = new CopyOnWriteArrayList<>();
        final List<MemByteBuffer> payloads = new CopyOnWriteArrayList<>();
        final CountDownLatch latch = new CountDownLatch(2);
        engine.addListener((captureId, compressionMethod, compressionConfiguration, compressed) -> {
            captureIds.add(captureId);
            configurations.add(compressionConfiguration);
            payloads.add(compressed);
            latch.countDown();
        });
        engine.configure(new CompressorEngineConfiguration(CompressionMethod.ZIP, false, 1024, 512));
        engine.start(10);

        // when
        engine.onCaptured(capture(1, false));
        engine.onCaptured(capture(2, false));

        // then
        assertTrue(latch.await(5, TimeUnit.SECONDS), "the captures should be compressed");
        assertEquals(Arrays.asList(1, 2), captureIds);
        assertNotNull(configurations.get(0), "the first capture carries the configuration");
        assertNull(configurations.get(1), "subsequent captures reuse the configuration");

        final Capture decompressed = Compressor.get(CompressionMethod.ZIP).decompress(new NullTileCache(), payloads.get(0));
        assertEquals(1, decompressed.getId());
        assertEquals(1, decompressed.getDirtyTileCount());
    }

    @Test
    void resetCaptureCarriesConfigurationEvenWithoutReconfiguration() throws Exception {
        // given
        engine = new CompressorEngine();
        final List<CompressorEngineConfiguration> configurations = new CopyOnWriteArrayList<>();
        final List<MemByteBuffer> payloads = new CopyOnWriteArrayList<>();
        final CountDownLatch firstLatch = new CountDownLatch(1);
        final CountDownLatch secondLatch = new CountDownLatch(1);
        engine.addListener((captureId, compressionMethod, compressionConfiguration, compressed) -> {
            configurations.add(compressionConfiguration);
            payloads.add(compressed);
            if (captureId == 1) {
                firstLatch.countDown();
            } else {
                secondLatch.countDown();
            }
        });
        engine.configure(new CompressorEngineConfiguration(CompressionMethod.ZIP, true, 1024, 512));
        engine.start(10);
        engine.onCaptured(capture(1, false));
        assertTrue(firstLatch.await(5, TimeUnit.SECONDS), "the initial capture should be compressed");

        // when
        engine.onCaptured(capture(2, true));

        // then
        assertTrue(secondLatch.await(5, TimeUnit.SECONDS), "the reset capture should be compressed");
        assertNotNull(configurations.get(0));
        assertNotNull(configurations.get(1), "reset captures carry the cache configuration");
        final Capture decompressed = decompress(CompressionMethod.ZIP, payloads.get(1));
        assertEquals(2, decompressed.getId());
        assertTrue(decompressed.isReset());
    }

    @Test
    void compressesCapturesAfterAReconfiguration() throws Exception {
        // given
        engine = new CompressorEngine();
        final List<CompressorEngineConfiguration> configurations = new CopyOnWriteArrayList<>();
        final CountDownLatch firstLatch = new CountDownLatch(1);
        final CountDownLatch secondLatch = new CountDownLatch(1);
        engine.addListener((captureId, compressionMethod, compressionConfiguration, compressed) -> {
            configurations.add(compressionConfiguration);
            if (captureId == 1) {
                firstLatch.countDown();
            } else {
                secondLatch.countDown();
            }
        });
        engine.configure(new CompressorEngineConfiguration(CompressionMethod.ZIP, true, 1024, 512));
        engine.start(10);
        engine.onCaptured(capture(1));
        assertTrue(firstLatch.await(5, TimeUnit.SECONDS));

        // when
        engine.reconfigure(new CompressorEngineConfiguration(CompressionMethod.XZ, false, 1024, 512));
        engine.onCaptured(capture(2));

        // then
        assertTrue(secondLatch.await(5, TimeUnit.SECONDS));
        assertEquals(2, configurations.size());
        assertNotNull(configurations.get(1));
        assertEquals(CompressionMethod.XZ, configurations.get(1).getMethod());
    }

    @Test
    void resetDropsPendingCapturesAndCompletesWhenReconnectThreadIsInterrupted() throws Exception {
        // given
        engine = new CompressorEngine();
        final List<Integer> captureIds = new CopyOnWriteArrayList<>();
        final List<CompressorEngineConfiguration> configurations = new CopyOnWriteArrayList<>();
        final CountDownLatch firstCaptureStarted = new CountDownLatch(1);
        final CountDownLatch releaseFirstCapture = new CountDownLatch(1);
        final CountDownLatch capturesCompleted = new CountDownLatch(2);
        engine.addListener((captureId, compressionMethod, compressionConfiguration, compressed) -> {
            captureIds.add(captureId);
            configurations.add(compressionConfiguration);
            capturesCompleted.countDown();
            if (captureId == 1) {
                firstCaptureStarted.countDown();
                try {
                    releaseFirstCapture.await();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
            }
        });
        engine.configure(new CompressorEngineConfiguration(CompressionMethod.ZIP, true, 1024, 512));
        engine.start(10);
        engine.onCaptured(capture(1));
        assertTrue(firstCaptureStarted.await(5, TimeUnit.SECONDS));

        // when
        engine.onCaptured(capture(2, false));
        final CountDownLatch resetReturned = new CountDownLatch(1);
        final Thread resetThread = new Thread(() -> {
            engine.reset();
            resetReturned.countDown();
        });
        resetThread.start();

        // then
        try {
            assertFalse(resetReturned.await(100, TimeUnit.MILLISECONDS), "reset waits for the active capture");
            resetThread.interrupt();
        } finally {
            releaseFirstCapture.countDown();
        }
        assertTrue(resetReturned.await(5, TimeUnit.SECONDS));
        resetThread.join();
        assertFalse(resetThread.isInterrupted(), "the reconnect thread must clear its stale interruption");
        engine.onCaptured(capture(3, false));
        engine.resumeAfterReset();
        engine.onCaptured(capture(4, false));
        engine.onCaptured(capture(5, true));

        assertTrue(capturesCompleted.await(5, TimeUnit.SECONDS));
        assertEquals(Arrays.asList(1, 5), captureIds);
        assertNotNull(configurations.get(1), "the first capture after reset carries the configuration");
    }

    @Test
    void resetTimesOutWhenTheCompressorIsWedged() throws Exception {
        // given
        engine = new CompressorEngine();
        final CountDownLatch firstCaptureStarted = new CountDownLatch(1);
        final CountDownLatch releaseFirstCapture = new CountDownLatch(1);
        engine.addListener((captureId, compressionMethod, compressionConfiguration, compressed) -> {
            if (captureId == 1) {
                firstCaptureStarted.countDown();
                try {
                    releaseFirstCapture.await();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        engine.configure(new CompressorEngineConfiguration(CompressionMethod.ZIP, true, 1024, 512));
        engine.start(10);
        engine.onCaptured(capture(1));
        assertTrue(firstCaptureStarted.await(5, TimeUnit.SECONDS));

        // when
        final CountDownLatch resetReturned = new CountDownLatch(1);
        final Thread resetThread = new Thread(() -> {
            engine.reset();
            resetReturned.countDown();
        });
        resetThread.start();

        // then
        try {
            assertTrue(resetReturned.await(5, TimeUnit.SECONDS),
                    "reset must not block the reconnect forever when the compressor is wedged");
        } finally {
            releaseFirstCapture.countDown();
            resetThread.join(5_000);
        }
    }

    private static Capture decompress(CompressionMethod method, MemByteBuffer compressed) {
        try {
            return Compressor.get(method).decompress(new NullTileCache(), compressed);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    @Test
    void mergesPendingCapturesWhenTheQueueIsFull() throws Exception {
        // given
        engine = new CompressorEngine();
        final List<Capture> decompressed = new CopyOnWriteArrayList<>();
        final CountDownLatch latch = new CountDownLatch(1);
        engine.addListener((captureId, compressionMethod, compressionConfiguration, compressed) -> {
            decompressed.add(decompress(compressionMethod, compressed));
            latch.countDown();
        });
        engine.configure(new CompressorEngineConfiguration(CompressionMethod.ZIP, false, 1024, 512));
        engine.start(1);

        // when
        for (int idx = 1; idx <= 100; idx++) {
            engine.onCaptured(capture(idx));
        }

        // then
        assertTrue(latch.await(5, TimeUnit.SECONDS), "at least one capture should be compressed");
        assertFalse(decompressed.isEmpty());
        assertTrue(decompressed.stream().allMatch(capture -> capture.getDirtyTileCount() == 1));
    }

    @Test
    void mergesAllPendingCapturesWhenRejectionsAreNested() throws Exception {
        // given
        engine = new CompressorEngine();
        final List<Capture> decompressed = new CopyOnWriteArrayList<>();
        final CountDownLatch firstCaptureStarted = new CountDownLatch(1);
        final CountDownLatch releaseFirstCapture = new CountDownLatch(1);
        final CountDownLatch capturesCompleted = new CountDownLatch(2);
        engine.addListener((captureId, compressionMethod, compressionConfiguration, compressed) -> {
            decompressed.add(decompress(compressionMethod, compressed));
            capturesCompleted.countDown();
            if (captureId == 1) {
                firstCaptureStarted.countDown();
                try {
                    releaseFirstCapture.await();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
            }
        });
        engine.configure(new CompressorEngineConfiguration(CompressionMethod.ZIP, false, 1024, 512));
        engine.start(1);
        engine.onCaptured(captureWithDirtyTile(1, 2));

        // when
        try {
            assertTrue(firstCaptureStarted.await(5, TimeUnit.SECONDS));
            engine.onCaptured(captureWithDirtyTile(2, 0));
            engine.onCaptured(captureWithDirtyTile(3, 1));
            engine.onCaptured(captureWithDirtyTile(4, 2));
        } finally {
            releaseFirstCapture.countDown();
        }

        // then
        assertTrue(capturesCompleted.await(5, TimeUnit.SECONDS), "pending captures should be merged and compressed");
        final Capture merged = decompressed.stream().filter(capture -> capture.getId() == 4).findFirst().orElseThrow(AssertionError::new);
        assertEquals(3, merged.getDirtyTileCount());
        assertEquals(2, merged.getMerged());
        assertNotNull(merged.getDirtyTiles()[0]);
        assertNotNull(merged.getDirtyTiles()[1]);
        assertNotNull(merged.getDirtyTiles()[2]);
    }

    private static Capture captureWithDirtyTile(int id, int tileIndex) {
        final byte[] data = new byte[SIZE * SIZE];
        Arrays.fill(data, (byte) id);
        final CaptureTile tile = new CaptureTile(tileIndex, id, new Position(tileIndex * SIZE, 0), SIZE, SIZE, data);
        final CaptureTile[] dirty = new CaptureTile[3];
        dirty[tileIndex] = tile;
        return new Capture(id, false, 0, 0, new Dimension(SIZE * 3, SIZE), new Dimension(SIZE, SIZE), dirty);
    }

    @Test
    void notifiesWhenPendingCapturesAreMergedOnQueueFull() throws Exception {
        // given
        engine = new CompressorEngine();
        final AtomicInteger mergedNotifications = new AtomicInteger();
        final CountDownLatch firstCaptureStarted = new CountDownLatch(1);
        final CountDownLatch releaseFirstCapture = new CountDownLatch(1);
        final CountDownLatch capturesCompleted = new CountDownLatch(2);
        engine.setOnCaptureMerged(mergedNotifications::incrementAndGet);
        engine.addListener((captureId, compressionMethod, compressionConfiguration, compressed) -> {
            capturesCompleted.countDown();
            if (captureId == 1) {
                firstCaptureStarted.countDown();
                try {
                    releaseFirstCapture.await();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
            }
        });
        engine.configure(new CompressorEngineConfiguration(CompressionMethod.ZIP, false, 1024, 512));
        engine.start(1);
        engine.onCaptured(capture(1));

        // when
        try {
            assertTrue(firstCaptureStarted.await(5, TimeUnit.SECONDS));
            engine.onCaptured(capture(2));
            engine.onCaptured(capture(3));
        } finally {
            releaseFirstCapture.countDown();
        }

        // then
        assertTrue(capturesCompleted.await(5, TimeUnit.SECONDS), "merged captures should be compressed");
        assertEquals(1, mergedNotifications.get());
    }

    @Test
    void notifiesWhenAQueuedCaptureTakesOverRemainingTiles() throws Exception {
        // given
        engine = new CompressorEngine();
        final AtomicInteger mergedNotifications = new AtomicInteger();
        final CountDownLatch firstChunkSent = new CountDownLatch(1);
        final CountDownLatch releaseFirstChunk = new CountDownLatch(1);
        final CountDownLatch chunksCompleted = new CountDownLatch(3);
        engine.setOnCaptureMerged(mergedNotifications::incrementAndGet);
        engine.addListener((captureId, compressionMethod, compressionConfiguration, compressed) -> {
            chunksCompleted.countDown();
            if (firstChunkSent.getCount() > 0) {
                firstChunkSent.countDown();
                try {
                    releaseFirstChunk.await();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
            }
        });
        engine.configure(new CompressorEngineConfiguration(CompressionMethod.ZIP, false, 1024, 512));
        engine.start(1);
        engine.onCaptured(bigCapture(1, false, group(0, 1), group(1, 1), group(2, 1)));

        // when
        try {
            assertTrue(firstChunkSent.await(5, TimeUnit.SECONDS));
            engine.onCaptured(bigCapture(2, false, group(2, 2)));
        } finally {
            releaseFirstChunk.countDown();
        }

        // then
        assertTrue(chunksCompleted.await(5, TimeUnit.SECONDS), "all chunks should be sent");
        assertEquals(1, mergedNotifications.get());
    }

    @Test
    void doesNotNotifyWhenCapturesAreNotMerged() throws Exception {
        // given
        engine = new CompressorEngine();
        final AtomicInteger mergedNotifications = new AtomicInteger();
        final CountDownLatch compressed = new CountDownLatch(1);
        engine.setOnCaptureMerged(mergedNotifications::incrementAndGet);
        engine.addListener((captureId, compressionMethod, compressionConfiguration, data) -> compressed.countDown());
        engine.configure(new CompressorEngineConfiguration(CompressionMethod.ZIP, false, 1024, 512));
        engine.start(10);

        // when
        engine.onCaptured(capture(1));

        // then
        assertTrue(compressed.await(5, TimeUnit.SECONDS), "the capture should be compressed");
        assertEquals(0, mergedNotifications.get());
    }

    @Test
    void onRawCapturedIsIgnored() {
        // given
        engine = new CompressorEngine();
        engine.configure(new CompressorEngineConfiguration(CompressionMethod.ZIP, false, 1024, 512));
        engine.start(1);

        // when, then
        assertDoesNotThrow(() -> engine.onRawCaptured(1, new byte[] { 1, 2, 3 }));
    }

    // 64 color tiles of 4 KB fill one chunk of 256 KB, a capture has three such groups of tiles
    private static final int GROUP = 64;

    private static CaptureTile[] group(int group, int seed) {
        final CaptureTile[] tiles = new CaptureTile[GROUP];
        for (int idx = 0; idx < GROUP; idx++) {
            final byte[] data = new byte[SIZE * SIZE * 4];
            for (int i = 0; i < data.length; i++) {
                data[i] = (byte) ((seed + idx + i) % 7);
            }
            tiles[idx] = new CaptureTile(group * GROUP + idx, seed, new Position(idx * SIZE, group * SIZE), SIZE, SIZE, data);
        }
        return tiles;
    }

    private static Capture bigCapture(int id, boolean reset, CaptureTile[]... groups) {
        final CaptureTile[] dirty = new CaptureTile[3 * GROUP];
        for (CaptureTile[] tiles : groups) {
            for (CaptureTile tile : tiles) {
                dirty[tile.getId()] = tile;
            }
        }
        return new Capture(id, reset, 0, 0, new Dimension(GROUP * SIZE, 3 * SIZE), new Dimension(SIZE, SIZE), dirty);
    }

    // the group of tiles a chunk consists of
    private static int onlyGroup(Capture capture) {
        assertEquals(GROUP, capture.getDirtyTileCount());
        final CaptureTile[] tiles = capture.getDirtyTiles();
        for (int idx = 0; idx < tiles.length; idx++) {
            if (tiles[idx] != null) {
                final int group = idx / GROUP;
                for (int other = group * GROUP; other < (group + 1) * GROUP; other++) {
                    assertNotNull(tiles[other]);
                }
                return group;
            }
        }
        throw new AssertionError("no tile");
    }

    @Test
    void sendsALargeCaptureInChunks() throws Exception {
        // given
        engine = new CompressorEngine();
        final List<Integer> captureIds = new CopyOnWriteArrayList<>();
        final List<CompressorEngineConfiguration> configurations = new CopyOnWriteArrayList<>();
        final List<Capture> decompressed = new CopyOnWriteArrayList<>();
        final CountDownLatch latch = new CountDownLatch(3);
        engine.addListener((captureId, compressionMethod, compressionConfiguration, compressed) -> {
            captureIds.add(captureId);
            configurations.add(compressionConfiguration);
            decompressed.add(decompress(compressionMethod, compressed));
            latch.countDown();
        });
        engine.configure(new CompressorEngineConfiguration(CompressionMethod.ZIP, false, 1024, 512));
        engine.start(1);

        // when
        engine.onCaptured(bigCapture(1, true, group(0, 1), group(1, 1), group(2, 1)));

        // then - one message per group, the first one resets the de-compressor
        assertTrue(latch.await(5, TimeUnit.SECONDS), "all chunks should be sent");
        assertEquals(Arrays.asList(1, 1, 1), captureIds);
        assertNotNull(configurations.get(0));
        assertNull(configurations.get(1));
        assertNull(configurations.get(2));
        assertTrue(decompressed.get(0).isReset());
        assertFalse(decompressed.get(1).isReset());
        assertFalse(decompressed.get(2).isReset());
        assertEquals(Arrays.asList(0, 1, 2), Arrays.asList(onlyGroup(decompressed.get(0)), onlyGroup(decompressed.get(1)), onlyGroup(decompressed.get(2))));
    }

    @Test
    void aQueuedCaptureTakesOverTheRemainingTilesWithItsNewerTiles() throws Exception {
        // given - the first chunk is stuck in the sender
        engine = new CompressorEngine();
        final List<Integer> captureIds = new CopyOnWriteArrayList<>();
        final List<Capture> decompressed = new CopyOnWriteArrayList<>();
        final CountDownLatch firstChunkSent = new CountDownLatch(1);
        final CountDownLatch releaseFirstChunk = new CountDownLatch(1);
        final CountDownLatch latch = new CountDownLatch(3);
        engine.addListener((captureId, compressionMethod, compressionConfiguration, compressed) -> {
            captureIds.add(captureId);
            decompressed.add(decompress(compressionMethod, compressed));
            latch.countDown();
            if (firstChunkSent.getCount() > 0) {
                firstChunkSent.countDown();
                try {
                    releaseFirstChunk.await();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
            }
        });
        engine.configure(new CompressorEngineConfiguration(CompressionMethod.ZIP, false, 1024, 512));
        engine.start(1);
        engine.onCaptured(bigCapture(1, false, group(0, 1), group(1, 1), group(2, 1)));

        // when - the tiles of group 2 change again before the remaining tiles are sent
        try {
            assertTrue(firstChunkSent.await(5, TimeUnit.SECONDS));
            engine.onCaptured(bigCapture(2, false, group(2, 2)));
        } finally {
            releaseFirstChunk.countDown();
        }

        // then - the remaining tiles go out with the newer capture, and group 2 only in its newer state
        assertTrue(latch.await(5, TimeUnit.SECONDS), "all chunks should be sent");
        assertEquals(Arrays.asList(1, 2, 2), captureIds);
        assertEquals(1, onlyGroup(decompressed.get(1)));
        assertEquals(2, onlyGroup(decompressed.get(2)));
        assertArrayEquals(group(2, 2)[0].getCapture().getInternal(), decompressed.get(2).getDirtyTiles()[2 * GROUP].getCapture().getInternal());
    }

    @Test
    void resetDropsTheRemainingChunks() throws Exception {
        // given - the first chunk is stuck in the sender
        engine = new CompressorEngine();
        final List<Integer> captureIds = new CopyOnWriteArrayList<>();
        final CountDownLatch firstChunkSent = new CountDownLatch(1);
        final CountDownLatch releaseFirstChunk = new CountDownLatch(1);
        engine.addListener((captureId, compressionMethod, compressionConfiguration, compressed) -> {
            captureIds.add(captureId);
            if (firstChunkSent.getCount() > 0) {
                firstChunkSent.countDown();
                try {
                    releaseFirstChunk.await();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
            }
        });
        engine.configure(new CompressorEngineConfiguration(CompressionMethod.ZIP, false, 1024, 512));
        engine.start(1);
        engine.onCaptured(bigCapture(1, false, group(0, 1), group(1, 1), group(2, 1)));
        assertTrue(firstChunkSent.await(5, TimeUnit.SECONDS));

        // when
        final Thread resetThread = new Thread(engine::reset);
        resetThread.start();
        try {
            awaitWaiting(resetThread);
        } finally {
            releaseFirstChunk.countDown();
        }
        resetThread.join(5_000);

        // then - the old session's remaining tiles are not sent into the new one
        assertFalse(resetThread.isAlive(), "reset should complete");
        assertEquals(Collections.singletonList(1), captureIds);
    }

    private static void awaitWaiting(Thread thread) {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (thread.getState() != Thread.State.TIMED_WAITING && thread.getState() != Thread.State.WAITING) {
            if (System.nanoTime() >= deadline) {
                fail("thread should wait for the in-flight chunk");
            }
            Thread.onSpinWait();
        }
    }
}
