package mpo.dayon.common.squeeze;

import java.io.IOException;

import mpo.dayon.common.buffer.MemByteBuffer;

/**
 * Android counterpart of the desktop class: saves the XZ library, as the app always requests ZIP from the assisted.
 */
public class XzZipper implements Zipper {

    XzZipper() {
    }

    @Override
    public MemByteBuffer zip(MemByteBuffer unCompressed) throws IOException {
        throw unsupported();
    }

    @Override
    public MemByteBuffer unzip(MemByteBuffer compressed) throws IOException {
        throw unsupported();
    }

    private static IOException unsupported() {
        return new IOException("XZ is not supported on Android");
    }
}
