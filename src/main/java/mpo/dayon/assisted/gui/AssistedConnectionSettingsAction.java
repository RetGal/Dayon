package mpo.dayon.assisted.gui;

import mpo.dayon.assisted.network.NetworkAssistedEngine;
import mpo.dayon.assisted.network.NetworkAssistedEngineConfiguration;
import mpo.dayon.common.gui.common.ConnectionSettingsAction;

import javax.swing.*;
import java.awt.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import static java.lang.String.format;
import static mpo.dayon.common.babylon.Babylon.translate;
import static mpo.dayon.common.utils.SystemUtilities.isValidIpAddressOrHostName;

class AssistedConnectionSettingsAction extends ConnectionSettingsAction {

    private final transient NetworkAssistedEngine networkEngine;

    AssistedConnectionSettingsAction(NetworkAssistedEngine networkEngine, String[] tokenServerUrlsFromYaml, Consumer<String> onTokenServerChanged) {
        super(tokenServerUrlsFromYaml, onTokenServerChanged);
        this.networkEngine = networkEngine;
    }

    @Override
    protected CompletableFuture<Boolean> isUpnpEnabled() {
        return networkEngine.isUpnpEnabled();
    }

    @Override
    protected String getCurrentTokenServer() {
        return new NetworkAssistedEngineConfiguration().getTokenServerUrl();
    }

    @Override
    protected int addRoleConfiguration(JPanel panel, int gridy, Fields fields, CompletableFuture<Boolean> upnpActive) {
        final NetworkAssistedEngineConfiguration networkConfiguration = new NetworkAssistedEngineConfiguration();
        addTitle(panel, "assistant", gridy++);

        JPanel assistantPanel = new JPanel(new GridLayout(4, 2, 10, 5));
        assistantPanel.setBorder(BorderFactory.createEmptyBorder(10, 0, 0, 0));
        fields.addressTextField.setText(networkConfiguration.getServerName());
        fields.portNumberTextField.setText(format("%d", networkConfiguration.getServerPort()));
        fields.autoConnectCheckBox.setSelected(networkConfiguration.isAutoConnect());

        assistantPanel.add(new JLabel(translate("connection.settings.assistantIpAddress")));
        assistantPanel.add(fields.addressTextField);
        assistantPanel.add(new JLabel(translate("connection.settings.assistantPortNumber")));
        assistantPanel.add(fields.portNumberTextField);
        assistantPanel.add(new JLabel(translate("connection.settings.autoConnect")));
        assistantPanel.add(fields.autoConnectCheckBox);
        panel.add(assistantPanel, createGridBagConstraints(gridy++));
        return gridy;
    }

    @Override
    protected String validateAddress(Fields fields) {
        final String ipAddress = fields.addressTextField.getText();
        if (ipAddress.isEmpty()) {
            return translate("connection.settings.emptyIpAddress");
        }
        if (!isValidIpAddressOrHostName(ipAddress)) {
            return translate("connection.settings.invalidIpAddress");
        }
        return null;
    }

    @Override
    protected void applyConfiguration(Fields fields, String newTokenServerUrl) {
        final NetworkAssistedEngineConfiguration newConfig = new NetworkAssistedEngineConfiguration(
                fields.addressTextField.getText().trim(), Integer.parseInt(fields.portNumberTextField.getText()),
                fields.autoConnectCheckBox.isSelected(), newTokenServerUrl);

        if (!newConfig.equals(new NetworkAssistedEngineConfiguration())) {
            newConfig.persist();
            networkEngine.reconfigure(newConfig);
        }
    }
}
