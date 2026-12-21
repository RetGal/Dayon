package mpo.dayon.android;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.util.List;

import mpo.dayon.common.log.Log;
import mpo.dayon.common.network.ClipboardHandler;
import mpo.dayon.common.network.TransferableImage;

/**
 * Text only for now.
 */
class AndroidClipboardHandler implements ClipboardHandler {
    private final Context context;

    AndroidClipboardHandler(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override
    public void setText(String text) {
        new Handler(Looper.getMainLooper()).post(() -> context.getSystemService(ClipboardManager.class)
                .setPrimaryClip(ClipData.newPlainText("Dayon!", text)));
    }

    @Override
    public void setImage(TransferableImage image) {
        Log.warn("Clipboard images are not supported yet");
    }

    @Override
    public void setFiles(List<File> files) {
        Log.warn("Clipboard files are not supported yet");
    }
}
