package mpo.dayon.assisted.capture;

import mpo.dayon.common.capture.Capture;
import mpo.dayon.common.capture.CaptureEngineConfiguration;
import mpo.dayon.common.capture.CaptureTile;
import mpo.dayon.common.capture.Gray8Bits;
import org.junit.jupiter.api.Test;

import java.awt.*;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.IntUnaryOperator;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class CaptureEngineTest {

    @Test
    void testAddListenerTriggersFullCaptureResetWhenConfigured() throws Exception {
        // given
        CaptureEngine engine = new CaptureEngine(new CaptureFactory() {
            @Override
            public Dimension getDimension() {
                return new Dimension(32, 32);
            }

            @Override
            public byte[] captureScreen(Gray8Bits quantization) {
                return new byte[32 * 32];
            }
        });

        // when
        engine.configure(new CaptureEngineConfiguration(200, Gray8Bits.X_128, false));
        engine.addListener(mock(CaptureEngineListener.class));
        Field reconfiguredField = CaptureEngine.class.getDeclaredField("reconfigured");
        reconfiguredField.setAccessible(true);

        // then
        assertTrue(((AtomicBoolean) reconfiguredField.get(engine)).get());
    }

    @Test
    void testComputeDirtyTilesOnlyCopiesChangedTilesIncludingScreenEdges() throws Exception {
        // given
        CaptureEngine engine = new CaptureEngine(new CaptureFactory() {
            @Override
            public Dimension getDimension() {
                return new Dimension(33, 33);
            }

            @Override
            public byte[] captureScreen(Gray8Bits quantization) {
                return new byte[33 * 33];
            }
        });
        engine.configure(new CaptureEngineConfiguration(200, Gray8Bits.X_128, false));
        byte[] pixels = new byte[33 * 33];

        CaptureTile[] initialTiles = computeDirtyTiles(engine, pixels, 1);
        assertNotNull(initialTiles);
        updatePreviousCapture(engine, initialTiles);
        assertNull(computeDirtyTiles(engine, pixels, 1));

        // when
        pixels[32 * 33 + 32] = 7;
        CaptureTile[] dirtyTiles = computeDirtyTiles(engine, pixels, 1);

        // then
        assertNotSame(initialTiles, dirtyTiles);
        assertNotNull(dirtyTiles);
        assertEquals(4, dirtyTiles.length);
        assertNull(dirtyTiles[0]);
        assertNull(dirtyTiles[1]);
        assertNull(dirtyTiles[2]);
        assertEquals(32, dirtyTiles[3].getX());
        assertEquals(32, dirtyTiles[3].getY());
        assertArrayEquals(new byte[] { 7 }, dirtyTiles[3].getCapture().getInternal());
    }

    @Test
    void bandChecksumSkipsCleanBandsAndReturnsOnlyDirtyTilesInChangedBand() throws Exception {
        // given
        CaptureEngine engine = engineWithDimension(96, 64);
        byte[] pixels = new byte[96 * 64];
        CaptureTile[] initialTiles = computeDirtyTiles(engine, pixels, 1);
        assertEquals(6, countDirtyTiles(initialTiles));
        updatePreviousCapture(engine, initialTiles);

        // when: change one tile in the top band
        pixels[5 * 96 + 40] = 1;
        CaptureTile[] topBandTiles = computeDirtyTiles(engine, pixels, 1);

        // then
        assertNotNull(topBandTiles);
        assertEquals(1, countDirtyTiles(topBandTiles));
        assertNotNull(topBandTiles[1]);
        assertEquals(32, topBandTiles[1].getX());
        assertEquals(0, topBandTiles[1].getY());
        assertNull(topBandTiles[0]);
        assertNull(topBandTiles[2]);
        assertNull(topBandTiles[3]);
        assertNull(topBandTiles[4]);
        assertNull(topBandTiles[5]);
        updatePreviousCapture(engine, topBandTiles);

        // when: change one tile in the bottom band while the top band is clean
        pixels[32 * 96 + 80] = 2;
        CaptureTile[] bottomBandTiles = computeDirtyTiles(engine, pixels, 1);

        // then
        assertNotNull(bottomBandTiles);
        assertEquals(1, countDirtyTiles(bottomBandTiles));
        assertNotNull(bottomBandTiles[5]);
        assertEquals(64, bottomBandTiles[5].getX());
        assertEquals(32, bottomBandTiles[5].getY());
        assertNull(bottomBandTiles[0]);
        assertNull(bottomBandTiles[1]);
        assertNull(bottomBandTiles[2]);
        assertNull(bottomBandTiles[3]);
        assertNull(bottomBandTiles[4]);
    }

    @Test
    void bandChecksumDetectsBandRevertingToAnEarlierState() throws Exception {
        // given: the initial frame has all bands dirty
        CaptureEngine engine = engineWithDimension(64, 64);
        byte[] pixels = new byte[64 * 64];
        CaptureTile[] initialTiles = computeDirtyTiles(engine, pixels, 1);
        assertEquals(4, countDirtyTiles(initialTiles));
        updatePreviousCapture(engine, initialTiles);

        // when: one tile changes in the top band only (e.g. a tooltip appears)
        pixels[0] = 1;
        CaptureTile[] topBandTiles = computeDirtyTiles(engine, pixels, 1);

        // then
        assertNotNull(topBandTiles);
        assertEquals(1, countDirtyTiles(topBandTiles));
        assertNotNull(topBandTiles[0]);
        assertNull(topBandTiles[1]);
        assertNull(topBandTiles[2]);
        assertNull(topBandTiles[3]);
        updatePreviousCapture(engine, topBandTiles);

        // when: the top band reverts to its initial content (e.g. a tooltip disappears)
        pixels[0] = 0;
        CaptureTile[] revertedTiles = computeDirtyTiles(engine, pixels, 1);

        // then: the reverted tile must be sent, not matched against the stale initial band checksum
        assertNotNull(revertedTiles);
        assertEquals(1, countDirtyTiles(revertedTiles));
        assertNotNull(revertedTiles[0]);
        assertNull(revertedTiles[1]);
        assertNull(revertedTiles[2]);
        assertNull(revertedTiles[3]);
        updatePreviousCapture(engine, revertedTiles);

        // when: the next frame is unchanged
        // then: band checksums skip all bands and no dirty capture is returned
        assertNull(computeDirtyTiles(engine, pixels, 1));
    }

    @Test
    void bandChecksumUsesPixelSizeForColorCaptures() throws Exception {
        // given
        CaptureEngine engine = engineWithDimension(64, 64);
        byte[] pixels = new byte[64 * 64 * 4];
        CaptureTile[] initialTiles = computeDirtyTiles(engine, pixels, 4);
        assertEquals(4, countDirtyTiles(initialTiles));
        updatePreviousCapture(engine, initialTiles);

        // when: change the blue byte of one pixel in the bottom-right tile
        pixels[((32 + 7) * 64 + (32 + 3)) * 4 + 2] = (byte) 0xff;
        CaptureTile[] dirtyTiles = computeDirtyTiles(engine, pixels, 4);

        // then
        assertNotNull(dirtyTiles);
        assertEquals(1, countDirtyTiles(dirtyTiles));
        assertNotNull(dirtyTiles[3]);
        assertEquals(32, dirtyTiles[3].getWidth());
        assertEquals(32, dirtyTiles[3].getHeight());
        assertEquals(32 * 32 * 4, dirtyTiles[3].getCapture().size());
        assertNull(dirtyTiles[0]);
        assertNull(dirtyTiles[1]);
        assertNull(dirtyTiles[2]);
    }

    @Test
    void bandChecksumHandlesPartialLastBand() throws Exception {
        // given
        CaptureEngine engine = engineWithDimension(64, 40);
        byte[] pixels = new byte[64 * 40];
        CaptureTile[] initialTiles = computeDirtyTiles(engine, pixels, 1);
        assertEquals(4, countDirtyTiles(initialTiles));
        updatePreviousCapture(engine, initialTiles);

        // when: change a pixel in the last row of the partial bottom band
        pixels[39 * 64 + 33] = 1;
        CaptureTile[] bottomBandTiles = computeDirtyTiles(engine, pixels, 1);

        // then
        assertNotNull(bottomBandTiles);
        assertEquals(1, countDirtyTiles(bottomBandTiles));
        assertNotNull(bottomBandTiles[3]);
        assertEquals(32, bottomBandTiles[3].getX());
        assertEquals(32, bottomBandTiles[3].getY());
        assertEquals(32, bottomBandTiles[3].getWidth());
        assertEquals(8, bottomBandTiles[3].getHeight());
        assertEquals(32 * 8, bottomBandTiles[3].getCapture().size());
        assertNull(bottomBandTiles[0]);
        assertNull(bottomBandTiles[1]);
        assertNull(bottomBandTiles[2]);
    }

    @Test
    void capturesUntilTheCaptureFactoryIsExhausted() throws InterruptedException {
        // given
        final AtomicInteger calls = new AtomicInteger();
        final List<Capture> captures = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch latch = new CountDownLatch(2);
        final CaptureEngine engine = new CaptureEngine(new CaptureFactory() {
            @Override
            public Dimension getDimension() {
                return new Dimension(32, 32);
            }

            @Override
            public byte[] captureScreen(Gray8Bits quantization) {
                final int call = calls.getAndIncrement();
                if (call >= 2) {
                    return null;
                }
                final byte[] pixels = new byte[32 * 32];
                Arrays.fill(pixels, (byte) call);
                return pixels;
            }
        });
        engine.addListener(new CaptureEngineListener() {
            @Override
            public void onCaptured(Capture capture) {
                captures.add(capture);
                latch.countDown();
            }

            @Override
            public void onRawCaptured(int id, byte[] grays) {
                // debugging purpose
            }
        });
        engine.configure(new CaptureEngineConfiguration(200, Gray8Bits.X_128, false));

        // when
        engine.start();
        final boolean captured = latch.await(10, TimeUnit.SECONDS);
        engine.stop();

        // then
        assertTrue(captured, "two captures should have been taken");
        assertEquals(2, captures.size());
        assertTrue(captures.get(0).isReset(), "the first capture is always a reset one");
        assertFalse(captures.get(1).isReset());
        assertEquals(1, captures.get(0).getDirtyTileCount());
        assertEquals(1, captures.get(1).getDirtyTileCount());
    }

    @Test
    void canBeStoppedWhileCapturing() throws Exception {
        // given
        final CountDownLatch latch = new CountDownLatch(1);
        final CaptureEngine engine = new CaptureEngine(new CaptureFactory() {
            @Override
            public Dimension getDimension() {
                return new Dimension(32, 32);
            }

            @Override
            public byte[] captureScreen(Gray8Bits quantization) {
                return new byte[32 * 32 * 4];
            }
        });
        engine.addListener(new CaptureEngineListener() {
            @Override
            public void onCaptured(Capture capture) {
                latch.countDown();
            }

            @Override
            public void onRawCaptured(int id, byte[] grays) {
                // debugging purpose
            }
        });
        engine.configure(new CaptureEngineConfiguration(500, Gray8Bits.X_128, true));
        engine.start();
        assertTrue(latch.await(10, TimeUnit.SECONDS));

        // when
        engine.stop();

        // then
        final Field running = CaptureEngine.class.getDeclaredField("running");
        running.setAccessible(true);
        assertFalse(((AtomicBoolean) running.get(engine)).get());
        assertDoesNotThrow(engine::stop, "stopping twice must be possible");
    }

    @Test
    void lateCaptureIsFollowedImmediatelyInsteadOfWaitingForTheNextSlot() throws Exception {
        // given - the first capture overruns its 200ms slot by 50ms
        final List<Long> starts = recordCaptureStarts(200, 2, call -> call == 0 ? 250 : 0);

        // then - the old scheduler idled until the next slot (150ms), now the next capture starts right away
        final long gapMs = TimeUnit.NANOSECONDS.toMillis(starts.get(1) - starts.get(0)) - 250;
        assertTrue(gapMs < 100, "idle gap after a late capture was " + gapMs + "ms");
    }

    @Test
    void tickShrinksBackOnceCapturesAreFastAgain() throws Exception {
        // given - three slow captures increase the 100ms tick to 130ms, then captures are fast again
        final List<Long> starts = recordCaptureStarts(100, 12, call -> call < 3 ? 250 : 0);

        // then - the tick has been given back, the old scheduler kept capturing every 130ms
        final long intervalMs = TimeUnit.NANOSECONDS.toMillis(starts.get(11) - starts.get(10));
        assertTrue(intervalMs < 120, "capture interval after recovery was " + intervalMs + "ms");
    }

    @Test
    void tickIncreasesPerMergedCaptureAndIsCapped() {
        assertEquals(110, CaptureEngine.increasedTick(100, 200, 1));
        assertEquals(130, CaptureEngine.increasedTick(100, 200, 3));
        assertEquals(1000, CaptureEngine.increasedTick(900, 200, 100));
    }

    @Test
    void tickDecreasesProportionallyInWholeTickSteps() {
        // 1300 excess -> 10% = 130
        assertEquals(1370, CaptureEngine.tickAfterFastCapture(1500, 200, 100));
        // 1350 excess -> 10% = 135, floored to the 130 step
        assertEquals(1420, CaptureEngine.tickAfterFastCapture(1550, 200, 100));
        // small excess still shrinks by at least one step
        assertEquals(220, CaptureEngine.tickAfterFastCapture(230, 200, 100));
    }

    @Test
    void tickDoesNotShrinkWithoutHeadroom() {
        assertEquals(1500, CaptureEngine.tickAfterFastCapture(1500, 200, 20));
    }

    private static List<Long> recordCaptureStarts(int tick, int count, IntUnaryOperator captureMillis) throws Exception {
        final List<Long> starts = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch latch = new CountDownLatch(count);
        final CaptureEngine engine = new CaptureEngine(new CaptureFactory() {
            private int call;

            @Override
            public Dimension getDimension() {
                return new Dimension(32, 32);
            }

            @Override
            public byte[] captureScreen(Gray8Bits quantization) {
                starts.add(System.nanoTime());
                latch.countDown();
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(captureMillis.applyAsInt(call++)));
                return new byte[32 * 32];
            }
        });
        engine.configure(new CaptureEngineConfiguration(tick, Gray8Bits.X_128, false));
        engine.start();
        try {
            assertTrue(latch.await(10, TimeUnit.SECONDS), "captures should have been taken");
        } finally {
            engine.stop();
        }
        return new ArrayList<>(starts);
    }

    private static CaptureEngine engineWithDimension(int width, int height) {
        return new CaptureEngine(new CaptureFactory() {
            @Override
            public Dimension getDimension() {
                return new Dimension(width, height);
            }

            @Override
            public byte[] captureScreen(Gray8Bits quantization) {
                return new byte[width * height];
            }
        });
    }

    private static CaptureTile[] computeDirtyTiles(CaptureEngine engine, byte[] pixels, int pixelSize) throws Exception {
        Object captureLoopObject = engine.new CaptureLoop();
        CaptureEngine.CaptureLoop captureLoop = (CaptureEngine.CaptureLoop) captureLoopObject;
        Method computeDirtyTiles = CaptureEngine.CaptureLoop.class.getDeclaredMethod("computeDirtyTiles", byte[].class, int.class);
        computeDirtyTiles.setAccessible(true);
        return (CaptureTile[]) computeDirtyTiles.invoke(captureLoop, (Object) pixels, pixelSize);
    }

    private static void updatePreviousCapture(CaptureEngine engine, CaptureTile[] dirtyTiles) throws Exception {
        Object captureLoopObject = engine.new CaptureLoop();
        CaptureEngine.CaptureLoop captureLoop = (CaptureEngine.CaptureLoop) captureLoopObject;
        Method updatePreviousCapture = CaptureEngine.CaptureLoop.class.getDeclaredMethod("updatePreviousCapture", CaptureTile[].class);
        updatePreviousCapture.setAccessible(true);
        updatePreviousCapture.invoke(captureLoop, (Object) dirtyTiles);
    }

    private static int countDirtyTiles(CaptureTile[] dirtyTiles) {
        int count = 0;
        for (CaptureTile tile : dirtyTiles) {
            if (tile != null) {
                ++count;
            }
        }
        return count;
    }
}
