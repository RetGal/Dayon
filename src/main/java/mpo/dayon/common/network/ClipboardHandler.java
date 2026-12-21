package mpo.dayon.common.network;

import java.io.File;
import java.util.List;

/**
 * Receives the clipboard contents sent by the peer, implemented by each platform.
 */
public interface ClipboardHandler {

    void setText(String text);

    void setImage(TransferableImage image);

    void setFiles(List<File> files);
}
