package mpo.dayon.assisted.control;

import mpo.dayon.common.network.message.NetworkKeyControlMessage;
import mpo.dayon.common.network.message.NetworkMouseControlMessage;
import mpo.dayon.common.utils.CapsLock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIf;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.mockito.InOrder;

import java.awt.*;
import java.awt.event.InputEvent;
import java.lang.reflect.Method;

import static java.awt.event.KeyEvent.*;
import static mpo.dayon.common.network.message.NetworkKeyControlMessage.KeyState.PRESSED;
import static mpo.dayon.common.network.message.NetworkKeyControlMessage.KeyState.RELEASED;
import static org.junit.jupiter.api.condition.OS.LINUX;
import static org.junit.jupiter.api.condition.OS.WINDOWS;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.*;

class RobotNetworkControlMessageHandlerTest {

    private final Robot robot = mock(Robot.class);
    private final RobotNetworkControlMessageHandler controlMessageHandler = new RobotNetworkControlMessageHandler(robot);

    @Test
    void testWindowsUnicodeFiveDecimalDigits() throws Exception {
        Method typeWindowsUnicode = RobotNetworkControlMessageHandler.class
                .getDeclaredMethod("typeWindowsUnicode", int.class);
        typeWindowsUnicode.setAccessible(true);

        typeWindowsUnicode.invoke(controlMessageHandler, 10000);

        InOrder inOrder = inOrder(robot);
        inOrder.verify(robot).keyPress(VK_ALT);
        inOrder.verify(robot).keyPress(VK_NUMPAD1);
        inOrder.verify(robot).keyRelease(VK_NUMPAD1);
        for (int i = 0; i < 4; ++i) {
            inOrder.verify(robot).keyPress(VK_NUMPAD0);
            inOrder.verify(robot).keyRelease(VK_NUMPAD0);
        }
        inOrder.verify(robot).keyRelease(VK_ALT);
        inOrder.verifyNoMoreInteractions();
    }

    @Test
    void testHandleMessageKeyPressWithMatchingCapsLockStateDoesNotToggleIt() {
        // given: the state the assisted already has, so no Caps Lock press is expected
        Boolean capsLockOn = CapsLock.state();
        assumeTrue(capsLockOn != null, "Caps Lock state is not supported");
        NetworkKeyControlMessage message = new NetworkKeyControlMessage(PRESSED, VK_A, 'A').withCapsLock(capsLockOn);
        // when
        controlMessageHandler.handleMessage(message);
        // then
        verify(robot, never()).keyPress(VK_CAPS_LOCK);
        verify(robot).keyPress(VK_A);
    }

    @Test
    void testHandleMessageKeyPress0() {
        // given
        NetworkKeyControlMessage message = new NetworkKeyControlMessage(PRESSED, VK_0, '0');
        // when
        controlMessageHandler.handleMessage(message);
        // then
        verify(robot).keyPress(48);
    }

    @Test
    void testHandleMessageKeyPressA() {
        // given
        NetworkKeyControlMessage message = new NetworkKeyControlMessage(PRESSED, VK_A, 'A');
        // when
        controlMessageHandler.handleMessage(message);
        // then
        verify(robot).keyPress(65);
    }

    @Test
    void testHandleMessageKeyPress1() {
        // given
        NetworkKeyControlMessage message = new NetworkKeyControlMessage(PRESSED, VK_1, '1');
        // when
        controlMessageHandler.handleMessage(message);
        // then
        verify(robot).keyPress(49);
    }

    @Test
    void testHandleMessageDoNotReleaseUnpressedA() {
        // given
        NetworkKeyControlMessage message = new NetworkKeyControlMessage(RELEASED, VK_A, 'A');
        // when
        controlMessageHandler.handleMessage(message);
        // then
        verify(robot, never()).keyRelease(65);
    }

    @Test
    void testHandleMessageKeyPressAndReleaseB() {
        // given
        NetworkKeyControlMessage message = new NetworkKeyControlMessage(PRESSED, VK_B, 'B');
        controlMessageHandler.handleMessage(message);
        // when
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(RELEASED, VK_B, 'B'));
        // then
        verify(robot).keyRelease(66);
    }

    @Test
    void testHandleMessageKeyPressNumpadIsNotMappedToTheTopRow() {
        // given
        NetworkKeyControlMessage message = new NetworkKeyControlMessage(PRESSED, VK_NUMPAD1, '1');
        // when
        controlMessageHandler.handleMessage(message);
        // then
        verify(robot).keyPress(VK_NUMPAD1);
        verify(robot, never()).keyPress(VK_1);
    }

    @Test
    void testHandleMessageKeyPressShiftedPunctuationKeepsTheVirtualKeyCode() {
        // given
        // US layout: Shift+2 => '@'. VK_AT is not injectable on every platform, so the
        // virtual key code of the assistant has to be kept (Shift is pressed as well).
        NetworkKeyControlMessage message = new NetworkKeyControlMessage(PRESSED, VK_2, '@');
        // when
        controlMessageHandler.handleMessage(message);
        // then
        InOrder inOrder = inOrder(robot);
        inOrder.verify(robot).keyPress(VK_2);
        inOrder.verifyNoMoreInteractions();
    }

    @Test
    void testHandleMessageAltGraphCharIsTypedAsUnicode() {
        // de_CH layout: AltGr+2 => '@', pressing VK_2 with an emulated AltGr does not produce it
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(PRESSED, VK_ALT_GRAPH, CHAR_UNDEFINED));
        reset(robot);
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(PRESSED, VK_2, '@'));
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(RELEASED, VK_2, '@'));
        verify(robot, never()).keyPress(VK_2);
        verify(robot, never()).keyRelease(VK_2);
        // after AltGr is released, the key is pressed again
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(RELEASED, VK_ALT_GRAPH, CHAR_UNDEFINED));
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(PRESSED, VK_2, '2'));
        verify(robot).keyPress(VK_2);
    }

    @Test
    void testHandleMessageAltGraphReportedAsAltCharIsTypedAsUnicode() {
        // de_CH on XWayland: AltGr arrives as VK_ALT (Mode_switch), AltGr+2 => '@'
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(PRESSED, VK_ALT, CHAR_UNDEFINED));
        reset(robot);
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(PRESSED, VK_2, '@'));
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(RELEASED, VK_2, '@'));
        verify(robot, never()).keyPress(VK_2);
        verify(robot, never()).keyRelease(VK_2);
        // Alt is released while typing the unicode and pressed again afterwards
        verify(robot, atLeastOnce()).keyRelease(VK_ALT);
    }

    @Test
    void testHandleMessageAltShortcutIsStillPressed() {
        // Alt+F (menu) and Alt+- keep their key codes
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(PRESSED, VK_ALT, CHAR_UNDEFINED));
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(PRESSED, VK_F, 'f'));
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(PRESSED, VK_MINUS, '-'));
        verify(robot).keyPress(VK_F);
        verify(robot).keyPress(VK_MINUS);
    }

    @Test
    void testHandleMessagePunctuationKeyWithForeignCharIsTypedAsUnicode() {
        // de_CH Shift+¨ => '!' arrives as VK_CLOSE_BRACKET
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(PRESSED, VK_SHIFT, CHAR_UNDEFINED));
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(PRESSED, VK_CLOSE_BRACKET, '!'));
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(RELEASED, VK_CLOSE_BRACKET, '!'));
        verify(robot, never()).keyPress(VK_CLOSE_BRACKET);
        verify(robot, never()).keyRelease(VK_CLOSE_BRACKET);
    }

    @Test
    void testHandleMessageKeysMatchingTheirCharAreStillPressed() {
        // '-' on VK_MINUS and Shift+1 => '+' on a digit key
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(PRESSED, VK_MINUS, '-'));
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(PRESSED, VK_SHIFT, CHAR_UNDEFINED));
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(PRESSED, VK_1, '+'));
        verify(robot).keyPress(VK_MINUS);
        verify(robot).keyPress(VK_1);
    }

    @Test
    void testReleaseAllReleasesPressedKeysAndForgetsThem() {
        // given
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(PRESSED, VK_A, 'A'));
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(PRESSED, VK_B, 'B'));
        // when
        controlMessageHandler.releaseAll();
        // then
        verify(robot).keyRelease(VK_A);
        verify(robot).keyRelease(VK_B);
        // and a late RELEASED of an already released key is ignored
        reset(robot);
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(RELEASED, VK_A, 'A'));
        verify(robot, never()).keyRelease(VK_A);
    }

    @Test
    void testHandleMessageWindowsKeyWithSpaceCharIsNotMappedToSpace() {
        // older assistants send ' ' with the toolbar Windows key
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(PRESSED, VK_WINDOWS, ' '));
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(RELEASED, VK_WINDOWS, ' '));
        verify(robot).keyPress(VK_WINDOWS);
        verify(robot).keyRelease(VK_WINDOWS);
        verify(robot, never()).keyPress(VK_SPACE);
    }

    @Test
    void testHandleMessageReleaseUndoesItsPressEvenIfTheCharChanged() {
        // AZERTY on Linux, shift + [&/1] => mapped to VK_1
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(PRESSED, VK_AMPERSAND, '1'));
        verify(robot).keyPress(VK_1);
        // older assistants send the release char, here after shift was released
        controlMessageHandler.handleMessage(new NetworkKeyControlMessage(RELEASED, VK_AMPERSAND, '&'));
        verify(robot).keyRelease(VK_1);
        reset(robot);
        controlMessageHandler.releaseAll();
        verify(robot, never()).keyRelease(anyInt());
    }

    @Test
    @EnabledOnOs(LINUX)
    void testHandleMessageKeyPressAeAsUnicode() {
        // given
        NetworkKeyControlMessage message = new NetworkKeyControlMessage(PRESSED, VK_UNDEFINED, 'ä');
        // when
        controlMessageHandler.handleMessage(message);
        // then
        // 228 as hex E4 - 'E', '4' and finally ENTER are typed in that order
        InOrder inOrder = inOrder(robot);
        inOrder.verify(robot).keyPress(VK_CONTROL);
        inOrder.verify(robot).keyPress(VK_SHIFT);
        inOrder.verify(robot).keyPress(VK_U);
        inOrder.verify(robot).keyRelease(VK_U);
        inOrder.verify(robot).keyRelease(VK_SHIFT);
        inOrder.verify(robot).keyRelease(VK_CONTROL);
        inOrder.verify(robot).keyPress(VK_E);
        inOrder.verify(robot).keyRelease(VK_E);
        inOrder.verify(robot).keyPress(VK_4);
        inOrder.verify(robot).keyRelease(VK_4);
        inOrder.verify(robot).keyPress(VK_ENTER);
        inOrder.verify(robot).keyRelease(VK_ENTER);
        inOrder.verifyNoMoreInteractions();
    }

    @Test
    @DisabledOnOs(WINDOWS)
    void testHandleMessageKeyPress6() {
        // given
        NetworkKeyControlMessage message = new NetworkKeyControlMessage(PRESSED, VK_6, '6');
        // when
        controlMessageHandler.handleMessage(message);
        // then
        verify(robot).keyPress(54);
    }

    @Test
    @EnabledOnOs(LINUX)
    void testHandleMessageKeyPressTurkishLowerSpecialSTypedOnNonTurkishAssistedAsUnicode() {
        // given
        NetworkKeyControlMessage message = new NetworkKeyControlMessage(PRESSED, VK_UNDEFINED, 'ş');
        // when
        controlMessageHandler.handleMessage(message);
        // then
        // 351 as hex 15F - '1', '5', 'F' and finally ENTER are typed in that order
        InOrder inOrder = inOrder(robot);
        inOrder.verify(robot).keyPress(VK_CONTROL);
        inOrder.verify(robot).keyPress(VK_SHIFT);
        inOrder.verify(robot).keyPress(VK_U);
        inOrder.verify(robot).keyRelease(VK_U);
        inOrder.verify(robot).keyRelease(VK_SHIFT);
        inOrder.verify(robot).keyRelease(VK_CONTROL);
        inOrder.verify(robot).keyPress(VK_1);
        inOrder.verify(robot).keyRelease(VK_1);
        inOrder.verify(robot).keyPress(VK_5);
        inOrder.verify(robot).keyRelease(VK_5);
        inOrder.verify(robot).keyPress(VK_F);
        inOrder.verify(robot).keyRelease(VK_F);
        inOrder.verify(robot).keyPress(VK_ENTER);
        inOrder.verify(robot).keyRelease(VK_ENTER);
        inOrder.verifyNoMoreInteractions();
    }

    @Test
    @EnabledOnOs(LINUX)
    void testHandleMessageKeyPressTurkishUpperSpecialSTypedOnNonTurkishAssistedAsUnicode() {
        // given
        NetworkKeyControlMessage message = new NetworkKeyControlMessage(PRESSED, VK_UNDEFINED, 'Ş');
        // when
        controlMessageHandler.handleMessage(message);
        // then
        // 350 as hex 15E - '1', '5', 'E' and finally ENTER are typed in that order
        InOrder inOrder = inOrder(robot);
        inOrder.verify(robot).keyPress(VK_CONTROL);
        inOrder.verify(robot).keyPress(VK_SHIFT);
        inOrder.verify(robot).keyPress(VK_U);
        inOrder.verify(robot).keyRelease(VK_U);
        inOrder.verify(robot).keyRelease(VK_SHIFT);
        inOrder.verify(robot).keyRelease(VK_CONTROL);
        inOrder.verify(robot).keyPress(VK_1);
        inOrder.verify(robot).keyRelease(VK_1);
        inOrder.verify(robot).keyPress(VK_5);
        inOrder.verify(robot).keyRelease(VK_5);
        inOrder.verify(robot).keyPress(VK_E);
        inOrder.verify(robot).keyRelease(VK_E);
        inOrder.verify(robot).keyPress(VK_ENTER);
        inOrder.verify(robot).keyRelease(VK_ENTER);
        inOrder.verifyNoMoreInteractions();
    }

    @Test
    @EnabledOnOs(LINUX)
    void testHandleMessageKeyPressCyrillicTypedAsUnicode() {
        // given
        // a Windows assistant with a Cyrillic layout sends the extended key code
        // 0x01000000 | char - there is no virtual key code which could be pressed
        NetworkKeyControlMessage message = new NetworkKeyControlMessage(PRESSED, 0x0100044F, 'я');
        // when
        controlMessageHandler.handleMessage(message);
        // then
        // 1103 as hex 44f - '4', '4', 'F' and finally ENTER are typed in that order
        InOrder inOrder = inOrder(robot);
        inOrder.verify(robot).keyPress(VK_CONTROL);
        inOrder.verify(robot).keyPress(VK_SHIFT);
        inOrder.verify(robot).keyPress(VK_U);
        inOrder.verify(robot).keyRelease(VK_U);
        inOrder.verify(robot).keyRelease(VK_SHIFT);
        inOrder.verify(robot).keyRelease(VK_CONTROL);
        inOrder.verify(robot).keyPress(VK_4);
        inOrder.verify(robot).keyRelease(VK_4);
        inOrder.verify(robot).keyPress(VK_4);
        inOrder.verify(robot).keyRelease(VK_4);
        inOrder.verify(robot).keyPress(VK_F);
        inOrder.verify(robot).keyRelease(VK_F);
        inOrder.verify(robot).keyPress(VK_ENTER);
        inOrder.verify(robot).keyRelease(VK_ENTER);
        inOrder.verifyNoMoreInteractions();
    }

    @Test
    @DisabledIf(value = "java.awt.GraphicsEnvironment#isHeadless")
    void testHandleMessageMouseButtonPress1() {
        // given
        NetworkMouseControlMessage message = new NetworkMouseControlMessage(6, 7, NetworkMouseControlMessage.ButtonState.PRESSED, 4);
        // when
        controlMessageHandler.handleMessage(message);
        // then
        // the pointer has to be moved before the button is pressed, otherwise the
        // click would be applied at the previous location
        InOrder inOrder = inOrder(robot);
        inOrder.verify(robot).mouseMove(6, 7);
        inOrder.verify(robot).mousePress(InputEvent.BUTTON1_DOWN_MASK);
        inOrder.verifyNoMoreInteractions();
    }

    @Test
    @DisabledIf(value = "java.awt.GraphicsEnvironment#isHeadless")
    void testHandleMessageMouseButtonPress2() {
        // given
        NetworkMouseControlMessage message = new NetworkMouseControlMessage(4, 40, NetworkMouseControlMessage.ButtonState.PRESSED, 8);
        // when
        controlMessageHandler.handleMessage(message);
        // then
        InOrder inOrder = inOrder(robot);
        inOrder.verify(robot).mouseMove(4, 40);
        inOrder.verify(robot).mousePress(InputEvent.BUTTON2_DOWN_MASK);
        inOrder.verifyNoMoreInteractions();
    }

    @Test
    @DisabledIf(value = "java.awt.GraphicsEnvironment#isHeadless")
    void testHandleMessageMouseButtonPress3() {
        // given
        NetworkMouseControlMessage message = new NetworkMouseControlMessage(19, 72, NetworkMouseControlMessage.ButtonState.PRESSED, 16);
        // when
        controlMessageHandler.handleMessage(message);
        // then
        InOrder inOrder = inOrder(robot);
        inOrder.verify(robot).mouseMove(19, 72);
        inOrder.verify(robot).mousePress(InputEvent.BUTTON3_DOWN_MASK);
        inOrder.verifyNoMoreInteractions();
    }

    @Test
    @DisabledIf(value = "java.awt.GraphicsEnvironment#isHeadless")
    void testHandleMessageMouseButtonRelease2() {
        // given
        NetworkMouseControlMessage message = new NetworkMouseControlMessage(4, 3, NetworkMouseControlMessage.ButtonState.RELEASED, 8);
        // when
        controlMessageHandler.handleMessage(message);
        // then
        InOrder inOrder = inOrder(robot);
        inOrder.verify(robot).mouseMove(4, 3);
        inOrder.verify(robot).mouseRelease(InputEvent.BUTTON2_DOWN_MASK);
        inOrder.verifyNoMoreInteractions();
    }

    @Test
    @DisabledIf(value = "java.awt.GraphicsEnvironment#isHeadless")
    void testHandleMessageMouseWheeled() {
        // given
        NetworkMouseControlMessage message = new NetworkMouseControlMessage(3, 2, 1);
        // when
        controlMessageHandler.handleMessage(message);
        // then
        InOrder inOrder = inOrder(robot);
        inOrder.verify(robot).mouseMove(3, 2);
        inOrder.verify(robot).mouseWheel(1);
        inOrder.verifyNoMoreInteractions();
    }
}