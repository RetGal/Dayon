package mpo.dayon.android;

import android.view.KeyCharacterMap;
import android.view.KeyEvent;

import java.util.HashMap;
import java.util.Map;

/**
 * Android key events to the AWT key codes (java.awt.event.KeyEvent) carried on the wire.
 */
final class KeyMapping {
    static final char CHAR_UNDEFINED = 0xFFFF;

    static final int VK_UNDEFINED = 0;
    static final int VK_BACK_SPACE = 0x08;
    static final int VK_TAB = 0x09;
    static final int VK_ENTER = 0x0A;
    static final int VK_SHIFT = 0x10;
    static final int VK_CONTROL = 0x11;
    static final int VK_ALT = 0x12;
    static final int VK_CAPS_LOCK = 0x14;
    static final int VK_ESCAPE = 0x1B;
    static final int VK_PAGE_UP = 0x21;
    static final int VK_PAGE_DOWN = 0x22;
    static final int VK_END = 0x23;
    static final int VK_HOME = 0x24;
    static final int VK_LEFT = 0x25;
    static final int VK_UP = 0x26;
    static final int VK_RIGHT = 0x27;
    static final int VK_DOWN = 0x28;
    static final int VK_F1 = 0x70;
    static final int VK_DELETE = 0x7F;
    static final int VK_INSERT = 0x9B;
    static final int VK_META = 0x9D;
    static final int VK_WINDOWS = 0x020C;

    // no android.util.SparseIntArray: not available to unit tests
    private static final Map<Integer, Integer> KEYS = new HashMap<>();

    static {
        KEYS.put(KeyEvent.KEYCODE_DEL, VK_BACK_SPACE);
        KEYS.put(KeyEvent.KEYCODE_TAB, VK_TAB);
        KEYS.put(KeyEvent.KEYCODE_ENTER, VK_ENTER);
        KEYS.put(KeyEvent.KEYCODE_NUMPAD_ENTER, VK_ENTER);
        KEYS.put(KeyEvent.KEYCODE_SHIFT_LEFT, VK_SHIFT);
        KEYS.put(KeyEvent.KEYCODE_SHIFT_RIGHT, VK_SHIFT);
        KEYS.put(KeyEvent.KEYCODE_CTRL_LEFT, VK_CONTROL);
        KEYS.put(KeyEvent.KEYCODE_CTRL_RIGHT, VK_CONTROL);
        KEYS.put(KeyEvent.KEYCODE_ALT_LEFT, VK_ALT);
        KEYS.put(KeyEvent.KEYCODE_ALT_RIGHT, VK_ALT);
        KEYS.put(KeyEvent.KEYCODE_CAPS_LOCK, VK_CAPS_LOCK);
        KEYS.put(KeyEvent.KEYCODE_ESCAPE, VK_ESCAPE);
        KEYS.put(KeyEvent.KEYCODE_PAGE_UP, VK_PAGE_UP);
        KEYS.put(KeyEvent.KEYCODE_PAGE_DOWN, VK_PAGE_DOWN);
        KEYS.put(KeyEvent.KEYCODE_MOVE_END, VK_END);
        KEYS.put(KeyEvent.KEYCODE_MOVE_HOME, VK_HOME);
        KEYS.put(KeyEvent.KEYCODE_DPAD_LEFT, VK_LEFT);
        KEYS.put(KeyEvent.KEYCODE_DPAD_UP, VK_UP);
        KEYS.put(KeyEvent.KEYCODE_DPAD_RIGHT, VK_RIGHT);
        KEYS.put(KeyEvent.KEYCODE_DPAD_DOWN, VK_DOWN);
        KEYS.put(KeyEvent.KEYCODE_FORWARD_DEL, VK_DELETE);
        KEYS.put(KeyEvent.KEYCODE_INSERT, VK_INSERT);
        KEYS.put(KeyEvent.KEYCODE_META_LEFT, VK_WINDOWS);
        KEYS.put(KeyEvent.KEYCODE_META_RIGHT, VK_WINDOWS);
        for (int i = 0; i < 26; i++) {
            KEYS.put(KeyEvent.KEYCODE_A + i, 'A' + i);
        }
        for (int i = 0; i < 10; i++) {
            KEYS.put(KeyEvent.KEYCODE_0 + i, '0' + i);
        }
        for (int i = 0; i < 12; i++) {
            KEYS.put(KeyEvent.KEYCODE_F1 + i, VK_F1 + i);
        }
    }

    private KeyMapping() {
    }

    static boolean isModifier(int keyCode) {
        return keyCode == VK_SHIFT || keyCode == VK_CONTROL || keyCode == VK_ALT || keyCode == VK_WINDOWS || keyCode == VK_META;
    }

    static int toKeyCode(KeyEvent event) {
        return KEYS.getOrDefault(event.getKeyCode(), VK_UNDEFINED);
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
