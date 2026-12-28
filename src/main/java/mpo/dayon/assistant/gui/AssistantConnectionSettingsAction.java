package mpo.dayon.assistant.gui;

import com.dosse.upnp.UPnP;
import mpo.dayon.assistant.network.NetworkAssistantEngine;
import mpo.dayon.assistant.network.NetworkAssistantEngineConfiguration;
import mpo.dayon.common.gui.common.ConnectionSettingsAction;
import mpo.dayon.common.preference.Preferences;

import javax.swing.*;
import java.awt.*;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.stream.Collectors;

import static java.lang.String.format;
import static mpo.dayon.common.babylon.Babylon.translate;
import static mpo.dayon.common.network.NetworkEngine.manageRouterPorts;
import static mpo.dayon.common.utils.SystemUtilities.TURN_ENTRY_REGEX;

class AssistantConnectionSettingsAction extends ConnectionSettingsAction {

    private final transient NetworkAssistantEngine networkEngine;

    AssistantConnectionSettingsAction(NetworkAssistantEngine networkEngine, String[] tokenServerUrlsFromYaml, Consumer<String> onTokenServerChanged) {
        super(tokenServerUrlsFromYaml, onTokenServerChanged);
        this.networkEngine = networkEngine;
    }

    @Override
    protected CompletableFuture<Boolean> isUpnpEnabled() {
        return networkEngine.isUpnpEnabled();
    }

    @Override
    protected String getCurrentTokenServer() {
        return new NetworkAssistantEngineConfiguration().getTokenServerUrl();
    }

    @Override
    protected int addRoleConfiguration(JPanel panel, int gridy, Fields fields, CompletableFuture<Boolean> upnpActive) {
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
        fields.portNumberTextField.setText(format("%d", networkConfiguration.getPort()));
        fields.autoConnectCheckBox.setSelected(networkConfiguration.isAutoAccept());

        JLabel portNumberLabel = new JLabel(translate("connection.settings.portNumber"));
        portNumberLabel.setToolTipText(translate("connection.settings.portNumber.tooltip"));
        portPanel.add(portNumberLabel);
        portPanel.add(fields.portNumberTextField);
        portPanel.add(new JLabel(translate("connection.settings.autoAccept")));
        portPanel.add(fields.autoConnectCheckBox);
        panel.add(portPanel, createGridBagConstraints(gridy++));
        return gridy;
    }

    @Override
    protected void addAdditionalPanels(JPanel panel, Fields fields) {
        addTitle(panel, "connection.settings.turn.servers", 10);
        final String[] servers = Preferences.getPreferences()
                .getStringPreference("assistant.network.turnServers", "")
                .split(",", -1);
        final JTextField firstServerField = new JTextField(servers[0].trim(), 50);
        final JTextField secondServerField = new JTextField(servers.length > 1 ? servers[1].trim() : "", 50);
        fields.turnServerFields.add(firstServerField);
        fields.turnServerFields.add(secondServerField);

        final JPanel turnServerPanel = new JPanel(new GridLayout(2, 1, 0, 5));
        turnServerPanel.setBorder(BorderFactory.createEmptyBorder(10, 0, 10, 0));
        fields.turnServerFields.forEach(turnServerPanel::add);
        panel.add(turnServerPanel, createGridBagConstraints(12));
    }

    @Override
    protected String validateAdditional(Fields fields) {
        for (JTextField turnServerTextField : fields.turnServerFields) {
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

    @Override
    protected void applyConfiguration(Fields fields, String newTokenServerUrl) {
        final NetworkAssistantEngineConfiguration oldConfig = new NetworkAssistantEngineConfiguration();
        final NetworkAssistantEngineConfiguration newConfig = new NetworkAssistantEngineConfiguration(
                Integer.parseInt(fields.portNumberTextField.getText()), newTokenServerUrl,
                fields.autoConnectCheckBox.isSelected(), getTurnServerList(fields.turnServerFields));

        if (!newConfig.equals(oldConfig)) {
            manageRouterPorts(oldConfig.getPort(), newConfig.getPort(), null);
            newConfig.persist();
            networkEngine.reconfigure(newConfig);
        }
    }

    private static String getTurnServerList(List<JTextField> turnServerFields) {
        return turnServerFields.stream()
                .map(field -> field.getText().trim())
                .filter(server -> !server.isEmpty())
                .distinct()
                .collect(Collectors.joining(","));
    }

    private static String validateTurnServerFormat(JTextField turnServerTextField) {
        final Matcher m = TURN_ENTRY_REGEX.matcher(turnServerTextField.getText());
        if (m.matches()) {
            return null;
        }
        return translate("connection.settings.turn.server.invalid");
    }
}
