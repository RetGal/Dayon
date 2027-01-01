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

    /**
     * @return null if the clipboard is empty or has no text
     */
    String getText() {
        final ClipData clip = context.getSystemService(ClipboardManager.class).getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) {
            return null;
        }
        final CharSequence text = clip.getItemAt(0).coerceToText(context);
        return text != null && text.length() > 0 ? text.toString() : null;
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
