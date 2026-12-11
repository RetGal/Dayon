package mpo.dayon.common.utils;

import java.awt.AWTError;
import java.awt.Robot;
import java.awt.Toolkit;

import static java.awt.event.KeyEvent.VK_CAPS_LOCK;

public final class CapsLock {

    private static final int TOGGLE_DELAY_MS = 10;

    private CapsLock() {
    }

   @SuppressWarnings("squid:S2447") // this is exacly why Boolean and not boolean is returned here..
    public static Boolean state() {
        try {
            return Toolkit.getDefaultToolkit().getLockingKeyState(VK_CAPS_LOCK);
        } catch (UnsupportedOperationException | AWTError | LinkageError ex) {
            return null;
        }
    }

    public static boolean set(boolean on, Robot robot) {
        final Boolean current = state();
        if (current == null || current == on) {
            return false;
        }
        robot.keyPress(VK_CAPS_LOCK);
        robot.delay(TOGGLE_DELAY_MS);
        robot.keyRelease(VK_CAPS_LOCK);
        return true;
    }
}
