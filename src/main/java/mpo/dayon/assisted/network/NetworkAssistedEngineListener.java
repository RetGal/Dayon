package mpo.dayon.assisted.network;

import mpo.dayon.common.event.Listener;
import mpo.dayon.common.network.transport.SessionTransport;

import java.io.IOException;

public interface NetworkAssistedEngineListener extends Listener {

	/**
	 * Should not block as called from the network receiving thread (!)
	 */
	void onConnecting(String serverName, int serverPort);

	/**
	 * Should not block as called from the network receiving thread (!)
	 */
	void onHostNotFound(String serverName);

	/**
	 * Should not block as called from the network receiving thread (!)
	 */
	void onConnectionTimeout(String serverName, int serverPort);

	/**
	 * Should not block as called from the network receiving thread (!)
	 */
	void onRefused(String serverName, int serverPort);

	/**
	 * Should not block as called from the network receiving thread (!)
	 */
	void onConnected(String fingerprints, boolean iceRevertedConnection, SessionTransport sessionTransport);

	/**
	 * Should not block as called from the network receiving thread (!)
	 */
	void onDisconnecting();

	/**
	 * Should not block as called from the network receiving thread (!)
	 */
	void onIOError(IOException error);

	void onReconfigured(NetworkAssistedEngineConfiguration configuration);

    void onPeerIsAccessible(boolean isPeerAccessible);

	void onAccepting(int port);

	void onIceConnecting();
}
