package mpo.dayon.common.capture;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.util.AbstractMap;

import static mpo.dayon.common.gui.common.ImageUtilities.createBufferedImage;
import static org.junit.jupiter.api.Assertions.*;

class CaptureTest {

    private static final int CAPTURE_WIDTH = 4;
    private static final int CAPTURE_HEIGHT = 4;
    private static final int TILE_WIDTH = 2;
    private static final int TILE_HEIGHT = 2;

    private static CaptureTile tile(int id, byte... data) {
        return new CaptureTile(id, id, new Position((id % 2) * 2, (id / 2) * 2), 2, 2, data);
    }

    private static Capture capture(CaptureTile... dirty) {
        return new Capture(1, true, 0, 0, CAPTURE_WIDTH, CAPTURE_HEIGHT, TILE_WIDTH, TILE_HEIGHT, dirty);
    }

    @Test
    void exposesItsValues() {
        // given
        final Capture capture = new Capture(42, true, 3, 2, CAPTURE_WIDTH, CAPTURE_HEIGHT, TILE_WIDTH, TILE_HEIGHT, new CaptureTile[] { tile(0, (byte) 1, (byte) 1, (byte) 1, (byte) 1) });

        // when, then
        assertEquals(42, capture.getId());
        assertTrue(capture.isReset());
        assertEquals(3, capture.getSkipped());
        assertEquals(2, capture.getMerged());
        assertEquals(4, capture.getWidth());
        assertEquals(4, capture.getHeight());
        assertEquals(2, capture.getTWidth());
        assertEquals(2, capture.getTHeight());
        assertEquals(1, capture.getDirtyTileCount());
    }

    @Test
    void copiesTheDirtyTileArrayOnCreation() {
        // given
        final CaptureTile[] dirty = { tile(0, (byte) 1, (byte) 1, (byte) 1, (byte) 1), null };
        final Capture capture = new Capture(1, false, 0, 0, CAPTURE_WIDTH, CAPTURE_HEIGHT, TILE_WIDTH, TILE_HEIGHT, dirty);

        // when
        dirty[0] = null;

        // then
        assertNotNull(capture.getDirtyTiles()[0]);
    }

    @Test
    void returnsACopyOfTheDirtyTiles() {
        // given
        final Capture capture = capture(tile(0, (byte) 1, (byte) 1, (byte) 1, (byte) 1));

        // when
        final CaptureTile[] dirty = capture.getDirtyTiles();
        dirty[0] = null;

        // then
        assertNotNull(capture.getDirtyTiles()[0]);
    }

    @Test
    void computesTheCompressionRatio() {
        // given
        final Capture capture = capture(tile(0, (byte) 1, (byte) 2, (byte) 3, (byte) 4), tile(1, (byte) 5, (byte) 6, (byte) 7, (byte) 8));

        // when, then
        assertEquals(4d, capture.computeCompressionRatio(2));
    }

    @Test
    void mergesMissingTilesOfOlderCaptures() {
        // given
        final Capture newer = new Capture(2, false, 1, 0, CAPTURE_WIDTH, CAPTURE_HEIGHT, TILE_WIDTH, TILE_HEIGHT,
                new CaptureTile[] { tile(0, (byte) 1, (byte) 1, (byte) 1, (byte) 1), null, null, null });
        final Capture olderOne = new Capture(1, false, 2, 1, CAPTURE_WIDTH, CAPTURE_HEIGHT, TILE_WIDTH, TILE_HEIGHT,
                new CaptureTile[] { null, tile(1, (byte) 2, (byte) 2, (byte) 2, (byte) 2), null, null });
        final Capture olderTwo = new Capture(0, false, 3, 1, CAPTURE_WIDTH, CAPTURE_HEIGHT, TILE_WIDTH, TILE_HEIGHT,
                new CaptureTile[] { null, null, tile(2, (byte) 3, (byte) 3, (byte) 3, (byte) 3), null });

        // when
        newer.mergeDirtyTiles(new Capture[] { olderOne, olderTwo });

        // then
        final CaptureTile[] merged = newer.getDirtyTiles();
        assertEquals(3, newer.getDirtyTileCount());
        assertNotNull(merged[0]);
        assertNotNull(merged[1]);
        assertNotNull(merged[2]);
        assertNull(merged[3]);
        assertEquals(6, newer.getSkipped());
        assertEquals(3, newer.getMerged());
    }

    @Test
    void preservesResetWhenMergingAnOlderCapture() {
        // given
        final Capture newer = new Capture(2, false, 0, 0, CAPTURE_WIDTH, CAPTURE_HEIGHT, TILE_WIDTH, TILE_HEIGHT,
                new CaptureTile[] { null, null, null, tile(3, (byte) 4, (byte) 4, (byte) 4, (byte) 4) });
        final Capture olderReset = new Capture(1, true, 0, 0, CAPTURE_WIDTH, CAPTURE_HEIGHT, TILE_WIDTH, TILE_HEIGHT,
                new CaptureTile[] {
                        tile(0, (byte) 1, (byte) 1, (byte) 1, (byte) 1),
                        tile(1, (byte) 2, (byte) 2, (byte) 2, (byte) 2),
                        tile(2, (byte) 3, (byte) 3, (byte) 3, (byte) 3),
                        tile(3, (byte) 4, (byte) 4, (byte) 4, (byte) 4)
                });

        // when
        newer.mergeDirtyTiles(new Capture[] { olderReset });

        // then
        assertTrue(newer.isReset());
        assertEquals(4, newer.getDirtyTileCount());
    }

    @Test
    void keepsTheNewerTilesWhileMerging() {
        // given
        final Capture newer = new Capture(2, false, 0, 0, CAPTURE_WIDTH, CAPTURE_HEIGHT, TILE_WIDTH, TILE_HEIGHT,
                new CaptureTile[] { tile(0, (byte) 9, (byte) 9, (byte) 9, (byte) 9), null, null, null });
        final Capture older = new Capture(1, false, 0, 0, CAPTURE_WIDTH, CAPTURE_HEIGHT, TILE_WIDTH, TILE_HEIGHT,
                new CaptureTile[] { tile(0, (byte) 1, (byte) 1, (byte) 1, (byte) 1), null, null, null });

        // when
        newer.mergeDirtyTiles(new Capture[] { older });

        // then
        assertEquals((byte) 9, newer.getDirtyTiles()[0].getCapture().getByte(0));
    }

    @Test
    void doesNotMergeCapturesWithADifferentTileCount() {
        // given
        final Capture newer = new Capture(2, false, 0, 0, CAPTURE_WIDTH, CAPTURE_HEIGHT, TILE_WIDTH, TILE_HEIGHT,
                new CaptureTile[] { tile(0, (byte) 1, (byte) 1, (byte) 1, (byte) 1), null, null, null });
        final Capture older = new Capture(1, false, 5, 4, 2, 2, TILE_WIDTH, TILE_HEIGHT, new CaptureTile[] { tile(0, (byte) 2, (byte) 2, (byte) 2, (byte) 2) });

        // when
        newer.mergeDirtyTiles(new Capture[] { older });

        // then
        assertEquals(1, newer.getDirtyTileCount());
        assertEquals(5, newer.getSkipped());
        assertEquals(5, newer.getMerged());
    }

    @Test
    void createsAGrayBufferedImage() {
        // given
        final Capture capture = capture(
                tile(0, (byte) 1, (byte) 1, (byte) 1, (byte) 1),
                tile(1, (byte) 2, (byte) 2, (byte) 2, (byte) 2),
                tile(2, (byte) 3, (byte) 3, (byte) 3, (byte) 3),
                tile(3, (byte) 4, (byte) 4, (byte) 4, (byte) 4));

        // when
        final AbstractMap.SimpleEntry<BufferedImage, byte[]> entry = createBufferedImage(capture, null, 0, 0);

        // then
        assertArrayEquals(new byte[] { 1, 1, 2, 2, 1, 1, 2, 2, 3, 3, 4, 4, 3, 3, 4, 4 }, entry.getValue());
        assertEquals(4, entry.getKey().getWidth());
        assertEquals(4, entry.getKey().getHeight());
        assertEquals(1, entry.getKey().getColorModel().getNumComponents());
    }

    @Test
    void createsAColorBufferedImage() {
        // given
        final byte[] pixelData = new byte[16];
        for (int idx = 0; idx < pixelData.length; idx++) {
            pixelData[idx] = (byte) (idx + 1);
        }
        final Capture capture = new Capture(1, true, 0, 0, 2, 2, 2, 2, new CaptureTile[] { tile(0, pixelData) });

        // when
        final AbstractMap.SimpleEntry<BufferedImage, byte[]> entry = createBufferedImage(capture, null, 0, 0);

        // then
        assertArrayEquals(pixelData, entry.getValue());
        assertEquals(2, entry.getKey().getWidth());
        assertEquals(2, entry.getKey().getHeight());
        assertEquals(3, entry.getKey().getColorModel().getNumComponents());
    }

    @Test
    void reusesThePreviousBufferWhenTheDimensionMatches() {
        // given
        final Capture capture = capture(tile(0, (byte) 1, (byte) 1, (byte) 1, (byte) 1), tile(1, (byte) 1, (byte) 1, (byte) 1, (byte) 1),
                tile(2, (byte) 1, (byte) 1, (byte) 1, (byte) 1), tile(3, (byte) 1, (byte) 1, (byte) 1, (byte) 1));
        final byte[] previous = createBufferedImage(capture, null, 0, 0).getValue();

        // when
        final byte[] reused = createBufferedImage(capture, previous, 4, 4).getValue();
        final byte[] notReused = createBufferedImage(capture, previous, 8, 8).getValue();
        final byte[] wrongSize = createBufferedImage(capture, new byte[3], 4, 4).getValue();

        // then
        assertSame(previous, reused);
        assertNotSame(previous, notReused);
        assertNotSame(previous, wrongSize);
        assertEquals(16, notReused.length);
        assertEquals(16, wrongSize.length);
    }

    private static Capture multiLevelCapture() {
        return capture(tile(0, (byte) 0, (byte) 1, (byte) 2, (byte) 3), tile(1, (byte) 1, (byte) 2, (byte) 3, (byte) 4),
                tile(2, (byte) 2, (byte) 3, (byte) 4, (byte) 5), tile(3, (byte) 3, (byte) 4, (byte) 5, (byte) 6));
    }

    @Test
    void splitMovesTheTilesBeyondTheByteBudget() {
        // given - four tiles of 4 bytes each
        final Capture capture = multiLevelCapture();

        // when - the budget is reached after two tiles
        final Capture rest = capture.splitDirtyTiles(0, 8);

        // then
        assertNotNull(rest);
        final CaptureTile[] kept = capture.getDirtyTiles();
        final CaptureTile[] moved = rest.getDirtyTiles();
        assertNotNull(kept[0]);
        assertNotNull(kept[1]);
        assertNull(kept[2]);
        assertNull(kept[3]);
        assertNull(moved[0]);
        assertNull(moved[1]);
        assertNotNull(moved[2]);
        assertNotNull(moved[3]);
        assertTrue(capture.isReset(), "the first chunk keeps the reset");
        assertFalse(rest.isReset(), "the remaining tiles must not reset the caches again");
        assertEquals(capture.getId(), rest.getId());
    }

    @Test
    void splitStartsAtTheGivenTileAndWrapsAround() {
        // given
        final Capture capture = multiLevelCapture();

        // when
        final Capture rest = capture.splitDirtyTiles(3, 8);

        // then - tiles 3 and 0 fit, 1 and 2 are moved
        assertNotNull(rest);
        final CaptureTile[] kept = capture.getDirtyTiles();
        assertNotNull(kept[3]);
        assertNotNull(kept[0]);
        assertNull(kept[1]);
        assertNull(kept[2]);
        assertEquals(2, rest.getDirtyTileCount());
    }

    @Test
    void splitKeepsEverythingWithinTheBudget() {
        // given - single-level tiles encode into two bytes and take no budget
        final Capture capture = capture(tile(0, (byte) 1, (byte) 1, (byte) 1, (byte) 1), tile(1, (byte) 2, (byte) 2, (byte) 2, (byte) 2),
                tile(2, (byte) 0, (byte) 1, (byte) 2, (byte) 3));

        // when, then
        assertNull(capture.splitDirtyTiles(0, 4));
        assertEquals(3, capture.getDirtyTileCount());
    }
}
