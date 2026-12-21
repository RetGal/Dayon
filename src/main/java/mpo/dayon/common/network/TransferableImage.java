package mpo.dayon.common.network;

import mpo.dayon.common.log.Log;

import javax.imageio.ImageIO;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;

/**
 * Desktop implementation, the Android port provides its own one: keep the serialized form and the
 * public methods used by the shared code (getWidth, getHeight, getEstimatedSize) in sync.
 */
public class TransferableImage implements Transferable, Serializable {

    // pinned to the former computed value: wire compatibility across platforms and compilers
    private static final long serialVersionUID = -3048184317054571533L;

    private transient BufferedImage image;

    public TransferableImage(BufferedImage image) {
        this.image = image != null ? image.getSubimage(0, 0, image.getWidth(), image.getHeight()) : null;
    }

    private void writeObject(ObjectOutputStream out) throws IOException {
        out.defaultWriteObject();
        ImageIO.write(image, "png", out);
    }

    private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
        in.defaultReadObject();
        final LimitedInputStream limited = new LimitedInputStream(in);
        try {
            image = ImageIO.read(limited);
        } catch (IOException e) {
            if (limited.exceeded()) {
                throw new IOException(LimitedInputStream.IMAGE_TOO_LARGE, e);
            }
            throw e;
        }
    }

    public DataFlavor[] getTransferDataFlavors() {
        return new DataFlavor[] { DataFlavor.imageFlavor };
    }

    public boolean isDataFlavorSupported(DataFlavor flavor) {
        return DataFlavor.imageFlavor.equals(flavor);
    }

    public BufferedImage getTransferData(DataFlavor flavor) {
        if (!DataFlavor.imageFlavor.equals(flavor)) {
            Log.error(new UnsupportedFlavorException(flavor).getMessage());
        }
        return image != null ? image.getSubimage(0, 0, image.getWidth(), image.getHeight()) : null;
    }

    public int getWidth() {
        return image != null ? image.getWidth() : 0;
    }

    public int getHeight() {
        return image != null ? image.getHeight() : 0;
    }

    /**
     * Rather rough estimation of the wire size
     */
    public int getEstimatedSize() {
        return image != null ? image.getData().getDataBuffer().getSize() * 4 : 0;
    }
}
