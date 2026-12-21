package mpo.dayon.common.network;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;

/**
 * Android counterpart of the desktop class: same serialized form (PNG after the default fields).
 */
public class TransferableImage implements Serializable {

    private static final long serialVersionUID = -3048184317054571533L;

    private transient Bitmap image;

    public TransferableImage(Bitmap image) {
        this.image = image;
    }

    private void writeObject(ObjectOutputStream out) throws IOException {
        out.defaultWriteObject();
        image.compress(Bitmap.CompressFormat.PNG, 100, out);
    }

    private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
        in.defaultReadObject();
        final LimitedInputStream limited = new LimitedInputStream(in);
        image = BitmapFactory.decodeStream(limited);
        if (limited.exceeded()) {
            throw new IOException(LimitedInputStream.IMAGE_TOO_LARGE);
        }
    }

    public Bitmap getBitmap() {
        return image;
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
        return image != null ? image.getWidth() * image.getHeight() * 4 : 0;
    }
}
