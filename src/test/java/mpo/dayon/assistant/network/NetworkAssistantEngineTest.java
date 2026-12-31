package mpo.dayon.assistant.network;

import mpo.dayon.common.network.NetworkEngine;
import mpo.dayon.common.network.Token;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.ServerSocket;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.*;

class NetworkAssistantEngineTest {

    private static final long TIMEOUT_MS = 5000L;

    private NetworkAssistantEngine engine;
    private NetworkAssistantEngineListener listener;
    private int portNumber = 12345;

    @BeforeEach
    void init() {
        engine = new NetworkAssistantEngine(null, null, null);
        listener = mock(NetworkAssistantEngineListener.class);
        engine.addListener(listener);
        engine.configure(new NetworkAssistantEngineConfiguration(portNumber, "", false, ""));
    }

    @AfterEach
    void tearDown() {
        engine.cancel(true);
        engine = null;
        listener = null;
        NetworkEngine.isOwnPortAccessible.set(null);
    }

    @Test
    void testCancel() {
        // given

        // when
        engine.cancel(false);

        // then
        verify(listener).onDisconnecting();
    }

    @Test
    void selfTestShouldFailIfPublicIpIsNull() {
        // given
        String publicIp = null;

        // when // then
        assertFalse(engine.selfTest(publicIp, portNumber));
    }

    @Test
    void startsAfterBeingStoppedWhileIdle() throws IOException {
        // given
        configureFreePort();
        engine.cancel(false);

        // when
        engine.start(false, new Token("?token=%s"));

        // then
        verify(listener, timeout(TIMEOUT_MS)).onStarting(eq(portNumber), anyBoolean());
    }

    @RepeatedTest(50) // the outcome depends on how far the session got
    void stopRightAfterTheStartEndsTheSession() throws IOException {
        // given
        configureFreePort();
        final Token token = new Token("?token=%s");

        // when
        engine.start(false, token);
        engine.cancel(false);

        // then
        verify(listener, timeout(TIMEOUT_MS)).onReady();
        verify(listener, never()).onIOError(any());
        assertDoesNotThrow(() -> new ServerSocket(portNumber).close(), "the port must be free again");

        // and the next session is not ignored
        clearInvocations(listener);
        engine.start(false, token);
        verify(listener, timeout(TIMEOUT_MS)).onStarting(eq(portNumber), anyBoolean());
    }

    @Test
    void ignoresASecondStartWhileRunning() throws IOException {
        // given
        configureFreePort();
        final Token token = new Token("?token=%s");
        engine.start(false, token);
        verify(listener, timeout(TIMEOUT_MS)).onStarting(eq(portNumber), anyBoolean());

        // when
        engine.start(false, token);

        // then
        verify(listener, after(300).times(1)).onStarting(anyInt(), anyBoolean());
        verify(listener, never()).onReady();
    }

    private void configureFreePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            portNumber = socket.getLocalPort();
        }
        engine.configure(new NetworkAssistantEngineConfiguration(portNumber, "", false, ""));
        // straight to listening, without token server and ICE
        NetworkEngine.isOwnPortAccessible.set(true);
    }

}
