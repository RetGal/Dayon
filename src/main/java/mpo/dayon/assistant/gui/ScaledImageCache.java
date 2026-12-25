package mpo.dayon.assistant.gui;

import mpo.dayon.common.capture.Capture;
import mpo.dayon.common.capture.CaptureTile;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.AffineTransformOp;
import java.awt.image.BufferedImage;
import java.awt.image.ImagingOpException;

import static java.awt.image.BufferedImage.TYPE_BYTE_GRAY;
import static java.awt.image.BufferedImage.TYPE_INT_ARGB_PRE;
import static java.lang.Math.abs;

final class ScaledImageCache {
    private BufferedImage scaledImage;
    private int sourceWidth = -1;
    private int sourceHeight = -1;

    BufferedImage update(final Capture capture, final BufferedImage image, final int width, final int height) {
        final int destWidth = abs(width);
        final int destHeight = abs(height);
        final int currentSourceWidth = image.getWidth();
        final int currentSourceHeight = image.getHeight();
        final int imageType = image.getType() == 0 ? TYPE_INT_ARGB_PRE : TYPE_BYTE_GRAY;
        final boolean needsNewImage = scaledImage == null
                || scaledImage.getWidth() != destWidth
                || scaledImage.getHeight() != destHeight
                || scaledImage.getType() != imageType;
        final boolean sourceChanged = sourceWidth != currentSourceWidth || sourceHeight != currentSourceHeight;

        if (needsNewImage) {
            scaledImage = new BufferedImage(destWidth, destHeight, imageType);
        }
        sourceWidth = currentSourceWidth;
        sourceHeight = currentSourceHeight;

        final CaptureTile[] tiles = capture.getDirtyTiles();
        // measured break-even of the full redraw: gray ~1/6, color ~1/2 of the tiles
        final int fullRedrawRatio = imageType == TYPE_BYTE_GRAY ? 6 : 2;
        final boolean fullRedraw = needsNewImage || sourceChanged || capture.isReset()
                || capture.getDirtyTileCount() * fullRedrawRatio >= tiles.length;
        final double scaleX = (double) destWidth / currentSourceWidth;
        final double scaleY = (double) destHeight / currentSourceHeight;

        final Graphics2D g = scaledImage.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            if (fullRedraw) {
                try {
                    // native for gray, ~4x faster than Graphics2D, and no full size temporary for color
                    new AffineTransformOp(AffineTransform.getScaleInstance(scaleX, scaleY), AffineTransformOp.TYPE_BILINEAR).filter(image, scaledImage);
                } catch (ImagingOpException e) {
                    g.drawImage(image, 0, 0, destWidth, destHeight, null);
                }
            } else {
                partialUpdate(image, g, tiles, scaleX, scaleY, destWidth, destHeight, currentSourceWidth, currentSourceHeight);
            }
        } finally {
            g.dispose();
        }
        return scaledImage;
    }

    private static void partialUpdate(BufferedImage image, Graphics2D g, CaptureTile[] tiles, double scaleX, double scaleY, int destWidth, int destHeight, int currentSourceWidth, int currentSourceHeight) {
        final AffineTransform identity = g.getTransform();
        for (CaptureTile tile : tiles) {
            if (tile == null) {
                continue;
            }
            // 1px margin: bilinear samples the neighbouring pixels
            final int dx1 = Math.max(0, (int) Math.floor((tile.getX() - 1) * scaleX));
            final int dy1 = Math.max(0, (int) Math.floor((tile.getY() - 1) * scaleY));
            final int dx2 = Math.min(destWidth, (int) Math.ceil((tile.getX() + tile.getWidth() + 1) * scaleX));
            final int dy2 = Math.min(destHeight, (int) Math.ceil((tile.getY() + tile.getHeight() + 1) * scaleY));
            if (dx2 <= dx1 || dy2 <= dy1) {
                continue;
            }
            // expand the source region so the bilinear filter has valid neighbouring samples at the clipped edges
            final int sx1 = Math.max(0, (int) Math.floor(dx1 / scaleX) - 1);
            final int sy1 = Math.max(0, (int) Math.floor(dy1 / scaleY) - 1);
            final int sx2 = Math.min(currentSourceWidth, (int) Math.ceil(dx2 / scaleX) + 1);
            final int sy2 = Math.min(currentSourceHeight, (int) Math.ceil(dy2 / scaleY) + 1);
            g.setTransform(identity);
            g.setClip(dx1, dy1, dx2 - dx1, dy2 - dy1);
            g.scale(scaleX, scaleY);
            g.drawImage(image, sx1, sy1, sx2, sy2, sx1, sy1, sx2, sy2, null);
        }
    }

    void reset() {
        scaledImage = null;
    }
}
