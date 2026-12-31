package mpo.dayon.android;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.FrameLayout;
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
    private FrameLayout sessionPanel;
    private ScreenView screen;
    private KeyBar keyBar;
    private ModifierKeys modifiers;

    private final OnBackInvokedCallback backLeavesFullscreen = this::leaveFullscreen;
    private boolean fullscreen;
    private boolean systemBarsHidden;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            session = ((SessionService.LocalBinder) service).getService();
            session.setChangeListener(MainActivity.this::render);
            modifiers = new ModifierKeys(session.getControlEngine(), keyBar::update);
            screen.connect(session.getScreen(), modifiers);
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
        sessionPanel = createSessionPanel();
        connectPanel = createConnectPanel();
        setContentView(connectPanel);
        getWindow().getDecorView().setOnApplyWindowInsetsListener((v, insets) -> {
            onSystemBarsChanged(insets.isVisible(WindowInsets.Type.statusBars()));
            onKeyboardChanged(insets);
            return v.onApplyWindowInsets(insets);
        });
        bindService(new Intent(this, SessionService.class), connection, BIND_AUTO_CREATE);
    }

    @Override
    protected void onDestroy() {
        if (session != null) {
            modifiers.releaseAll();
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
        status.setText(session.getStatus());
        getActionBar().setSubtitle(session.getFingerprints());
        if (isConnected() && sessionPanel.getParent() == null) {
            screen.resetZoom();
            keyBar.connect(modifiers, session.getWindowsKeyCode());
            setContentView(sessionPanel);
            screen.requestFocus();
        } else if (!isConnected() && connectPanel.getParent() == null) {
            leaveFullscreen();
            modifiers.releaseAll();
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

    /**
     * The assisted screen, with the key bar on top of the soft keyboard as long as that is shown.
     */
    private FrameLayout createSessionPanel() {
        screen = new ScreenView(this);
        keyBar = new KeyBar(this);
        keyBar.setVisibility(View.GONE);
        final FrameLayout panel = new FrameLayout(this);
        panel.addView(screen);
        panel.addView(keyBar, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, keyBar.getBarHeight(), Gravity.BOTTOM));
        return panel;
    }

    private void onKeyboardChanged(WindowInsets insets) {
        final boolean visible = insets.isVisible(WindowInsets.Type.ime());
        final int height = insets.getInsets(WindowInsets.Type.ime()).bottom;
        // in landscape the navigation bar or the camera may be at the side
        final Insets sides = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        keyBar.setPadding(sides.left, 0, sides.right, 0);
        keyBar.setVisibility(visible ? View.VISIBLE : View.GONE);
        keyBar.setTranslationY(-height);
        screen.setCoveredHeight(visible ? height + keyBar.getBarHeight() : 0);
        if (!visible && modifiers != null) {
            // nobody would notice that they are still held
            modifiers.releaseAll();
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
            Toast.makeText(this, R.string.local_network_denied, Toast.LENGTH_LONG).show();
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
        final boolean idle = session != null && session.getState() == SessionService.State.IDLE;
        menu.findItem(MENU_FULLSCREEN).setVisible(isConnected());
        menu.findItem(MENU_KEYBOARD).setVisible(isConnected());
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
                screen.requestFocus();
                getSystemService(InputMethodManager.class).showSoftInput(screen, 0);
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
