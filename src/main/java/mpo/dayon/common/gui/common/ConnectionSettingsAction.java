package mpo.dayon.common.gui.common;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.io.IOException;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import mpo.dayon.common.log.Log;

import static java.awt.GridBagConstraints.HORIZONTAL;
import static java.lang.String.format;
import static mpo.dayon.common.babylon.Babylon.translate;
import static mpo.dayon.common.configuration.Configuration.DEFAULT_TOKEN_SERVER_URL;
import static mpo.dayon.common.gui.common.ImageUtilities.getOrCreateIcon;
import static mpo.dayon.common.network.NetworkEngine.USER_AGENT;
import static mpo.dayon.common.utils.SystemUtilities.isValidPortNumber;
import static mpo.dayon.common.utils.SystemUtilities.isValidUrl;

public abstract class ConnectionSettingsAction extends AbstractAction {

    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder().proxy(ProxySelector.getDefault()).build();

    private static final String CUSTOM = "custom";

    private static final Font TITLE_FONT = new Font("Sans Serif", Font.BOLD, 14);

    protected static final class Fields {
        public final JTextField addressTextField = new JTextField();
        public final JTextField portNumberTextField = new JTextField();
        public final JCheckBox autoConnectCheckBox = new JCheckBox();
        public final ButtonGroup tokenRadioGroup = new ButtonGroup();
        public final JTextField customTokenTextField = new JTextField();
        public final JComboBox<String> customTokenServersSelection;
        public final List<JTextField> turnServerFields = new ArrayList<>();

        private Fields(String[] tokenServerUrlsFromYaml) {
            customTokenServersSelection = new JComboBox<>(tokenServerUrlsFromYaml);
        }
    }

    private final String[] tokenServerUrlsFromYaml;

    private final transient Consumer<String> onTokenServerChanged;

    protected ConnectionSettingsAction(String[] tokenServerUrlsFromYaml, Consumer<String> onTokenServerChanged) {
        this.tokenServerUrlsFromYaml = tokenServerUrlsFromYaml;
        this.onTokenServerChanged = onTokenServerChanged;
        putValue(Action.SHORT_DESCRIPTION, translate("connection.settings"));
        putValue(Action.SMALL_ICON, getOrCreateIcon(ImageNames.NETWORK_SETTINGS));
    }

    @Override
    public void actionPerformed(ActionEvent ev) {
        final JFrame networkFrame = (JFrame) SwingUtilities.getRoot((Component) ev.getSource());
        final Fields fields = new Fields(tokenServerUrlsFromYaml);
        final CompletableFuture<Boolean> upnpActive = isUpnpEnabled();

        final JPanel panel = createPanel(fields, upnpActive);
        final boolean ok = DialogFactory.showOkCancel(networkFrame, translate("connection.network"), panel, true,
                () -> validateInputFields(fields));

        if (ok) {
            final String newTokenServerUrl = getSelectedTokenServerUrl(fields);
            onTokenServerChanged.accept(newTokenServerUrl);
            applyConfiguration(fields, newTokenServerUrl);
        }
    }

    protected abstract CompletableFuture<Boolean> isUpnpEnabled();

    protected abstract String getCurrentTokenServer();

    protected abstract int addRoleConfiguration(JPanel panel, int gridy, Fields fields, CompletableFuture<Boolean> upnpActive);

    protected void addAdditionalPanels(JPanel panel, Fields fields) {
    }

    protected String validateAddress(Fields fields) {
        return null;
    }

    protected String validateAdditional(Fields fields) {
        return null;
    }

    protected abstract void applyConfiguration(Fields fields, String newTokenServerUrl);

    private JPanel createPanel(Fields fields, CompletableFuture<Boolean> upnpActive) {
        final JPanel panel = new JPanel(new GridBagLayout());
        final String currentTokenServer = getCurrentTokenServer();
        final int gridy = addRoleConfiguration(panel, 0, fields, upnpActive);
        if (fields.customTokenServersSelection.getItemCount() > 1) {
            addPreconfiguredTokenServerPanel(panel, gridy, fields.customTokenServersSelection);
        } else {
            addTokenServerSelectionPanel(panel, gridy, fields.tokenRadioGroup, fields.customTokenTextField, currentTokenServer);
        }
        addAdditionalPanels(panel, fields);
        return panel;
    }

    protected static void addTitle(JPanel panel, String key, int gridy) {
        final JLabel title = new JLabel(toUpperFirst(translate(key)));
        title.setFont(TITLE_FONT);
        panel.add(title, createGridBagConstraints(gridy));
    }

    protected static GridBagConstraints createGridBagConstraints(int gridy) {
        GridBagConstraints gc = new GridBagConstraints();
        gc.fill = HORIZONTAL;
        gc.gridx = 0;
        gc.gridy = gridy;
        return gc;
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

    private static String toUpperFirst(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    private String validateInputFields(Fields fields) {
        String addressError = validateAddress(fields);
        if (addressError != null) {
            return addressError;
        }
        String portError = validatePortNumberText(fields.portNumberTextField);
        if (portError != null) {
            return portError;
        }
        if (isCustomTokenServerSelected(fields.tokenRadioGroup)) {
            return validateCustomTokenServer(fields.customTokenTextField.getText().trim());
        }
        if (fields.customTokenServersSelection.getItemCount() > 1) {
            return validateCustomTokenServer(fields.customTokenServersSelection.getSelectedItem().toString());
        }
        return validateAdditional(fields);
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

    private static String getSelectedTokenServerUrl(Fields fields) {
        if (fields.customTokenServersSelection.getItemCount() > 1) {
            return fields.customTokenServersSelection.getSelectedItem().toString();
        }
        if (isCustomTokenServerSelected(fields.tokenRadioGroup) && isValidUrl(fields.customTokenTextField.getText().trim())) {
            return fields.customTokenTextField.getText();
        }
        return "";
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
}
