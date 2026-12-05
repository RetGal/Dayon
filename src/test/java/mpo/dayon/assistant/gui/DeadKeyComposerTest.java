package mpo.dayon.assistant.gui;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static java.awt.event.KeyEvent.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

class DeadKeyComposerTest {

    private final List<String> sent = new ArrayList<>();

    private DeadKeyComposer composer;

    @BeforeEach
    void setUp() {
        composer = new DeadKeyComposer(
                (keyCode, keyChar) -> sent.add("P" + keyCode + ":" + keyChar),
                (keyCode, keyChar) -> sent.add("R" + keyCode + ":" + keyChar),
                false);
    }

    @Test
    void regularKeyIsForwardedAsIs() {
        // when
        composer.keyPressed(VK_N, VK_N, 'n');
        composer.keyTyped('n');
        composer.keyReleased(VK_N, 'n');

        // then
        assertEquals(List.of("P" + VK_N + ":n", "R" + VK_N + ":n"), sent);
    }

    @Test
    void deChTildeFollowedByNIsSentAsUnicodeEnye() {
        // given: de_CH ~ is AltGr + dead key
        composer.keyPressed(VK_ALT_GRAPH, VK_ALT_GRAPH, CHAR_UNDEFINED);
        composer.keyPressed(VK_DEAD_TILDE, VK_DEAD_TILDE, CHAR_UNDEFINED);
        composer.keyReleased(VK_DEAD_TILDE, CHAR_UNDEFINED);
        composer.keyReleased(VK_ALT_GRAPH, CHAR_UNDEFINED);

        // when
        composer.keyPressed(VK_N, VK_N, 'ñ');
        composer.keyTyped('ñ');
        composer.keyReleased(VK_N, 'n');

        // then: only the composed character reaches the assisted
        assertEquals(List.of(
                "P" + VK_ALT_GRAPH + ":" + CHAR_UNDEFINED,
                "R" + VK_ALT_GRAPH + ":" + CHAR_UNDEFINED,
                "P" + VK_UNDEFINED + ":ñ",
                "R" + VK_UNDEFINED + ":ñ"), sent);
    }

    @Test
    void shiftedComposedCharacter() {
        // given
        composer.keyPressed(VK_DEAD_TILDE, VK_DEAD_TILDE, CHAR_UNDEFINED);
        composer.keyReleased(VK_DEAD_TILDE, CHAR_UNDEFINED);

        // when
        composer.keyPressed(VK_SHIFT, VK_SHIFT, CHAR_UNDEFINED);
        composer.keyPressed(VK_N, VK_N, 'Ñ');
        composer.keyTyped('Ñ');
        composer.keyReleased(VK_N, 'N');
        composer.keyReleased(VK_SHIFT, CHAR_UNDEFINED);

        // then
        assertEquals(List.of(
                "P" + VK_SHIFT + ":" + CHAR_UNDEFINED,
                "P" + VK_UNDEFINED + ":Ñ",
                "R" + VK_UNDEFINED + ":Ñ",
                "R" + VK_SHIFT + ":" + CHAR_UNDEFINED), sent);
    }

    @Test
    void nonComposableKeyTypesDeadCharAndKey() {
        // given
        composer.keyPressed(VK_DEAD_TILDE, VK_DEAD_TILDE, CHAR_UNDEFINED);

        // when: Windows emits both characters
        composer.keyPressed(VK_X, VK_X, 'x');
        composer.keyTyped('~');
        composer.keyTyped('x');
        composer.keyReleased(VK_X, 'x');

        // then
        assertEquals(List.of(
                "P" + VK_UNDEFINED + ":~", "R" + VK_UNDEFINED + ":~",
                "P" + VK_X + ":x", "R" + VK_X + ":x"), sent);
    }

    @Test
    void autoRepeatOfComposedKeyDoesNotLeaveKeyPressed() {
        // given
        composer.keyPressed(VK_DEAD_TILDE, VK_DEAD_TILDE, CHAR_UNDEFINED);
        composer.keyPressed(VK_N, VK_N, 'ñ');
        composer.keyTyped('ñ');

        // when: auto repeat
        composer.keyPressed(VK_N, VK_N, 'n');
        composer.keyTyped('n');
        composer.keyReleased(VK_N, 'n');

        // then: no VK_N press without matching release
        assertEquals(List.of(
                "P" + VK_UNDEFINED + ":ñ", "R" + VK_UNDEFINED + ":ñ",
                "P" + VK_N + ":n", "R" + VK_N + ":n"), sent);
    }

    @Test
    void deadKeyFollowedByNonPrintableKeyIsForwarded() {
        // given
        composer.keyPressed(VK_DEAD_TILDE, VK_DEAD_TILDE, CHAR_UNDEFINED);

        // when
        composer.keyPressed(VK_ESCAPE, VK_ESCAPE, (char) 27);
        composer.keyReleased(VK_ESCAPE, (char) 27);
        composer.keyPressed(VK_A, VK_A, 'a');
        composer.keyTyped('a');
        composer.keyReleased(VK_A, 'a');

        // then
        assertEquals(List.of(
                "P" + VK_ESCAPE + ":" + (char) 27, "R" + VK_ESCAPE + ":" + (char) 27,
                "P" + VK_A + ":a", "R" + VK_A + ":a"), sent);
    }

    @Test
    void inputMethodSwallowingPressAndNotComposingIsComposedLocally() {
        // given: ibus on Linux - no VK_N press, uncomposed 'n' typed
        composer.keyPressed(VK_DEAD_TILDE, VK_DEAD_TILDE, CHAR_UNDEFINED);
        composer.keyReleased(VK_DEAD_TILDE, CHAR_UNDEFINED);

        // when
        composer.keyTyped('n');
        composer.keyReleased(VK_N, 'n');

        // then: composed locally, no orphan release
        assertEquals(List.of("P" + VK_UNDEFINED + ":ñ", "R" + VK_UNDEFINED + ":ñ"), sent);
    }

    @Test
    void deadKeyFollowedBySpaceTypesSpacingCharacter() {
        // given
        composer.keyPressed(VK_DEAD_TILDE, VK_DEAD_TILDE, CHAR_UNDEFINED);

        // when
        composer.keyPressed(VK_SPACE, VK_SPACE, ' ');
        composer.keyTyped(' ');
        composer.keyReleased(VK_SPACE, ' ');

        // then
        assertEquals(List.of("P" + VK_UNDEFINED + ":~", "R" + VK_UNDEFINED + ":~"), sent);
    }

    @Test
    void uncomposableCharacterTypesSpacingCharacterAndCharacter() {
        // given
        composer.keyPressed(VK_DEAD_TILDE, VK_DEAD_TILDE, CHAR_UNDEFINED);

        // when: input method delivers only 'x'
        composer.keyPressed(VK_X, VK_X, 'x');
        composer.keyTyped('x');
        composer.keyReleased(VK_X, 'x');

        // then
        assertEquals(List.of(
                "P" + VK_UNDEFINED + ":~", "R" + VK_UNDEFINED + ":~",
                "P" + VK_X + ":x", "R" + VK_X + ":x"), sent);
    }

    @Test
    void acuteAndCircumflex() {
        // when
        composer.keyPressed(VK_DEAD_ACUTE, VK_DEAD_ACUTE, CHAR_UNDEFINED);
        composer.keyTyped('e');
        composer.keyPressed(VK_DEAD_CIRCUMFLEX, VK_DEAD_CIRCUMFLEX, CHAR_UNDEFINED);
        composer.keyTyped('A');

        // then
        assertEquals(List.of(
                "P" + VK_UNDEFINED + ":é", "R" + VK_UNDEFINED + ":é",
                "P" + VK_UNDEFINED + ":Â", "R" + VK_UNDEFINED + ":Â"), sent);
    }

    @Test
    void characterCommittedByInputMethodWithoutAnyPressIsSentAsUnicode() {
        // given: ibus on Linux swallows the presses of both the dead key and n
        composer.keyPressed(VK_ALT, VK_ALT, CHAR_UNDEFINED);
        composer.keyReleased(VK_DEAD_TILDE, '˜');
        composer.keyReleased(VK_ALT, CHAR_UNDEFINED);

        // when: only the composed character is delivered
        composer.keyTyped('ñ');
        composer.keyReleased(VK_N, 'n');

        // then
        assertEquals(List.of(
                "P" + VK_ALT + ":" + CHAR_UNDEFINED,
                "R" + VK_ALT + ":" + CHAR_UNDEFINED,
                "P" + VK_UNDEFINED + ":ñ",
                "R" + VK_UNDEFINED + ":ñ"), sent);
    }

    @Test
    void typedCharacterOfForwardedPressIsNotSentTwice() {
        // when: AltGr+2 on de_CH
        composer.keyPressed(VK_2, VK_2, '@');
        composer.keyTyped('@');
        composer.keyReleased(VK_2, '@');

        // then
        assertEquals(List.of("P" + VK_2 + ":@", "R" + VK_2 + ":@"), sent);
    }

    @Test
    void controlCharactersAreNotTyped() {
        // when: Ctrl+C
        composer.keyPressed(VK_CONTROL, VK_CONTROL, CHAR_UNDEFINED);
        composer.keyPressed(VK_C, VK_C, (char) 3);
        composer.keyTyped((char) 3);
        composer.keyReleased(VK_C, (char) 3);
        composer.keyReleased(VK_CONTROL, CHAR_UNDEFINED);

        // then
        assertEquals(List.of(
                "P" + VK_CONTROL + ":" + CHAR_UNDEFINED, "P" + VK_C + ":" + (char) 3,
                "R" + VK_C + ":" + (char) 3, "R" + VK_CONTROL + ":" + CHAR_UNDEFINED), sent);
    }

    @Test
    void uncomposableCharacterWithoutTypedEventIsSentOnRelease() {
        // given
        composer.keyPressed(VK_DEAD_TILDE, VK_DEAD_TILDE, CHAR_UNDEFINED);
        composer.keyReleased(VK_DEAD_TILDE, CHAR_UNDEFINED);

        // when: no KEY_TYPED is delivered for k
        composer.keyPressed(VK_K, VK_K, 'k');
        composer.keyReleased(VK_K, 'k');

        // then
        assertEquals(List.of(
                "P" + VK_UNDEFINED + ":~", "R" + VK_UNDEFINED + ":~",
                "P" + VK_K + ":k", "R" + VK_K + ":k"), sent);
    }

    @Test
    void uncomposableCharacterWithSwallowedPressesIsSentOnRelease() {
        // given: ibus swallows all presses, only releases arrive
        composer.keyReleased(VK_DEAD_TILDE, '˜');

        // when
        composer.keyReleased(VK_K, 'k');

        // then
        assertEquals(List.of(
                "P" + VK_UNDEFINED + ":~", "R" + VK_UNDEFINED + ":~",
                "P" + VK_K + ":k", "R" + VK_K + ":k"), sent);
    }

    @Test
    void composedCharacterIsNotSentAgainOnRelease() {
        // given
        composer.keyReleased(VK_DEAD_TILDE, '˜');

        // when
        composer.keyTyped('ñ');
        composer.keyReleased(VK_N, 'n');

        // then
        assertEquals(List.of("P" + VK_UNDEFINED + ":ñ", "R" + VK_UNDEFINED + ":ñ"), sent);
    }

    @Test
    void characterOfReleaseWithoutPressAndTypedIsSent() {
        // given: ibus swallows the press of AltGr+ü and delivers no KEY_TYPED, AltGr arrives as Alt
        composer.keyPressed(VK_ALT, VK_ALT, CHAR_UNDEFINED);

        // when
        composer.keyReleased(VK_OPEN_BRACKET, '[');
        composer.keyReleased(VK_ALT, CHAR_UNDEFINED);

        // then
        assertEquals(List.of(
                "P" + VK_ALT + ":" + CHAR_UNDEFINED,
                "P" + VK_OPEN_BRACKET + ":[", "R" + VK_OPEN_BRACKET + ":[",
                "R" + VK_ALT + ":" + CHAR_UNDEFINED), sent);
    }

    @Test
    void characterCommittedByInputMethodIsNotSentAgainOnRelease() {
        // given: ibus delivers KEY_TYPED but swallows the press
        composer.keyTyped('[');

        // when
        composer.keyReleased(VK_OPEN_BRACKET, '[');

        // then
        assertEquals(List.of("P" + VK_UNDEFINED + ":[", "R" + VK_UNDEFINED + ":["), sent);
    }

    @Test
    void releaseWithoutPressAfterRegularKeyIsSent() {
        // given
        composer.keyPressed(VK_A, VK_A, 'a');
        composer.keyTyped('a');
        composer.keyReleased(VK_A, 'a');

        // when
        composer.keyReleased(VK_CLOSE_BRACKET, ']');

        // then
        assertEquals(List.of(
                "P" + VK_A + ":a", "R" + VK_A + ":a",
                "P" + VK_CLOSE_BRACKET + ":]", "R" + VK_CLOSE_BRACKET + ":]"), sent);
    }

    @Test
    void altGraphReportedAsAltIsForwardedAsAltGraph() {
        // given: XWayland reports AltGr as VK_ALT with the Mode_switch keysym, the reposted release lacks it
        composer.setSameLayout(true);
        composer.keyPressed(VK_ALT, 0xff7e, CHAR_UNDEFINED);

        // when
        composer.keyReleased(VK_OPEN_BRACKET, '[');
        composer.keyReleased(VK_ALT, CHAR_UNDEFINED);

        // then
        assertEquals(List.of(
                "P" + VK_ALT_GRAPH + ":" + CHAR_UNDEFINED,
                "P" + VK_OPEN_BRACKET + ":[", "R" + VK_OPEN_BRACKET + ":[",
                "R" + VK_ALT_GRAPH + ":" + CHAR_UNDEFINED), sent);
    }

    @Test
    void leftAltIsForwardedAsAlt() {
        // when
        composer.keyPressed(VK_ALT, VK_ALT, CHAR_UNDEFINED);
        composer.keyReleased(VK_ALT, CHAR_UNDEFINED);

        // then
        assertEquals(List.of("P" + VK_ALT + ":" + CHAR_UNDEFINED, "R" + VK_ALT + ":" + CHAR_UNDEFINED), sent);
    }

    @Test
    void composeKeySequenceWithSwallowedPressesSendsOnlyComposedCharacter() {
        // given: ibus, Compose ' e => é
        composer.keyReleased(VK_COMPOSE, CHAR_UNDEFINED);
        composer.keyReleased(VK_QUOTE, '\'');

        // when
        composer.keyTyped('é');
        composer.keyReleased(VK_E, 'e');

        // then
        assertEquals(List.of("P" + VK_UNDEFINED + ":é", "R" + VK_UNDEFINED + ":é"), sent);
    }

    @Test
    void composeKeySequenceWithPressesSendsOnlyComposedCharacter() {
        // given: Compose ' e => é
        composer.keyPressed(VK_COMPOSE, VK_COMPOSE, CHAR_UNDEFINED);
        composer.keyReleased(VK_COMPOSE, CHAR_UNDEFINED);
        composer.keyPressed(VK_QUOTE, VK_QUOTE, '\'');
        composer.keyReleased(VK_QUOTE, '\'');

        // when
        composer.keyPressed(VK_E, VK_E, 'e');
        composer.keyTyped('é');
        composer.keyReleased(VK_E, 'e');

        // then
        assertEquals(List.of("P" + VK_UNDEFINED + ":é", "R" + VK_UNDEFINED + ":é"), sent);
    }

    @Test
    void invalidComposeSequenceIsDroppedAndEnded() {
        // given: Compose ' k ' is no sequence, ibus drops it
        composer.keyReleased(VK_COMPOSE, CHAR_UNDEFINED);
        composer.keyReleased(VK_QUOTE, '\'');
        composer.keyReleased(VK_K, 'k');
        composer.keyReleased(VK_QUOTE, '\'');

        // when
        composer.keyPressed(VK_A, VK_A, 'a');
        composer.keyTyped('a');
        composer.keyReleased(VK_A, 'a');

        // then
        assertEquals(List.of("P" + VK_A + ":a", "R" + VK_A + ":a"), sent);
    }

    @Test
    void altGraphWithDigitIsSentWithoutCharacterOnSameLayout() {
        // given: de_CH on both sides
        composer.setSameLayout(true);
        composer.keyPressed(VK_ALT, 0xff7e, CHAR_UNDEFINED);

        // when: AltGr+2 => '@'
        composer.keyPressed(VK_2, VK_2, '@');
        composer.keyTyped('@');
        composer.keyReleased(VK_2, '@');
        composer.keyReleased(VK_ALT, CHAR_UNDEFINED);

        // then: the assisted presses AltGr+2 as is
        assertEquals(List.of(
                "P" + VK_ALT_GRAPH + ":" + CHAR_UNDEFINED,
                "P" + VK_2 + ":" + CHAR_UNDEFINED, "R" + VK_2 + ":" + CHAR_UNDEFINED,
                "R" + VK_ALT_GRAPH + ":" + CHAR_UNDEFINED), sent);
    }

    @Test
    void altGraphWithPunctuationKeyKeepsCharacterOnSameLayout() {
        // given: punctuation key codes differ between platforms
        composer.setSameLayout(true);
        composer.keyPressed(VK_ALT, 0xff7e, CHAR_UNDEFINED);

        // when
        composer.keyReleased(VK_OPEN_BRACKET, '[');

        // then
        assertEquals(List.of(
                "P" + VK_ALT_GRAPH + ":" + CHAR_UNDEFINED,
                "P" + VK_OPEN_BRACKET + ":[", "R" + VK_OPEN_BRACKET + ":["), sent);
    }

    @Test
    void altGraphWithDigitKeepsCharacterOnDifferentLayout() {
        // given
        composer.keyPressed(VK_ALT, 0xff7e, CHAR_UNDEFINED);

        // when
        composer.keyPressed(VK_2, VK_2, '@');

        // then
        assertEquals(List.of("P" + VK_ALT_GRAPH + ":" + CHAR_UNDEFINED, "P" + VK_2 + ":@"), sent);
    }

    @Test
    void shiftedDeadKeyWithRegularCharacterIsForwarded() {
        // given: de_CH Shift+¨ => '!', reported with the dead key code
        composer.keyPressed(VK_SHIFT, VK_SHIFT, CHAR_UNDEFINED);

        // when
        composer.keyPressed(VK_DEAD_DIAERESIS, VK_DEAD_DIAERESIS, '!');
        composer.keyTyped('!');
        composer.keyReleased(VK_DEAD_DIAERESIS, '!');
        composer.keyReleased(VK_SHIFT, CHAR_UNDEFINED);

        // then
        assertEquals(List.of(
                "P" + VK_SHIFT + ":" + CHAR_UNDEFINED,
                "P" + VK_DEAD_DIAERESIS + ":!", "R" + VK_DEAD_DIAERESIS + ":!",
                "R" + VK_SHIFT + ":" + CHAR_UNDEFINED), sent);
    }

    @Test
    void shiftedDeadKeyWithSwallowedPressDoesNotStartSequence() {
        // given: ibus delivers only KEY_TYPED and the release
        composer.keyTyped('!');
        composer.keyReleased(VK_DEAD_DIAERESIS, '!');

        // when
        composer.keyPressed(VK_A, VK_A, 'a');
        composer.keyTyped('a');
        composer.keyReleased(VK_A, 'a');

        // then
        assertEquals(List.of(
                "P" + VK_UNDEFINED + ":!", "R" + VK_UNDEFINED + ":!",
                "P" + VK_A + ":a", "R" + VK_A + ":a"), sent);
    }

    @Test
    void deadKeyWithDiacriticCharacterStartsSequence() {
        // given: the release of a dead key may carry its spacing character
        composer.keyReleased(VK_DEAD_DIAERESIS, '¨');

        // when
        composer.keyTyped('ä');

        // then
        assertEquals(List.of("P" + VK_UNDEFINED + ":ä", "R" + VK_UNDEFINED + ":ä"), sent);
    }

    @Test
    void releaseReportedWithPrimaryLevelKeyCodeReleasesPressedKey() {
        // given: de_CH Shift+¨ => '!' is pressed as VK_CLOSE_BRACKET (extended: VK_DEAD_DIAERESIS)
        composer.keyPressed(VK_SHIFT, VK_SHIFT, CHAR_UNDEFINED);
        composer.keyPressed(VK_CLOSE_BRACKET, VK_DEAD_DIAERESIS, '!');
        composer.keyTyped('!');

        // when: shift released first, the key is then released as the dead key
        composer.keyReleased(VK_SHIFT, CHAR_UNDEFINED);
        composer.keyReleased(VK_DEAD_DIAERESIS, '¨');

        // then: the pressed key is released and no dead key sequence is started
        composer.keyPressed(VK_A, VK_A, 'a');
        assertEquals(List.of(
                "P" + VK_SHIFT + ":" + CHAR_UNDEFINED,
                "P" + VK_CLOSE_BRACKET + ":!",
                "R" + VK_SHIFT + ":" + CHAR_UNDEFINED,
                "R" + VK_CLOSE_BRACKET + ":¨",
                "P" + VK_A + ":a"), sent);
    }

    @Test
    void altGraphWithPunctuationKeyIsTypedAsUnicodeOnDifferentLayout() {
        // given: different layouts, AltGr+ü => '['
        composer.keyPressed(VK_ALT, 0xff7e, CHAR_UNDEFINED);

        // when
        composer.keyPressed(VK_OPEN_BRACKET, VK_OPEN_BRACKET, '[');
        composer.keyTyped('[');
        composer.keyReleased(VK_OPEN_BRACKET, '[');
        composer.keyReleased(VK_CLOSE_BRACKET, ']');

        // then: pressed and swallowed press alike
        assertEquals(List.of(
                "P" + VK_ALT_GRAPH + ":" + CHAR_UNDEFINED,
                "P" + VK_UNDEFINED + ":[", "R" + VK_UNDEFINED + ":[",
                "P" + VK_UNDEFINED + ":]", "R" + VK_UNDEFINED + ":]"), sent);
    }

    @Test
    void punctuationKeyWithoutAltGraphIsForwardedOnDifferentLayout() {
        // when
        composer.keyPressed(VK_MINUS, VK_MINUS, '-');
        composer.keyReleased(VK_MINUS, '-');

        // then
        assertEquals(List.of("P" + VK_MINUS + ":-", "R" + VK_MINUS + ":-"), sent);
    }

    @Test
    void windowsShiftedDeadKeyTypesOnlyItsCharacter() {
        // given: Windows reports de_CH Shift+¨ by its unshifted dead char, '!' comes with KEY_TYPED only
        composer.keyPressed(VK_SHIFT, VK_SHIFT, CHAR_UNDEFINED);

        // when
        composer.keyPressed(VK_DEAD_DIAERESIS, VK_DEAD_DIAERESIS, CHAR_UNDEFINED);
        composer.keyTyped('!');
        composer.keyReleased(VK_DEAD_DIAERESIS, CHAR_UNDEFINED);
        composer.keyReleased(VK_SHIFT, CHAR_UNDEFINED);
        composer.keyPressed(VK_A, VK_A, 'a');

        // then: no diaeresis is typed and no dead key sequence remains pending
        assertEquals(List.of(
                "P" + VK_SHIFT + ":" + CHAR_UNDEFINED,
                "P" + VK_DEAD_DIAERESIS + ":!", "R" + VK_DEAD_DIAERESIS + ":" + CHAR_UNDEFINED,
                "R" + VK_SHIFT + ":" + CHAR_UNDEFINED,
                "P" + VK_A + ":a"), sent);
    }

    @Test
    void windowsDeadKeyPressedTwiceTypesSpacingCharacterTwice() {
        // given
        composer.keyPressed(VK_DEAD_DIAERESIS, VK_DEAD_DIAERESIS, CHAR_UNDEFINED);
        composer.keyReleased(VK_DEAD_DIAERESIS, CHAR_UNDEFINED);

        // when: Windows types both spacing characters on the second press
        composer.keyPressed(VK_DEAD_DIAERESIS, VK_DEAD_DIAERESIS, CHAR_UNDEFINED);
        composer.keyTyped('¨');
        composer.keyTyped('¨');
        composer.keyReleased(VK_DEAD_DIAERESIS, CHAR_UNDEFINED);

        // then
        assertEquals(List.of(
                "P" + VK_UNDEFINED + ":¨", "R" + VK_UNDEFINED + ":¨",
                "P" + VK_UNDEFINED + ":¨", "R" + VK_UNDEFINED + ":¨"), sent);
    }

    @Test
    void windowsAltGraphIsForwardedAsAltGraphWithoutFakeCtrl() {
        // given: Windows reports AltGr as left Ctrl + right Alt
        composer = windowsComposer();
        composer.setSameLayout(true);
        composer.keyPressed(VK_CONTROL, VK_CONTROL, CHAR_UNDEFINED, KEY_LOCATION_LEFT);
        composer.keyPressed(VK_ALT, VK_ALT, CHAR_UNDEFINED, KEY_LOCATION_RIGHT);

        // when: AltGr+2 => '@'
        composer.keyPressed(VK_2, VK_2, '@', KEY_LOCATION_STANDARD);
        composer.keyTyped('@');
        composer.keyReleased(VK_2, '@');
        composer.keyReleased(VK_CONTROL, CHAR_UNDEFINED);
        composer.keyReleased(VK_ALT, CHAR_UNDEFINED);

        // then: the assisted presses AltGr+2 as is
        assertEquals(List.of(
                "P" + VK_CONTROL + ":" + CHAR_UNDEFINED, "R" + VK_CONTROL + ":" + CHAR_UNDEFINED,
                "P" + VK_ALT_GRAPH + ":" + CHAR_UNDEFINED,
                "P" + VK_2 + ":" + CHAR_UNDEFINED, "R" + VK_2 + ":" + CHAR_UNDEFINED,
                "R" + VK_ALT_GRAPH + ":" + CHAR_UNDEFINED), sent);
    }

    @Test
    void windowsAutoRepeatedAltGraphKeepsFakeCtrlSwallowed() {
        // given
        composer = windowsComposer();
        composer.keyPressed(VK_CONTROL, VK_CONTROL, CHAR_UNDEFINED, KEY_LOCATION_LEFT);
        composer.keyPressed(VK_ALT, VK_ALT, CHAR_UNDEFINED, KEY_LOCATION_RIGHT);

        // when
        composer.keyPressed(VK_CONTROL, VK_CONTROL, CHAR_UNDEFINED, KEY_LOCATION_LEFT);
        composer.keyPressed(VK_ALT, VK_ALT, CHAR_UNDEFINED, KEY_LOCATION_RIGHT);
        composer.keyReleased(VK_ALT, CHAR_UNDEFINED);

        // then
        assertEquals(List.of(
                "P" + VK_CONTROL + ":" + CHAR_UNDEFINED, "R" + VK_CONTROL + ":" + CHAR_UNDEFINED,
                "P" + VK_ALT_GRAPH + ":" + CHAR_UNDEFINED, "P" + VK_ALT_GRAPH + ":" + CHAR_UNDEFINED,
                "R" + VK_ALT_GRAPH + ":" + CHAR_UNDEFINED), sent);
    }

    @Test
    void windowsCtrlWithLeftAltIsForwardedAsIs() {
        // given
        composer = windowsComposer();

        // when
        composer.keyPressed(VK_CONTROL, VK_CONTROL, CHAR_UNDEFINED, KEY_LOCATION_LEFT);
        composer.keyPressed(VK_ALT, VK_ALT, CHAR_UNDEFINED, KEY_LOCATION_LEFT);

        // then
        assertEquals(List.of("P" + VK_CONTROL + ":" + CHAR_UNDEFINED, "P" + VK_ALT + ":" + CHAR_UNDEFINED), sent);
    }

    @Test
    void rightAltWithCtrlIsNotAltGraphOutsideWindows() {
        // when
        composer.keyPressed(VK_CONTROL, VK_CONTROL, CHAR_UNDEFINED, KEY_LOCATION_LEFT);
        composer.keyPressed(VK_ALT, VK_ALT, CHAR_UNDEFINED, KEY_LOCATION_RIGHT);

        // then
        assertEquals(List.of("P" + VK_CONTROL + ":" + CHAR_UNDEFINED, "P" + VK_ALT + ":" + CHAR_UNDEFINED), sent);
    }

    private DeadKeyComposer windowsComposer() {
        return new DeadKeyComposer(
                (keyCode, keyChar) -> sent.add("P" + keyCode + ":" + keyChar),
                (keyCode, keyChar) -> sent.add("R" + keyCode + ":" + keyChar),
                true);
    }
}
