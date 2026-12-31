package mpo.dayon.android;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

import mpo.dayon.assistant.gui.AssistantFrameListener;

import static mpo.dayon.android.KeyMapping.CHAR_UNDEFINED;
import static mpo.dayon.android.KeyMapping.isModifier;

/**
 * Sits between the input and the control engine: holds the modifiers chosen in the key bar for the next key,
 * or until they are chosen again if locked. Main thread only.
 */
final class ModifierKeys implements AssistantFrameListener {
    private final AssistantFrameListener listener;
    private final Runnable changeListener;
    // key code => locked
    private final Map<Integer, Boolean> held = new HashMap<>();

    /**
     * @param changeListener called whenever a modifier is held or released
     */
    ModifierKeys(AssistantFrameListener listener, Runnable changeListener) {
        this.listener = listener;
        this.changeListener = changeListener;
    }

    /**
     * Holds the modifier, or releases it if already held.
     */
    void toggle(int keyCode, boolean lock) {
        if (held.containsKey(keyCode)) {
            release(keyCode);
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

    void type(int keyCode) {
        onKeyPressed(keyCode, CHAR_UNDEFINED);
        onKeyReleased(keyCode, CHAR_UNDEFINED);
    }

    void releaseAll() {
        release(true);
    }

    private void release(boolean lockedToo) {
        boolean changed = false;
        for (Integer keyCode : new ArrayList<>(held.keySet())) {
            if (lockedToo || !isLocked(keyCode)) {
                release(keyCode);
                changed = true;
            }
        }
        if (changed) {
            changeListener.run();
        }
    }

    private void release(Integer keyCode) {
        held.remove(keyCode);
        listener.onKeyReleased(keyCode, CHAR_UNDEFINED);
    }

    @Override
    public void onKeyPressed(int keyCode, char keyChar) {
        // e.g. the same modifier on a hardware keyboard
        if (!isHeld(keyCode)) {
            listener.onKeyPressed(keyCode, keyChar);
        }
    }

    @Override
    public void onKeyReleased(int keyCode, char keyChar) {
        if (isHeld(keyCode)) {
            return;
        }
        listener.onKeyReleased(keyCode, keyChar);
        if (!isModifier(keyCode)) {
            release(false);
        }
    }

    @Override
    public void onMouseMove(int x, int y) {
        listener.onMouseMove(x, y);
    }

    @Override
    public void onMousePressed(int x, int y, int button) {
        listener.onMousePressed(x, y, button);
    }

    @Override
    public void onMouseReleased(int x, int y, int button) {
        listener.onMouseReleased(x, y, button);
    }

    @Override
    public void onMouseWheeled(int x, int y, int rotations) {
        listener.onMouseWheeled(x, y, rotations);
    }
}
