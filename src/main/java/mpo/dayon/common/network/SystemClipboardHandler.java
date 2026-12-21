package mpo.dayon.common.network;

import java.awt.Toolkit;
import java.awt.datatransfer.ClipboardOwner;
import java.awt.datatransfer.StringSelection;
import java.io.File;
import java.util.List;

/**
 * Desktop implementation using the AWT system clipboard.
 */
public class SystemClipboardHandler implements ClipboardHandler {

    private final ClipboardOwner owner;

    public SystemClipboardHandler(ClipboardOwner owner) {
        this.owner = owner;
    }

    @Override
    public void setText(String text) {
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), owner);
    }

    @Override
    public void setImage(TransferableImage image) {
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(image, owner);
    }

    @Override
    public void setFiles(List<File> files) {
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new TransferableFiles(files), owner);
    }
}
