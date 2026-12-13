package mpo.dayon.assistant.gui;

import mpo.dayon.assistant.control.ControlEngine;
import mpo.dayon.assistant.decompressor.DeCompressorEngine;
import mpo.dayon.assistant.decompressor.DeCompressorEngineListener;
import mpo.dayon.assistant.network.NetworkAssistantEngineConfiguration;
import mpo.dayon.assistant.network.NetworkAssistantEngine;
import mpo.dayon.assistant.network.NetworkAssistantEngineListener;
import mpo.dayon.assistant.utils.NetworkUtilities;
import mpo.dayon.common.capture.CaptureEngineConfiguration;
import mpo.dayon.common.compressor.CompressorEngineConfiguration;
import mpo.dayon.common.capture.Capture;
import mpo.dayon.common.capture.Gray8Bits;
import mpo.dayon.common.error.FatalErrorHandler;
import mpo.dayon.common.gui.common.DialogFactory;
import mpo.dayon.common.gui.common.ImageNames;
import mpo.dayon.common.log.Log;
import mpo.dayon.common.monitoring.counter.*;
import mpo.dayon.common.network.ClipboardDispatcher;
import mpo.dayon.common.network.Token;
import mpo.dayon.common.network.transport.SessionTransport;
import mpo.dayon.common.squeeze.CompressionMethod;
import mpo.dayon.common.utils.Language;
import mpo.dayon.common.version.Version;

import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.*;
import java.awt.event.ActionEvent;
import java.awt.geom.AffineTransform;
import java.awt.image.AffineTransformOp;
import java.awt.image.BufferedImage;
import java.awt.image.ImagingOpException;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static java.awt.image.BufferedImage.TYPE_BYTE_GRAY;
import static java.awt.image.BufferedImage.TYPE_INT_ARGB_PRE;
import static java.lang.Math.abs;
import static java.lang.String.format;
import static java.lang.String.valueOf;
import static javax.swing.SwingConstants.HORIZONTAL;
import static mpo.dayon.common.babylon.Babylon.translate;
import static mpo.dayon.common.configuration.Configuration.DEFAULT_TOKEN_SERVER_URL;
import static mpo.dayon.common.gui.common.ImageUtilities.getOrCreateIcon;
import static mpo.dayon.common.network.NetworkEngine.*;
import static mpo.dayon.common.utils.SystemUtilities.*;

public class Assistant implements ClipboardOwner {

    private static final String PORT_PARAMS = "?port=%s&closed=%d&laddr=%s&v=1.5";

    private static final String TOKEN_PARAMS = "?token=%s&closed=%d&laddr=%s&v=1.5";

    private static final Token TOKEN = new Token(TOKEN_PARAMS);

    private String tokenServerUrl;

    private final NetworkAssistantEngine networkEngine;

    private BitCounter receivedBitCounter;

    private TileCounter receivedTileCounter;

    private SkippedTileCounter skippedTileCounter;

    private MergedTileCounter mergedTileCounter;

    private CaptureCompressionCounter captureCompressionCounter;

    private CaptureRateCounter captureRateCounter;

    private ArrayList<Counter<?>> counters;

    private AssistantFrame frame;

    private ControlEngine controlEngine;

    private AssistantConfiguration configuration;

    private NetworkAssistantEngineConfiguration networkConfiguration;

    private CaptureEngineConfiguration captureEngineConfiguration;

    private CompressorEngineConfiguration compressorEngineConfiguration;

    private final Object prevBufferLOCK = new Object();

    private byte[] prevBuffer = null;

    private int prevWidth = -1;

    private int prevHeight = -1;

    private String publicIp;

    private String activeIp;

    private final AtomicBoolean compatibilityModeActive = new AtomicBoolean(false);

    private volatile boolean sessionInterrupted;

    private String[] tokenServerUrlsFromYaml = {};

    public Assistant(String tokenServerUrl, String language) {
        if (tokenServerUrl != null) {
            tokenServerUrlsFromYaml = tokenServerUrl.split(",");
        }
        networkConfiguration = new NetworkAssistantEngineConfiguration();
        updateTokenServerUrl(tokenServerUrlsFromYaml.length > 0 ? tokenServerUrlsFromYaml[0] : "");

        this.configuration = new AssistantConfiguration();
        // has not been overridden by command line
        if (language == null && !Locale.getDefault().getLanguage().equals(configuration.getLanguage())) {
            Locale.setDefault(Locale.forLanguageTag(configuration.getLanguage()));
        }

        DeCompressorEngine decompressor = new DeCompressorEngine(new MyDeCompressorEngineListener());
        decompressor.start(8);

        networkEngine = new NetworkAssistantEngine(decompressor, mouse -> frame.onMouseLocationUpdated(mouse.getX(), mouse.getY()), this);
        networkEngine.configure(networkConfiguration);
        networkEngine.addListener(new MyNetworkAssistantEngineListener());
        networkEngine.initUpnp();

        captureEngineConfiguration = new CaptureEngineConfiguration();
        compressorEngineConfiguration = new CompressorEngineConfiguration();

        try {
            UIManager.setLookAndFeel(getDefaultLookAndFeel());
        } catch (Exception ex) {
            Log.warn("Could not set the L&F!", ex);
        }
        initGui();
    }

    public boolean hasTokenServerUrlFromYaml() {
        return tokenServerUrlsFromYaml.length > 0;
    }

    private void updateTokenServerUrl(String tokenServerUrl) {
        this.tokenServerUrl = getTokenServerUrl(tokenServerUrl, networkConfiguration.getTokenServerUrl()) + PORT_PARAMS;
        if (!this.tokenServerUrl.startsWith(DEFAULT_TOKEN_SERVER_URL)) {
            System.setProperty("dayon.custom.tokenServer", this.tokenServerUrl.substring(0, this.tokenServerUrl.indexOf('?')));
        } else {
            System.clearProperty("dayon.custom.tokenServer");
        }
    }

    private String getTokenServerUrl(String... urls) {
        return Arrays.stream(urls).filter(url -> url != null && !url.trim().isEmpty()).findFirst().orElse(DEFAULT_TOKEN_SERVER_URL);
    }

    private void initGui() {
        createCounters();
        if (frame != null) {
            clearToken();
            frame.dispose();
        }
        frame = new AssistantFrame(createAssistantActions(), counters, createLanguageSelection(), compatibilityModeActive.get(), networkEngine, tokenServerUrlsFromYaml);
        FatalErrorHandler.attachFrame(frame);
        controlEngine = new ControlEngine(networkEngine);
        frame.addListener(controlEngine);
        frame.setVisible(true);
    }

    private void createCounters() {
        captureRateCounter = new CaptureRateCounter("captureRate", translate("framesPerSecond"));
        captureRateCounter.start(1000);
        receivedBitCounter = new BitCounter("receivedBits", translate("networkBandwidth"));
        receivedBitCounter.start(1000);
        receivedTileCounter = new TileCounter("receivedTiles", translate("receivedTileNumber"));
        receivedTileCounter.start(1000);
        skippedTileCounter = new SkippedTileCounter("skippedTiles", translate("skippedCaptureNumber"));
        skippedTileCounter.start(1000);
        mergedTileCounter = new MergedTileCounter("mergedTiles", translate("mergedCaptureNumber"));
        mergedTileCounter.start(1000);
        captureCompressionCounter = new CaptureCompressionCounter("captureCompression", translate("captureCompression"));
        captureCompressionCounter.start(1000);
        counters = new ArrayList<>(Arrays.asList(captureRateCounter, receivedBitCounter, receivedTileCounter, skippedTileCounter, mergedTileCounter, captureCompressionCounter));
    }

    private Action createSimpleAction(Runnable runnable, String shortDescKey, String imageName, boolean enabled) {
        final Action act = new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent ev) {
                runnable.run();
            }
        };
        act.setEnabled(enabled);
        act.putValue(Action.SHORT_DESCRIPTION, translate(shortDescKey));
        act.putValue(Action.SMALL_ICON, getOrCreateIcon(imageName));
        return act;
    }

    private AssistantActions createAssistantActions() {
        AssistantActions assistantActions = new AssistantActions();
        assistantActions.setIpAddressAction(createWhatIsMyIpAction());
        assistantActions.setCaptureEngineConfigurationAction(createCaptureConfigurationAction());
        assistantActions.setCompressionEngineConfigurationAction(createCompressionConfigurationAction());
        assistantActions.setResetAction(createResetAction());
        assistantActions.setTokenAction(createTokenAction());
        assistantActions.setRemoteClipboardRequestAction(createRemoteClipboardRequestAction());
        assistantActions.setRemoteClipboardSetAction(createRemoteClipboardUpdateAction());
        assistantActions.setSendFilesAction(createSendFilesAction());
        assistantActions.setReceiveFilesAction(createReceiveFilesAction());
        assistantActions.setScreenshotRequestAction(createScreenshotRequestAction());
        assistantActions.setStartAction(createStartAction());
        assistantActions.setStopAction(createStopAction());
        assistantActions.setToggleCompatibilityModeAction(createToggleCompatibilityModeAction());
        assistantActions.setPreExitAction(createPreExitAction());
        return assistantActions;
    }

    private void clearToken() {
        TOKEN.reset();
        JButton button = (JButton) frame.getActions().getTokenAction().getValue("button");
        if (button != null) {
            button.setText("");
            button.setToolTipText(translate("token.create.msg"));
        }
        frame.resetConnectionIndicators();
    }

    private void stopNetwork(boolean exit) {
        frame.hideSpinner();
        networkEngine.cancel(exit);
    }

    @Override
    public void lostOwnership(Clipboard clipboard, Transferable transferable) {
        Log.debug("Lost clipboard ownership");
    }

    private Action createWhatIsMyIpAction() {
        final Action ip = new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent ev) {
                final JButton button = (JButton) ev.getSource();
                final JPopupMenu choices = new JPopupMenu();

                final JMenuItem publicIpItem = new JMenuItem(translate("ipAddressPublic", publicIp));
                publicIpItem.addActionListener(ev15 -> {
                    button.setText(publicIp);
                    setActiveIp(publicIp);
                });
                choices.add(publicIpItem);

                if (publicIp == null) {
                    CompletableFuture.supplyAsync(networkEngine::resolvePublicIp).thenAcceptAsync(ip -> {
                        if (ip != null) {
                            button.setText(ip);
                            publicIp = ip;
                            publicIpItem.setText(translate("ipAddressPublic", ip));
                        } else {
                            JOptionPane.showMessageDialog(frame, translate("ipAddress.msg2"), translate("ipAddress"), JOptionPane.ERROR_MESSAGE);
                        }
                    });
                }

                NetworkUtilities.getInetAddresses().stream().map(JMenuItem::new).forEach(item -> {
                    item.addActionListener(ev14 -> {
                        String address = item.getText().split("%", 2)[0];
                        button.setText(address);
                        setActiveIp(address);
                    });
                    choices.add(item);
                });

                choices.addSeparator();
                choices.add(getJMenuItemCopyIpAndPort(button));

                // -- display the menu
                // ---------------------------------------------------------------------------------

                final Point where = MouseInfo.getPointerInfo().getLocation();

                SwingUtilities.convertPointFromScreen(where, frame);
                choices.show(frame, where.x, where.y);
                final Point frameLocation = frame.getLocationOnScreen();
                final Point toolbarLocation = frame.getToolBar().getLocationOnScreen();
                choices.setLocation(frameLocation.x + 20, toolbarLocation.y + frame.getToolBar().getHeight());
            }

            private void setActiveIp(String address) {
                if (!address.equals(activeIp)) {
                    if (activeIp != null || !address.equals(publicIp)) {
                        clearToken();
                    }
                    activeIp = address;
                }
            }
        };
        // ...
        ip.putValue(Action.SHORT_DESCRIPTION, translate("ipAddress.msg1"));
        ip.putValue(Action.SMALL_ICON, getOrCreateIcon(ImageNames.NETWORK_ADDRESS));
        return ip;
    }

    private JMenuItem getJMenuItemCopyIpAndPort(JButton button) {
        final JMenuItem menuItem = new JMenuItem(translate("copy.msg"));
        menuItem.addActionListener(ev12 -> {
            final String url = button.getText() + " " + networkConfiguration.getPort();
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(url), this);
        });
        return menuItem;
    }

    private Action createRemoteClipboardRequestAction() {
        return createSimpleAction(this::sendRemoteClipboardRequest, "clipboard.getRemote", ImageNames.DOWN, true);
    }

    private Action createRemoteClipboardUpdateAction() {
        return createSimpleAction(this::sendLocalClipboard, "clipboard.setRemote", ImageNames.UP, true);
    }

    private Action createSendFilesAction() {
        return createSimpleAction(() -> sendFiles(), "send.files", ImageNames.UPLOAD, true);
    }

    private Action createReceiveFilesAction() {
        return createSimpleAction(() -> receiveFiles(), "receive.files", ImageNames.DOWNLOAD, true);
    }

    private void sendLocalClipboard() {
        ClipboardDispatcher.sendClipboard(networkEngine, frame, this);
    }

    /**
     * Should not block (!)
     */
    private void sendRemoteClipboardRequest() {
        Log.info("Requesting remote clipboard");
        frame.onClipboardRequested();
        // Ok as very few of that (!)
        new Thread(networkEngine::sendRemoteClipboardRequest, "RemoteClipboardRequest").start();
    }

    /**
     * Should not block (!)
     */
    private void sendFiles() {
        JFileChooser fileChooser = new JFileChooser();
        fileChooser.setMultiSelectionEnabled(true);
        int result = fileChooser.showOpenDialog(frame);
        if (result != JFileChooser.APPROVE_OPTION) {
            return;
        }
        List<File> selectedFiles = FileUtilities.getReadableFiles(fileChooser.getSelectedFiles());
        if (selectedFiles.isEmpty()) {
            Log.debug("No readable files selected");
            return;
        }
        long totalFilesSize = FileUtilities.calculateTotalFileSize(selectedFiles);
        String basePath = selectedFiles.get(0).getParent();
        frame.onClipboardSending();
        new Thread(() -> {
            if (networkEngine.sendClipboardFiles(selectedFiles, totalFilesSize, basePath)) {
                Log.info("Files sent successfully");
            } else {
                Log.debug("File transfer did not send any file");
            }
            networkEngine.sendClipboardTransferComplete();
            frame.onClipboardSent();
        }, "sendFiles").start();
    }

    /**
     * Should not block (!)
     */
    private void receiveFiles() {
        Log.info("Requesting files from peer");
        frame.onClipboardRequested();
        new Thread(networkEngine::sendRemoteClipboardRequest, "RemoteClipboardRequest").start();
    }

    private Action createCaptureConfigurationAction() {
        final Action configure = new AbstractAction() {

            @Override
            public void actionPerformed(ActionEvent ev) {
                JFrame captureFrame = (JFrame) SwingUtilities.getRoot((Component) ev.getSource());

                final JPanel pane = new JPanel();
                pane.setLayout(new GridLayout(3, 2, 10, 10));

                final JLabel tickLbl = new JLabel(translate("tick"));
                tickLbl.setToolTipText(translate("tick.tooltip"));
                final JSlider tickMillisSlider = new JSlider(HORIZONTAL, 50, 1000, captureEngineConfiguration.getCaptureTick());
                final Properties tickLabelTable = new Properties(3);
                JLabel actualTick = new JLabel(format("  %dms  ", tickMillisSlider.getValue()));
                tickLabelTable.put(50, new JLabel(translate("min")));
                tickLabelTable.put(550, actualTick);
                tickLabelTable.put(1000, new JLabel(translate("max")));
                tickMillisSlider.setLabelTable(tickLabelTable);
                tickMillisSlider.setMajorTickSpacing(50);
                tickMillisSlider.setPaintTicks(true);
                tickMillisSlider.setPaintLabels(true);
                pane.add(tickLbl);
                pane.add(tickMillisSlider);

                final JLabel grayLevelsLbl = new JLabel(translate("grays"));
                final JSlider grayLevelsSlider = new JSlider(HORIZONTAL, 0, 6, 6 - captureEngineConfiguration.getCaptureQuantization().ordinal());
                final Properties grayLabelTable = new Properties(3);
                JLabel actualLevels = new JLabel(format("  %d  ", toGrayLevel(grayLevelsSlider.getValue()).getLevels()));
                if (!networkConfiguration.isMonochromePeer()) {
                    grayLabelTable.put(0, new JLabel(translate("min")));
                    grayLabelTable.put(3, actualLevels);
                } else {
                    grayLabelTable.put(3, new JLabel(translate("min")));
                    grayLevelsSlider.setMinimum(3);
                }
                grayLabelTable.put(6, new JLabel(translate("max")));
                grayLevelsSlider.setLabelTable(grayLabelTable);
                grayLevelsSlider.setMajorTickSpacing(1);
                grayLevelsSlider.setPaintTicks(true);
                grayLevelsSlider.setPaintLabels(true);
                grayLevelsSlider.setSnapToTicks(true);
                pane.add(grayLevelsLbl).setEnabled(!captureEngineConfiguration.isCaptureColors());
                pane.add(grayLevelsSlider).setEnabled(!captureEngineConfiguration.isCaptureColors());

                final JLabel colorsLbl = new JLabel(translate("colors"));
                final JCheckBox colorsCb = new JCheckBox();
                colorsCb.setSelected(captureEngineConfiguration.isCaptureColors());
                pane.add(colorsLbl).setEnabled(!networkConfiguration.isMonochromePeer());
                pane.add(colorsCb).setEnabled(!networkConfiguration.isMonochromePeer());

                final AtomicBoolean dirty = new AtomicBoolean(false);
                tickMillisSlider.addChangeListener(e -> {
                    actualTick.setText(tickMillisSlider.getValue() < 1000 ? format("%dms", tickMillisSlider.getValue()) : "1s");
                    if (!tickMillisSlider.getValueIsAdjusting()) {
                        sendCaptureConfiguration(new CaptureEngineConfiguration(tickMillisSlider.getValue(),
                                toGrayLevel(grayLevelsSlider.getValue()), captureEngineConfiguration.isCaptureColors()));
                    }
                });
                grayLevelsSlider.addChangeListener(e -> {
                    actualLevels.setText(format("%d", toGrayLevel(grayLevelsSlider.getValue()).getLevels()));
                    if (!grayLevelsSlider.getValueIsAdjusting() && !captureEngineConfiguration.isCaptureColors()) {
                        sendCaptureConfiguration(new CaptureEngineConfiguration(tickMillisSlider.getValue(),
                                toGrayLevel(grayLevelsSlider.getValue()), false));
                    }
                });
                colorsCb.addActionListener(e -> {
                    grayLevelsLbl.setEnabled(!colorsCb.isSelected());
                    grayLevelsSlider.setEnabled(!colorsCb.isSelected());
                    dirty.set(true); // colors changed, will need to send new configuration to the assisted after ok has been clicked
                });

                final boolean ok = DialogFactory.showOkCancel(captureFrame, translate("capture"), pane, true, null);

                if (ok) {
                    final CaptureEngineConfiguration newCaptureEngineConfiguration = new CaptureEngineConfiguration(tickMillisSlider.getValue(),
                            toGrayLevel(grayLevelsSlider.getValue()), colorsCb.isSelected());
                    updateCaptureConfiguration(newCaptureEngineConfiguration, dirty.get());
                }
            }
        };
        configure.putValue(Action.SHORT_DESCRIPTION, translate("capture.settings"));
        configure.putValue(Action.SMALL_ICON, getOrCreateIcon(ImageNames.CAPTURE_SETTINGS));
        return configure;
    }

    private void updateCaptureConfiguration(CaptureEngineConfiguration newCaptureEngineConfiguration, boolean isDirty) {
        if (!newCaptureEngineConfiguration.equals(captureEngineConfiguration)) {
            captureEngineConfiguration = newCaptureEngineConfiguration;
            captureEngineConfiguration.persist();
            if (isDirty) {
                sendCaptureConfiguration(captureEngineConfiguration);
            }
        }
    }

    private static Gray8Bits toGrayLevel(int value) {
        return Gray8Bits.values()[6 - value];
    }

    /**
     * Should not block (!)
     */
    private void sendCaptureConfiguration(final CaptureEngineConfiguration captureEngineConfiguration) {
        // Ok as very few of that (!)
        new Thread(() -> networkEngine.sendCaptureConfiguration(captureEngineConfiguration), "CaptureEngineSettingsSender").start();
    }

    private Action createCompressionConfigurationAction() {
        final Action configure = new AbstractAction() {

            @Override
            public void actionPerformed(ActionEvent ev) {
                JFrame compressionFrame = (JFrame) SwingUtilities.getRoot((Component) ev.getSource());

                final JPanel pane = new JPanel();
                pane.setLayout(new GridLayout(4, 2, 10, 10));

                final JLabel methodLbl = new JLabel(translate("compression.method"));
                // testing only: final JComboBox<CompressionMethod> methodCb = new JComboBox<>(CompressionMethod.values());
                final JComboBox<CompressionMethod> methodCb = new JComboBox<>(Stream.of(CompressionMethod.values()).filter(e -> !e.equals(CompressionMethod.NONE)).toArray(CompressionMethod[]::new));
                methodCb.setSelectedItem(compressorEngineConfiguration.getMethod());
                pane.add(methodLbl);
                pane.add(methodCb);

                final JLabel useCacheLbl = new JLabel(translate("compression.cache.usage"));
                final JCheckBox useCacheCb = new JCheckBox();
                useCacheCb.setSelected(compressorEngineConfiguration.useCache());
                pane.add(useCacheLbl);
                pane.add(useCacheCb);

                final JLabel maxSizeLbl = new JLabel(translate("compression.cache.max"));
                maxSizeLbl.setToolTipText(translate("compression.cache.max.tooltip"));
                final JTextField maxSizeTf = new JTextField(valueOf(compressorEngineConfiguration.getCacheMaxSize()));
                pane.add(maxSizeLbl);
                pane.add(maxSizeTf);

                final JLabel purgeSizeLbl = new JLabel(translate("compression.cache.purge"));
                purgeSizeLbl.setToolTipText(translate("compression.cache.purge.tooltip"));
                final JTextField purgeSizeTf = new JTextField(valueOf(compressorEngineConfiguration.getCachePurgeSize()));
                pane.add(purgeSizeLbl);
                pane.add(purgeSizeTf);

                useCacheCb.addActionListener(ev1 -> {
                    maxSizeLbl.setEnabled(useCacheCb.isSelected());
                    maxSizeTf.setEnabled(useCacheCb.isSelected());
                    purgeSizeLbl.setEnabled(useCacheCb.isSelected());
                    purgeSizeTf.setEnabled(useCacheCb.isSelected());
                });

                maxSizeLbl.setEnabled(useCacheCb.isSelected());
                maxSizeTf.setEnabled(useCacheCb.isSelected());
                purgeSizeLbl.setEnabled(useCacheCb.isSelected());
                purgeSizeTf.setEnabled(useCacheCb.isSelected());

                final boolean ok = DialogFactory.showOkCancel(compressionFrame, translate("compression"), pane, true, () -> {
                    String errorMessage = validateCacheValue(maxSizeTf);
                    if (errorMessage != null) {
                        return errorMessage;
                    }
                    return validatePurgeValue(purgeSizeTf, Integer.parseInt(maxSizeTf.getText()));
                });

                if (ok) {
                    final CompressorEngineConfiguration newCompressorEngineConfiguration = new CompressorEngineConfiguration((CompressionMethod) methodCb.getSelectedItem(),
                            useCacheCb.isSelected(), Integer.parseInt(maxSizeTf.getText()), Integer.parseInt(purgeSizeTf.getText()));
                    if (!newCompressorEngineConfiguration.equals(compressorEngineConfiguration)) {
                        compressorEngineConfiguration = newCompressorEngineConfiguration;
                        compressorEngineConfiguration.persist();

                        sendCompressorConfiguration(compressorEngineConfiguration);
                    }
                }
            }
        };
        configure.putValue(Action.SHORT_DESCRIPTION, translate("compression.settings"));
        configure.putValue(Action.SMALL_ICON, getOrCreateIcon(ImageNames.COMPRESSION_SETTINGS));
        return configure;
    }

    private static String validatePurgeValue(JTextField purgeSizeTf, int maxValue) {
        final String purge = purgeSizeTf.getText();
        if (purge.isEmpty()) {
            return translate("compression.cache.purge.msg1");
        }
        final int purgeValue;
        try {
            purgeValue = Integer.parseInt(purge);
        } catch (NumberFormatException ex) {
            return translate("compression.cache.purge.msg2");
        }
        if (purgeValue <= 0) {
            return translate("compression.cache.purge.msg3");
        }
        if (purgeValue >= maxValue) {
            return translate("compression.cache.purge.msg4");
        }
        return null;
    }

    private static String validateCacheValue(JTextField maxSizeTf) {
        String max = maxSizeTf.getText();
        if (max.isEmpty()) {
            return translate("compression.cache.max.msg1");
        }
        int maxValue;
        try {
            maxValue = Integer.parseInt(max);
        } catch (NumberFormatException ex) {
            return translate("compression.cache.max.msg2");
        }
        if (maxValue < 1) {
            maxSizeTf.setText("1");
            return translate("compression.cache.max.msg3");
        }
        if (maxValue > 129600) {
            maxSizeTf.setText("129600");
            return translate("compression.cache.max.msg4");
        }
        return null;
    }

    /**
     * Should not block (!)
     */
    private void sendCompressorConfiguration(final CompressorEngineConfiguration compressorEngineConfiguration) {
        // Ok as very few of that (!)
        new Thread(() -> networkEngine.sendCompressorConfiguration(compressorEngineConfiguration), "CompressorEngineSettingsSender").start();
    }

    private Action createResetAction() {
        return createSimpleAction(() -> sendCaptureConfiguration(captureEngineConfiguration), "capture.reset", ImageNames.RESET_CAPTURE, true);
    }

    private Action createTokenAction() {

        final Action tokenAction = new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent ev) {
                final JButton button = (JButton) ev.getSource();
                this.putValue("button", button);
                frame.onRequestingToken();
                CompletableFuture.supplyAsync(() -> {
                    if (publicIp == null && activeIp == null) {
                        publicIp = networkEngine.resolvePublicIp();
                    }
                    try {
                        requestToken();
                    } catch (IOException | InterruptedException | SecurityException ex) {
                        Log.error("Could not obtain token", ex);
                        JOptionPane.showMessageDialog(frame, translate("token.create.error.msg"), translate("connection.settings.token"), JOptionPane.ERROR_MESSAGE);
                        if (ex instanceof InterruptedException) {
                            Thread.currentThread().interrupt();
                        }
                    }
                    Log.debug("Current publicIp: " + publicIp + ", activeIp: " + activeIp);
                    return TOKEN;
                }).thenAcceptAsync(token -> {
                    if (token.getTokenString() != null) {
                        button.setFont(new Font("Sans Serif", Font.BOLD, 17));
                        button.setIconTextGap(10);
                        button.setText(token.getTokenString());
                        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(token.getTokenString()), null);
                    }
                    networkEngine.start(compatibilityModeActive.get(), TOKEN);
                });
            }
        };
        tokenAction.putValue("token", TOKEN.getTokenString());
        tokenAction.putValue(Action.SHORT_DESCRIPTION, translate("token.create.msg"));
        tokenAction.putValue(Action.SMALL_ICON, getOrCreateIcon(ImageNames.KEY));
        return tokenAction;
    }

    private void requestToken() throws IOException, InterruptedException, SecurityException {
        if (!compatibilityModeActive.get() && publicIp != null && (publicIp.equals(activeIp) || activeIp == null)) {
            boolean closed = !networkEngine.selfTest(publicIp, networkConfiguration.getPort());
            String iceInfo = null;
            if (closed) {
                networkEngine.initIceAgent();
                iceInfo = networkEngine.getLocalSdpDesc();
            }
            Log.debug("Port is " + (closed ? "closed" : "open"));
            getToken(closed, networkEngine.getLocalAddress(), activeIp, iceInfo);
        } else {
            Log.debug("Assuming port is open");
            isOwnPortAccessible.set(true);
            getToken(false, networkEngine.getLocalAddress(), activeIp, null);
        }
    }

    private void getToken(boolean closed, String localAddress, String activeAddress, String iceInfo) throws IOException, InterruptedException, SecurityException {
        String query = format(tokenServerUrl, networkConfiguration.getPort(), closed ? 1 : 0, nullToZeroStr(localAddress));
        if (activeAddress != null && !activeAddress.equals(publicIp)) {
            query += "&addr=" + activeAddress;
        }
        query = appendIceParam(query, iceInfo);
        Log.debug("Requesting token using: " + query);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(query))
                .header("User-Agent", USER_AGENT)
                .timeout(Duration.ofSeconds(5))
                .build();
        final HttpResponse<String> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("Failed to obtain token, status code: " + response.statusCode());
        }
        TOKEN.setTokenString(limit(response.body()));
    }

    private String limit(String string) {
        return string == null ? null : string.substring(0, Math.min(string.trim().length(), 10));
    }

    private Action createStartAction() {
        return createSimpleAction(() -> new NetWorker().execute(), "start.session", ImageNames.START, false);
    }

    private Action createStopAction() {
        return createSimpleAction(() -> stopNetwork(false), "stop.session", ImageNames.STOP, false);
    }

    private Action createPreExitAction() {
        return createSimpleAction(() -> stopNetwork(true), "exit", ImageNames.STOP, false);
    }

    private Action createToggleCompatibilityModeAction() {
        final Action compatibilityMode = new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent ev) {
                compatibilityModeActive.set(!compatibilityModeActive.get());
                clearToken();
                if (compatibilityModeActive.get()) {
                    JOptionPane.showMessageDialog(frame, translate("compatibility.mode.info"),
                            translate("compatibility.mode.active"), JOptionPane.WARNING_MESSAGE);
                }
                frame.repaint();
            }
        };
        compatibilityMode.putValue(Action.SHORT_DESCRIPTION, translate("compatibility.mode"));
        compatibilityMode.putValue(Action.SMALL_ICON, getOrCreateIcon(ImageNames.COMPATIBILITY));
        return compatibilityMode;
    }

    private JComboBox<Language> createLanguageSelection() {
        final JComboBox<Language> languageSelection = new JComboBox<>(Language.values());
        languageSelection.setMaximumRowCount(languageSelection.getItemCount());
        languageSelection.setBorder(BorderFactory.createEmptyBorder(7, 3, 6, 2));
        languageSelection.setFocusable(false);
        languageSelection.setToolTipText(translate("changeLanguage"));
        languageSelection.setSelectedItem(Arrays.stream(Language.values()).filter(e -> e.getShortName().equals(Locale.getDefault().getLanguage())).findFirst().orElse(Language.EN));
        languageSelection.setRenderer(new LanguageRenderer());
        languageSelection.addActionListener(ev -> {
                Locale.setDefault(Locale.forLanguageTag(valueOf(languageSelection.getSelectedItem())));
                Log.info(format("New language %s", Locale.getDefault().getLanguage()));
                configuration = new AssistantConfiguration(Locale.getDefault().getLanguage());
                configuration.persist();
                initGui();
            }
        );
        return languageSelection;
    }

    private static class LanguageRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
            super.getListCellRendererComponent(list, ((Language) value).getName(), index, isSelected, cellHasFocus);
            return this;
        }
    }

    private Action createScreenshotRequestAction() {
        return createSimpleAction(() -> new Thread(networkEngine::sendScreenshotRequest, "ScreenshotRequest").start(), "send.prtScrKey", ImageNames.CAM, false);
    }

    private class NetWorker extends SwingWorker<String, String> {
        @Override
        protected String doInBackground() {
            if (!isCancelled()) {
                startNetwork();
            }
            return null;
        }

        private void startNetwork() {
            frame.onGettingReady();
            if (publicIp == null) {
                publicIp = networkEngine.resolvePublicIp();
            }
            // only show warning if started without token
            if (TOKEN.getTokenString() == null && !networkEngine.selfTest(publicIp, networkConfiguration.getPort())) {
                JOptionPane.showMessageDialog(frame, translate("port.error.msg1", networkConfiguration.getPort(), networkConfiguration.getPort()), translate("port.error"), JOptionPane.WARNING_MESSAGE);
            }
            networkEngine.start(compatibilityModeActive.get(), TOKEN);
        }

        @Override
        protected void done() {
            try {
                if (!isCancelled()) {
                    super.get();
                    Log.debug("NetWorker is done");
                }
            } catch (InterruptedException | ExecutionException ie) {
                Log.info("NetWorker was cancelled");
                Thread.currentThread().interrupt();
            }
        }
    }

    private class MyDeCompressorEngineListener implements DeCompressorEngineListener {
        /**
         * Called from within THE de-compressor engine thread => prevBuffer
         * usage (!)
         */
        @Override
        public void onDeCompressed(Capture capture, int cacheHits, double compressionRatio) {
            final AbstractMap.SimpleEntry<BufferedImage, byte[]> image;
            // synchronized because of the reset onStarting()
            synchronized (prevBufferLOCK) {
                image = capture.createBufferedImage(prevBuffer, prevWidth, prevHeight);
                prevBuffer = image.getValue();
                prevWidth = image.getKey().getWidth();
                prevHeight = image.getKey().getHeight();
            }
            if (frame.getFitToScreenActivated()) {
                if (frame.getCanvas() == null) {
                    frame.computeScaleFactors(prevWidth, prevHeight);
                }
                // required as the canvas might have been reset if keepAspectRatio caused a resizing of the window
                final Dimension canvasDimension = frame.getCanvas();
                if (canvasDimension != null) {
                    frame.onCaptureUpdated(scaleImage(image.getKey(), canvasDimension.width, canvasDimension.height));
                }
            } else {
                frame.onCaptureUpdated(image.getKey());
            }
            receivedTileCounter.add(capture.getDirtyTileCount(), cacheHits);
            skippedTileCounter.add(capture.getSkipped());
            mergedTileCounter.add(capture.getMerged());
            captureCompressionCounter.add(capture.getDirtyTileCount(), compressionRatio);
            captureRateCounter.add(1);
        }

        private BufferedImage scaleImage(BufferedImage image, int width, int height) {
            AffineTransform scaleTransform = AffineTransform.getScaleInstance(frame.getxFactor(), frame.getyFactor());
            try {
                AffineTransformOp bilinearScaleOp = new AffineTransformOp(scaleTransform, AffineTransformOp.TYPE_BILINEAR);
                return bilinearScaleOp.filter(image, new BufferedImage(abs(width), abs(height), image.getType() == 0 ? TYPE_INT_ARGB_PRE : TYPE_BYTE_GRAY));
            } catch (ImagingOpException e) {
                Log.error(e.getMessage());
                return image;
            }
        }
    }


    private class MyNetworkAssistantEngineListener implements NetworkAssistantEngineListener {
        @Override
        public void onReady() {
            frame.onReady();
        }

        /**
         * Should not block as called from the network receiving thread (!)
         */
        @Override
        public void onStarting(int port, boolean isPortAccessible) {
            frame.onHttpStarting(port, isPortAccessible);
            synchronized (prevBufferLOCK) {
                prevBuffer = null;
                prevWidth = -1;
                prevHeight = -1;
            }
        }

        @Override
        public void onCheckingPeerStatus(boolean active) {
            frame.onCheckingPeerStatus(active);
        }

        @Override
        public void onPeerIsAccessible(String address, int port, boolean isPeerAccessible) {
            if (!isPeerAccessible) {
                frame.onHttpStarting(port, false);
            }
            frame.onPeerIsAccessible(address, port, isPeerAccessible);
        }

        /**
         * Should not block as called from the network receiving thread (!)
         */
        @Override
        public void onConnecting() {
            Toolkit.getDefaultToolkit().beep();
        }

        /**
         * Should not block as called from the network receiving thread (!)
         */
        @Override
        public boolean onAccepted(SessionTransport connection, boolean autoAccept) {
            return frame.onAccepted(connection, autoAccept);
        }

        /**
         * Should not block as called from the network receiving thread (!)
         */
        @Override
        public void onConnected(SessionTransport connection, char osId, String inputLocale, int peerMajorVersion) {
            assureCompatibility(peerMajorVersion);
            if (sessionInterrupted) {
                sessionInterrupted = false;
                sendCaptureConfiguration(captureEngineConfiguration);
            } else {
                sendEngineConfigurations();
            }
            frame.resetCanvas();
            frame.onSessionStarted(osId, inputLocale, peerMajorVersion);
        }

        private void assureCompatibility(int peerMajorVersion) {
            if (!Version.isColoredVersion(peerMajorVersion) && (captureEngineConfiguration.isCaptureColors() || captureEngineConfiguration.getCaptureQuantization().getLevels() < Gray8Bits.X_32.getLevels())) {
                Log.warn(format("Pre color v%d.x.x peer detected: CaptureEngineConfiguration adjusted to %s", peerMajorVersion, Gray8Bits.X_128));
                captureEngineConfiguration = new CaptureEngineConfiguration(captureEngineConfiguration.getCaptureTick(), Gray8Bits.X_128, false);
                captureEngineConfiguration.persist();
            }
        }

        private void sendEngineConfigurations() {
            new Thread(() -> {
                networkEngine.sendCompressorConfiguration(compressorEngineConfiguration);
                // Apply the capture reset after resetting the assisted's compression cache.
                networkEngine.sendCaptureConfiguration(captureEngineConfiguration);
            }, "EngineSettingsSender").start();
        }

        @Override
        public void onFingerprinted(String fingerprints) {
            if (null == fingerprints) {
                fingerprints = translate("compatibility.mode.enable");
            }
            frame.setFingerprints(fingerprints);
        }

        /**
         * Should not block as called from the network receiving thread (!)
         */
        @Override
        public void onByteReceived(int count) {
            receivedBitCounter.add(8d * count);
        }

        /**
         * Should not block as called from the network receiving thread (!)
         */
        @Override
        public void onClipboardReceived() {
            frame.onClipboardReceived();
        }

        /**
         * Should not block as called from the network receiving thread (!)
         */
        @Override
        public void onClipboardSent() {
            frame.onClipboardSent();
        }

        /**
         * Should not block as called from the network receiving thread (!)
         */
        @Override
        public void onResizeScreen(int width, int height) {
            frame.computeScaleFactors(width, height);
        }

        @Override
        public void onSessionInterrupted() {
            sessionInterrupted = true;
            if (controlEngine != null) {
                controlEngine.reset();
            }
        }

        /**
         * Should not block as called from the network receiving thread (!)
         */
        @Override
        public void onDisconnecting() {
            sessionInterrupted = false;
            if (controlEngine != null) {
                controlEngine.reset();
            }
            frame.onDisconnecting();
            networkConfiguration.setMonochromePeer(false);
        }

        @Override
        public void onTerminating() {
            sessionInterrupted = false;
            if (controlEngine != null) {
                controlEngine.reset();
            }
            Log.info("Session got terminated by peer");
            frame.onTerminating();
            networkConfiguration.setMonochromePeer(false);
        }

        @Override
        public void onIOError(IOException error) {
            sessionInterrupted = false;
            if (controlEngine != null) {
                controlEngine.reset();
            }
            frame.onIOError(error);
            networkConfiguration.setMonochromePeer(false);
        }

        @Override
        public void onReconfigured(NetworkAssistantEngineConfiguration networkEngineConfiguration) {
            final int oldPort = networkConfiguration.getPort();
            final String oldTokenServerUrl = networkConfiguration.getTokenServerUrl();
            final String oldTurnServers = networkConfiguration.getIceTurnServers();
            networkConfiguration = networkEngineConfiguration;
            if (!oldTokenServerUrl.equals(networkConfiguration.getTokenServerUrl())) {
                updateTokenServerUrl(networkConfiguration.getTokenServerUrl());
            }
            Log.debug("Reconfigured: " + networkConfiguration);
            if (oldPort != networkConfiguration.getPort() || !oldTokenServerUrl.equals(networkConfiguration.getTokenServerUrl()) || !oldTurnServers.equals(networkConfiguration.getIceTurnServers())) {
                clearToken();
            }
        }
    }
}
