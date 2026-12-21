package mpo.dayon.common.utils;

/**
 * Android counterpart of the desktop class: soft keyboards don't expose a caps lock state.
 */
public final class CapsLock {

    private CapsLock() {
    }

    @SuppressWarnings("squid:S2447") // null: unknown
    public static Boolean state() {
        return null;
    }
}
