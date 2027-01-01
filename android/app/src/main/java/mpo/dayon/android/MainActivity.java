package mpo.dayon.android;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import java.util.ArrayList;
import java.util.List;

import mpo.dayon.assistant.network.NetworkAssistantEngineConfiguration;
import mpo.dayon.common.capture.CaptureEngineConfiguration;

import static mpo.dayon.common.babylon.Babylon.translate;

/**
 * The user interface of the assistant: renders the state of the SessionService, which does the actual work.
 */
public class MainActivity extends Activity {
    private static final int MENU_KEYBOARD = 1;
    private static final int MENU_STOP = 2;
    private static final int MENU_SETTINGS = 3;
    private static final int MENU_CAPTURE = 4;
    private static final int MENU_FULLSCREEN = 5;
    private static final int MENU_CLIPBOARD = 6;

    private static final int REQUEST_PERMISSIONS = 1;
    private static final int ANDROID_17 = 37;

    // null until bound
    private SessionService session;
    private boolean permissionsRequested;
    private boolean startWithToken;

    private LinearLayout connectPanel;
    private TextView status;
    private TextView token;
    private Button tokenButton;
    private Button startButton;
    // null unless connected
    private SessionPanel sessionPanel;

    private final OnBackInvokedCallback backLeavesFullscreen = this::leaveFullscreen;
    private boolean fullscreen;
    private boolean systemBarsHidden;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            session = ((SessionService.LocalBinder) service).getService();
            session.setChangeListener(MainActivity.this::render);
            render();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            // never happens: same process
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // the default since Android 15: the soft keyboard covers the screen instead of shrinking it
        getWindow().setDecorFitsSystemWindows(false);
        connectPanel = createConnectPanel();
        setContentView(connectPanel);
        getWindow().getDecorView().setOnApplyWindowInsetsListener((v, insets) -> {
            onSystemBarsChanged(insets.isVisible(WindowInsets.Type.statusBars()));
            if (sessionPanel != null) {
                sessionPanel.onWindowInsetsChanged(insets);
            }
            return v.onApplyWindowInsets(insets);
        });
        bindService(new Intent(this, SessionService.class), connection, BIND_AUTO_CREATE);
    }

    @Override
    protected void onDestroy() {
        if (session != null) {
            session.setChangeListener(null);
            session.getScreen().setChangeListener(null);
        }
        // a running session goes on without the activity
        unbindService(connection);
        super.onDestroy();
    }

    /**
     * Called on every change of the session.
     */
    private void render() {
        final boolean idle = session.getState() == SessionService.State.IDLE;
        tokenButton.setEnabled(idle);
        startButton.setEnabled(idle);
        token.setText(session.getTokenString());
        status.setText(session.getStatusMessage());
        getActionBar().setSubtitle(session.getFingerprints());
        if (isConnected() && sessionPanel == null) {
            sessionPanel = new SessionPanel(this, session);
            setContentView(sessionPanel);
            sessionPanel.requestFocus();
        } else if (!isConnected() && sessionPanel != null) {
            leaveFullscreen();
            sessionPanel = null;
            setContentView(connectPanel);
        }
        invalidateOptionsMenu();
    }

    private boolean isConnected() {
        return session != null && session.getState() == SessionService.State.CONNECTED;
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
        tokenButton = createStartButton("token.create.msg", true);
        // without token: the assisted connects directly to address and port
        startButton = createStartButton("start.session", false);
        status = new TextView(this);
        panel.addView(token);
        panel.addView(tokenButton);
        panel.addView(startButton);
        panel.addView(status);
        return panel;
    }

    private Button createStartButton(String key, boolean withToken) {
        final Button button = new Button(this);
        button.setText(translate(key));
        button.setOnClickListener(v -> requestPermissionsAndStart(withToken));
        // until the service is bound
        button.setEnabled(false);
        return button;
    }

    /**
     * To be asked before the engine touches the network: UPnP searches the router only once per process.
     */
    private void requestPermissionsAndStart(boolean withToken) {
        if (permissionsRequested) {
            // a second request would cancel the first one
            return;
        }
        final List<String> missing = new ArrayList<>();
        if (isLocalNetworkDenied()) {
            missing.add(Manifest.permission.ACCESS_LOCAL_NETWORK);
        }
        // the session also runs without its notification being visible
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (missing.isEmpty()) {
            session.start(withToken);
            return;
        }
        permissionsRequested = true;
        startWithToken = withToken;
        requestPermissions(missing.toArray(new String[0]), REQUEST_PERMISSIONS);
    }

    private boolean isLocalNetworkDenied() {
        return Build.VERSION.SDK_INT >= ANDROID_17
                && checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        // not requested: the activity has been recreated in the meantime
        if (requestCode != REQUEST_PERMISSIONS || !permissionsRequested) {
            return;
        }
        permissionsRequested = false;
        if (grantResults.length == 0) {
            // interrupted without an answer
            return;
        }
        if (isLocalNetworkDenied()) {
            // connections over the internet still work
            Toast.makeText(this, translate("android.localNetworkDenied"), Toast.LENGTH_LONG).show();
        }
        session.start(startWithToken);
    }

    private void showNetworkSettings() {
        final NetworkAssistantEngineConfiguration current = session.getNetworkConfiguration();
        new NetworkSettingsDialog(this, current).show(configuration -> {
            if (!configuration.equals(current)) {
                session.setNetworkConfiguration(configuration);
            }
        });
    }

    private void showCaptureSettings() {
        final CaptureEngineConfiguration current = new CaptureEngineConfiguration();
        new CaptureSettingsDialog(this, current).show(configuration -> {
            if (!configuration.equals(current)) {
                session.setCaptureConfiguration(configuration);
            }
        });
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        // while connected all of them fit even in portrait: without overflow menu, stop stays on the far right
        menu.add(Menu.NONE, MENU_FULLSCREEN, Menu.NONE, translate("android.fullscreen"))
                .setIcon(R.drawable.ic_fullscreen).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(Menu.NONE, MENU_KEYBOARD, Menu.NONE, translate("android.keyboard"))
                .setIcon(R.drawable.ic_keyboard).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(Menu.NONE, MENU_CLIPBOARD, Menu.NONE, translate("clipboard.setRemote"))
                .setIcon(R.drawable.ic_send).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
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
        final boolean idle = session != null && session.getState() == SessionService.State.IDLE;
        menu.findItem(MENU_FULLSCREEN).setVisible(isConnected());
        menu.findItem(MENU_KEYBOARD).setVisible(isConnected());
        menu.findItem(MENU_CLIPBOARD).setVisible(isConnected());
        menu.findItem(MENU_SETTINGS).setVisible(idle);
        menu.findItem(MENU_CAPTURE).setVisible(session != null);
        menu.findItem(MENU_STOP).setVisible(session != null && !idle);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case MENU_FULLSCREEN:
                enterFullscreen();
                return true;
            case MENU_KEYBOARD:
                sessionPanel.showKeyboard();
                return true;
            case MENU_CLIPBOARD:
                session.sendClipboard();
                return true;
            case MENU_SETTINGS:
                showNetworkSettings();
                return true;
            case MENU_CAPTURE:
                showCaptureSettings();
                return true;
            case MENU_STOP:
                session.stop();
                return true;
            default:
                return super.onOptionsItemSelected(item);
        }
    }
}
