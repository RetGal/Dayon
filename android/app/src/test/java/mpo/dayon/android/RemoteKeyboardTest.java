package mpo.dayon.android;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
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

public class RemoteKeyboardTest {
    private static final int VK_C = 'C';

    private final List<String> sent = new ArrayList<>();
    private int changes;
    private final RemoteKeyboard keyboard = new RemoteKeyboard(new Recorder());

    @Before
    public void countChanges() {
        keyboard.setChangeListener(() -> changes++);
    }

    @Test
    public void appliesAModifierToTheNextKeyOnly() {
        keyboard.toggleModifier(VK_CONTROL, false);
        assertTrue(keyboard.isHeld(VK_CONTROL));

        keyboard.type("cc");

        assertEquals(Arrays.asList("+17", "+67", "-67", "-17", "+67", "-67"), sent);
        assertFalse(keyboard.isHeld(VK_CONTROL));
        assertEquals(2, changes);
    }

    @Test
    public void combinesModifiers() {
        keyboard.toggleModifier(VK_CONTROL, false);
        keyboard.toggleModifier(VK_ALT, false);

        keyboard.type(VK_TAB);

        assertEquals(Arrays.asList("+17", "+18", "+9", "-9"), sent.subList(0, 4));
        assertEquals(6, sent.size());
        assertTrue(sent.containsAll(Arrays.asList("-17", "-18")));
    }

    @Test
    public void keepsALockedModifierUntilToggled() {
        keyboard.toggleModifier(VK_CONTROL, true);
        keyboard.type(VK_TAB);
        keyboard.type(VK_TAB);
        assertTrue(keyboard.isLocked(VK_CONTROL));

        keyboard.toggleModifier(VK_CONTROL, false);

        assertEquals(Arrays.asList("+17", "+9", "-9", "+9", "-9", "-17"), sent);
        assertFalse(keyboard.isHeld(VK_CONTROL));
    }

    @Test
    public void typesAHeldModifierAloneIfToggledTwice() {
        keyboard.toggleModifier(KeyMapping.VK_WINDOWS, false);
        keyboard.toggleModifier(KeyMapping.VK_WINDOWS, false);

        assertEquals(Arrays.asList("+524", "-524"), sent);
    }

    @Test
    public void appliesAModifierToACapital() {
        keyboard.toggleModifier(VK_CONTROL, false);

        keyboard.type("C");

        assertEquals(Arrays.asList("+17", "+16", "+67", "-67", "-17", "-16"), sent);
    }

    @Test
    public void ignoresAHeldModifierOnAHardwareKeyboard() {
        keyboard.toggleModifier(VK_CONTROL, true);

        keyboard.press(VK_CONTROL, CHAR_UNDEFINED);
        keyboard.type("c");
        keyboard.release(VK_CONTROL, CHAR_UNDEFINED);

        assertEquals(Arrays.asList("+17", "+67", "-67"), sent);
        assertTrue(keyboard.isHeld(VK_CONTROL));
    }

    @Test
    public void typesCapitalsWithShift() {
        keyboard.type("aB1");

        assertEquals(Arrays.asList("+65", "-65", "+16", "+66", "-66", "-16", "+49", "-49"), sent);
    }

    @Test
    public void typesCapitalsWithoutShiftIfPressedAnyway() {
        keyboard.press(VK_SHIFT, CHAR_UNDEFINED);
        keyboard.type("B");
        keyboard.release(VK_SHIFT, CHAR_UNDEFINED);

        assertEquals(Arrays.asList("+16", "+66", "-66", "-16"), sent);
    }

    @Test
    public void typesAnythingElseWithoutKeyCode() {
        keyboard.type("\u00c4!");

        assertEquals(Arrays.asList("+0", "-0", "+0", "-0"), sent);
    }

    @Test
    public void onlyReleasesPressedKeys() {
        assertFalse(keyboard.release(VK_C, 'c'));

        keyboard.press(VK_C, 'c');
        assertTrue(keyboard.release(VK_C, 'c'));
        assertFalse(keyboard.release(VK_C, 'c'));

        assertEquals(Arrays.asList("+67", "-67"), sent);
    }

    @Test
    public void releasesAll() {
        keyboard.toggleModifier(VK_CONTROL, true);
        keyboard.toggleModifier(VK_ALT, false);
        sent.clear();

        keyboard.releaseModifiers();
        keyboard.releaseModifiers();

        assertEquals(2, sent.size());
        assertTrue(sent.containsAll(Arrays.asList("-17", "-18")));
        assertFalse(keyboard.isHeld(VK_CONTROL));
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
