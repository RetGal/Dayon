package mpo.dayon.android;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import mpo.dayon.assistant.gui.AssistantFrameListener;

import static mpo.dayon.android.KeyMapping.CHAR_UNDEFINED;
import static mpo.dayon.android.KeyMapping.VK_ALT;
import static mpo.dayon.android.KeyMapping.VK_CONTROL;
import static mpo.dayon.android.KeyMapping.VK_SHIFT;
import static mpo.dayon.android.KeyMapping.VK_TAB;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ModifierKeysTest {
    private static final int VK_C = 'C';

    private final List<String> sent = new ArrayList<>();
    private int changes;
    private final ModifierKeys keys = new ModifierKeys(new Recorder(), () -> changes++);

    @Test
    public void appliesAModifierToTheNextKeyOnly() {
        keys.toggle(VK_CONTROL, false);
        assertTrue(keys.isHeld(VK_CONTROL));

        press(VK_C, 'c');
        press(VK_C, 'c');

        assertEquals(Arrays.asList("+17", "+67", "-67", "-17", "+67", "-67"), sent);
        assertFalse(keys.isHeld(VK_CONTROL));
        assertEquals(2, changes);
    }

    @Test
    public void combinesModifiers() {
        keys.toggle(VK_CONTROL, false);
        keys.toggle(VK_ALT, false);

        keys.type(VK_TAB);

        assertEquals(Arrays.asList("+17", "+18", "+9", "-9"), sent.subList(0, 4));
        assertEquals(6, sent.size());
        assertTrue(sent.containsAll(Arrays.asList("-17", "-18")));
    }

    @Test
    public void keepsALockedModifierUntilToggled() {
        keys.toggle(VK_CONTROL, true);
        keys.type(VK_TAB);
        keys.type(VK_TAB);
        assertTrue(keys.isLocked(VK_CONTROL));

        keys.toggle(VK_CONTROL, false);

        assertEquals(Arrays.asList("+17", "+9", "-9", "+9", "-9", "-17"), sent);
        assertFalse(keys.isHeld(VK_CONTROL));
    }

    @Test
    public void typesAHeldModifierAloneIfToggledTwice() {
        keys.toggle(KeyMapping.VK_WINDOWS, false);
        keys.toggle(KeyMapping.VK_WINDOWS, false);

        assertEquals(Arrays.asList("+524", "-524"), sent);
    }

    @Test
    public void appliesAModifierToACapital() {
        keys.toggle(VK_CONTROL, false);

        // as typed by the screen
        keys.onKeyPressed(VK_SHIFT, CHAR_UNDEFINED);
        press(VK_C, 'C');
        keys.onKeyReleased(VK_SHIFT, CHAR_UNDEFINED);

        assertEquals(Arrays.asList("+17", "+16", "+67", "-67", "-17", "-16"), sent);
    }

    @Test
    public void ignoresAHeldModifierOnAHardwareKeyboard() {
        keys.toggle(VK_CONTROL, true);

        keys.onKeyPressed(VK_CONTROL, CHAR_UNDEFINED);
        press(VK_C, 'c');
        keys.onKeyReleased(VK_CONTROL, CHAR_UNDEFINED);

        assertEquals(Arrays.asList("+17", "+67", "-67"), sent);
        assertTrue(keys.isHeld(VK_CONTROL));
    }

    @Test
    public void appliesAModifierToSeveralClicks() {
        keys.toggle(VK_CONTROL, false);

        keys.onMousePressed(1, 1, 1);
        keys.onMouseReleased(1, 1, 1);

        assertEquals(Collections.singletonList("+17"), sent);
        assertTrue(keys.isHeld(VK_CONTROL));
    }

    @Test
    public void releasesAll() {
        keys.toggle(VK_CONTROL, true);
        keys.toggle(VK_ALT, false);
        sent.clear();

        keys.releaseAll();
        keys.releaseAll();

        assertEquals(2, sent.size());
        assertTrue(sent.containsAll(Arrays.asList("-17", "-18")));
        assertFalse(keys.isHeld(VK_CONTROL));
    }

    private void press(int keyCode, char keyChar) {
        keys.onKeyPressed(keyCode, keyChar);
        keys.onKeyReleased(keyCode, keyChar);
    }

    private class Recorder implements AssistantFrameListener {
        @Override
        public void onKeyPressed(int keyCode, char keyChar) {
            sent.add("+" + keyCode);
        }

        @Override
        public void onKeyReleased(int keyCode, char keyChar) {
            sent.add("-" + keyCode);
        }

        @Override
        public void onMouseMove(int x, int y) {
            // not of interest
        }

        @Override
        public void onMousePressed(int x, int y, int button) {
            // not of interest
        }

        @Override
        public void onMouseReleased(int x, int y, int button) {
            // not of interest
        }

        @Override
        public void onMouseWheeled(int x, int y, int rotations) {
            // not of interest
        }
    }
}
