package mpo.dayon.common.error;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import mpo.dayon.common.log.Log;

import static java.lang.String.format;
import static mpo.dayon.common.babylon.Babylon.translate;

/**
 * Android counterpart of the desktop class: toasts instead of self-closing dialogs.
 */
public final class ErrorHandler {
    private static volatile Context context;

    private ErrorHandler() {
    }

    /**
     * Displays a translated warning message
     */
    public static void warn(final String message) {
        show(format("%s%n%s%n%s", translate("keyboard.error.msg1"),
                translate("keyboard.error.msg2", message), translate("keyboard.error.msg3", message)));
    }

    /**
     * Displays a raw error message
     */
    public static void error(String message, Throwable error) {
        show(error == null || error.getMessage() == null ? message : format("%s%n%s", message, error.getMessage()));
    }

    private static void show(String text) {
        final Context current = context;
        if (current == null) {
            Log.error("Unable to display error message " + text);
            return;
        }
        new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(current, text, Toast.LENGTH_LONG).show());
    }

    public static void attach(Context context) {
        ErrorHandler.context = context.getApplicationContext();
    }
}
