package mpo.dayon.assistant.control;

import mpo.dayon.assistant.network.NetworkAssistantEngine;
import mpo.dayon.common.network.message.NetworkKeyControlMessage;
import mpo.dayon.common.network.message.NetworkMouseControlMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class ControlEngineTest {
    private static NetworkAssistantEngine network;
    private static ControlEngine controlEngine;

    @BeforeEach
    void init() {
        network = mock(NetworkAssistantEngine.class);
        controlEngine = new ControlEngine(network);
    }

    @AfterEach
    void tearDown() {
        network = null;
        controlEngine = null;
    }

    @Test
    void constantsMatchTheAwtConstants() {
        assertEquals(KeyEvent.VK_CAPS_LOCK, ControlEngine.VK_CAPS_LOCK);
        assertEquals(MouseEvent.BUTTON1, ControlEngine.BUTTON1);
        assertEquals(MouseEvent.BUTTON2, ControlEngine.BUTTON2);
        assertEquals(MouseEvent.BUTTON3, ControlEngine.BUTTON3);
    }

    @Test
    void onMouseMove() {
        // when
        controlEngine.onMouseMove(1, 1);
        // then
        verify(network, timeout(100).atLeastOnce()).sendMouseControl(any(NetworkMouseControlMessage.class));
    }

    @Test
    void onMouseWheeled() {
        // when
        controlEngine.onMouseWheeled(1, 2, 3);
        // then
        verify(network, timeout(100).atLeastOnce()).sendMouseControl(any(NetworkMouseControlMessage.class));
    }

    @Test
    void onMousePressed() {
        // when
        controlEngine.onMousePressed(1, 1, 1);
        // then
        verify(network, timeout(100).atLeastOnce()).sendMouseControl(any(NetworkMouseControlMessage.class));
    }

    @Test
    void onMouseReleased() {
        // when
        controlEngine.onMouseReleased(1, 1, 2);
        // then
        verify(network, timeout(100).atLeastOnce()).sendMouseControl(any(NetworkMouseControlMessage.class));
    }

    @Test
    void keyMustBePressedBeforeReleased() {
        // given
        final int keyD = 68;
        final char charD = 'D';
        // when
        controlEngine.onKeyReleased(keyD, charD);
        // then
        verify(network, after(100).never()).sendKeyControl(any(NetworkKeyControlMessage.class));

        // when
        controlEngine.onKeyPressed(keyD, charD);
        // then
        verify(network, timeout(250).atLeastOnce()).sendKeyControl(any(NetworkKeyControlMessage.class));

        // when
        controlEngine.onKeyReleased(keyD, charD);
        // then
        verify(network, timeout(250).atLeast(2)).sendKeyControl(any(NetworkKeyControlMessage.class));
    }

    @Test
    void pressAndReleaseMustBothBeSentWhenQueuedBackToBack() {
        // given
        final int keyD = 68;
        // when
        controlEngine.onKeyPressed(keyD, 'D');
        controlEngine.onKeyReleased(keyD, 'D');
        // then
        // the release must not be dropped because its press event was still queued
        verify(network, timeout(250)).sendKeyControl(argThat(NetworkKeyControlMessage::isPressed));
        verify(network, timeout(250)).sendKeyControl(argThat(NetworkKeyControlMessage::isReleased));
    }

    @Test
    void resetMustNotSendAnything() {
        // given
        controlEngine.onKeyPressed(68, 'D');
        verify(network, timeout(250).atLeastOnce()).sendKeyControl(any(NetworkKeyControlMessage.class));
        clearInvocations(network);
        // when
        controlEngine.reset();
        // then
        verify(network, after(100).never()).sendKeyControl(any(NetworkKeyControlMessage.class));
        // and a later release of the forgotten key is not sent either
        controlEngine.onKeyReleased(68, 'D');
        verify(network, after(100).never()).sendKeyControl(any(NetworkKeyControlMessage.class));
    }

    @Test
    void shouldReleaseAllKeysAfterOnKeyCodeMinusOneReleased() {
        // given
        controlEngine.onKeyPressed(16, '￿');
        controlEngine.onKeyPressed(65, 'A');
        verify(network, timeout(250)).sendKeyControl(argThat(m -> m.isPressed() && m.getKeyCode() == 65));
        clearInvocations(network);

        // when
        controlEngine.onKeyReleased(-1, '0');

        // then
        verify(network, timeout(250)).sendKeyControl(argThat(m -> m.isReleased() && m.getKeyCode() == 16));
        verify(network, timeout(250)).sendKeyControl(argThat(m -> m.isReleased() && m.getKeyCode() == 65));
    }

    @Test
    void releaseMustCarryTheCharOfThePress() {
        // given: shift + [&/1] on AZERTY
        controlEngine.onKeyPressed(KeyEvent.VK_AMPERSAND, '1');
        // when: shift released first
        controlEngine.onKeyReleased(KeyEvent.VK_AMPERSAND, '&');
        // then
        verify(network, timeout(250)).sendKeyControl(argThat(m -> m.isReleased()
                && m.getKeyCode() == KeyEvent.VK_AMPERSAND && m.getKeyChar() == '1'));
    }
}
