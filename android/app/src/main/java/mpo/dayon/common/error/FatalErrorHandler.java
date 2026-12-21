package mpo.dayon.common.error;

import mpo.dayon.common.log.Log;

/**
 * Android counterpart of the desktop class: logs and terminates.
 */
public final class FatalErrorHandler {

    private FatalErrorHandler() {
    }

    public static void bye(String message, Throwable error) {
        Log.fatal(message, error);
        Log.fatal("Bye!");
        System.exit(-1);
    }
}
