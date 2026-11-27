package mpo.dayon.common.gui.common;

import java.awt.*;
import java.awt.event.*;
import java.awt.im.InputContext;
import java.io.IOException;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

import com.dosse.upnp.UPnP;
import mpo.dayon.assistant.network.NetworkAssistantEngine;
import mpo.dayon.assistant.network.NetworkAssistantEngineConfiguration;
import mpo.dayon.assisted.network.NetworkAssistedEngine;
import mpo.dayon.assisted.network.NetworkAssistedEngineConfiguration;
import mpo.dayon.common.gui.statusbar.StatusBar;
import mpo.dayon.common.gui.toolbar.ToolBar;
import mpo.dayon.common.log.Log;
import mpo.dayon.common.network.SdpUtils;
import mpo.dayon.common.preference.Preferences;
import mpo.dayon.common.version.Version;

import static java.awt.GridBagConstraints.HORIZONTAL;
import static java.awt.event.KeyEvent.VK_CAPS_LOCK;
import static java.lang.String.format;
import static javax.swing.SwingUtilities.invokeLater;
import static mpo.dayon.common.babylon.Babylon.translate;
import static mpo.dayon.common.configuration.Configuration.DEFAULT_TOKEN_SERVER_URL;
import static mpo.dayon.common.gui.common.FrameType.ASSISTANT;
import static mpo.dayon.common.gui.common.FrameType.ASSISTED;
import static mpo.dayon.common.gui.common.ImageNames.FINGERPRINT;
import static mpo.dayon.common.gui.common.ImageUtilities.getOrCreateIcon;
import static mpo.dayon.common.gui.toolbar.ToolBar.*;
import static mpo.dayon.common.log.LogAppender.cleanup;
import static mpo.dayon.common.network.NetworkEngine.*;
import static mpo.dayon.common.utils.SystemUtilities.*;

public abstract class BaseFrame extends JFrame {

    protected static final String ROLLOVER_ICON = "ROLLOVER_ICON";

    protected static final String SELECTED_ICON = "SELECTED_ICON";

    private static final String PRESSED_ICON = "PRESSED_ICON";

    protected final transient Object[] okCancelOptions = {translate("cancel"), translate("ok")};

    private static final String HTTP_HOME = "https://github.com/retgal/dayon";

    protected static final String HTTP_SUPPORT = "https://retgal.github.io/Dayon/" + translate("support.html");

    private static final String HTTP_FEEDBACK = HTTP_HOME + "/issues";

    private static final String HTTP_LICENSE = "https://raw.githubusercontent.com/RetGal/Dayon/master/debian/copyright";

    private static final String HTTP_PRIVACY = "https://retgal.github.io/Dayon/" + translate("privacy.html");

    private static final String CHAT_URL = "https://kmeet.infomaniak.com/%s#config.subject=%s&config.disableDeepLinking=true";

    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder().proxy(ProxySelector.getDefault()).build();

    private static final String CUSTOM = "custom";

    private static final JLabel FINGERPRINTS = new JLabel();

    private static final Font TITLE_FONT = new Font("Sans Serif", Font.BOLD, 14);

    private JPanel biometricPanel;

    private static final MouseAdapter CHAT_MOUSE_ADAPTER = new ChatMouseAdapter();

    private transient FrameConfiguration configuration;

    private transient Position position;

    private Dimension dimension;

    private FrameType frameType;

    private ToolBar toolBar;

    private StatusBar statusBar;

    private final Cursor handCursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR);

    private transient Action preExitAction;

    private String[] tokenServerUrlsFromYaml;

    protected BaseFrame() {
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setIconImage(getOrCreateIcon(ImageNames.APP).getImage());
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent ev) {
                doExit();
            }
        });
        addSizeAndPositionListener();
    }

    private void doExit() {
        if (JOptionPane.showOptionDialog(this, translate("exit.confirm"), translate("exit"),
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE, null, okCancelOptions,
                okCancelOptions[1]) == 1) {
            if (preExitAction != null) {
                preExitAction.actionPerformed(new ActionEvent(this, ActionEvent.ACTION_PERFORMED, ""));
            }
            Log.info("Bye!");
            cleanup();
            SdpUtils.releaseSdpFactory();
            System.exit(0);
        }
    }

    protected void setFrameType(FrameType frameType) {
        this.frameType = frameType;
        setupWindow();
        setTitle(format("Dayon! (%s) %s", translate(frameType.getPrefix()), Version.get()));
    }

    private void setupWindow() {
        configuration = new FrameConfiguration(frameType);
        setupDimension();
        final Rectangle maximumWindowBounds = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        position = new Position(configuration.getX() + dimension.width < maximumWindowBounds.width ? configuration.getX() : (maximumWindowBounds.width - dimension.width) / 2,
                 configuration.getY() + dimension.height < maximumWindowBounds.height ? configuration.getY() : (maximumWindowBounds.height - dimension.height) / 2);
        setSize(dimension.width, dimension.height);
        setLocation(position.getX(), position.getY());
    }

    void setupDimension() {
        if (frameType.equals(ASSISTED)) {
            int surplus = Runtime.version().version().get(0) > 17 && ("wayland").equals(System.getProperty("xdg.session.type")) ? 40 : 0;
            dimension = new Dimension(frameType.getMinWidth(), frameType.getMinHeight() + surplus);
            setResizable(false);
        } else {
            dimension = new Dimension(Math.max(configuration.getWidth(), frameType.getMinWidth()),
                    Math.max(configuration.getHeight(), frameType.getMinHeight()));
        }
    }

    protected void setupToolBar(ToolBar toolBar, Action toolbarAction) {
        if (ASSISTANT.equals(frameType)) {
            biometricPanel = new JPanel();
            biometricPanel.setLayout(new GridBagLayout());
            biometricPanel.setVisible(false);
            biometricPanel.setBorder(BorderFactory.createEmptyBorder(3, 5, 0, 0));
            biometricPanel.setPreferredSize(new Dimension(165, 67));
            biometricPanel.setMaximumSize(new Dimension(165, 67));
            FINGERPRINTS.setHorizontalAlignment(SwingConstants.CENTER);
            GridBagConstraints gb = new GridBagConstraints();
            gb.insets = new Insets(5,5,5,0);
            biometricPanel.add(FINGERPRINTS, gb);
            gb.gridy = 1;
            gb.weighty = 1;
            // prevent vertical stretching of the clickable region of the fingerprints
            biometricPanel.add(new JLabel(), gb);
            toolBar.add(biometricPanel, BorderLayout.WEST);

            JPanel sixSeven = new JPanel();
            sixSeven.setLayout(new GridBagLayout());
            sixSeven.setBorder(BorderFactory.createEmptyBorder(1, 10, 0, 5));
            sixSeven.setPreferredSize(new Dimension(125, 67));
            sixSeven.setMaximumSize(new Dimension(125, 67));
            GridBagConstraints gbc = new GridBagConstraints();
            gbc.anchor = GridBagConstraints.EAST;
            sixSeven.add(addAction(createShowInfoAction()), gbc);
            gbc.gridx = 1;
            sixSeven.add(addAction(createShowHelpAction()), gbc);
            gbc.gridx = 2;
            gbc.weightx = 1;
            sixSeven.add(addAction(createExitAction()), gbc);
            gbc.gridy = 1;
            gbc.weighty = 1;
            gbc.anchor = GridBagConstraints.LAST_LINE_END;
            sixSeven.add(addAction(toolbarAction, 4), gbc);
            toolBar.add(sixSeven, BorderLayout.EAST);
        } else {
            toolBar.add(FINGERPRINTS);
            toolBar.add(addAction(createShowInfoAction()));
            toolBar.add(addAction(createShowHelpAction()));
            toolBar.add(addAction(createExitAction()));
        }
        add(toolBar, BorderLayout.NORTH);
        toolBar.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 10));
        this.toolBar = toolBar;
    }

    protected void setupStatusBar(StatusBar statusBar) {
        statusBar.setTokenserverIndicator(getCurrentTokenServer().isBlank() && tokenServerUrlsFromYaml.length == 0);
        statusBar.add(Box.createHorizontalStrut(10));
        add(statusBar, BorderLayout.SOUTH);
        this.statusBar = statusBar;
        updateStatusBarIndicators();
        new Timer(3000, e -> updateStatusBarIndicators()).start();
    }

    private void updateStatusBarIndicators() {
        updateInputLocale();
        updateCapsLockState();
    }

    private JButton addAction(Action action) {
        return addAction(action, 5);
    }

    private JButton addAction(Action action, int borderSize) {
        final JButton button = new JButton();
        // let jbutton focus and rollover behavior behave as if it were inside a ToolBar
        button.addChangeListener(event -> button.setContentAreaFilled(button.isFocusOwner() || button.getModel().isRollover() || button.getModel().isPressed()));

        addSmallButtonProperties(action, button, borderSize);
        add(button);
        return button;
    }

    private static void addSmallButtonProperties(Action action, AbstractButton button, Integer borderSize) {
        button.setMargin(ZERO_INSETS);
        button.setBorder(BorderFactory.createEmptyBorder(borderSize, borderSize, borderSize, borderSize));
        button.setHideActionText(true);
        button.setAction(action);
        button.setFont(DEFAULT_FONT);
        button.setFocusable(false);
        button.setContentAreaFilled(false);
    }

    private void updateInputLocale() {
        String currentKeyboardLayout = InputContext.getInstance().getLocale().toString();
        if (!currentKeyboardLayout.equals(statusBar.getKeyboardLayout())) {
            statusBar.setKeyboardLayout(currentKeyboardLayout);
        }
    }

    private void updateCapsLockState() {
        boolean currentCapsLockState = Toolkit.getDefaultToolkit().getLockingKeyState(VK_CAPS_LOCK);
        if (currentCapsLockState != statusBar.isCapsLockOn()) {
            statusBar.setCapsLockIndicator(currentCapsLockState);
        }
    }

    protected void setTokenServerUrlsFromYaml(String[] tokenServerUrlsFromYaml) {
        this.tokenServerUrlsFromYaml = tokenServerUrlsFromYaml;
    }

    public void resetConnectionIndicators() {
        statusBar.resetPortStateIndicator();
        statusBar.resetPeerStateIndicator();
    }

    protected static JButton createButton(Action action) {
        return createButton(action, true);
    }

    protected static JButton createButton(Action action, boolean visible) {
        final JButton button = new JButton();
        addButtonProperties(action, button);
        button.setVisible(visible);
        return button;
    }

    protected static JToggleButton createToggleButton(Action action) {
        return createToggleButton(action, true);
    }

    protected static JToggleButton createToggleButton(Action action, boolean visible) {
        final JToggleButton button = new JToggleButton();
        addButtonProperties(action, button);
        button.setVisible(visible);
        return button;
    }

    protected static JToggleButton createToggleButton(Action action, boolean visible, boolean selected) {
        final JToggleButton button = createToggleButton(action, visible);
        button.setSelected(selected);
        return button;
    }

    private static void addButtonProperties(Action action, AbstractButton button) {
        button.setMargin(ZERO_INSETS);
        button.setHideActionText(true);
        button.setAction(action);
        button.setFont(DEFAULT_FONT);
        button.setRolloverIcon((Icon) action.getValue(ROLLOVER_ICON));
        button.setPressedIcon((Icon) action.getValue(PRESSED_ICON));
        button.setSelectedIcon((Icon) action.getValue(SELECTED_ICON));
        button.setFocusable(false);
        button.setDisabledIcon(null);
        button.setSelected(false);
    }

    private static Action createAction(String tooltipKey, String iconName, Runnable onAction) {
        final Action action = new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent ev) {
                onAction.run();
            }
        };
        action.putValue(Action.SHORT_DESCRIPTION, translate(tooltipKey));
        action.putValue(Action.SMALL_ICON, getOrCreateIcon(iconName));
        return action;
    }

    private Action createExitAction() {
        return createAction("exit.dayon", ImageNames.EXIT, this::doExit);
    }

    private Action createShowInfoAction() {
        final JLabel latestVersion = new JLabel();
        final Action showSystemInfo = createAction("system.info.show", ImageNames.INFO,
                () -> invokeLater(() -> showSystemInfoDialog(latestVersion)));
        new LatestVersionLabelUpdater(latestVersion).execute();
        return showSystemInfo;
    }

    private Action createShowHelpAction() {
        return createAction("help", ImageNames.HELP,
                () -> browse(getQuickStartURI(translate("quickstart.html"), frameType.getPrefix())));
    }

    private void showSystemInfoDialog(JLabel latestVersion) {
        final JPanel panel = createSystemInfoPanel(latestVersion);
        final Object[] options = {translate("ok")};
        JOptionPane.showOptionDialog(this, panel, translate("system.info"),
                JOptionPane.YES_NO_CANCEL_OPTION, JOptionPane.INFORMATION_MESSAGE,
                getOrCreateIcon(ImageNames.APP_LARGE), options, options[0]);
    }

    private JPanel createSystemInfoPanel(JLabel latestVersion) {
        final EmptyBorder marginLeft = new EmptyBorder(0, 2, 0, 0);
        final JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.PAGE_AXIS));
        panel.setPreferredSize(new Dimension(500, 300));

        final JLabel info = makeLink(new JLabel(composeLabelHtml("Dayon!", translate("synopsys"))), HTTP_HOME, marginLeft);
        final JLabel version = makeLink(new JLabel(
                composeLabelHtmlWithBuildNumber(translate("version.installed"), Version.get().toString(), getBuildNumber())),
                Version.RELEASE_LOCATION + Version.get(), marginLeft);
        makeLink(latestVersion, Version.RELEASE_LOCATION + Version.get().getLatestRelease(), marginLeft);

        panel.add(Box.createVerticalStrut(10));
        panel.add(info);
        panel.add(Box.createVerticalStrut(5));
        panel.add(version);
        panel.add(Box.createVerticalStrut(5));
        panel.add(latestVersion);
        panel.add(Box.createVerticalStrut(5));
        panel.add(createSystemPropertiesScrollPane());
        panel.add(Box.createVerticalStrut(5));
        panel.add(createInfoButtonsPanel());
        return panel;
    }

    private JLabel makeLink(JLabel label, String url, EmptyBorder marginLeft) {
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        label.setBorder(marginLeft);
        label.addMouseListener(new UrlMouseAdapter(url));
        label.setCursor(handCursor);
        return label;
    }

    private static JScrollPane createSystemPropertiesScrollPane() {
        final JTextArea props = new JTextArea(getSystemPropertiesEx());
        props.setEditable(false);
        props.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        final JScrollPane spane = new JScrollPane(props);
        spane.setAlignmentX(Component.LEFT_ALIGNMENT);
        return spane;
    }

    private static JPanel createInfoButtonsPanel() {
        final JPanel buttonsPanel = new JPanel(new GridLayout(1, 4));
        buttonsPanel.setAlignmentX(Component.LEFT_ALIGNMENT);
        buttonsPanel.add(createUrlButton("support", HTTP_SUPPORT));
        buttonsPanel.add(createUrlButton("feedback", HTTP_FEEDBACK));
        buttonsPanel.add(createUrlButton("privacy", HTTP_PRIVACY));
        buttonsPanel.add(createUrlButton("license", HTTP_LICENSE));
        return buttonsPanel;
    }

    private static JButton createUrlButton(String labelKey, String url) {
        final JButton button = new JButton(translate(labelKey));
        button.addMouseListener(new UrlMouseAdapter(url));
        return button;
    }

    protected Action createAssistedConnectionSettingsAction(NetworkAssistedEngine networkEngine) {
        return createConnectionSettingsAction(null, networkEngine);
    }

    protected Action createAssistantConnectionSettingsAction(NetworkAssistantEngine networkEngine) {
        return createConnectionSettingsAction(networkEngine, null);
    }

    private Action createConnectionSettingsAction(NetworkAssistantEngine networkAssistantEngine, NetworkAssistedEngine networkAssistedEngine) {
        final Action conf = new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent ev) {
                JFrame networkFrame = (JFrame) SwingUtilities.getRoot((Component) ev.getSource());
                final JTextField addressTextField = new JTextField();
                final JTextField portNumberTextField = new JTextField();
                final JCheckBox autoConnectCheckBox = new JCheckBox();
                final ButtonGroup tokenRadioGroup = new ButtonGroup();
                final JTextField customTokenTextField = new JTextField();
                final JComboBox<String> customTokenServersSelection = new JComboBox<>(tokenServerUrlsFromYaml);
                CompletableFuture<Boolean> upnpActive = ASSISTED.equals(frameType) ? networkAssistedEngine.isUpnpEnabled() : networkAssistantEngine.isUpnpEnabled();

                JPanel panel = createPanel(addressTextField, portNumberTextField, autoConnectCheckBox, tokenRadioGroup, customTokenTextField, customTokenServersSelection, upnpActive);
                final List<JTextField> turnServerFields = ASSISTANT.equals(frameType)
                        ? addTurnServerPanel(panel)
                        : List.of();

                final boolean ok = DialogFactory.showOkCancel(networkFrame, translate("connection.network"), panel, true,
                        () -> validateInputFields(addressTextField, portNumberTextField, tokenRadioGroup, customTokenTextField, customTokenServersSelection, turnServerFields));

                if (ok) {
                    String newTokenServerUrl = getSelectedTokenServerUrl(tokenRadioGroup, customTokenTextField, customTokenServersSelection);
                    statusBar.setTokenserverIndicator(newTokenServerUrl.isBlank() && tokenServerUrlsFromYaml.length == 0);
                    applyNetworkConfiguration(addressTextField, portNumberTextField, autoConnectCheckBox, newTokenServerUrl, turnServerFields, networkAssistantEngine, networkAssistedEngine);
                }
            }
        };
        conf.putValue(Action.SHORT_DESCRIPTION, translate("connection.settings"));
        conf.putValue(Action.SMALL_ICON, getOrCreateIcon(ImageNames.NETWORK_SETTINGS));
        return conf;
    }

    private void applyNetworkConfiguration(JTextField addressTextField, JTextField portNumberTextField, JCheckBox autoConnectCheckBox,
                                         String newTokenServerUrl, List<JTextField> turnServerFields, NetworkAssistantEngine networkAssistantEngine, NetworkAssistedEngine networkAssistedEngine) {
        if (ASSISTED.equals(frameType)) {
            updateAssistedNetworkConfiguration(addressTextField, portNumberTextField, autoConnectCheckBox, newTokenServerUrl, networkAssistedEngine);
        } else {
            updateAssistantNetworkConfiguration(portNumberTextField, newTokenServerUrl, autoConnectCheckBox, turnServerFields, networkAssistantEngine);
        }
    }

    private static String getSelectedTokenServerUrl(ButtonGroup tokenRadioGroup, JTextField customTokenTextField, JComboBox<String> customTokenServersSelection) {
        if (customTokenServersSelection.getItemCount() > 1) {
            return customTokenServersSelection.getSelectedItem().toString();
        }
        if (isCustomTokenServerSelected(tokenRadioGroup) && isValidUrl(customTokenTextField.getText().trim())) {
            return customTokenTextField.getText();
        }
        return "";
    }

    private JPanel createPanel(JTextField addressTextField, JTextField portNumberTextField, JCheckBox autoConnectCheckBox, ButtonGroup tokenRadioGroup,
                              JTextField customTokenTextField, JComboBox<String> customTokenServersSelection, CompletableFuture<Boolean> upnpActive) {
        final JPanel panel = new JPanel(new GridBagLayout());
        final String currentTokenServer = getCurrentTokenServer();
        final int gridy = ASSISTED.equals(frameType)
                ? addAssistedConfiguration(panel, 0, addressTextField, portNumberTextField, autoConnectCheckBox)
                : addAssistantConfiguration(panel, 0, portNumberTextField, autoConnectCheckBox, upnpActive);
        if (customTokenServersSelection.getItemCount() > 1) {
            addPreconfiguredTokenServerPanel(panel, gridy, customTokenServersSelection);
        } else {
            addTokenServerSelectionPanel(panel, gridy, tokenRadioGroup, customTokenTextField, currentTokenServer);
        }
        return panel;
    }

    private static void addTitle(JPanel panel, String key, int gridy) {
        final JLabel title = new JLabel(toUpperFirst(translate(key)));
        title.setFont(TITLE_FONT);
        panel.add(title, createGridBagConstraints(gridy));
    }

    private String getCurrentTokenServer() {
        if (ASSISTED.equals(frameType)) {
            return new NetworkAssistedEngineConfiguration().getTokenServerUrl();
        }
        return new NetworkAssistantEngineConfiguration().getTokenServerUrl();
    }

    private static int addAssistedConfiguration(JPanel panel, int gridy, JTextField addressTextField, JTextField portNumberTextField, JCheckBox autoConnectCheckBox) {
        final NetworkAssistedEngineConfiguration networkConfiguration = new NetworkAssistedEngineConfiguration();
        addTitle(panel, "assistant", gridy++);

        JPanel assistantPanel = new JPanel(new GridLayout(4, 2, 10, 5));
        assistantPanel.setBorder(BorderFactory.createEmptyBorder(10, 0, 0, 0));
        addressTextField.setText(networkConfiguration.getServerName());
        portNumberTextField.setText(format("%d", networkConfiguration.getServerPort()));
        autoConnectCheckBox.setSelected(networkConfiguration.isAutoConnect());

        assistantPanel.add(new JLabel(translate("connection.settings.assistantIpAddress")));
        assistantPanel.add(addressTextField);
        assistantPanel.add(new JLabel(translate("connection.settings.assistantPortNumber")));
        assistantPanel.add(portNumberTextField);
        assistantPanel.add(new JLabel(translate("connection.settings.autoConnect")));
        assistantPanel.add(autoConnectCheckBox);
        panel.add(assistantPanel, createGridBagConstraints(gridy++));
        return gridy;
    }

    private static int addAssistantConfiguration(JPanel panel, int gridy, JTextField portNumberTextField, JCheckBox autoConnectCheckBox, CompletableFuture<Boolean> upnpActive) {
        final NetworkAssistantEngineConfiguration networkConfiguration = new NetworkAssistantEngineConfiguration();
        addTitle(panel, "host", gridy++);

        JPanel upnpPanel = new JPanel(new GridLayout(1, 1, 10, 5));
        upnpPanel.setBorder(BorderFactory.createEmptyBorder(10, 0, 0, 0));
        JLabel upnpStatus = new JLabel(format("%s %s",
                format(translate(format("connection.settings.upnp.%s", upnpActive.join())), UPnP.getDefaultGatewayIP()),
                translate(format("connection.settings.portforward.%s", upnpActive.join()))));
        upnpPanel.add(upnpStatus);
        panel.add(upnpPanel, createGridBagConstraints(gridy++));

        JPanel portPanel = new JPanel(new GridLayout(2, 2, 10, 5));
        portPanel.setBorder(BorderFactory.createEmptyBorder(10, 0, 20, 0));
        portNumberTextField.setText(format("%d", networkConfiguration.getPort()));
        autoConnectCheckBox.setSelected(networkConfiguration.isAutoAccept());

        JLabel portNumberLabel = new JLabel(translate("connection.settings.portNumber"));
        portNumberLabel.setToolTipText(translate("connection.settings.portNumber.tooltip"));
        portPanel.add(portNumberLabel);
        portPanel.add(portNumberTextField);
        portPanel.add(new JLabel(translate("connection.settings.autoAccept")));
        portPanel.add(autoConnectCheckBox);
        panel.add(portPanel, createGridBagConstraints(gridy++));
        return gridy;
    }

    // only called when more than one preconfigured token server is available
    private static void addPreconfiguredTokenServerPanel(JPanel panel, int gridy, JComboBox<String> customTokenServersSelection) {
        addTitle(panel, "token.server", gridy++);
        JPanel tokenPanel = new JPanel(new GridLayout(1, 2, 10, 5));
        tokenPanel.setBorder(BorderFactory.createEmptyBorder(10, 0, 10, 0));
        tokenPanel.add(new JLabel(translate("token.custom.server")));
        customTokenServersSelection.setFont(new Font("Sans Serif", Font.PLAIN, 13));
        customTokenServersSelection.setSelectedItem(System.getProperty("dayon.tokenserver.url", ""));
        tokenPanel.add(customTokenServersSelection);
        panel.add(tokenPanel, createGridBagConstraints(gridy));
    }

    private static void addTokenServerSelectionPanel(JPanel panel, int gridy, ButtonGroup tokenRadioGroup,
                                                     JTextField customTokenTextField, String currentTokenServer) {
        addTitle(panel, "token.server", gridy++);

        JPanel tokenPanel = new JPanel(new GridLayout(2, 2, 10, 5));
        tokenPanel.setBorder(BorderFactory.createEmptyBorder(10, 0, 20, 0));

        JRadioButton defaultTokenRadio = new JRadioButton(translate("token.default.server"));
        defaultTokenRadio.setActionCommand("default");
        JRadioButton customTokenRadio = new JRadioButton(translate("token.custom.server"));
        customTokenRadio.setActionCommand(CUSTOM);
        tokenRadioGroup.add(defaultTokenRadio);
        tokenRadioGroup.add(customTokenRadio);

        boolean customTextFieldEditable = !currentTokenServer.isEmpty() && !currentTokenServer.equals(DEFAULT_TOKEN_SERVER_URL);
        if (!customTextFieldEditable) {
            defaultTokenRadio.setSelected(true);
            currentTokenServer = "";
        } else {
            customTokenRadio.setSelected(true);
        }

        JTextField defaultTokenTextField = new JTextField(DEFAULT_TOKEN_SERVER_URL);
        defaultTokenTextField.setEditable(false);
        defaultTokenTextField.setFocusable(false);
        customTokenTextField.setText(currentTokenServer);
        customTokenTextField.setEditable(customTextFieldEditable);

        defaultTokenRadio.addActionListener(evt -> {
            defaultTokenRadio.requestFocus();
            customTokenTextField.setEditable(false);
        });
        customTokenRadio.addActionListener(evt -> {
            customTokenTextField.requestFocus();
            customTokenTextField.setEditable(true);
        });

        tokenPanel.add(defaultTokenRadio);
        tokenPanel.add(defaultTokenTextField);
        tokenPanel.add(customTokenRadio);
        tokenPanel.add(customTokenTextField);
        panel.add(tokenPanel, createGridBagConstraints(gridy));
    }

    private static List<JTextField> addTurnServerPanel(JPanel panel) {
        addTitle(panel, "connection.settings.turn.servers", 10);
        final String[] servers = Preferences.getPreferences()
                .getStringPreference("assistant.network.turnServers", "")
                .split(",", -1);
        final JTextField firstServerField = new JTextField(servers[0].trim(), 50);
        final JTextField secondServerField = new JTextField(servers.length > 1 ? servers[1].trim() : "", 50);
        final List<JTextField> turnServerFields = Arrays.asList(firstServerField, secondServerField);

        final JPanel turnServerPanel = new JPanel(new GridLayout(2, 1, 0, 5));
        turnServerPanel.setBorder(BorderFactory.createEmptyBorder(10, 0, 10, 0));
        turnServerFields.forEach(turnServerPanel::add);
        panel.add(turnServerPanel, createGridBagConstraints(12));
        return turnServerFields;
    }

    private static String getTurnServerList(List<JTextField> turnServerFields) {
        return turnServerFields.stream()
            .map(field -> field.getText().trim())
            .filter(server -> !server.isEmpty())
            .distinct()
            .collect(java.util.stream.Collectors.joining(","));
    }

    private static String toUpperFirst(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    private String validateInputFields(JTextField addressTextField, JTextField portNumberTextField, ButtonGroup tokenRadioGroup, JTextField customTokenTextField, JComboBox<String> customTokenServersSelection, List<JTextField> turnServerFields) {
        String addressError = validateAddressText(addressTextField);
        if (addressError != null) {
            return addressError;
        }
        String portError = validatePortNumberText(portNumberTextField);
        if (portError != null) {
            return portError;
        }
        if (isCustomTokenServerSelected(tokenRadioGroup)) {
            return validateCustomTokenServer(customTokenTextField.getText().trim());
        }
        if (customTokenServersSelection.getItemCount() > 1) {
            return validateCustomTokenServer(customTokenServersSelection.getSelectedItem().toString());
        }
        for (JTextField turnServerTextField : turnServerFields) {
            if (!turnServerTextField.getText().isBlank()) {
                String turnServerError = validateTurnServerFormat(turnServerTextField);
                if (turnServerError != null) {
                    turnServerTextField.requestFocusInWindow();
                    return turnServerError;
                }
            }
        }
        return null;
    }

    private String validateAddressText(JTextField addressTextField) {
        if (!ASSISTED.equals(frameType)) {
            return null;
        }
        final String ipAddress = addressTextField.getText();
        if (ipAddress.isEmpty()) {
            return translate("connection.settings.emptyIpAddress");
        }
        if (!isValidIpAddressOrHostName(ipAddress)) {
            return translate("connection.settings.invalidIpAddress");
        }
        return null;
    }

    private static String validatePortNumberText(JTextField portNumberTextField) {
        final String portNumber = portNumberTextField.getText();
        if (portNumber.isEmpty()) {
            return translate("connection.settings.emptyPortNumber");
        }
        if (!isValidPortNumber(portNumber)) {
            return translate("connection.settings.invalidPortNumber");
        }
        return null;
    }

    private static String validateTurnServerFormat(JTextField turnServerTextField) {
        final Matcher m = TURN_ENTRY_REGEX.matcher(turnServerTextField.getText());
        if (m.matches()) {
            return null;
        }
        return translate("connection.settings.turn.server.invalid");
    }

    private static boolean isCustomTokenServerSelected(ButtonGroup tokenRadioGroup) {
        return tokenRadioGroup.getSelection() != null && CUSTOM.equals(tokenRadioGroup.getSelection().getActionCommand());
    }

    private static String validateCustomTokenServer(String tokenServer) {
        if (isValidUrl(tokenServer) && tokenServer.endsWith("/")) {
            final String tokenServerVersion = getTokenServerVersion(tokenServer);
            Log.debug("Token server version: " + tokenServerVersion);
            return validateTokenServerVersion(tokenServerVersion);
        }
        return translate("connection.settings.invalidTokenServer");
    }

    private static String validateTokenServerVersion(String tokenServerVersion) {
        if (tokenServerVersion != null) {
            String[] parts = tokenServerVersion.split("\\.");
            if (parts.length == 3) {
                int major = Integer.parseInt(parts[1]);
                int minor = Integer.parseInt(parts[2]);
                if (major < 1 || minor < 6) {
                    return translate("connection.settings.outdatedTokenServer", tokenServerVersion);
                }
                return null;
            }
        }
        return translate("connection.settings.invalidTokenServer");
    }

    private static void updateAssistedNetworkConfiguration(JTextField addressTextField, JTextField portNumberTextField, JCheckBox autoConnectCheckBox, String newTokenServerUrl, NetworkAssistedEngine networkEngine) {
        final NetworkAssistedEngineConfiguration newConfig = new NetworkAssistedEngineConfiguration(
                addressTextField.getText().trim(), Integer.parseInt(portNumberTextField.getText()), autoConnectCheckBox.isSelected(), newTokenServerUrl);

        if (!newConfig.equals(new NetworkAssistedEngineConfiguration())) {
            newConfig.persist();
            networkEngine.reconfigure(newConfig);
        }
    }

    private static void updateAssistantNetworkConfiguration(JTextField portNumberTextField, String newTokenServerUrl, JCheckBox autoConnectCheckBox, List<JTextField> turnServerFields, NetworkAssistantEngine networkEngine) {
        final NetworkAssistantEngineConfiguration oldConfig = new NetworkAssistantEngineConfiguration();
        final NetworkAssistantEngineConfiguration newConfig = new NetworkAssistantEngineConfiguration(
                Integer.parseInt(portNumberTextField.getText()), newTokenServerUrl, autoConnectCheckBox.isSelected(), getTurnServerList(turnServerFields));

        if (!newConfig.equals(oldConfig)) {
            manageRouterPorts(oldConfig.getPort(), newConfig.getPort(), null);
            newConfig.persist();
            networkEngine.reconfigure(newConfig);
        }
    }

    private static GridBagConstraints createGridBagConstraints(int gridy) {
        GridBagConstraints gc = new GridBagConstraints();
        gc.fill = HORIZONTAL;
        gc.gridx = 0;
        gc.gridy = gridy;
        return gc;
    }

    private static String getTokenServerVersion(String tokenServer) {
        CompletableFuture<String> future = CompletableFuture.supplyAsync(() -> {
            try {
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(tokenServer))
                        .header("User-Agent", USER_AGENT)
                        .timeout(Duration.ofSeconds(5))
                        .build();
                HttpResponse<String> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() != 200 || !response.body().startsWith("v.")) {
                    return null;
                }
                return response.body().trim();
            } catch (IOException | InterruptedException | SecurityException ex) {
                Log.error(format("Error checking token server %s", tokenServer), ex);
                if (ex instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                return null;
            }
        });
        return future.join();
    }

    private void addSizeAndPositionListener() {
        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent ev) {
                onSizeUpdated(getWidth(), getHeight());
            }

            @Override
            public void componentMoved(ComponentEvent ev) {
                onLocationUpdated(getX(), getY());
            }
        });
    }

    private void onSizeUpdated(int width, int height) {
        dimension.setSize(width, height);
        persistConfiguration();
    }

    private void onLocationUpdated(int x, int y) {
        position = new Position(x, y);
        persistConfiguration();
    }

    private void persistConfiguration() {
        configuration = new FrameConfiguration(position, dimension);
        configuration.persist(frameType);
    }

    private static String composeLabelHtml(String label, String url) {
        return format("<html>%s : <a href=''>%s</a></html>", label, url);
    }

    private static String composeLabelHtmlWithBuildNumber(String label, String url, String buildNumber) {
        if (buildNumber.isEmpty()) {
            return composeLabelHtml(label, url);
        }
        return format("<html>%s : <a href=''>%s</a> (build %s)</html>", label, url, buildNumber);
    }

    protected static void browse(String url) {
        try {
            browse(new URI(url));
        } catch (URISyntaxException ex) {
            Log.warn(ex);
        }
    }

    private static void browse(URI uri) {
        try {
            final String url = uri.toString();
            if (isSnapped()) {
                new ProcessBuilder(getSnapBrowserCommand(), url).start();
            } else if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(uri);
            } else if (isFlat()) {
                new ProcessBuilder(FLATPAK_BROWSER, url).start();
            } else {
                new ProcessBuilder("/bin/sh", "-c", format("xdg-open %1$s || sensible-browser %1$s || x-www-browser %1$s || open %1$s", url)).start();
            }
        } catch (IOException ex) {
            Log.warn(ex.getMessage());
        }
    }

    public ToolBar getToolBar() {
        return toolBar;
    }

    protected StatusBar getStatusBar() {
        return statusBar;
    }

    protected static JLabel getFingerprints() {
        return FINGERPRINTS;
    }

    protected void clearFingerprints() {
        if (biometricPanel != null) {
            biometricPanel.setVisible(false);
        }
        FINGERPRINTS.setText(null);
        FINGERPRINTS.setIcon(null);
        FINGERPRINTS.setCursor(null);
        FINGERPRINTS.removeMouseListener(CHAT_MOUSE_ADAPTER);
    }

    public void setFingerprints(String hash) {
        if (biometricPanel != null) {
            biometricPanel.setVisible(true);
        }
        FINGERPRINTS.setIcon(getOrCreateIcon(FINGERPRINT));
        FINGERPRINTS.setToolTipText(translate("startChat"));
        FINGERPRINTS.setText(hash + " ");
        FINGERPRINTS.setFont(DEFAULT_FONT);
        FINGERPRINTS.addMouseListener(CHAT_MOUSE_ADAPTER);
        FINGERPRINTS.setCursor(handCursor);
    }

    protected void setPreExistAction(Action exitAction) {
        preExitAction = exitAction;
    }

    private static class LatestVersionLabelUpdater extends SwingWorker<String, Void> {
        private final JLabel latestVersion;

        private LatestVersionLabelUpdater(JLabel latestVersion) {
            this.latestVersion = latestVersion;
        }

        @Override
        protected String doInBackground() {
            return Version.get().getLatestRelease();
        }

        @Override
        protected void done() {
            try {
                String latest = get();
                if (latest != null) {
                    latestVersion.setText(composeLabelHtml(translate("version.latest"), latest));
                }
            } catch (InterruptedException | ExecutionException e) {
                Log.warn("Swallowed", e);
                Thread.currentThread().interrupt();
            }
        }
    }

    private static class UrlMouseAdapter extends MouseAdapter {
        private final String url;

        UrlMouseAdapter(String url) {
            this.url = url;
        }

        @Override
        public void mouseClicked(MouseEvent e) {
            browse(url);
        }
    }

    private static class ChatMouseAdapter extends MouseAdapter {
        @Override
        public void mouseClicked(MouseEvent e) {
            String meetingName = FINGERPRINTS.getText().trim().replace(":", "-");
            browse(format(CHAT_URL, meetingName, meetingName));
        }
    }

    public void onClipboardSending() {}

    public void onClipboardSent() {}
}
