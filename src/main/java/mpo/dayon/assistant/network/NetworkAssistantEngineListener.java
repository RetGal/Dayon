package mpo.dayon.assistant.network;

import java.io.IOException;

import mpo.dayon.common.event.Listener;
import mpo.dayon.common.network.transport.SessionTransport;

/**
 * Events which not every user interface shows are optional.
 */
public interface NetworkAssistantEngineListener extends Listener {
	void onReady();

	/**
	 * Should not block as called from the network receiving thread (!)
	 */
	void onStarting(int port, boolean isPortAccessible);

	/**
	 * Should not block as called from the network receiving thread (!)
	 */
	default void onConnecting() {
	}

	/**
	 * Should not block as called from the network receiving thread (!)
	 */
	boolean onAccepted(SessionTransport connection, boolean autoAccept);

	/**
	 * Should not block as called from the network receiving thread (!)
	 */
	void onConnected(SessionTransport connection, char osId, String inputLocale, int peerMajorVersion);

	/**
	 * Should not block as called from the network receiving thread (!)
	 */
	default void onByteReceived(int count) {
	}

	/**
	 * Should not block as called from the network receiving thread (!)
	 */
	default void onClipboardReceived() {
	}

	/**
	 * Should not block as called from the network receiving thread (!)
	 */
	default void onClipboardSent() {
	}

	/**
	 * Should not block as called from the network receiving thread (!)
	 */
	default void onResizeScreen(int width, int height) {
	}

	/**
	 * Should not block as called from the network receiving thread (!)
	 */
	default void onDisconnecting() {
	}

	default void onTerminating() {
	}

	void onIOError(IOException error);

	void onFingerprinted(String fingerprints);

	default void onReconfigured(NetworkAssistantEngineConfiguration configuration) {
	}

	default void onCheckingPeerStatus(boolean blink) {
	}

	default void onPeerIsAccessible(String address, int port, boolean isPeerAccessible) {
	}

	void onSessionInterrupted();
}
