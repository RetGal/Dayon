package mpo.dayon.common.network;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Caps the size of a received clipboard image.
 */
class LimitedInputStream extends FilterInputStream {

    private static final int MAX_IMAGE_SIZE_MB = 50;
    private static final long MAX_IMAGE_SIZE = MAX_IMAGE_SIZE_MB * 1024L * 1024;
    static final String IMAGE_TOO_LARGE = "Image data exceeds " + MAX_IMAGE_SIZE_MB + " MB";

    private long count;

    LimitedInputStream(InputStream in) {
        super(in);
    }

    @Override
    public int read() throws IOException {
        int b = super.read();
        if (b != -1 && ++count > MAX_IMAGE_SIZE) {
            throw new IOException(IMAGE_TOO_LARGE);
        }
        return b;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        int read = super.read(b, off, len);
        count += read;
        if (read > 0 && count > MAX_IMAGE_SIZE) {
            throw new IOException(IMAGE_TOO_LARGE);
        }
        return read;
    }

    boolean exceeded() {
        return count > MAX_IMAGE_SIZE;
    }
}
