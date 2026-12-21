package mpo.dayon.android;

import android.util.SparseIntArray;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;

/**
 * Android key events to the AWT key codes (java.awt.event.KeyEvent) carried on the wire.
 */
final class KeyMapping {
    static final int VK_UNDEFINED = 0;
    static final char CHAR_UNDEFINED = 0xFFFF;
    static final int VK_BACK_SPACE = 0x08;
    static final int VK_SHIFT = 0x10;

    private static final SparseIntArray KEYS = new SparseIntArray();

    static {
        KEYS.put(KeyEvent.KEYCODE_DEL, VK_BACK_SPACE);
        KEYS.put(KeyEvent.KEYCODE_TAB, 0x09);
        KEYS.put(KeyEvent.KEYCODE_ENTER, 0x0A);
        KEYS.put(KeyEvent.KEYCODE_NUMPAD_ENTER, 0x0A);
        KEYS.put(KeyEvent.KEYCODE_SHIFT_LEFT, VK_SHIFT);
        KEYS.put(KeyEvent.KEYCODE_SHIFT_RIGHT, VK_SHIFT);
        KEYS.put(KeyEvent.KEYCODE_CTRL_LEFT, 0x11);
        KEYS.put(KeyEvent.KEYCODE_CTRL_RIGHT, 0x11);
        KEYS.put(KeyEvent.KEYCODE_ALT_LEFT, 0x12);
        KEYS.put(KeyEvent.KEYCODE_ALT_RIGHT, 0x12);
        KEYS.put(KeyEvent.KEYCODE_CAPS_LOCK, 0x14);
        KEYS.put(KeyEvent.KEYCODE_ESCAPE, 0x1B);
        KEYS.put(KeyEvent.KEYCODE_PAGE_UP, 0x21);
        KEYS.put(KeyEvent.KEYCODE_PAGE_DOWN, 0x22);
        KEYS.put(KeyEvent.KEYCODE_MOVE_END, 0x23);
        KEYS.put(KeyEvent.KEYCODE_MOVE_HOME, 0x24);
        KEYS.put(KeyEvent.KEYCODE_DPAD_LEFT, 0x25);
        KEYS.put(KeyEvent.KEYCODE_DPAD_UP, 0x26);
        KEYS.put(KeyEvent.KEYCODE_DPAD_RIGHT, 0x27);
        KEYS.put(KeyEvent.KEYCODE_DPAD_DOWN, 0x28);
        KEYS.put(KeyEvent.KEYCODE_FORWARD_DEL, 0x7F);
        KEYS.put(KeyEvent.KEYCODE_INSERT, 0x9B);
        KEYS.put(KeyEvent.KEYCODE_META_LEFT, 0x020C);
        KEYS.put(KeyEvent.KEYCODE_META_RIGHT, 0x020C);
        for (int i = 0; i < 26; i++) {
            KEYS.put(KeyEvent.KEYCODE_A + i, 0x41 + i);
        }
        for (int i = 0; i < 10; i++) {
            KEYS.put(KeyEvent.KEYCODE_0 + i, 0x30 + i);
        }
        for (int i = 0; i < 12; i++) {
            KEYS.put(KeyEvent.KEYCODE_F1 + i, 0x70 + i);
        }
    }

    private KeyMapping() {
    }

    static int toKeyCode(KeyEvent event) {
        return KEYS.get(event.getKeyCode(), VK_UNDEFINED);
    }

    /**
     * Key code of letters, digits and space, VK_UNDEFINED for anything else (typed as unicode by the assisted).
     */
    static int toKeyCode(char keyChar) {
        if (keyChar < 0x80 && (Character.isLetterOrDigit(keyChar) || keyChar == ' ')) {
            return Character.toUpperCase(keyChar);
        }
        return VK_UNDEFINED;
    }

    static char toKeyChar(KeyEvent event) {
        final int unicode = event.getUnicodeChar();
        return unicode == 0 || (unicode & KeyCharacterMap.COMBINING_ACCENT) != 0 ? CHAR_UNDEFINED : (char) unicode;
    }
}
