package mpo.dayon.android;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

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
 * Android counterpart of the desktop Assistant: request a token, wait for the assisted, show its screen.
 */
public class MainActivity extends Activity {
    private static final int MENU_KEYBOARD = 1;
    private static final int MENU_STOP = 2;
    private static final int MENU_SETTINGS = 3;
    private static final int MENU_CAPTURE = 4;
    private static final int MENU_FULLSCREEN = 5;

    private static final int REQUEST_LOCAL_NETWORK = 1;
    private static final int ANDROID_17 = 37;

    private static final Token TOKEN = new Token(NetworkAssistantEngine.TOKEN_PARAMS);

    // network calls are not allowed on the UI thread
    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    private NetworkAssistantEngineConfiguration networkConfiguration;
    private NetworkAssistantEngine networkEngine;
    private ControlEngine controlEngine;
    private AndroidClipboardHandler clipboard;
    private String publicIp;
    // continues once the permission request is answered
    private Runnable pendingStart;

    private LinearLayout connectPanel;
    private TextView status;
    private TextView token;
    private Button tokenButton;
    private Button startButton;
    private ScreenView screen;

    private final OnBackInvokedCallback backLeavesFullscreen = this::leaveFullscreen;
    private boolean fullscreen;
    private boolean systemBarsHidden;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // what the desktop Runner sets up before starting the assistant
        System.setProperty("dayon.application.name", "dayon_assistant");
        final File appHomeDir = getFilesDir();
        System.setProperty("dayon.home", appHomeDir.getAbsolutePath());
        // the engine waits for it before accepting connections
        KeystorePreparation.start(() -> KeystoreFactory.prepare(appHomeDir));
        // needs java.net.http (missing on Android) and is pointless on a phone
        System.setProperty("ice4j.harvest.mapping.aws.enabled", "false");
        ErrorHandler.attach(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        screen = new ScreenView(this);
        final DeCompressorEngine decompressor = new DeCompressorEngine((capture, cacheHits, compressionRatio) -> screen.update(capture));
        decompressor.start(8);
        clipboard = new AndroidClipboardHandler(this);
        networkEngine = new NetworkAssistantEngine(decompressor, mouse -> screen.setMouseLocation(mouse.getX(), mouse.getY()), clipboard);
        final NetworkAssistantEngineConfiguration preferences = new NetworkAssistantEngineConfiguration();
        // no dialog to accept incoming connections
        networkConfiguration = new NetworkAssistantEngineConfiguration(preferences.getPort(), preferences.getTokenServerUrl(), true, preferences.getIceTurnServers());
        applyTokenServer();
        networkEngine.configure(networkConfiguration);
        networkEngine.addListener(new Listener());
        controlEngine = new ControlEngine(networkEngine);
        screen.setListener(controlEngine);

        connectPanel = createConnectPanel();
        setContentView(connectPanel);
        getWindow().getDecorView().setOnApplyWindowInsetsListener((v, insets) -> {
            onSystemBarsChanged(insets.isVisible(WindowInsets.Type.statusBars()));
            return v.onApplyWindowInsets(insets);
        });
    }

    /**
     * Hides the menu and the system bars, until the user swipes from the edge of the screen or goes back.
     */
    private void enterFullscreen() {
        if (fullscreen) {
            return;
        }
        fullscreen = true;
        systemBarsHidden = false;
        getActionBar().hide();
        final WindowInsetsController systemBars = getWindow().getInsetsController();
        // unlike transient bars, those shown by a swipe are reported and stay
        systemBars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_DEFAULT);
        systemBars.hide(WindowInsets.Type.systemBars());
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, backLeavesFullscreen);
    }

    private void leaveFullscreen() {
        if (!fullscreen) {
            return;
        }
        fullscreen = false;
        getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backLeavesFullscreen);
        getWindow().getInsetsController().show(WindowInsets.Type.systemBars());
        getActionBar().show();
    }

    private void onSystemBarsChanged(boolean visible) {
        if (!visible) {
            systemBarsHidden = true;
        } else if (systemBarsHidden) {
            // shown again by the user, not just about to be hidden
            leaveFullscreen();
        }
    }

    private LinearLayout createConnectPanel() {
        final LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER);
        token = new TextView(this);
        token.setTextSize(TypedValue.COMPLEX_UNIT_SP, 40);
        token.setTextIsSelectable(true);
        tokenButton = new Button(this);
        tokenButton.setText(translate("token.create.msg"));
        tokenButton.setOnClickListener(v -> withLocalNetwork(this::requestTokenAndStart));
        // without token: the assisted connects directly to address and port
        startButton = new Button(this);
        startButton.setText(translate("start.session"));
        startButton.setOnClickListener(v -> withLocalNetwork(this::startWithoutToken));
        status = new TextView(this);
        status.setText(translate("ready"));
        panel.addView(token);
        panel.addView(tokenButton);
        panel.addView(startButton);
        panel.addView(status);
        return panel;
    }

    /**
     * To be asked before the engine touches the network: UPnP searches the router only once per process.
     */
    private void withLocalNetwork(Runnable start) {
        if (pendingStart != null) {
            // a second request would cancel the first one
            return;
        }
        if (Build.VERSION.SDK_INT < ANDROID_17
                || checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED) {
            start.run();
            return;
        }
        pendingStart = start;
        requestPermissions(new String[]{Manifest.permission.ACCESS_LOCAL_NETWORK}, REQUEST_LOCAL_NETWORK);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_LOCAL_NETWORK || pendingStart == null) {
            return;
        }
        final Runnable start = pendingStart;
        pendingStart = null;
        if (grantResults.length == 0) {
            // interrupted without an answer
            return;
        }
        if (grantResults[0] != PackageManager.PERMISSION_GRANTED) {
            // connections over the internet still work
            Toast.makeText(this, R.string.local_network_denied, Toast.LENGTH_LONG).show();
        }
        start.run();
    }

    private void startWithoutToken() {
        setButtonsEnabled(false);
        token.setText("");
        TOKEN.reset();
        worker.execute(() -> {
            if (publicIp == null) {
                publicIp = networkEngine.resolvePublicIp();
            }
            // as the desktop: tells the engine whether the port is reachable
            networkEngine.selfTest(publicIp, networkConfiguration.getPort());
            networkEngine.start(false, TOKEN);
        });
    }

    private void requestTokenAndStart() {
        setButtonsEnabled(false);
        token.setText("");
        status.setText(translate("token.request.msg"));
        worker.execute(() -> {
            try {
                if (publicIp == null) {
                    publicIp = networkEngine.resolvePublicIp();
                }
                networkEngine.requestToken(TOKEN, tokenServerUrl() + NetworkAssistantEngine.PORT_PARAMS, publicIp, null, false);
                final String tokenString = TOKEN.getTokenString();
                clipboard.setText(tokenString);
                runOnUiThread(() -> token.setText(tokenString));
                networkEngine.start(false, TOKEN);
            } catch (IOException ex) {
                Log.error("Could not obtain token", ex);
                showConnectPanel(translate("token.create.error.msg"));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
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

    private void showNetworkSettings() {
        new NetworkSettingsDialog(this, networkConfiguration).show(configuration -> {
            if (!configuration.equals(networkConfiguration)) {
                configuration.persist();
                networkConfiguration = configuration;
                applyTokenServer();
                networkEngine.reconfigure(configuration);
                token.setText("");
            }
        });
    }

    private void showCaptureSettings() {
        final CaptureEngineConfiguration current = new CaptureEngineConfiguration();
        new CaptureSettingsDialog(this, current).show(configuration -> {
            if (!configuration.equals(current)) {
                configuration.persist();
                // applies to a running session, the next one sends it when connected
                worker.execute(() -> networkEngine.sendCaptureConfiguration(configuration));
            }
        });
    }

    private void showConnectPanel(String message) {
        runOnUiThread(() -> {
            status.setText(message);
            setButtonsEnabled(true);
            if (screen.getParent() != null) {
                getActionBar().setSubtitle(null);
                leaveFullscreen();
                setContentView(connectPanel);
            }
        });
    }

    private void setButtonsEnabled(boolean enabled) {
        tokenButton.setEnabled(enabled);
        startButton.setEnabled(enabled);
        // settings only while idle
        invalidateOptionsMenu();
    }

    private void showScreen() {
        runOnUiThread(() -> {
            setContentView(screen);
            screen.requestFocus();
            // offers the full screen
            invalidateOptionsMenu();
        });
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        // while connected all of them fit even in portrait: without overflow menu, stop stays on the far right
        menu.add(Menu.NONE, MENU_FULLSCREEN, Menu.NONE, R.string.fullscreen)
                .setIcon(R.drawable.ic_fullscreen).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(Menu.NONE, MENU_KEYBOARD, Menu.NONE, R.string.keyboard)
                .setIcon(R.drawable.ic_keyboard).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(Menu.NONE, MENU_SETTINGS, Menu.NONE, translate("connection.network"))
                .setIcon(R.drawable.ic_network).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(Menu.NONE, MENU_CAPTURE, Menu.NONE, translate("capture"))
                .setIcon(R.drawable.ic_settings).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(Menu.NONE, MENU_STOP, Menu.NONE, translate("stop.session"))
                .setIcon(R.drawable.ic_stop).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        final boolean idle = startButton.isEnabled();
        // only once the assisted screen is shown
        menu.findItem(MENU_FULLSCREEN).setVisible(!idle && screen.getParent() != null);
        menu.findItem(MENU_KEYBOARD).setVisible(!idle);
        menu.findItem(MENU_STOP).setVisible(!idle);
        menu.findItem(MENU_SETTINGS).setVisible(idle);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == MENU_FULLSCREEN) {
            enterFullscreen();
            return true;
        }
        if (item.getItemId() == MENU_KEYBOARD) {
            screen.requestFocus();
            getSystemService(InputMethodManager.class).showSoftInput(screen, 0);
            return true;
        }
        if (item.getItemId() == MENU_CAPTURE) {
            showCaptureSettings();
            return true;
        }
        if (item.getItemId() == MENU_SETTINGS) {
            showNetworkSettings();
            return true;
        }
        if (item.getItemId() == MENU_STOP) {
            worker.execute(() -> networkEngine.cancel(false));
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected void onDestroy() {
        worker.execute(() -> networkEngine.cancel(false));
        worker.shutdown();
        super.onDestroy();
    }

    private class Listener implements NetworkAssistantEngineListener {
        @Override
        public void onReady() {
            // nothing to do
        }

        @Override
        public void onStarting(int port, boolean isPortAccessible) {
            screen.reset();
            runOnUiThread(() -> {
                setButtonsEnabled(false);
                status.setText(translate("accepting", port));
            });
        }

        @Override
        public void onConnecting() {
            // nothing to do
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
        public void onConnected(SessionTransport connection, char osId, String inputLocale, int peerMajorVersion) {
            new Thread(() -> {
                networkEngine.sendCompressorConfiguration(new CompressorEngineConfiguration());
                // apply the capture reset after resetting the assisted's compression cache
                networkEngine.sendCaptureConfiguration(new CaptureEngineConfiguration());
            }, "EngineSettingsSender").start();
            showScreen();
        }

        @Override
        public void onByteReceived(int count) {
            // nothing to do
        }

        @Override
        public void onClipboardReceived() {
            // nothing to do
        }

        @Override
        public void onClipboardSent() {
            // nothing to do
        }

        @Override
        public void onResizeScreen(int width, int height) {
            // the screen view fits any size
        }

        @Override
        public void onDisconnecting() {
            controlEngine.reset();
            showConnectPanel(translate("ready"));
        }

        @Override
        public void onTerminating() {
            controlEngine.reset();
            showConnectPanel(translate("ready"));
        }

        @Override
        public void onIOError(IOException error) {
            controlEngine.reset();
            // TODO translate: might be a message key (version.wrong), otherwise an English text or null
            showConnectPanel(error.getMessage());
        }

        @Override
        public void onFingerprinted(String fingerprints) {
            runOnUiThread(() -> getActionBar().setSubtitle(fingerprints != null ? fingerprints : translate("compatibility.mode.enable")));
        }

        @Override
        public void onReconfigured(NetworkAssistantEngineConfiguration configuration) {
            // nothing to do
        }

        @Override
        public void onCheckingPeerStatus(boolean blink) {
            // nothing to do
        }

        @Override
        public void onPeerIsAccessible(String address, int port, boolean isPeerAccessible) {
            // nothing to do
        }

        @Override
        public void onSessionInterrupted() {
            controlEngine.reset();
        }
    }
}
