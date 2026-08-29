package mpo.dayon.assisted.gui;

import mpo.dayon.assisted.network.NetworkAssistedEngine;
import mpo.dayon.assisted.network.NetworkAssistedEngineConfiguration;
import mpo.dayon.assisted.utils.ScreenUtilities;
import mpo.dayon.common.gui.common.BaseFrame;
import mpo.dayon.common.gui.common.FrameType;
import mpo.dayon.common.gui.common.ImageNames;
import mpo.dayon.common.gui.common.ImageUtilities;
import mpo.dayon.common.gui.statusbar.StatusBar;
import mpo.dayon.common.gui.toolbar.ToolBar;
import mpo.dayon.common.log.Log;
import mpo.dayon.common.network.transport.SessionTransport;
import mpo.dayon.common.network.transport.ice.IceSessionTransport;
import mpo.dayon.common.utils.SystemUtilities;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;

import static java.lang.String.format;
import static mpo.dayon.common.babylon.Babylon.translate;

class AssistedFrame extends BaseFrame {
    private final transient Action startAction;
    private final transient Action stopAction;
    private final transient Action toggleMultiScreenCaptureAction;
    private final JButton startButton;
    private final JButton stopButton;
    private final JButton connectionSettingsButton;
    private final Cursor mouseCursor = this.getCursor();
    private boolean connected;
    private Timer peerStatusTimer;

    AssistedFrame(Action startAction, Action stopAction, Action toggleMultiScreenCaptureAction, Action preExitAction, NetworkAssistedEngine networkEngine, String[] tokenServerUrlsFromYaml, boolean isWayland) {
        super.setFrameType(FrameType.ASSISTED);
        super.setPreExistAction(preExitAction);
        super.setTokenServerUrlsFromYaml(tokenServerUrlsFromYaml);
        this.stopAction = stopAction;
        this.startAction = startAction;
        this.startButton = createButton(this.startAction);
        this.stopButton = createButton(this.stopAction, false);
        this.connectionSettingsButton = createButton(new AssistedConnectionSettingsAction(networkEngine, tokenServerUrlsFromYaml, this::updateTokenServerIndicator));
        this.toggleMultiScreenCaptureAction = toggleMultiScreenCaptureAction;
        setupToolBar(createToolBar(), null);
        setupStatusBar(createStatusBar());
        onReady();
        if (isWayland && (SystemUtilities.isSnapped() || SystemUtilities.isFlat())) {
            showWarning();
        }
    }

    private ToolBar createToolBar() {
        ToolBar toolbar = new ToolBar();
        toolbar.add(startButton);
        toolbar.add(stopButton);
        //toolbar.addSeparator();
        //toolbar.add(connectionSettingsButton);
        if (ScreenUtilities.getNumberOfScreens() > 1 || SystemUtilities.OS == SystemUtilities.Os.WINDOWS) {
            toolbar.addSeparator();
            if (ScreenUtilities.getNumberOfScreens() > 1) {
                toolbar.addToggleAction(toggleMultiScreenCaptureAction);
            }
            if (SystemUtilities.OS == SystemUtilities.Os.WINDOWS) {
                toolbar.addAction(createShowUacSettingsAction());
            }
            toolbar.addSeparator();
        }
        toolbar.add(getFingerprints());
        toolbar.addGlue();
        return toolbar;
    }

    private static Action createShowUacSettingsAction() {
        final Action showUacSettings = new AssistedAbstractAction();
        showUacSettings.putValue(Action.SHORT_DESCRIPTION, translate("uacSettings"));
        showUacSettings.putValue(Action.SMALL_ICON, ImageUtilities.getOrCreateIcon(ImageNames.SHIELD));
        return showUacSettings;
    }

    private void showWarning() {
        final JButton warning = new JButton(format("<html><center>%s<br>%s</center></html>", translate("wayland.warning"), translate("wayland.fix.me")));
        warning.setFont(new Font("Sans Serif", Font.PLAIN, 15));
        warning.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        this.setMinimumSize(new Dimension(640, 150));
        warning.addMouseListener(new ButtonMouseAdapter());
        JPanel contentPane = new JPanel(new BorderLayout());
        contentPane.setBorder(new EmptyBorder(5, 15, 5, 15));
        contentPane.add(warning, BorderLayout.CENTER);
        add(contentPane, BorderLayout.CENTER);
        repaint();
    }

    private static class ButtonMouseAdapter extends MouseAdapter {
        @Override
        public void mouseClicked(MouseEvent e) {
            browse(HTTP_SUPPORT + "#wayland-issues");
        }
    }

    private static StatusBar createStatusBar() {
        final StatusBar statusBar = new StatusBar(15);
        statusBar.addSeparator();
        statusBar.addRamInfo();
        statusBar.add(Box.createHorizontalStrut(5));
        return statusBar;
    }

    @Override
    protected String getCurrentTokenServer() {
        return new NetworkAssistedEngineConfiguration().getTokenServerUrl();
    }

    void onReady() {
        this.setCursor(mouseCursor);
        toggleStartButton(true);
        connectionSettingsButton.setEnabled(true);
        getStatusBar().setMessage(translate("ready"));
        if (peerStatusTimer != null) {
            peerStatusTimer.stop();
        }
        connected = false;
    }

    private void toggleStartButton(boolean enable) {
        startAction.setEnabled(enable);
        stopAction.setEnabled(!enable);
        startButton.setVisible(enable);
        stopButton.setVisible(!enable);
    }

    void enableStartButton() {
        startAction.setEnabled(true);
    }

    void disableStartButton() {
        startAction.setEnabled(false);
    }

    void enableStopButton() {
        stopAction.setEnabled(true);
    }

    void disableStopButton() {
        stopAction.setEnabled(false);
    }

    void onConnecting(String serverName, int serverPort) {
        toggleStartButton(false);
        connectionSettingsButton.setEnabled(false);
        getStatusBar().setMessage(translate("connecting", serverName, serverPort));
        connected = false;
        if (peerStatusTimer != null) {
            peerStatusTimer.stop();
        }
        final boolean[] dimm = {false};
        peerStatusTimer = new Timer(1000, e -> {
            getStatusBar().setPeerStateIndicator(dimm[0] ? Color.gray : Color.darkGray);
            dimm[0] = !dimm[0];
        });
        peerStatusTimer.start();
    }

    void onConnected(String fingerprints, boolean isRevertedConnection, SessionTransport sessionTransport) {
        // if reverted connection -> peer status red else green
        if (peerStatusTimer != null) {
            peerStatusTimer.stop();
            getStatusBar().setPeerStateIndicator(getPeerColor(isRevertedConnection, sessionTransport));
        }
        this.setCursor(mouseCursor);
        enableStopButton();
        toggleStartButton(false);
        setFingerprints(fingerprints);
        getStatusBar().setMessage(translate("connected"));
        connected = true;
    }

    private static Color getPeerColor(boolean isRevertedConnection, SessionTransport sessionTransport) {
        if (isRevertedConnection) {
            return Color.red;
        }
        if (sessionTransport instanceof IceSessionTransport) {
            return sessionTransport.isRelayed() ? Color.yellow : Color.orange;
        }
        return Color.green;
    }

    void onHostNotFound(String serverName) {
        this.setCursor(mouseCursor);
        if (!connected) {
            toggleStartButton(true);
            getStatusBar().setMessage(translate("serverNotFound", serverName));
        }
    }

    void onConnectionTimeout(String serverName, int serverPort) {
        this.setCursor(mouseCursor);
        if (!connected) {
            toggleStartButton(true);
            getStatusBar().setMessage(translate("connectionTimeout", serverName, serverPort));
        }
    }

    void onRefused(String serverName, int serverPort) {
        this.setCursor(mouseCursor);
        if (!connected) {
            toggleStartButton(true);
            getStatusBar().setMessage(translate("refused", serverName, serverPort));
        }
    }

    void onDisconnecting() {
        clearFingerprints();
        onReady();
    }

    public void onPeerIsAccessible(boolean isPeerAccessible) {
        getStatusBar().setPortStateIndicator(isPeerAccessible ? Color.green : Color.red);
        getStatusBar().setPeerStateIndicator(isPeerAccessible ? Color.green : Color.red);
    }

    public void onAccepting(int port) {
        getStatusBar().setPortStateIndicator(Color.orange);
        getStatusBar().setMessage(translate("accepting", port));
        if (peerStatusTimer != null) {
            peerStatusTimer.stop();
        }
        final boolean[] dimm = {false};
        peerStatusTimer = new Timer(1000, e -> {
            getStatusBar().setPeerStateIndicator(dimm[0] ? Color.red : Color.gray);
            dimm[0] = !dimm[0];
        });
        peerStatusTimer.start();
    }

    private static class AssistedAbstractAction extends AbstractAction {
        @Override
        public void actionPerformed(ActionEvent ev) {
            try {
                new ProcessBuilder(System.getenv("WINDIR") + "\\system32\\useraccountcontrolsettings.exe").start();
            } catch (IOException e) {
                Log.error(e.getMessage());
            }
        }
    }
}
