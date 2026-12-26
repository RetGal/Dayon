package mpo.dayon.assisted.utils;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.nio.ByteBuffer;

import mpo.dayon.common.capture.Gray8Bits;

import static java.lang.Math.min;
import static java.util.Arrays.stream;

public final class ScreenUtilities {

    private static final int NUMBER_OF_SCREENS;

    private static final Rectangle COMBINED_SCREEN_SIZE;

    private static final Rectangle DEFAULT_SIZE;

    private static final Robot ROBOT;

    private static Rectangle sharedScreenSize;

    private static byte[] gray;

    private static byte[] colors;

    private static boolean shareAllScreens;

    private ScreenUtilities() {
    }

    static {
        NUMBER_OF_SCREENS = GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices().length;
        DEFAULT_SIZE = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice().getDefaultConfiguration().getBounds();
        COMBINED_SCREEN_SIZE = getCombinedScreenSize();
        init();
        try {
            ROBOT = new Robot();
        } catch (AWTException ex) {
            throw new IllegalStateException("Could not initialize the AWT robot!", ex);
        }
    }

    public static synchronized void setShareAllScreens(boolean doShareAllScreens) {
        shareAllScreens = doShareAllScreens;
        init();
    }

    private static void init() {
        sharedScreenSize = shareAllScreens ? COMBINED_SCREEN_SIZE : DEFAULT_SIZE;
        gray = new byte[sharedScreenSize.height * sharedScreenSize.width];
    }

    public static Rectangle getSharedScreenSize() {
        return new Rectangle(sharedScreenSize);
    }

    public static int getNumberOfScreens() {
        return NUMBER_OF_SCREENS;
    }

    public static Point toRelativeLocation(Point location) {
        // adjust pointer location so it's relative to the shared screen origin
        return new Point(location.x - sharedScreenSize.x, location.y - sharedScreenSize.y);
    }

    public static Point toAbsoluteLocation(Point location) {
        // restore the absolute desktop pointer location from the shared screen coordinates
        return new Point(location.x + sharedScreenSize.x, location.y + sharedScreenSize.y);
    }

    static Rectangle getCombinedScreenBounds(Rectangle... screenBounds) {
        if (screenBounds == null || screenBounds.length == 0) {
            return new Rectangle();
        }

        Rectangle fullSize = new Rectangle(screenBounds[0]);
        for (int idx = 1; idx < screenBounds.length; idx++) {
            final Rectangle screenBoundsAtIdx = screenBounds[idx];
            if (screenBoundsAtIdx == null) {
                continue;
            }
            final int minX = Math.min(fullSize.x, screenBoundsAtIdx.x);
            final int minY = Math.min(fullSize.y, screenBoundsAtIdx.y);
            final int maxX = Math.max(fullSize.x + fullSize.width, screenBoundsAtIdx.x + screenBoundsAtIdx.width);
            final int maxY = Math.max(fullSize.y + fullSize.height, screenBoundsAtIdx.y + screenBoundsAtIdx.height);
            fullSize.setBounds(minX, minY, maxX - minX, maxY - minY);
        }
        return fullSize.getBounds();
    }

    private static Rectangle getCombinedScreenSize() {
        return getCombinedScreenBounds(stream(GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices())
                .map(GraphicsDevice::getDefaultConfiguration)
                .map(GraphicsConfiguration::getBounds)
                .toArray(Rectangle[]::new));
    }

    public static byte[] captureGray(Gray8Bits quantization) {
        return rgbToGray8(quantization, captureRGB(sharedScreenSize));
    }

    public static byte[] captureColors() {
        final int[] ints = captureRGB(sharedScreenSize);
        final int length = 4 * ints.length;
        if (colors == null || colors.length != length) {
            colors = new byte[length];
        }
        ByteBuffer.wrap(colors).asIntBuffer().put(ints);
        return colors;
    }

    private static int[] captureRGB(Rectangle bounds) {
        BufferedImage image = ROBOT.createScreenCapture(bounds);
        final int imageHeight = min(image.getHeight(), bounds.height);
        final int imageWidth = min(image.getWidth(), bounds.width);
        if (image.getType() == BufferedImage.TYPE_INT_RGB) {
            // avoids getRGB's per pixel color model conversion
            final int[] data = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
            if (data.length == imageWidth * imageHeight) {
                return data;
            }
        }
        return image.getRGB(0, 0, imageWidth, imageHeight, null, 0, imageWidth);
    }

    private static byte[] rgbToGray8(Gray8Bits quantization, int[] rgb) {
        return doRgbToGray8(quantization, rgb);
    }

    private static byte[] doRgbToGray8(Gray8Bits quantization, int[] rgb) {
        final byte[] xLevels = grays[quantization.ordinal()];
        final int length = min(rgb.length, gray.length);
        for (int idx = 0; idx < length; idx++) {
            final int pixel = rgb[idx];
            final int red = (pixel >> 16) & 0xFF;
            final int greenBlue = pixel & 0xFFFF;
            final int level = (red_levels[red] + green_blue_levels[greenBlue]) >> 7;
            gray[idx] = xLevels[level];
        }
        return gray;
    }

    private static final short[] red_levels;
    private static final short[] green_blue_levels;
    /*
     Cache the conversion from red/green/blue into gray levels.
     */
    static {
        red_levels = new short[256];
        for (int red = 0; red < 256; red++) {
            red_levels[red] = (short) (128.0 * 0.212671 * red);
        }
        green_blue_levels = new short[65536];
        for (int green = 0; green < 256; green++) {
            for (int blue = 0; blue < 256; blue++) {
                green_blue_levels[(green << 8) + blue] = (short) ((128.0 * 0.715160 * green) + (128.0 * 0.072169 * blue));
            }
        }
    }

    private static final byte[][] grays;
    /*
     Cache the quantization of all the gray levels (256).
     */
    static {
        final Gray8Bits[] quantizations = Gray8Bits.values();
        grays = new byte[quantizations.length][];
        for (final Gray8Bits quantization : quantizations) {
            grays[quantization.ordinal()] = new byte[256];
            final int factor = 256 / quantization.getLevels();
            for (int idx = 0; idx < 256; idx++) {
                // DOWN (0, 32, 64, 96, ...)
                // levels[quantization.ordinal()][idx] = (byte) (idx / factor * factor);
                // UP (31, 63,, 95, ...)
                grays[quantization.ordinal()][idx] = (byte) (((1 + (idx / factor)) * factor) - 1);
            }
        }
    }
}
