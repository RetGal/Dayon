package mpo.dayon.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import com.dosse.upnp.UPnP;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import mpo.dayon.assistant.control.ControlEngine;
import mpo.dayon.assistant.decompressor.DeCompressorEngine;
import mpo.dayon.assistant.network.NetworkAssistantEngine;
import mpo.dayon.assistant.network.NetworkAssistantEngineConfiguration;
import mpo.dayon.assistant.network.NetworkAssistantEngineListener;
import mpo.dayon.common.capture.CaptureEngineConfiguration;
import mpo.dayon.common.compressor.CompressorEngineConfiguration;
import mpo.dayon.common.error.ErrorHandler;
import mpo.dayon.common.log.Log;
import mpo.dayon.common.network.Token;
import mpo.dayon.common.network.transport.SessionTransport;
import mpo.dayon.common.security.KeystorePreparation;

import static mpo.dayon.common.babylon.Babylon.translate;
import static mpo.dayon.common.configuration.Configuration.DEFAULT_TOKEN_SERVER_URL;

/**
 * Android counterpart of the desktop Assistant: owns the engines and the state of the session. In the foreground
 * from the start until the end of a session, which therefore survives the activity being in the background or recreated.
 * Unless stated otherwise, to be used on the main thread only.
 */
public class SessionService extends Service {
    enum State {
        IDLE,
        // up to the (re)connection of the assisted
        STARTING,
        CONNECTED
    }

    class LocalBinder extends Binder {
        SessionService getService() {
            return SessionService.this;
        }
    }

    // instead of the one of the desktop
    private static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Mobile Safari/537.36";
    private static final String ACTION_STOP = "mpo.dayon.android.STOP";
    private static final String CHANNEL_ID = "session";
    private static final int NOTIFICATION_ID = 1;

    private final IBinder binder = new LocalBinder();
    private final Handler mainThread = new Handler(Looper.getMainLooper());
    // network calls are not allowed on the main thread
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final RemoteScreen screen = new RemoteScreen();
    private final Token token = new Token(NetworkAssistantEngine.TOKEN_PARAMS);

    private NetworkAssistantEngineConfiguration networkConfiguration;
    private NetworkAssistantEngine networkEngine;
    private DeCompressorEngine decompressor;
    private ControlEngine controlEngine;
    private AndroidClipboardHandler clipboard;
    private PowerManager.WakeLock wakeLock;

    private Runnable changeListener;
    private State state = State.IDLE;
    private String statusMessage;
    private String error;
    private String tokenString = "";
    private String fingerprints;
    private int windowsKeyCode = KeyMapping.VK_WINDOWS;

    // shared with the worker and the network receiving thread
    private volatile boolean stopRequested;
    private volatile boolean engineRunning;

    @Override
    public void onCreate() {
        super.onCreate();
        // what the desktop Runner sets up before starting the assistant
        System.setProperty("dayon.application.name", "dayon_assistant");
        System.setProperty("dayon.user.agent", USER_AGENT);
        final File appHomeDir = getFilesDir();
        System.setProperty("dayon.home", appHomeDir.getAbsolutePath());
        // the engine waits for it before accepting connections
        KeystorePreparation.start(() -> KeystoreFactory.prepare(appHomeDir));
        // needs java.net.http (missing on Android) and is pointless on a phone
        System.setProperty("ice4j.harvest.mapping.aws.enabled", "false");
        ErrorHandler.attach(this);

        statusMessage = translate("ready");
        clipboard = new AndroidClipboardHandler(this);
        decompressor = new DeCompressorEngine((capture, cacheHits, compressionRatio) -> screen.update(capture));
        decompressor.start(8);
        networkEngine = new NetworkAssistantEngine(decompressor, mouse -> screen.setMouseLocation(mouse.getX(), mouse.getY()), clipboard);
        final NetworkAssistantEngineConfiguration preferences = new NetworkAssistantEngineConfiguration();
        // no dialog to accept incoming connections
        networkConfiguration = new NetworkAssistantEngineConfiguration(preferences.getPort(), preferences.getTokenServerUrl(), true, preferences.getIceTurnServers());
        applyTokenServer();
        networkEngine.configure(networkConfiguration);
        networkEngine.addListener(new Listener());
        controlEngine = new ControlEngine(networkEngine);

        wakeLock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dayon:session");
        final NotificationChannel channel = new NotificationChannel(CHANNEL_ID, translate("session"), NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stop();
        }
        if (state == State.IDLE) {
            // e.g. the session ended in the meantime
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    /**
     * Swiped away from the recent apps
     */
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        stop();
    }

    @Override
    public void onDestroy() {
        if (state == State.IDLE) {
            decompressor.stop();
            controlEngine.stop();
            // still completes what is pending
            worker.shutdown();
        } else {
            stop();
        }
        super.onDestroy();
    }

    /**
     * To be called by the visible activity: otherwise the service is not allowed to enter the foreground.
     *
     * @param withToken false: the assisted connects directly to address and port
     */
    void start(boolean withToken) {
        if (state != State.IDLE) {
            return;
        }
        state = State.STARTING;
        statusMessage = withToken ? translate("token.request.msg") : "";
        error = null;
        stopRequested = false;
        startService(new Intent(this, SessionService.class));
        startForeground(NOTIFICATION_ID, createNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        wakeLock.acquire();
        fireOnChanged();
        worker.execute(() -> startEngine(withToken));
    }

    private void startEngine(boolean withToken) {
        try {
            final String publicIp = networkEngine.resolvePublicIp();
            if (withToken) {
                networkEngine.requestToken(token, tokenServerUrl() + NetworkAssistantEngine.PORT_PARAMS, publicIp, null, false);
                final String obtained = token.getTokenString();
                clipboard.setText(obtained);
                mainThread.post(() -> {
                    tokenString = obtained;
                    fireOnChanged();
                });
            } else {
                token.reset();
                // as the desktop: tells the engine whether the port is reachable
                networkEngine.selfTest(publicIp, networkConfiguration.getPort());
            }
            if (!stopRequested) {
                engineRunning = true;
                networkEngine.start(false, token);
                return;
            }
        } catch (IOException ex) {
            Log.error("Could not obtain token", ex);
            mainThread.post(() -> error = translate("token.create.error.msg"));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        // the engine has not been started: frees the ICE agent created for the token
        networkEngine.reconfigure(networkConfiguration);
        mainThread.post(this::onEnded);
    }

    void stop() {
        if (state == State.IDLE) {
            return;
        }
        stopRequested = true;
        statusMessage = translate("stop.session") + " ...";
        fireOnChanged();
        worker.execute(() -> {
            if (engineRunning) {
                networkEngine.cancel(false);
            }
        });
    }

    private void onEnded() {
        state = State.IDLE;
        statusMessage = error != null ? error : translate("ready");
        // only valid for this session
        tokenString = "";
        fingerprints = null;
        controlEngine.reset();
        final int port = networkConfiguration.getPort();
        // opened by the self test, nobody listens anymore
        worker.execute(() -> UPnP.closePortTCP(port));
        wakeLock.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        fireOnChanged();
    }

    private Notification createNotification() {
        final PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        final PendingIntent stop = PendingIntent.getService(this, 0,
                new Intent(this, SessionService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(getApplicationInfo().loadLabel(getPackageManager()).toString())
                .setContentText(statusMessage)
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_notification),
                        translate("stop.session"), stop).build())
                .setOngoing(true)
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                .build();
    }

    void setNetworkConfiguration(NetworkAssistantEngineConfiguration configuration) {
        configuration.persist();
        networkConfiguration = configuration;
        applyTokenServer();
        worker.execute(() -> networkEngine.reconfigure(configuration));
    }

    /**
     * Applies to a running session, the next one sends it when connected.
     */
    void setCaptureConfiguration(CaptureEngineConfiguration configuration) {
        configuration.persist();
        worker.execute(() -> networkEngine.sendCaptureConfiguration(configuration));
    }

    /**
     * Sends the text clipboard of the device to the assisted.
     */
    void sendClipboard() {
        final String text = clipboard.getText();
        if (text != null) {
            worker.execute(() -> networkEngine.sendClipboardText(text));
        }
    }

    private String tokenServerUrl() {
        final String url = networkConfiguration.getTokenServerUrl();
        return url.isEmpty() ? DEFAULT_TOKEN_SERVER_URL : url;
    }

    /**
     * As the desktop Assistant: the engine reads a custom token server from this property.
     */
    private void applyTokenServer() {
        if (tokenServerUrl().equals(DEFAULT_TOKEN_SERVER_URL)) {
            System.clearProperty("dayon.custom.tokenServer");
        } else {
            System.setProperty("dayon.custom.tokenServer", tokenServerUrl());
        }
    }

    /**
     * @param changeListener called on the main thread whenever one of the values below has changed
     */
    void setChangeListener(Runnable changeListener) {
        this.changeListener = changeListener;
    }

    private void fireOnChanged() {
        if (state != State.IDLE) {
            getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, createNotification());
        }
        if (changeListener != null) {
            changeListener.run();
        }
    }

    State getState() {
        return state;
    }

    String getStatusMessage() {
        return statusMessage;
    }

    /**
     * @return empty without token
     */
    String getTokenString() {
        return tokenString;
    }

    /**
     * @return null unless connected
     */
    String getFingerprints() {
        return fingerprints;
    }

    /**
     * @return the key code of the windows key as understood by the connected assisted
     */
    int getWindowsKeyCode() {
        return windowsKeyCode;
    }

    RemoteScreen getScreen() {
        return screen;
    }

    ControlEngine getControlEngine() {
        return controlEngine;
    }

    NetworkAssistantEngineConfiguration getNetworkConfiguration() {
        return networkConfiguration;
    }

    /**
     * Called from the network receiving thread (!)
     */
    private class Listener implements NetworkAssistantEngineListener {
        @Override
        public void onStarting(int port, boolean isPortAccessible) {
            screen.reset();
            mainThread.post(() -> {
                state = State.STARTING;
                if (!stopRequested) {
                    statusMessage = translate("accepting", port);
                }
                fireOnChanged();
            });
        }

        @Override
        public boolean onAccepted(SessionTransport connection, boolean autoAccept) {
            if (connection == null || !connection.isConnected()) {
                Log.warn("Connection was already terminated");
                return false;
            }
            return true;
        }

        @Override
        public void onFingerprinted(String fingerprints) {
            mainThread.post(() -> {
                SessionService.this.fingerprints = fingerprints != null ? fingerprints : translate("compatibility.mode.enable");
                fireOnChanged();
            });
        }

        @Override
        public void onConnected(SessionTransport connection, char osId, String inputLocale, int peerMajorVersion) {
            new Thread(() -> {
                networkEngine.sendCompressorConfiguration(new CompressorEngineConfiguration());
                // apply the capture reset after resetting the assisted's compression cache
                networkEngine.sendCaptureConfiguration(new CaptureEngineConfiguration());
            }, "EngineSettingsSender").start();
            mainThread.post(() -> {
                state = State.CONNECTED;
                windowsKeyCode = osId == 'm' ? KeyMapping.VK_META : KeyMapping.VK_WINDOWS;
                statusMessage = translate("connected");
                fireOnChanged();
            });
        }

        @Override
        public void onSessionInterrupted() {
            controlEngine.reset();
        }

        @Override
        public void onIOError(IOException ex) {
            // TODO translate: might be a message key (version.wrong), otherwise an English text or null
            mainThread.post(() -> error = ex.getMessage());
        }

        /**
         * Always the last one, no matter how the session ended
         */
        @Override
        public void onReady() {
            engineRunning = false;
            mainThread.post(SessionService.this::onEnded);
        }
    }
}
