package mpo.dayon.assistant.gui;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import mpo.dayon.common.utils.SystemUtilities;

import static java.awt.event.KeyEvent.*;
import static java.util.Map.entry;

/**
 * Forwards keys as they are wherever possible. Characters which are not produced by a single key
 * (dead key and compose key sequences, input method commits) are sent as unicode, as a last resort.
 */
class DeadKeyComposer {

    // keysyms of an AltGr reported as VK_ALT (e.g. XWayland)
    private static final int XK_MODE_SWITCH = 0xff7e;
    private static final int XK_ISO_LEVEL3_SHIFT = 0xfe03;

    // ibus drops invalid compose sequences silently
    private static final int MAX_COMPOSE_SEQUENCE = 3;

    // dead key code => combining char + spacing char
    private static final Map<Integer, String> DEAD_KEYS = Map.ofEntries(
            entry(VK_DEAD_GRAVE, "\u0300`"),
            entry(VK_DEAD_ACUTE, "\u0301\u00b4"),
            entry(VK_DEAD_CIRCUMFLEX, "\u0302^"),
            entry(VK_DEAD_TILDE, "\u0303~"),
            entry(VK_DEAD_MACRON, "\u0304\u00af"),
            entry(VK_DEAD_BREVE, "\u0306\u02d8"),
            entry(VK_DEAD_ABOVEDOT, "\u0307\u02d9"),
            entry(VK_DEAD_DIAERESIS, "\u0308\u00a8"),
            entry(VK_DEAD_ABOVERING, "\u030a\u02da"),
            entry(VK_DEAD_DOUBLEACUTE, "\u030b\u02dd"),
            entry(VK_DEAD_CARON, "\u030c\u02c7"),
            entry(VK_DEAD_CEDILLA, "\u0327\u00b8"),
            entry(VK_DEAD_OGONEK, "\u0328\u02db"));

    interface KeyAction {
        void apply(int keyCode, char keyChar);
    }

    private final KeyAction pressed;

    private final KeyAction released;

    // presses swallowed until their character is typed
    private final Set<Integer> composingKeys = new HashSet<>();

    // pressed => sent key code
    private final Map<Integer, Integer> forwardedKeys = new HashMap<>();

    // released => pressed key code, e.g. de_CH Shift+¨ is pressed as VK_CLOSE_BRACKET, released as VK_DEAD_DIAERESIS
    private final Map<Integer, Integer> releaseAliases = new HashMap<>();

    private final Set<Integer> pressedStarterKeys = new HashSet<>();

    // dead key or VK_COMPOSE
    private int pendingStarter = VK_UNDEFINED;

    private int composeSequenceLength;

    private int lastComposingKey = VK_UNDEFINED;

    // the forwarded press carried the character of the next KEY_TYPED
    private boolean typedExpected;

    // a character was sent since the last press
    private boolean charSent;

    private boolean sameLayout;

    // Windows reports AltGr as Ctrl (fake left one) + right Alt
    private final boolean windows;

    DeadKeyComposer(KeyAction pressed, KeyAction released) {
        this(pressed, released, SystemUtilities.OS == SystemUtilities.Os.WINDOWS);
    }

    DeadKeyComposer(KeyAction pressed, KeyAction released, boolean windows) {
        this.pressed = pressed;
        this.released = released;
        this.windows = windows;
    }

    /**
     * Same layout (and OS): AltGr + letter or digit is pressed as is on the assisted side (no character sent).
     * Different layouts (or OS): AltGr + punctuation key is typed as unicode.
     */
    void setSameLayout(boolean sameLayout) {
        this.sameLayout = sameLayout;
    }

    void keyPressed(int keyCode, int extendedKeyCode, char keyChar) {
        keyPressed(keyCode, extendedKeyCode, keyChar, KEY_LOCATION_UNKNOWN);
    }

    void keyPressed(int keyCode, int extendedKeyCode, char keyChar, int keyLocation) {
        if (isStarter(keyCode, keyChar)) {
            pressedStarterKeys.add(keyCode);
            startSequence(keyCode);
            return;
        }
        if (isModifier(keyCode)) {
            modifierPressed(keyCode, extendedKeyCode, keyChar, keyLocation);
            return;
        }
        charSent = false;
        if ((pendingStarter != VK_UNDEFINED && isPrintable(keyChar)) || composingKeys.contains(keyCode)) {
            composingKeys.add(keyCode);
            lastComposingKey = keyCode;
            typedExpected = false;
            return;
        }
        pendingStarter = VK_UNDEFINED;
        lastComposingKey = VK_UNDEFINED;
        typedExpected = isPrintable(keyChar);
        if (extendedKeyCode != keyCode && extendedKeyCode != VK_UNDEFINED) {
            releaseAliases.put(extendedKeyCode, keyCode);
        }
        forward(keyCode, keyCodeToSend(keyCode, keyChar), keyChar);
    }

    void keyReleased(int keyCode, char keyChar) {
        final Integer forwardedKeyCode = removeForwarded(keyCode);
        if (forwardedKeyCode != null) {
            released.apply(forwardedKeyCode, keyCharToSend(forwardedKeyCode, keyChar));
        } else if (isStarter(keyCode, keyChar)) {
            starterReleased(keyCode);
        } else {
            swallowedKeyReleased(keyCode, keyChar);
        }
    }

    private void modifierPressed(int keyCode, int extendedKeyCode, char keyChar, int keyLocation) {
        if (windows && isAltGraphDown() && keyCode == VK_CONTROL) {
            // auto-repeated fake Ctrl
            return;
        }
        final boolean windowsAltGraph = isWindowsAltGraph(keyCode, keyLocation);
        if (windowsAltGraph) {
            // the fake Ctrl would turn AltGr+2 into Ctrl+@ on the assisted
            final Integer ctrl = forwardedKeys.remove(VK_CONTROL);
            if (ctrl != null) {
                released.apply(ctrl, CHAR_UNDEFINED);
            }
        }
        final boolean altGraph = windowsAltGraph || isAltGraph(keyCode, extendedKeyCode);
        forward(keyCode, altGraph ? VK_ALT_GRAPH : keyCode, keyChar);
    }

    // Windows never reports VK_ALT_GRAPH
    private boolean isWindowsAltGraph(int keyCode, int keyLocation) {
        return windows && keyCode == VK_ALT && keyLocation == KEY_LOCATION_RIGHT
                && (forwardedKeys.containsKey(VK_CONTROL) || isAltGraphDown());
    }

    private Integer removeForwarded(int keyCode) {
        final Integer forwardedKeyCode = forwardedKeys.remove(keyCode);
        if (forwardedKeyCode != null) {
            releaseAliases.values().remove(keyCode);
            return forwardedKeyCode;
        }
        final Integer pressedKeyCode = releaseAliases.remove(keyCode);
        return pressedKeyCode == null ? null : forwardedKeys.remove(pressedKeyCode);
    }

    private void starterReleased(int keyCode) {
        // press swallowed by the input method (e.g. ibus)
        if (!pressedStarterKeys.remove(keyCode)) {
            startSequence(keyCode);
        }
    }

    private void swallowedKeyReleased(int keyCode, char keyChar) {
        final boolean composing = stopComposing(keyCode);
        if (!isModifier(keyCode) && isPrintable(keyChar)) {
            characterKeyReleased(keyCode, keyChar, composing);
        }
    }

    private boolean stopComposing(int keyCode) {
        if (keyCode == lastComposingKey) {
            lastComposingKey = VK_UNDEFINED;
        }
        return composingKeys.remove(keyCode);
    }

    private void characterKeyReleased(int keyCode, char keyChar, boolean composing) {
        if (pendingStarter == VK_COMPOSE) {
            countComposeKey();
            return;
        }
        if (pendingStarter != VK_UNDEFINED) {
            // no character was typed, e.g. ~ followed by k
            compose(keyCode, keyChar);
        } else if (!composing && !charSent) {
            // press and character swallowed by the input method (e.g. ibus with AltGr+ü => '[')
            key(keyCode, keyChar);
        }
        charSent = false;
    }

    private void countComposeKey() {
        if (++composeSequenceLength >= MAX_COMPOSE_SEQUENCE) {
            pendingStarter = VK_UNDEFINED;
        }
    }

    void keyTyped(char keyChar) {
        if (!isPrintable(keyChar)) {
            return;
        }
        if (isStarterTyped(keyChar)) {
            starterTyped(keyChar);
        } else if (pendingStarter != VK_UNDEFINED) {
            compose(lastComposingKey, keyChar);
        } else if (typedExpected) {
            typedExpected = false;
        } else {
            // composing key or committed by the input method without any press (e.g. ibus)
            keyOrType(lastComposingKey, keyChar);
        }
    }

    /**
     * Windows reports a key by its unshifted character: de_CH Shift+¨ => '!' is pressed as
     * VK_DEAD_DIAERESIS without character, its character comes with the KEY_TYPED. A real dead key
     * types nothing until the next key.
     */
    private boolean isStarterTyped(char keyChar) {
        if (pendingStarter == VK_COMPOSE || lastComposingKey != VK_UNDEFINED || !pressedStarterKeys.contains(pendingStarter)) {
            return false;
        }
        final String deadChars = DEAD_KEYS.get(pendingStarter);
        // dead key pressed twice => spacing char
        if (deadChars == null || isDiacritic(keyChar) || keyChar == deadChars.charAt(1) || isComposed(keyChar)) {
            return false;
        }
        return combine(keyChar, deadChars) == CHAR_UNDEFINED;
    }

    private void starterTyped(char keyChar) {
        final int keyCode = pendingStarter;
        pressedStarterKeys.remove(keyCode);
        pendingStarter = VK_UNDEFINED;
        typedExpected = false;
        forward(keyCode, keyCodeToSend(keyCode, keyChar), keyChar);
    }

    void reset() {
        composingKeys.clear();
        forwardedKeys.clear();
        releaseAliases.clear();
        pressedStarterKeys.clear();
        pendingStarter = VK_UNDEFINED;
        lastComposingKey = VK_UNDEFINED;
        typedExpected = false;
        charSent = false;
    }

    private void startSequence(int keyCode) {
        pendingStarter = keyCode;
        composeSequenceLength = 0;
        typedExpected = false;
    }

    private void forward(int keyCode, int forwardedKeyCode, char keyChar) {
        forwardedKeys.put(keyCode, forwardedKeyCode);
        pressed.apply(forwardedKeyCode, keyCharToSend(forwardedKeyCode, keyChar));
    }

    private int keyCodeToSend(int keyCode, char keyChar) {
        if (!sameLayout && isAltGraphDown() && !isCharacterKey(keyCode) && keyCode != VK_SPACE && isPrintable(keyChar)) {
            return VK_UNDEFINED;
        }
        return keyCode;
    }

    private char keyCharToSend(int keyCode, char keyChar) {
        if (sameLayout && isAltGraphDown() && isCharacterKey(keyCode)) {
            return CHAR_UNDEFINED;
        }
        return keyChar;
    }

    private boolean isAltGraphDown() {
        return forwardedKeys.containsValue(VK_ALT_GRAPH);
    }

    // the input method may or may not have composed the character already
    private void compose(int keyCode, char keyChar) {
        final String deadChars = DEAD_KEYS.get(pendingStarter);
        pendingStarter = VK_UNDEFINED;
        if (deadChars == null || isComposed(keyChar)) {
            keyOrType(keyCode, keyChar);
            return;
        }
        final char spacing = deadChars.charAt(1);
        if (keyChar == ' ' || keyChar == spacing) {
            type(spacing);
            return;
        }
        final char composed = combine(keyChar, deadChars);
        if (composed != CHAR_UNDEFINED) {
            type(composed);
        } else {
            type(spacing);
            keyOrType(keyCode, keyChar);
        }
    }

    // CHAR_UNDEFINED if there is no precomposed character
    private static char combine(char keyChar, String deadChars) {
        final String composed = Normalizer.normalize(String.valueOf(keyChar) + deadChars.charAt(0), Normalizer.Form.NFC);
        return composed.length() == 1 ? composed.charAt(0) : CHAR_UNDEFINED;
    }

    private void keyOrType(int keyCode, char keyChar) {
        if (keyCode != VK_UNDEFINED && !isComposed(keyChar)) {
            key(keyCode, keyChar);
        } else {
            type(keyChar);
        }
    }

    private static boolean isComposed(char keyChar) {
        return Normalizer.normalize(String.valueOf(keyChar), Normalizer.Form.NFD).length() > 1;
    }

    private void key(int keyCode, char keyChar) {
        charSent = true;
        final int sentKeyCode = keyCodeToSend(keyCode, keyChar);
        final char sentChar = keyCharToSend(keyCode, keyChar);
        pressed.apply(sentKeyCode, sentChar);
        released.apply(sentKeyCode, sentChar);
    }

    private void type(char keyChar) {
        key(VK_UNDEFINED, keyChar);
    }

    // a dead key code with a regular character is not dead, e.g. de_CH Shift+¨ => '!'
    private static boolean isStarter(int keyCode, char keyChar) {
        if (keyCode == VK_COMPOSE) {
            return true;
        }
        return keyCode >= VK_DEAD_GRAVE && keyCode <= VK_DEAD_SEMIVOICED_SOUND && (keyChar == CHAR_UNDEFINED || isDiacritic(keyChar));
    }

    private static boolean isDiacritic(char keyChar) {
        final int type = Character.getType(keyChar);
        return type == Character.MODIFIER_SYMBOL || type == Character.NON_SPACING_MARK;
    }

    private static boolean isAltGraph(int keyCode, int extendedKeyCode) {
        return keyCode == VK_ALT && (extendedKeyCode == XK_MODE_SWITCH || extendedKeyCode == XK_ISO_LEVEL3_SHIFT);
    }

    private static boolean isModifier(int keyCode) {
        return keyCode == VK_SHIFT || keyCode == VK_CONTROL || keyCode == VK_ALT || keyCode == VK_META || keyCode == VK_ALT_GRAPH;
    }

    // same key codes on all platforms
    private static boolean isCharacterKey(int keyCode) {
        return (keyCode >= VK_A && keyCode <= VK_Z) || (keyCode >= VK_0 && keyCode <= VK_9);
    }

    private static boolean isPrintable(char keyChar) {
        return keyChar != CHAR_UNDEFINED && !Character.isISOControl(keyChar);
    }
}
