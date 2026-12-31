package mpo.dayon.android;

import android.graphics.Bitmap;

import mpo.dayon.common.capture.Capture;
import mpo.dayon.common.capture.CaptureTile;

/**
 * The current screen of the assisted. Captures only contain what has changed, hence it outlives the view.
 * The bitmap and the mouse location are guarded by this.
 */
final class RemoteScreen {
    private Bitmap bitmap;
    private int[] pixels = new int[0];
    private int mouseX = -1;
    private int mouseY = -1;

    private volatile Runnable changeListener;

    void setChangeListener(Runnable changeListener) {
        this.changeListener = changeListener;
    }

    /**
     * New session: the next capture is a complete one
     */
    void reset() {
        synchronized (this) {
            bitmap = null;
            mouseX = -1;
        }
        fireOnChanged();
    }

    /**
     * Called from within the de-compressor engine thread (!)
     */
    void update(Capture capture) {
        synchronized (this) {
            final int width = capture.getWidth();
            final int height = capture.getHeight();
            if (bitmap == null || bitmap.getWidth() != width || bitmap.getHeight() != height) {
                bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            }
            for (CaptureTile tile : capture.getDirtyTiles()) {
                if (tile != null) {
                    pixels = toPixels(tile, pixels);
                    bitmap.setPixels(pixels, 0, tile.getWidth(), tile.getX(), tile.getY(), tile.getWidth(), tile.getHeight());
                }
            }
        }
        fireOnChanged();
    }

    /**
     * Called from the network receiving thread (!)
     */
    void setMouseLocation(int x, int y) {
        synchronized (this) {
            mouseX = x;
            mouseY = y;
        }
        fireOnChanged();
    }

    /**
     * @return null before the first capture
     */
    Bitmap getBitmap() {
        return bitmap;
    }

    /**
     * @return negative if unknown
     */
    int getMouseX() {
        return mouseX;
    }

    int getMouseY() {
        return mouseY;
    }

    /**
     * Either 1 byte (gray level) or 4 bytes (unused, R, G, B) per pixel to ARGB.
     *
     * @param reusable returned if it is large enough
     */
    static int[] toPixels(CaptureTile tile, int[] reusable) {
        final int count = tile.getWidth() * tile.getHeight();
        final int size = tile.getCapture().size();
        if (size != count && size != 4 * count) {
            throw new IllegalArgumentException("Unexpected tile size [" + size + "]");
        }
        final byte[] data = tile.getCapture().getInternal();
        final int[] pixels = reusable.length < count ? new int[count] : reusable;
        if (size == count) {
            for (int i = 0; i < count; i++) {
                pixels[i] = 0xFF000000 | (data[i] & 0xFF) * 0x010101;
            }
        } else {
            for (int i = 0, j = 0; i < count; i++, j += 4) {
                pixels[i] = 0xFF000000 | (data[j + 1] & 0xFF) << 16 | (data[j + 2] & 0xFF) << 8 | data[j + 3] & 0xFF;
            }
        }
        return pixels;
    }

    private void fireOnChanged() {
        final Runnable listener = changeListener;
        if (listener != null) {
            listener.run();
        }
    }
}
