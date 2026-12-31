package mpo.dayon.android;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import mpo.dayon.assistant.gui.AssistantFrameListener;

import static mpo.dayon.android.KeyMapping.CHAR_UNDEFINED;
import static mpo.dayon.android.KeyMapping.VK_SHIFT;
import static mpo.dayon.android.KeyMapping.VK_UNDEFINED;
import static mpo.dayon.android.KeyMapping.isModifier;

/**
 * The keyboard of the assisted, used by the soft keyboard, a hardware keyboard and the key bar. The latter holds
 * modifiers for the next key, or until they are chosen again if locked. Main thread only.
 */
final class RemoteKeyboard {
    private final AssistantFrameListener listener;
    private Runnable changeListener = () -> { };

    private final Set<Integer> pressed = new HashSet<>();
    // modifiers chosen in the key bar => locked
    private final Map<Integer, Boolean> held = new HashMap<>();

    RemoteKeyboard(AssistantFrameListener listener) {
        this.listener = listener;
    }

    /**
     * @param changeListener called whenever a modifier is held or no longer held
     */
    void setChangeListener(Runnable changeListener) {
        this.changeListener = changeListener;
    }

    void press(int keyCode, char keyChar) {
        pressed.add(keyCode);
        // e.g. the same modifier on a hardware keyboard
        if (!isHeld(keyCode)) {
            listener.onKeyPressed(keyCode, keyChar);
        }
    }

    /**
     * @return false if the key has not been pressed
     */
    boolean release(int keyCode, char keyChar) {
        if (!pressed.remove(keyCode)) {
            return false;
        }
        if (!isHeld(keyCode)) {
            listener.onKeyReleased(keyCode, keyChar);
        }
        if (!isModifier(keyCode)) {
            releaseModifiers(false);
        }
        return true;
    }

    void type(int keyCode) {
        type(keyCode, CHAR_UNDEFINED);
    }

    private void type(int keyCode, char keyChar) {
        press(keyCode, keyChar);
        release(keyCode, keyChar);
    }

    /**
     * Letters, digits and space are pressed by their key code (as the desktop assistant does), with shift
     * for capitals unless it is pressed anyway; the assisted types anything else as unicode.
     */
    void type(CharSequence text) {
        for (int i = 0; i < text.length(); i++) {
            final char keyChar = text.charAt(i);
            final int keyCode = KeyMapping.toKeyCode(keyChar);
            final boolean shift = keyCode != VK_UNDEFINED && Character.isUpperCase(keyChar) && !pressed.contains(VK_SHIFT);
            if (shift) {
                press(VK_SHIFT, CHAR_UNDEFINED);
            }
            type(keyCode, keyChar);
            if (shift) {
                release(VK_SHIFT, CHAR_UNDEFINED);
            }
        }
    }

    /**
     * Holds the modifier, or releases it if already held.
     */
    void toggleModifier(int keyCode, boolean lock) {
        if (isHeld(keyCode)) {
            releaseModifier(keyCode);
        } else {
            held.put(keyCode, lock);
            listener.onKeyPressed(keyCode, CHAR_UNDEFINED);
        }
        changeListener.run();
    }

    boolean isHeld(int keyCode) {
        return held.containsKey(keyCode);
    }

    boolean isLocked(int keyCode) {
        return Boolean.TRUE.equals(held.get(keyCode));
    }

    /**
     * Releases all modifiers held by the key bar, locked or not.
     */
    void releaseModifiers() {
        releaseModifiers(true);
    }

    private void releaseModifiers(boolean lockedToo) {
        for (Integer keyCode : new ArrayList<>(held.keySet())) {
            if (lockedToo || !isLocked(keyCode)) {
                releaseModifier(keyCode);
                changeListener.run();
            }
        }
    }

    private void releaseModifier(Integer keyCode) {
        held.remove(keyCode);
        listener.onKeyReleased(keyCode, CHAR_UNDEFINED);
    }
}
