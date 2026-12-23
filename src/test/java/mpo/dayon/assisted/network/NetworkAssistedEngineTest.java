package mpo.dayon.assisted.network;

import mpo.dayon.assisted.control.NetworkControlMessageHandler;
import mpo.dayon.common.network.Token;
import mpo.dayon.common.network.transport.SessionTransport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIf;

import java.awt.im.InputContext;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NetworkAssistedEngineTest {

    private NetworkAssistedEngine engine;
    private NetworkAssistedEngineListener listener;

    @BeforeEach
    void init() {
        engine = new NetworkAssistedEngine(null, null, null, null, null, null);
        listener = mock(NetworkAssistedEngineListener.class);
        engine.addListener(listener);
    }

    @AfterEach
    void tearDown() {
        engine.cancel();
        engine = null;
        listener = null;
    }

    static boolean isLocaleNull() {
        return InputContext.getInstance().getLocale() == null;
    }

    @Test
    void testConnect() {
        // given
        final NetworkAssistedEngineConfiguration configuration = new NetworkAssistedEngineConfiguration();
        engine.configure(configuration);

        // when
        engine.connect(new Token("?token=%s"), 4000);

        // then
        verify(listener).onConnecting(configuration.getServerName(), configuration.getServerPort());
    }

    @Test
    void testHostNotFound() {
        // given
        final NetworkAssistedEngineConfiguration configuration = new NetworkAssistedEngineConfiguration("snafu.foobar", 12345);
        engine.configure(configuration);

        // when
        engine.connect(new Token("?token=%s"), 200);

        // then
        verify(listener).onHostNotFound(configuration.getServerName());
    }

    @Test
    @DisabledIf("isLocaleNull")
    void testRefused() {
        // given
        final NetworkAssistedEngineConfiguration configuration = new NetworkAssistedEngineConfiguration("localhost", 12345);
        engine.configure(configuration);

        // when
        engine.connect(new Token("?token=%s"), 200);

        // then
        verify(listener).onRefused(configuration.getServerName(), configuration.getServerPort());
    }

    @Test
    void testReconfigure() {
        // given
        engine.configure(new NetworkAssistedEngineConfiguration());
        final NetworkAssistedEngineConfiguration newConfiguration = new NetworkAssistedEngineConfiguration("localhost", 9999);

        // when
        engine.reconfigure(newConfiguration);

        // then
        verify(listener).onReconfigured(newConfiguration);
    }

    @Test
    void testCancel() {
        // given

        // when
        engine.cancel();

        // then
        verify(listener).onDisconnecting();
    }

    @Test
    void testCancelReleasesPressedKeys() {
        // given
        final NetworkControlMessageHandler controlHandler = mock(NetworkControlMessageHandler.class);
        engine = new NetworkAssistedEngine(null, null, controlHandler, null, null, null);

        // when
        engine.cancel();

        // then
        verify(controlHandler).releaseAll();
    }

    @Test
    void aRevertedReconnectIsOnlyAcceptedFromTheSameAssistant() {
        // given
        final byte[] expected = {1, 2, 3};

        // when, then
        assertTrue(NetworkAssistedEngine.isRevertedPeer(expected, peerWithFingerprint(new byte[]{1, 2, 3})));
        // anyone else could take over the session
        assertFalse(NetworkAssistedEngine.isRevertedPeer(expected, peerWithFingerprint(new byte[]{4, 5, 6})));
        assertFalse(NetworkAssistedEngine.isRevertedPeer(expected, peerWithFingerprint(null)));
        // without a known assistant, nobody is accepted
        assertFalse(NetworkAssistedEngine.isRevertedPeer(null, peerWithFingerprint(new byte[]{1, 2, 3})));
        assertFalse(NetworkAssistedEngine.isRevertedPeer(null, peerWithFingerprint(null)));
    }

    private static SessionTransport peerWithFingerprint(byte[] fingerprint) {
        final SessionTransport peer = mock(SessionTransport.class);
        when(peer.getPeerCertificateFingerprint()).thenReturn(fingerprint);
        return peer;
    }

    @Test
    void retriesIceOnlyWithALegacyAssistant() {
        // given - published descriptions are base64 encoded
        final String sdp = "v=0\r\no=- 0 0 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\na=ice-ufrag:abcd\r\n";
        final String legacy = Base64.getEncoder().encodeToString(sdp.getBytes(StandardCharsets.UTF_8));
        final String datagram = Base64.getEncoder().encodeToString(
                (sdp + "a=x-dayon-transport:datagram\r\n").getBytes(StandardCharsets.UTF_8));

        // when, then - only a legacy assistant answers a new agent the same way as the first one
        assertTrue(NetworkAssistedEngine.isLegacyIceAssistant(legacy));
        // a datagram assistant only consumed our first description
        assertFalse(NetworkAssistedEngine.isLegacyIceAssistant(datagram));
        // nothing to retry against
        assertFalse(NetworkAssistedEngine.isLegacyIceAssistant(null));
        assertFalse(NetworkAssistedEngine.isLegacyIceAssistant("%%% not base64 %%%"));
    }
}
