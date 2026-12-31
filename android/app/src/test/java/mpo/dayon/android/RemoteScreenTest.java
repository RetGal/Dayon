package mpo.dayon.android;

import org.junit.Test;

import mpo.dayon.common.capture.CaptureTile;
import mpo.dayon.common.capture.Position;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertSame;

public class RemoteScreenTest {

    @Test
    public void convertsGrayLevels() {
        assertArrayEquals(new int[]{0xFF000000, 0xFF7F7F7F, 0xFFFFFFFF},
                RemoteScreen.toPixels(tile(3, 1, 0x00, 0x7F, 0xFF), new int[0]));
    }

    @Test
    public void convertsColors() {
        // the first of the 4 bytes is unused
        assertArrayEquals(new int[]{0xFF112233, 0xFFFFEEDD},
                RemoteScreen.toPixels(tile(2, 1, 0x99, 0x11, 0x22, 0x33, 0x00, 0xFF, 0xEE, 0xDD), new int[0]));
    }

    @Test
    public void reusesALargeEnoughArray() {
        final int[] reusable = new int[8];
        assertSame(reusable, RemoteScreen.toPixels(tile(2, 2, 1, 2, 3, 4), reusable));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsAnUnexpectedSize() {
        RemoteScreen.toPixels(tile(2, 2, 1, 2, 3), new int[0]);
    }

    private static CaptureTile tile(int width, int height, int... values) {
        final byte[] data = new byte[values.length];
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) values[i];
        }
        return new CaptureTile(0, 0, new Position(0, 0), width, height, data);
    }
}
