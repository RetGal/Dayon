package mpo.dayon.common.gui.common;

import mpo.dayon.common.capture.Capture;

import javax.imageio.ImageIO;
import javax.swing.ImageIcon;
import java.awt.*;
import java.awt.color.ColorSpace;
import java.awt.image.BaseMultiResolutionImage;
import java.awt.image.BufferedImage;
import java.awt.image.ColorModel;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.DataBufferByte;
import java.awt.image.Raster;
import java.awt.image.WritableRaster;
import java.io.IOException;
import java.util.*;
import java.util.List;

import static java.lang.String.format;

public final class ImageUtilities {
    private static final ColorModel CM_GRAY = new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_GRAY), new int[]{8}, false, false, Transparency.OPAQUE, DataBuffer.TYPE_BYTE);

    private static final ColorModel CM_SRGB = new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_sRGB), false, false, Transparency.OPAQUE, DataBuffer.TYPE_BYTE);

    private ImageUtilities() {
    }

    private static final Map<String, ImageIcon> ICON_CACHE = new HashMap<>();

    public static ImageIcon getOrCreateIcon(String name) {
        ImageIcon icon = ICON_CACHE.get(name);
        if (icon == null) {
            final String rname = "/images/%s/" + name;
            try {
                if (!name.equals("waiting.gif")) {
                    List<Image> imgList = new ArrayList<>();
                    for (String s : Arrays.asList("100", "125", "150", "175", "200")) {
                        imgList.add(ImageIO.read(ImageUtilities.class.getResource(format(rname, s))));
                    }
                    BaseMultiResolutionImage multiResolutionImage = new BaseMultiResolutionImage(imgList.toArray(new Image[0]));
                    icon = new ImageIcon(multiResolutionImage);
                } else {
                    icon = new ImageIcon(ImageUtilities.class.getResource("/images/" + name));
                }
            } catch (IOException | IllegalArgumentException ex) {
                throw new IllegalStateException(format("Missing icon [%s].", rname));
            }
            ICON_CACHE.put(name, icon);
        }
        return icon;
    }

    /**
     * The capture painted onto the previous buffer (reused if its geometry matches) and wrapped into an image.
     */
    public static AbstractMap.SimpleEntry<BufferedImage, byte[]> createBufferedImage(Capture capture, byte[] prevBuffer, int prevWidth, int prevHeight) {
        return capture.isGray() ? createBufferedImage(capture, prevBuffer, prevWidth, prevHeight, 1, CM_GRAY, new int[] { 0 }) :
                createBufferedImage(capture, prevBuffer, prevWidth, prevHeight, 4, CM_SRGB, new int[] { 1, 2, 3 });
    }

    private static AbstractMap.SimpleEntry<BufferedImage, byte[]> createBufferedImage(Capture capture, byte[] prevBuffer, int prevWidth, int prevHeight, int pixelStride, ColorModel colorModel, int[] bandOffsets) {
        final byte[] buffer = capture.createScreenBuffer(prevBuffer, prevWidth, prevHeight, pixelStride);
        final DataBufferByte dbuffer = new DataBufferByte(buffer, buffer.length);
        final WritableRaster raster = Raster.createInterleavedRaster(dbuffer, capture.getWidth(), capture.getHeight(), capture.getWidth() * pixelStride, pixelStride, bandOffsets, null);
        return new AbstractMap.SimpleEntry<>(new BufferedImage(colorModel, raster, false, null), buffer);
    }
}
