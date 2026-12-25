package mpo.dayon.assistant.gui;

import mpo.dayon.common.capture.Capture;
import mpo.dayon.common.capture.CaptureTile;
import mpo.dayon.common.gui.common.Position;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.awt.Dimension;
import java.awt.Rectangle;
import java.awt.geom.AffineTransform;
import java.awt.image.AffineTransformOp;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.Map;
import java.util.Random;

import static java.awt.image.BufferedImage.TYPE_BYTE_GRAY;
import static java.awt.image.BufferedImage.TYPE_INT_ARGB_PRE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScaledImageCacheTest {

    private static final int WIDTH = 8;
    private static final int HEIGHT = 8;
    private static final int TILE_SIZE = 4;
    private static final int RANDOM_SIZE = 64;
    private static final int RANDOM_TILE_SIZE = 8;
    private static final int RANDOM_TILES_PER_ROW = RANDOM_SIZE / RANDOM_TILE_SIZE;
    private static final int RANDOM_TILE_COUNT = RANDOM_TILES_PER_ROW * RANDOM_TILES_PER_ROW;
    private static final int CANVAS_SIZE = 40;

    private static CaptureTile tile(int id, int x, int y, int value) {
        final byte[] data = new byte[TILE_SIZE * TILE_SIZE];
        Arrays.fill(data, (byte) value);
        return new CaptureTile(id, id, new Position(x, y), TILE_SIZE, TILE_SIZE, data);
    }

    private static Capture capture(boolean reset, CaptureTile... dirty) {
        return new Capture(1, reset, 0, 0, new Dimension(WIDTH, HEIGHT), new Dimension(TILE_SIZE, TILE_SIZE), dirty);
    }

    private static int sample(BufferedImage image, int x, int y) {
        return image.getRaster().getSample(x, y, 0);
    }

    private static CaptureTile randomTile(Random random, int column, int row, int bytesPerPixel) {
        final byte[] data = new byte[RANDOM_TILE_SIZE * RANDOM_TILE_SIZE * bytesPerPixel];
        random.nextBytes(data);
        return new CaptureTile(row * RANDOM_TILES_PER_ROW + column, 0,
                new Position(column * RANDOM_TILE_SIZE, row * RANDOM_TILE_SIZE),
                RANDOM_TILE_SIZE, RANDOM_TILE_SIZE, data);
    }

    private static Capture randomCapture(boolean reset, int bytesPerPixel, Random random) {
        final CaptureTile[] tiles = new CaptureTile[RANDOM_TILE_COUNT];
        for (int i = 0; i < tiles.length; i++) {
            tiles[i] = randomTile(random, i % RANDOM_TILES_PER_ROW, i / RANDOM_TILES_PER_ROW, bytesPerPixel);
        }
        return randomCapture(reset, tiles);
    }

    private static Capture randomCapture(boolean reset, CaptureTile... dirty) {
        return new Capture(1, reset, 0, 0, new Dimension(RANDOM_SIZE, RANDOM_SIZE),
                new Dimension(RANDOM_TILE_SIZE, RANDOM_TILE_SIZE), dirty);
    }

    private static BufferedImage copyOf(BufferedImage image) {
        final BufferedImage copy = new BufferedImage(image.getWidth(), image.getHeight(), image.getType());
        copy.setData(image.getData());
        return copy;
    }

    private static void assertScaledEquals(BufferedImage source, BufferedImage actual) {
        final double scaleX = actual.getWidth() / (double) source.getWidth();
        final double scaleY = actual.getHeight() / (double) source.getHeight();
        // same as the full redraw, incrementally scaled tiles may differ by rounding
        final BufferedImage expected = new AffineTransformOp(AffineTransform.getScaleInstance(scaleX, scaleY), AffineTransformOp.TYPE_BILINEAR)
                .filter(source, new BufferedImage(actual.getWidth(), actual.getHeight(), actual.getType()));
        for (int y = 0; y < actual.getHeight(); y++) {
            for (int x = 0; x < actual.getWidth(); x++) {
                final int e = expected.getRGB(x, y);
                final int a = actual.getRGB(x, y);
                for (int shift = 0; shift < 32; shift += 8) {
                    final int delta = Math.abs(((e >> shift) & 0xff) - ((a >> shift) & 0xff));
                    assertTrue(delta <= 1, "pixel " + x + "," + y + " expected " + Integer.toHexString(e) + " but was " + Integer.toHexString(a));
                }
            }
        }
    }

    @Test
    void scalesFullFrameToRequestedSize() {
        // given
        final Capture capture = capture(true,
                tile(0, 0, 0, 10),
                tile(1, 4, 0, 20),
                tile(2, 0, 4, 30),
                tile(3, 4, 4, 40));
        final BufferedImage source = capture.createBufferedImage(null, -1, -1).getKey();
        final ScaledImageCache cache = new ScaledImageCache();

        // when
        final BufferedImage scaled = cache.update(capture, source, 4, 4);

        // then
        assertEquals(4, scaled.getWidth());
        assertEquals(4, scaled.getHeight());
        assertEquals(TYPE_BYTE_GRAY, scaled.getType());
        assertEquals(10, sample(scaled, 1, 1));
        assertEquals(20, sample(scaled, 3, 1));
        assertEquals(30, sample(scaled, 1, 3));
        assertEquals(40, sample(scaled, 3, 3));
    }

    @Test
    void updatesOnlyDirtyTilesInReusedImage() {
        // given
        final ScaledImageCache cache = new ScaledImageCache();
        final Capture firstCapture = capture(true,
                tile(0, 0, 0, 10),
                tile(1, 4, 0, 20),
                tile(2, 0, 4, 30),
                tile(3, 4, 4, 40));
        final Map.Entry<BufferedImage, byte[]> firstFrame = firstCapture.createBufferedImage(null, -1, -1);
        final BufferedImage firstScaled = cache.update(firstCapture, firstFrame.getKey(), WIDTH, HEIGHT);

        final Capture secondCapture = capture(false,
                tile(0, 0, 0, 200),
                null,
                null,
                null);
        final BufferedImage secondSource = secondCapture.createBufferedImage(firstFrame.getValue(), WIDTH, HEIGHT).getKey();

        // when
        final BufferedImage secondScaled = cache.update(secondCapture, secondSource, WIDTH, HEIGHT);

        // then
        assertSame(firstScaled, secondScaled);
        assertEquals(200, sample(secondScaled, 1, 1));
        assertEquals(20, sample(secondScaled, 6, 1));
        assertEquals(30, sample(secondScaled, 1, 6));
        assertEquals(40, sample(secondScaled, 6, 6));
    }

    @Test
    void redrawsFullFrameFromHalfTheTiles() {
        // given
        final ScaledImageCache cache = new ScaledImageCache();
        final Capture firstCapture = capture(true,
                tile(0, 0, 0, 10),
                tile(1, 4, 0, 20),
                tile(2, 0, 4, 30),
                tile(3, 4, 4, 40));
        final Map.Entry<BufferedImage, byte[]> firstFrame = firstCapture.createBufferedImage(null, -1, -1);
        cache.update(firstCapture, firstFrame.getKey(), WIDTH, HEIGHT);

        final Capture secondCapture = capture(false,
                tile(0, 0, 0, 50),
                tile(1, 4, 0, 60),
                null,
                null);
        final BufferedImage secondSource = secondCapture.createBufferedImage(firstFrame.getValue(), WIDTH, HEIGHT).getKey();
        secondSource.getRaster().setSample(1, 5, 0, 99); // change outside the reported dirty tiles

        // when
        final BufferedImage secondScaled = cache.update(secondCapture, secondSource, WIDTH, HEIGHT);

        // then
        assertEquals(50, sample(secondScaled, 1, 1));
        assertEquals(60, sample(secondScaled, 6, 1));
        assertEquals(99, sample(secondScaled, 1, 5));
        assertEquals(40, sample(secondScaled, 6, 6));
    }

    @Test
    void resettingCreatesNewImage() {
        // given
        final ScaledImageCache cache = new ScaledImageCache();
        final Capture capture = capture(true,
                tile(0, 0, 0, 10),
                tile(1, 4, 0, 20),
                tile(2, 0, 4, 30),
                tile(3, 4, 4, 40));
        final BufferedImage source = capture.createBufferedImage(null, -1, -1).getKey();
        final BufferedImage firstScaled = cache.update(capture, source, 4, 4);

        // when
        cache.reset();
        final BufferedImage secondScaled = cache.update(capture, source, 6, 6);

        // then
        assertNotSame(firstScaled, secondScaled);
        assertEquals(6, secondScaled.getWidth());
        assertEquals(6, secondScaled.getHeight());
    }

    @Test
    void scalesRandomColorFrameAtNonIntegerFactor() {
        // given
        final Capture capture = randomCapture(true, 4, new Random(42));
        final BufferedImage source = capture.createBufferedImage(null, -1, -1).getKey();
        final ScaledImageCache cache = new ScaledImageCache();

        // when
        final BufferedImage scaled = cache.update(capture, source, CANVAS_SIZE, CANVAS_SIZE);

        // then
        assertEquals(CANVAS_SIZE, scaled.getWidth());
        assertEquals(CANVAS_SIZE, scaled.getHeight());
        assertEquals(TYPE_INT_ARGB_PRE, scaled.getType());
        assertScaledEquals(source, scaled);
    }

    @Test
    void scalesRandomGrayFrameAtNonIntegerFactor() {
        // given
        final Capture capture = randomCapture(true, 1, new Random(42));
        final BufferedImage source = capture.createBufferedImage(null, -1, -1).getKey();
        final ScaledImageCache cache = new ScaledImageCache();

        // when
        final BufferedImage scaled = cache.update(capture, source, CANVAS_SIZE, CANVAS_SIZE);

        // then
        assertEquals(CANVAS_SIZE, scaled.getWidth());
        assertEquals(CANVAS_SIZE, scaled.getHeight());
        assertEquals(TYPE_BYTE_GRAY, scaled.getType());
        assertScaledEquals(source, scaled);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4})
    void updatesDirtyTileWithBilinearMarginAtNonIntegerFactor(int bytesPerPixel) {
        // given a fully scaled random first frame
        final Random random = new Random(42);
        final Capture firstCapture = randomCapture(true, bytesPerPixel, random);
        final Map.Entry<BufferedImage, byte[]> firstFrame = firstCapture.createBufferedImage(null, -1, -1);
        final ScaledImageCache cache = new ScaledImageCache();
        final BufferedImage scaled = cache.update(firstCapture, firstFrame.getKey(), CANVAS_SIZE, CANVAS_SIZE);
        final BufferedImage before = copyOf(scaled);

        // and a second frame with a single changed tile at column 3, row 2
        final CaptureTile[] dirty = new CaptureTile[RANDOM_TILE_COUNT];
        dirty[2 * RANDOM_TILES_PER_ROW + 3] = randomTile(random, 3, 2, bytesPerPixel);
        final Capture secondCapture = randomCapture(false, dirty);
        final BufferedImage secondSource = secondCapture.createBufferedImage(firstFrame.getValue(), RANDOM_SIZE, RANDOM_SIZE).getKey();

        // when
        final BufferedImage secondScaled = cache.update(secondCapture, secondSource, CANVAS_SIZE, CANVAS_SIZE);

        // then the scaled tile plus its one-pixel bilinear margin: floor(23 * 0.625) .. ceil(33 * 0.625)
        final Rectangle dirtyBounds = new Rectangle(14, 9, 7, 7);
        assertSame(scaled, secondScaled);
        assertScaledEquals(secondSource, secondScaled);
        for (int y = 0; y < CANVAS_SIZE; y++) {
            for (int x = 0; x < CANVAS_SIZE; x++) {
                if (!dirtyBounds.contains(x, y)) {
                    assertEquals(before.getRGB(x, y), secondScaled.getRGB(x, y), "pixel outside the dirty area changed at " + x + "," + y);
                }
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"10, false", "11, true"})
    void redrawsGrayFullFrameFromASixthOfTheTiles(int dirtyTiles, boolean fullRedraw) {
        // given a fully scaled random gray first frame
        final Random random = new Random(42);
        final Capture firstCapture = randomCapture(true, 1, random);
        final Map.Entry<BufferedImage, byte[]> firstFrame = firstCapture.createBufferedImage(null, -1, -1);
        final ScaledImageCache cache = new ScaledImageCache();
        final BufferedImage before = copyOf(cache.update(firstCapture, firstFrame.getKey(), CANVAS_SIZE, CANVAS_SIZE));

        // and a second frame with dirty tiles in the top rows
        final CaptureTile[] dirty = new CaptureTile[RANDOM_TILE_COUNT];
        for (int i = 0; i < dirtyTiles; i++) {
            dirty[i] = randomTile(random, i % RANDOM_TILES_PER_ROW, i / RANDOM_TILES_PER_ROW, 1);
        }
        final Capture secondCapture = randomCapture(false, dirty);
        final BufferedImage secondSource = secondCapture.createBufferedImage(firstFrame.getValue(), RANDOM_SIZE, RANDOM_SIZE).getKey();
        // and a change in the bottom right tile, which is not reported dirty: only a full redraw picks it up
        for (int y = RANDOM_SIZE - RANDOM_TILE_SIZE; y < RANDOM_SIZE; y++) {
            for (int x = RANDOM_SIZE - RANDOM_TILE_SIZE; x < RANDOM_SIZE; x++) {
                secondSource.getRaster().setSample(x, y, 0, 255 - secondSource.getRaster().getSample(x, y, 0));
            }
        }

        // when
        final BufferedImage secondScaled = cache.update(secondCapture, secondSource, CANVAS_SIZE, CANVAS_SIZE);

        // then
        if (fullRedraw) {
            assertScaledEquals(secondSource, secondScaled);
        }
        assertEquals(!fullRedraw, before.getRGB(CANVAS_SIZE - 2, CANVAS_SIZE - 2) == secondScaled.getRGB(CANVAS_SIZE - 2, CANVAS_SIZE - 2));
    }
}
