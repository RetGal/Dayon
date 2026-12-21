package mpo.dayon.assistant.network;

import com.dosse.upnp.UPnP;
import mpo.dayon.common.capture.CaptureEngineConfiguration;
import mpo.dayon.common.compressor.CompressorEngineConfiguration;
import mpo.dayon.common.concurrent.RunnableEx;
import mpo.dayon.common.configuration.ReConfigurable;
import mpo.dayon.common.event.Listeners;
import mpo.dayon.common.log.Log;
import mpo.dayon.common.network.ClipboardHandler;
import mpo.dayon.common.network.HttpUtilities;
import mpo.dayon.common.network.NetworkEngine;
import mpo.dayon.common.network.SdpUtils;
import mpo.dayon.common.network.Token;
import mpo.dayon.common.network.message.*;
import mpo.dayon.common.network.transport.SessionTransport;
import mpo.dayon.common.network.transport.TcpSessionTransport;
import mpo.dayon.common.security.CustomTrustManager;
import mpo.dayon.common.security.KeystorePreparation;
import mpo.dayon.common.version.Version;
import org.ice4j.ice.IceProcessingState;

import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLServerSocketFactory;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.sdp.SdpException;
import java.io.IOException;
import java.net.URLEncoder;
import java.security.KeyManagementException;
import java.security.NoSuchAlgorithmException;
import java.security.cert.CertificateEncodingException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static java.lang.String.format;
import static java.nio.charset.StandardCharsets.UTF_8;
import static mpo.dayon.common.utils.SystemUtilities.pause;
import static mpo.dayon.common.utils.SystemUtilities.safeClose;
import static mpo.dayon.common.version.Version.*;

public class NetworkAssistantEngine extends NetworkEngine implements ReConfigurable<NetworkAssistantEngineConfiguration> {

    public static final String PORT_PARAMS = "?port=%s&closed=%d&laddr=%s&v=1.5";
    public static final String TOKEN_PARAMS = "?token=%s&closed=%d&laddr=%s&v=1.5";

    private static final int SENDER_QUEUE_SIZE = 8;
    private static final int CONNECT_TIMEOUT_MS = 4000;
    private static final int CONNECT_GRACE_TIMEOUT_MS = 500;
    private static final long TOKEN_POLL_INTERVAL_MS = 4000L;
    private static final long REVERSE_CONNECT_RETRY_MS = 2000L;
    private static final long REVERSE_CONNECT_TIMEOUT_MS = 10_000L;

    private final NetworkCaptureMessageHandler captureMessageHandler;
    private final NetworkMouseLocationMessageHandler mouseMessageHandler;
    private final ClipboardHandler clipboard;
    private final Listeners<NetworkAssistantEngineListener> listeners = new Listeners<>();

    // guards sessionRunning, and the cancelling flag against sockets opened while being stopped
    private final Object sessionLock = new Object();
    private boolean sessionRunning;

    private NetworkAssistantEngineConfiguration configuration;
    private SSLServerSocketFactory sslServerSocketFactory;
    private SSLSocketFactory sslSocketFactory;
    private Token token;

    private boolean isReverseConnection;
    private boolean isIceConnection;
    private boolean isReconnecting;
    private volatile boolean hasRejectedReverseConnection = false;
    private volatile boolean localIceInfoPublished;
    private volatile long peerStatusRefreshDeadline = Long.MIN_VALUE;

    public NetworkAssistantEngine(NetworkCaptureMessageHandler captureMessageHandler, NetworkMouseLocationMessageHandler mouseMessageHandler, ClipboardHandler clipboard) {
        this.captureMessageHandler = captureMessageHandler;
        this.mouseMessageHandler = mouseMessageHandler;
        this.clipboard = clipboard;
        fireOnReady();
    }

    @Override
    public void configure(NetworkAssistantEngineConfiguration configuration) {
        this.configuration = configuration;
    }

    @Override
    public void reconfigure(NetworkAssistantEngineConfiguration configuration) {
        this.configuration = configuration;
        freeIceAgent();
        fireOnReconfigured(configuration);
    }

    public void addListener(NetworkAssistantEngineListener listener) {
        listeners.add(listener);
    }

    /**
     * Called from a GUI action => do not block the AWT thread (!)
     */
    public void start(boolean compatibilityMode, Token token) {
        synchronized (sessionLock) {
            if (sessionRunning) {
                Log.warn("Session is still running, ignoring start request");
                return;
            }
            sessionRunning = true;
        }
        this.token = token;

        receiver = new Thread(new RunnableEx() {
            @Override
            protected void doRun() throws NoSuchAlgorithmException, KeyManagementException {
                NetworkAssistantEngine.this.runSessionLoop(compatibilityMode);
            }
        }, "NetworkReceiver");
        receiver.start();
    }

    /**
     * Obtains a new token from the token server: blocking (!)
     */
    public void requestToken(Token token, String tokenServerUrl, String publicIp, String activeIp, boolean compatibilityMode)
            throws IOException, InterruptedException {
        if (!compatibilityMode && publicIp != null && (publicIp.equals(activeIp) || activeIp == null)) {
            boolean closed = !selfTest(publicIp, configuration.getPort());
            String iceInfo = null;
            if (closed) {
                initIceAgent();
                iceInfo = getLocalSdpDesc();
            }
            Log.debug("Port is " + (closed ? "closed" : "open"));
            getToken(token, tokenServerUrl, closed, publicIp, activeIp, iceInfo);
            if (iceInfo != null) {
                markLocalIceInfoPublished();
            }
        } else {
            Log.debug("Assuming port is open");
            isOwnPortAccessible.set(true);
            getToken(token, tokenServerUrl, false, publicIp, activeIp, null);
        }
    }

    private void getToken(Token token, String tokenServerUrl, boolean closed, String publicIp, String activeAddress, String iceInfo)
            throws IOException, InterruptedException {
        String query = format(tokenServerUrl, configuration.getPort(), closed ? 1 : 0, nullToZeroStr(getLocalAddress()));
        if (activeAddress != null && !activeAddress.equals(publicIp)) {
            query += "&addr=" + activeAddress;
        }
        query = appendIceParam(query, iceInfo);
        Log.debug("Requesting token using: " + query);
        final HttpUtilities.Response response = httpGet(query, Duration.ofSeconds(5));
        if (response.statusCode() != 200) {
            throw new IOException("Failed to obtain token, status code: " + response.statusCode());
        }
        token.setTokenString(limit(response.body()));
    }

    private static String limit(String string) {
        return string == null ? null : string.substring(0, Math.min(string.trim().length(), 10));
    }

    /**
     * Called from a GUI action => do not block the AWT thread (!)
     */
    public void cancel(boolean exit) {
        Log.info("Cancelling the network assistant engine...");
        if (sender != null && configuration.isTerminablePeer()) {
            sender.sendGoodbye();
            pause(100L);
        }
        // called as preExitAction - cleanup
        if (exit) {
            Log.debug("Assistant pre-exit - cleaning up UPnP port: " + configuration.getPort());
            UPnP.closePortTCP(configuration.getPort());
        }
        synchronized (sessionLock) {
            // reset at the end of the session: without one, all later sessions would be cancelled
            if (sessionRunning) {
                cancelling.set(true);
            }
        }
        safeClose(server, connection, fileConnection);
        fireOnDisconnecting();
    }

    private void runSessionLoop(boolean compatibilityMode) throws NoSuchAlgorithmException, KeyManagementException {
        clearPeerIdentityForReconnect();
        try {
            boolean reconnecting = false;
            do {
                reconnecting = runSession(compatibilityMode, reconnecting);
            } while (reconnecting);
        } catch (ClassNotFoundException e) {
            handleIOException(new IOException("Malformed network message", e));
        } finally {
            closeConnections();
            freeIceAgent();
            synchronized (sessionLock) {
                sessionRunning = false;
                cancelling.set(false);
            }
            fireOnReady();
        }
    }

    /**
     * Runs a single session.
     *
     * @return true if the session was interrupted and another reconnect attempt should be made
     */
    private boolean runSession(boolean compatibilityMode, boolean reconnecting)
            throws NoSuchAlgorithmException, KeyManagementException, ClassNotFoundException {
        in = null;
        connection = null;
        fileConnection = null;
        isReconnecting = reconnecting;
        isReverseConnection = false;
        isIceConnection = false;

        try {
            prepareConnection(compatibilityMode);
            prepareFileConnection();
            rememberMainPeerIdentity();
            failIfCancelled();
            startFileReceiver();
            initSender(SENDER_QUEUE_SIZE);
            createInputStream();

            if (!acceptReverseConnection()) {
                return false;
            }
            if (!receiveMessages(reconnecting)) {
                return false;
            }

            Log.warn("Session was interrupted - allow reconnect");
            rememberPeerIdentityForReconnect();
            fireOnSessionInterrupted();
            closeConnections(false);
            return !cancelling.get();
        } catch (IOException e) {
            handleIOException(e);
            return false;
        } catch (CertificateEncodingException e) {
            Log.error(e.getMessage());
            return false;
        }
    }

    /**
     * @return false if the reverse connection was rejected and the session must not continue
     */
    private boolean acceptReverseConnection() throws CertificateEncodingException, NoSuchAlgorithmException, IOException {
        if (!isReverseConnection && !isIceConnection) {
            return true;
        }
        if (hasRejectedReverseConnection) {
            Log.debug("Reverse connection rejected by user");
            hasRejectedReverseConnection = false;
            cancelling.set(true);
            return false;
        }
        fireOnFingerprinted(getFingerprints());
        return true;
    }

    /**
     * @return true if the session was interrupted after the peer was introduced and a reconnect should be attempted
     */
    private boolean receiveMessages(boolean introduced) throws ClassNotFoundException, IOException {
        boolean peerIntroduced = introduced;
        try {
            while (true) {
                NetworkMessage.unmarshallMagicNumber(in); // blocking read (!)
                NetworkMessageType type = NetworkMessage.unmarshallEnum(in, NetworkMessageType.class);
                Log.debug("Received %s", type::name);

                if (peerIntroduced) {
                    if (!handleEstablishedMessage(type)) {
                        return false;
                    }
                } else {
                    peerIntroduced = handleHandshakeMessage(type);
                }
            }
        } catch (IOException e) {
            if (peerIntroduced && !cancelling.get()) {
                return true;
            }
            throw e;
        }
    }

    private void prepareConnection(boolean compatibilityMode)
            throws NoSuchAlgorithmException, IOException, KeyManagementException, CertificateEncodingException {
        KeystorePreparation.await();
        failIfCancelled();
        fireOnStarting(configuration.getPort(), isOwnPortAccessible.get());

        if (Boolean.FALSE.equals(isOwnPortAccessible.get())) {
            if (compatibilityMode || token.getTokenString() == null) {
                Log.warn("Port not accessible from the outside, starting as server anyway");
                fireOnPeerIsAccessible(null, configuration.getPort(), false);
            } else {
                // an ICE agent is single-use: a previous session requires a new agent and SDP
                final String previousIceInfo = consumedPeerIceInfo;
                prepareIceAgentForSession();
                // a legacy assisted may connect before we see its status; the backlog keeps it
                listenEarly(compatibilityMode);
                failIfCancelled();
                final boolean reversed = tryReverseConnection(previousIceInfo);
                failIfCancelled();
                if (reversed || (isDatagramSessionPossible(previousIceInfo) && tryIceSession(compatibilityMode))) {
                    closeServerIfBound();
                    return;
                }
            }
        }

        failIfCancelled();
        startAsServer(compatibilityMode);
    }

    /**
     * To be called after opening a socket: cancel only closes those already known. Due to the common lock,
     * either cancel sees the new socket or this method sees the cancellation.
     */
    private void failIfCancelled() throws IOException {
        synchronized (sessionLock) {
            if (cancelling.get()) {
                throw new IOException("Cancelled");
            }
        }
    }

    private void listenEarly(boolean compatibilityMode) throws NoSuchAlgorithmException, KeyManagementException {
        try {
            listen(compatibilityMode);
        } catch (IOException e) {
            // not fatal yet: the ICE or reverse connection may not need the TCP server
            Log.warn("Could not listen on port " + configuration.getPort() + ": " + e.getMessage());
        }
    }

    /**
     * Replaces a finished (single-use) ICE agent and publishes the current SDP to the RVS.
     */
    private void prepareIceAgentForSession() throws IOException {
        if (!isIceAgentReusable()) {
            freeIceAgent();
            initIceAgent();
            // the peer data of the previous session does not match the new agent
            token.updateToken(null, 0, null, null, 0, null);
            localIceInfoPublished = false;
        }
        // a reused agent keeps its description; only an initial publish that never happened is repeated
        if (!localIceInfoPublished) {
            publishLocalIceInfo();
        }
    }

    private void publishLocalIceInfo() throws IOException {
        final String sdp = getLocalSdpDesc();
        if (sdp == null) {
            Log.warn("Could not create the local ICE description");
            return;
        }
        try {
            obtainPeerAddressAndStatus(tokenServerUrl() + token.getQueryParams(), true, sdp);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while publishing the ICE description", e);
        }
        localIceInfoPublished = true;
    }

    /**
     * Tries to let the assisted connect to us instead of waiting for its incoming connection.
     *
     * @return true if the reverse connection was established
     */
    private boolean tryReverseConnection(String previousIceInfo) throws NoSuchAlgorithmException, IOException, KeyManagementException {
        fireOnCheckingPeerStatus(true);
        queryPeerStatus(previousIceInfo);
        fireOnCheckingPeerStatus(false);
        isReverseConnection = connectToAssistedIfPossible();
        return isReverseConnection;
    }

    private boolean connectToAssistedIfPossible() throws NoSuchAlgorithmException, IOException, KeyManagementException {
        if (!Boolean.TRUE.equals(token.isPeerAccessible())) {
            fireOnPeerIsAccessible(token.getPeerAddress(), configuration.getPort(), false);
            Log.warn("Assisted not accessible, starting as server");
            return false;
        }

        int peerPort = token.getPeerPort();
        fireOnPeerIsAccessible(token.getPeerAddress(), peerPort, true);
        Log.info("Trying to connect to the assisted");
        sslSocketFactory = CustomTrustManager.initSslContext(false).getSocketFactory();

        // with ICE, give up eventually: a restarted assisted may only be reachable that way
        final boolean iceAvailable = token.getIceInfo() != null;
        final long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(REVERSE_CONNECT_TIMEOUT_MS);
        while (!connectToAssisted(token.getPeerAddress(), peerPort) && !cancelling.get()
                && (!iceAvailable || System.nanoTime() < deadline)) {
            pause(REVERSE_CONNECT_RETRY_MS);
        }
        if (connection == null || !connection.isConnected()) {
            Log.warn("Unable to connect to the assisted");
            return false;
        }
        if (isUnexpectedReconnectPeer()) {
            throw new IOException("Reconnect aborted: peer certificate does not match the interrupted session");
        }

        hasRejectedReverseConnection = !fireOnAccepted(connection, isAutoAcceptingReconnect());
        Log.info("Connected to the assisted");
        return true;
    }

    /**
     * False for a legacy assisted (no datagram transport) or an already used description.
     */
    private boolean isDatagramSessionPossible(String previousIceInfo) {
        final String iceInfo = token.getIceInfo();
        if (iceInfo == null || iceInfo.equals(previousIceInfo)) {
            return false;
        }
        try {
            if (SdpUtils.supportsDatagramTransport(decodeSdp(iceInfo))) {
                return true;
            }
        } catch (IOException e) {
            Log.warn(e.getMessage());
        }
        Log.info("Assisted does not support the ICE datagram transport, starting as server");
        return false;
    }

    private boolean tryIceSession(boolean compatibilityMode)
            throws NoSuchAlgorithmException, IOException, CertificateEncodingException {
        try {
            startIceSession(compatibilityMode);
            return true;
        } catch (IOException e) {
            if (cancelling.get() || e instanceof ReconnectPeerMismatchException) {
                // as with TCP, a foreign peer aborts the reconnect
                throw e;
            }
            Log.warn("ICE session failed, starting as server: " + e.getMessage());
            safeClose(connection);
            connection = null;
            isIceConnection = false;
            freeIceAgent();
            return false;
        }
    }

    private void startIceSession(boolean compatibilityMode)
            throws NoSuchAlgorithmException, IOException, CertificateEncodingException {
        Log.info("Starting ICE session");
        consumedPeerIceInfo = token.getIceInfo();
        final String remoteSdp = decodeSdp(consumedPeerIceInfo);
        final CountDownLatch latch = new CountDownLatch(1);
        iceAgent.addStateChangeListener(evt -> {
            final IceProcessingState state = (IceProcessingState) evt.getNewValue();
            Log.debug("Assistant ICE state changed: " + state);
            if (state == IceProcessingState.COMPLETED || state == IceProcessingState.FAILED || state == IceProcessingState.TERMINATED) {
                latch.countDown();
            }
        });
        try {
            SdpUtils.parseSDP(iceAgent, remoteSdp);
        } catch (SdpException e) {
            throw new IOException("Could not parse the assisted ICE information", e);
        }
        iceAgent.startConnectivityEstablishment();

        awaitIceProcessing(latch, ICE_TIMEOUT_MS, cancelling::get);
        if (cancelling.get()) {
            throw new IOException("Cancelled");
        }
        if (!iceAgent.getState().isEstablished()) {
            throw new IOException("ICE connection failed");
        }

        connection = openIceSession(compatibilityMode, false);
        if (isUnexpectedReconnectPeer()) {
            Log.warn(format("Rejecting ICE reconnect from %s: peer certificate does not match the interrupted session",
                    connection.getRemoteHostAddress()));
            throw new ReconnectPeerMismatchException();
        }
        isIceConnection = true;
        fireOnFingerprinted(getFingerprints());
        hasRejectedReverseConnection = !fireOnAccepted(connection, isAutoAcceptingReconnect());
        Log.info("Connected to the assisted via ICE");
    }

    private void queryPeerStatus(String previousIceInfo) {
        final String tokenServerUrl = tokenServerUrl() + token.getQueryParams();
        try {
            Log.info("Trying to obtain the assisted address");
            new PeerStatusPoll(tokenServerUrl, previousIceInfo).run();
        } catch (IOException | InterruptedException ex) {
            handlePeerStatusQueryError(ex);
        }
    }

    private void handlePeerStatusQueryError(Exception ex) {
        Log.warn("Unable to query the token server " + token.getTokenString());
        fireOnCheckingPeerStatus(false);
        if (ex instanceof InterruptedException) {
            Thread.currentThread().interrupt();
        }
    }

    private final class PeerStatusPoll {
        private final String tokenServerUrl;
        private final String previousIceInfo;
        private final long iceDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ICE_INFO_WAIT_MS);
        private long portDeadline;

        private PeerStatusPoll(String tokenServerUrl, String previousIceInfo) {
            this.tokenServerUrl = tokenServerUrl;
            this.previousIceInfo = previousIceInfo;
        }

        private void run() throws IOException, InterruptedException {
            while (!cancelling.get()) {
                if (needsPeerStatusRefresh(previousIceInfo)) {
                    obtainPeerAddressAndStatus(tokenServerUrl, !Boolean.TRUE.equals(isOwnPortAccessible.get()), null);
                }
                if (!pollPeerStatus()) {
                    return;
                }
            }
        }

        private boolean needsPeerStatusRefresh(String previousIceInfo) {
            // a publish or query just refreshed the peer data; give the peer time to publish a new description
            if (System.nanoTime() < peerStatusRefreshDeadline) {
                return false;
            }
            if (token.getPeerAddress() == null || token.getPeerPort() == 0) {
                return true;
            }
            // a description of the previous session belongs to a dead agent: wait for a new one
            final String iceInfo = getIceInfo();
            return iceInfo != null && iceInfo.equals(previousIceInfo);
        }

        private boolean pollPeerStatus() {
            if (token.getPeerAddress() == null) {
                pause(TOKEN_POLL_INTERVAL_MS);
                return true;
            }
            if (token.getPeerPort() == 0) {
                // token only resolved so far; bounded wait, a direct-connecting assisted never reports more
                portDeadline = startDeadline(portDeadline);
                return waitUntil(portDeadline);
            }
            final String iceInfo = getIceInfo();
            if (iceInfo == null) {
                return false;
            }
            if (isStale(previousIceInfo, iceInfo, iceDeadline)) {
                pause(ICE_INFO_POLL_INTERVAL_MS);
                return true;
            }
            return false;
        }

        private String getIceInfo() {
            if (iceAgent == null || Boolean.TRUE.equals(token.isPeerAccessible())) {
                return null;
            }
            // if token has no iceInfo the peer is a legacy assisted, which expects our TCP server
            return token.getIceInfo();
        }
    }

    private static long startDeadline(long deadline) {
        return deadline == 0L
                ? System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ICE_INFO_WAIT_MS)
                : deadline;
    }

    private static boolean waitUntil(long deadline) {
        if (System.nanoTime() < deadline) {
            pause(ICE_INFO_POLL_INTERVAL_MS);
            return true;
        }
        return false;
    }

    private static boolean isStale(String previousIceInfo, String iceInfo, long iceDeadline) {
        // the previous description belongs to a dead agent; bounded so an unchanged valid one is still used
        return iceInfo.equals(previousIceInfo) && System.nanoTime() < iceDeadline;
    }

    private void markPeerStatusRefreshed() {
        peerStatusRefreshDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ICE_INFO_POLL_INTERVAL_MS);
    }

    private boolean connectToAssisted(String peerAddress, int peerPort) {
        Log.debug("Assisted address is " + peerAddress);
        try {
            // grace period of 500 millis for the assisted to accept the connection
            connection = TcpSessionTransport.connect(sslSocketFactory, peerAddress, peerPort, CONNECT_TIMEOUT_MS, CONNECT_GRACE_TIMEOUT_MS);
            return true;
        } catch (IOException e) {
            Log.warn("Unable to connect to the assisted");
            return false;
        }
    }

    private void obtainPeerAddressAndStatus(String tokenServerUrl, boolean closed, String iceInfo)
            throws IOException, InterruptedException {
        final String query = appendIceParam(format(tokenServerUrl, URLEncoder.encode(token.getTokenString(), UTF_8),
                closed ? 1 : 0, nullToZeroStr(getLocalAddress())), iceInfo);
        Log.debug("Querying token server " + query);
        final String body = httpGet(query, Duration.ofSeconds(4L)).body().trim();
        markPeerStatusRefreshed();
        Log.debug("Got %s", () -> body);
        String[] parts = body.split("\\*");
        Log.debug("Length " + parts.length);
        if (!isProcessableResponse(parts)) {
            return;
        }
        String iceResponse = parts.length > 5 ? parts[5] : null;
        // 0 assisted addr, 1 assisted port, 2 assisted local addr, 3 assisted open (1 = open), 4 our local port, 5 assisted ice
        token.updateToken(parts[0], Integer.parseInt(parts[1]), parts[2], !"0".equals(parts[3]), Integer.parseInt(parts[4]), iceResponse);
    }

    // ignore incomplete responses and those with unknown open status "-1"
    private static boolean isProcessableResponse(String[] parts) {
        return parts.length > 4
                && !parts[1].isEmpty()
                && !parts[4].isEmpty()
                && !parts[3].isEmpty()
                && !parts[3].equals("-1");
    }

    // opened on the session thread, so that cancel and the session cleanup always know the socket
    private void prepareFileConnection() throws IOException {
        if (isReverseConnection) {
            // before anything triggers the TLS handshake: the assisted only responds once it has accepted both connections
            fileConnection = connection.openFileChannel();
        } else if (!isIceConnection) {
            server = (SSLServerSocket) sslServerSocketFactory.createServerSocket(configuration.getPort());
            server.setNeedClientAuth(true);
        }
    }

    private void startFileReceiver() {
        final SessionTransport mainConnection = connection;
        final SessionTransport reverseFileConnection = fileConnection;
        final SSLServerSocket fileServer = server;
        fileReceiver = new Thread(new RunnableEx() {
            @Override
            protected void doRun() {
                receiveClipboardFiles(mainConnection, reverseFileConnection, fileServer);
            }
        }, "FileReceiver");
        fileReceiver.start();
    }

    private void receiveClipboardFiles(SessionTransport mainConnection, SessionTransport reverseFileConnection, SSLServerSocket fileServer) {
        fileIn = null;
        Log.info(format("Dayon! file server [port:%d]", configuration.getPort()));
        try {
            final SessionTransport candidate = reverseFileConnection != null
                    ? reverseFileConnection
                    : establishFileConnection(mainConnection, fileServer);
            if (fileReceiver != Thread.currentThread() || !isFileConnectionBound(candidate)) {
                Log.warn("Rejecting file connection: it is not bound to the main session");
                safeClose(candidate);
                return;
            }
            fileConnection = candidate;
            initFileSender();
            createFileInputStream();
            handleIncomingClipboardFiles(fileIn, clipboard);
        } catch (IOException ex) {
            // only wakes up the network receiver, which is the only one to clean up the session
            Log.debug("File receiver stopped: " + ex.getMessage());
            safeClose(mainConnection);
        }
    }

    private SessionTransport establishFileConnection(SessionTransport mainConnection, SSLServerSocket fileServer) throws IOException {
        if (isIceConnection) {
            return mainConnection.openFileChannel();
        }
        try (fileServer) {
            return TcpSessionTransport.of((SSLSocket) fileServer.accept());
        }
    }

    private boolean handleEstablishedMessage(NetworkMessageType type) throws IOException, ClassNotFoundException {
        try {
            switch (type) {
                case CAPTURE:
                    final NetworkCaptureMessage capture = NetworkCaptureMessage.unmarshall(in);
                    fireOnMessageReceived(capture);
                    captureMessageHandler.handleCapture(capture);
                    return true;
                case MOUSE_LOCATION:
                    final NetworkMouseLocationMessage mouse = NetworkMouseLocationMessage.unmarshall(in);
                    fireOnMessageReceived(mouse);
                    mouseMessageHandler.handleLocation(mouse);
                    return true;
                case CLIPBOARD_TEXT:
                    final NetworkClipboardTextMessage clipboardText = NetworkClipboardTextMessage.unmarshall(in);
                    fireOnMessageReceived(clipboardText);
                    setClipboardContents(clipboardText.getText(), clipboard);
                    fireOnClipboardReceived();
                    return true;
                case CLIPBOARD_GRAPHIC:
                    final NetworkClipboardGraphicMessage clipboardGraphic = NetworkClipboardGraphicMessage.unmarshall(in);
                    fireOnMessageReceived(clipboardGraphic);
                    if (clipboardGraphic.getGraphic() != null) {
                        setClipboardContents(clipboardGraphic.getGraphic(), clipboard);
                    }
                    fireOnClipboardReceived();
                    return true;
                case PING:
                    fireOnClipboardSent();
                    return true;
                case RESIZE:
                    final NetworkResizeScreenMessage resize = NetworkResizeScreenMessage.unmarshall(in);
                    fireOnMessageReceived(resize);
                    fireOnResizeScreen(resize.getWidth(), resize.getHeight());
                    return true;
                case GOODBYE:
                    fireOnTerminating();
                    return false;
                case HEARTBEAT:
                    return true;
                case HELLO:
                    fireOnConnected(connection, receiveHello());
                    return true;
                default:
                    throw new IOException(format(UNSUPPORTED_TYPE, type));
            }
        } catch (RuntimeException ex) {
            // malformed input must end this session, not the process
            throw new IOException("Malformed network message", ex);
        }
    }

    private boolean handleHandshakeMessage(NetworkMessageType type) throws IOException {
        try {
            switch (type) {
                case HELLO:
                    fireOnConnected(connection, receiveHello());
                    return true;
                case PING:
                case CAPTURE:
                case MOUSE_LOCATION:
                case CLIPBOARD_TEXT:
                case CLIPBOARD_GRAPHIC:
                case CLIPBOARD_FILES:
                case GOODBYE:
                    return false;
                default:
                    throw new IOException(format(UNSUPPORTED_TYPE, type));
            }
        } catch (RuntimeException ex) {
            // malformed input must end this session, not the process
            throw new IOException("Malformed network message", ex);
        }
    }

    private NetworkHelloMessage receiveHello() throws IOException {
        final NetworkHelloMessage hello = NetworkHelloMessage.unmarshall(in);
        fireOnMessageReceived(hello);
        if (!isCompatibleVersion(hello.getMajor(), hello.getMinor(), Version.get())) {
            Log.error(format("Incompatible assisted version: %d.%d", hello.getMajor(), hello.getMinor()));
            throw new IOException("version.wrong");
        }
        configuration.setMonochromePeer(!isColoredVersion(hello.getMajor()));
        configuration.setTerminablePeer(isTerminable(hello.getMajor()));
        if (isHeartbeating(hello.getMajor())) {
            connection.setReadTimeout(HEARTBEAT_TIMEOUT_MS);
            sender.startHeartbeat(HEARTBEAT_INTERVAL_MS);
        }
        return hello;
    }

    private void fireOnMessageReceived(NetworkMessage message) {
        fireOnByteReceived(1 + message.getWireSize()); // +1 : magic number (byte)
    }

    /**
     * Might be blocking if the sender queue is full (!)
     */
    public void sendCaptureConfiguration(CaptureEngineConfiguration configuration) {
        if (sender != null) {
            sender.sendCaptureConfiguration(configuration, this.configuration.isMonochromePeer());
        }
    }

    /**
     * Might be blocking if the sender queue is full (!)
     */
    public void sendCompressorConfiguration(CompressorEngineConfiguration configuration) {
        if (sender != null) {
            sender.sendCompressorConfiguration(configuration);
        }
    }

    /**
     * Might be blocking if the sender queue is full (!)
     */
    public void sendMouseControl(NetworkMouseControlMessage message) {
        if (sender != null) {
            sender.sendMouseControl(message);
        }
    }

    /**
     * Might be blocking if the sender queue is full (!)
     */
    public void sendKeyControl(NetworkKeyControlMessage message) {
        if (sender != null) {
            sender.sendKeyControl(message);
        }
    }

    /**
     * Might be blocking if the sender queue is full (!)
     */
    public void sendRemoteClipboardRequest() {
        if (sender != null) {
            sender.sendRemoteClipboardRequest();
        }
    }

    /**
     * Might be blocking if the sender queue is full (!)
     */
    public void sendScreenshotRequest() {
        if (sender != null) {
            sender.sendScreenshotRequest();
        }
    }

    private void startAsServer(boolean compatibilityMode)
            throws NoSuchAlgorithmException, IOException, KeyManagementException, CertificateEncodingException {
        Log.info(format("Dayon! server [port:%d]", configuration.getPort()));
        if (compatibilityMode) {
            Log.warn("Compatibility mode enabled, using legacy certificate");
        }

        listen(compatibilityMode);
        failIfCancelled();
        acceptAssistedConnection();
        if (connection == null) {
            throw new IOException("Reconnect aborted: no matching peer");
        }
        fireOnFingerprinted(getFingerprints());
        closeServerIfBound();
    }

    /**
     * Binds the TCP server socket unless already listening; early connections wait in the backlog.
     */
    private void listen(boolean compatibilityMode) throws NoSuchAlgorithmException, KeyManagementException, IOException {
        if (server != null && server.isBound() && !server.isClosed()) {
            return;
        }
        sslServerSocketFactory = CustomTrustManager.initSslContext(compatibilityMode).getServerSocketFactory();
        server = (SSLServerSocket) sslServerSocketFactory.createServerSocket(configuration.getPort());
        server.setNeedClientAuth(true);
    }

    private void closeServerIfBound() {
        if (server != null && server.isBound()) {
            safeClose(server);
        }
        server = null;
    }

    private void acceptAssistedConnection() throws IOException {
        Log.info("Waiting for the assisted to connect...");
        boolean accepted;
        do {
            if (connection != null && connection.isConnected()) {
                safeClose(connection); // we might have refused the accepted connection (!)
            }
            connection = TcpSessionTransport.of((SSLSocket) server.accept());
            fireOnConnecting();
            if (!connection.getSslSession().isValid()) {
                fireOnFingerprinted(null);
                throw new IOException("Certificate error, try enabling compatibility mode!");
            }
            if (isUnexpectedReconnectPeer()) {
                Log.warn(format("Rejecting reconnect from %s: peer certificate does not match the interrupted session",
                        connection.getRemoteHostAddress()));
                safeClose(connection);
                connection = null;
                accepted = false;
            } else {
                Log.info(format("Incoming connection from %s", connection.getRemoteHostAddress()));
                accepted = fireOnAccepted(connection, isAutoAcceptingReconnect());
            }
        } while (!accepted && !cancelling.get());
    }

    private boolean isUnexpectedReconnectPeer() {
        return isReconnecting && hasPeerIdentityForReconnect() && !isExpectedReconnectPeer(connection);
    }

    private boolean isAutoAcceptingReconnect() {
        return configuration.isAutoAccept() || (isReconnecting && hasPeerIdentityForReconnect());
    }

    /**
     * The local description was already published together with the token request,
     * which therefore also counts as the last RVS contact.
     */
    private void markLocalIceInfoPublished() {
        localIceInfoPublished = true;
        markPeerStatusRefreshed();
    }

    public void initIceAgent() throws IOException {
        // a started agent cannot run connectivity establishment again
        if (isIceAgentStarted()) {
            freeIceAgent();
        }
        initializeIceAgent(false);
        final int port = configuration.getPort();
        createMediaStream(port, port - 1, port + 2);
    }

    private void fireOnReady() {
        listeners.getListeners().forEach(NetworkAssistantEngineListener::onReady);
    }

    private void fireOnStarting(int port, boolean isOwnPortAccessible) {
        listeners.getListeners().forEach(listener -> listener.onStarting(port, isOwnPortAccessible));
    }

    private void fireOnPeerIsAccessible(String address, int port, boolean isPeerAccessible) {
        listeners.getListeners().forEach(listener -> listener.onPeerIsAccessible(address, port, isPeerAccessible));
    }

    private void fireOnCheckingPeerStatus(boolean blink) {
        listeners.getListeners().forEach(listener -> listener.onCheckingPeerStatus(blink));
    }

    private void fireOnConnecting() {
        listeners.getListeners().forEach(NetworkAssistantEngineListener::onConnecting);
    }

    private boolean fireOnAccepted(SessionTransport connection, boolean autoAccept) {
        return listeners.getListeners().stream().allMatch(listener -> listener.onAccepted(connection, autoAccept));
    }

    private void fireOnConnected(SessionTransport connection, NetworkHelloMessage hello) {
        listeners.getListeners().forEach(listener -> listener.onConnected(connection, hello.getOsId(), hello.getInputLocale(), hello.getMajor()));
    }

    private void fireOnByteReceived(int count) {
        listeners.getListeners().forEach(listener -> listener.onByteReceived(count));
    }

    @Override
    protected void fireOnClipboardReceived() {
        listeners.getListeners().forEach(NetworkAssistantEngineListener::onClipboardReceived);
    }

    private void fireOnClipboardSent() {
        listeners.getListeners().forEach(NetworkAssistantEngineListener::onClipboardSent);
    }

    private void fireOnResizeScreen(int width, int height) {
        listeners.getListeners().forEach(listener -> listener.onResizeScreen(width, height));
    }

    private void fireOnDisconnecting() {
        listeners.getListeners().forEach(NetworkAssistantEngineListener::onDisconnecting);
    }

    private void fireOnTerminating() {
        listeners.getListeners().forEach(NetworkAssistantEngineListener::onTerminating);
    }

    @Override
    protected void fireOnIOError(IOException error) {
        listeners.getListeners().forEach(listener -> listener.onIOError(error));
    }

    private void fireOnFingerprinted(String fingerprints) {
        listeners.getListeners().forEach(listener -> listener.onFingerprinted(fingerprints));
    }

    private void fireOnReconfigured(NetworkAssistantEngineConfiguration configuration) {
        listeners.getListeners().forEach(listener -> listener.onReconfigured(configuration));
    }

    private void fireOnSessionInterrupted() {
        listeners.getListeners().forEach(NetworkAssistantEngineListener::onSessionInterrupted);
    }

    private static final class ReconnectPeerMismatchException extends IOException {
        private static final long serialVersionUID = 1L;

        ReconnectPeerMismatchException() {
            super("Reconnect aborted: peer certificate does not match the interrupted session");
        }
    }

}
