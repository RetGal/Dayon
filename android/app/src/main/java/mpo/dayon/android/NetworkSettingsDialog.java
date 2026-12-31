package mpo.dayon.android;

import android.app.AlertDialog;
import android.content.Context;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import mpo.dayon.assistant.network.NetworkAssistantEngineConfiguration;

import static mpo.dayon.common.babylon.Babylon.translate;
import static mpo.dayon.common.configuration.Configuration.DEFAULT_TOKEN_SERVER_URL;
import static mpo.dayon.common.utils.SystemUtilities.TURN_ENTRY_REGEX;
import static mpo.dayon.common.utils.SystemUtilities.isValidPortNumber;
import static mpo.dayon.common.utils.SystemUtilities.isValidUrl;

/**
 * The network settings of the desktop assistant, without auto accept (always on).
 */
class NetworkSettingsDialog extends SettingsDialog {
    private static final String TURN_HINT = "host:port[:user[:password]]";

    private final EditText port;
    private final RadioButton customTokenServer;
    private final EditText customTokenServerUrl;
    private final List<EditText> turnServers;

    NetworkSettingsDialog(Context context, NetworkAssistantEngineConfiguration configuration) {
        super(context);
        addTitle(translate("connection.settings.portNumber"));
        port = new EditText(context);
        port.setInputType(InputType.TYPE_CLASS_NUMBER);
        port.setText(String.valueOf(configuration.getPort()));
        panel.addView(port);

        addTitle(translate("token.server"));
        final RadioGroup tokenServers = new RadioGroup(context);
        final RadioButton defaultTokenServer = addRadio(tokenServers, translate("token.default.server"));
        final TextView defaultTokenServerUrl = new TextView(context);
        defaultTokenServerUrl.setText(DEFAULT_TOKEN_SERVER_URL);
        defaultTokenServerUrl.setPadding(dp(32), 0, 0, 0);
        tokenServers.addView(defaultTokenServerUrl);
        customTokenServer = addRadio(tokenServers, translate("token.custom.server"));
        panel.addView(tokenServers);
        customTokenServerUrl = new EditText(context);
        customTokenServerUrl.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        customTokenServerUrl.setHint("https://");
        panel.addView(customTokenServerUrl);
        final String tokenServerUrl = configuration.getTokenServerUrl();
        final boolean custom = !tokenServerUrl.isEmpty() && !tokenServerUrl.equals(DEFAULT_TOKEN_SERVER_URL);
        tokenServers.check(custom ? customTokenServer.getId() : defaultTokenServer.getId());
        customTokenServerUrl.setText(custom ? tokenServerUrl : "");
        customTokenServerUrl.setEnabled(custom);
        tokenServers.setOnCheckedChangeListener((group, id) -> customTokenServerUrl.setEnabled(id == customTokenServer.getId()));

        addTitle(translate("connection.settings.turn.servers"));
        final String[] servers = configuration.getIceTurnServers().split(",", -1);
        turnServers = Arrays.asList(addTurnServer(servers[0]), addTurnServer(servers.length > 1 ? servers[1] : ""));
    }

    private EditText addTurnServer(String server) {
        final EditText field = new EditText(context);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        field.setHint(TURN_HINT);
        field.setText(server.trim());
        panel.addView(field);
        return field;
    }

    /**
     * Stays open until the input is valid or cancelled.
     */
    void show(Consumer<NetworkAssistantEngineConfiguration> onOk) {
        final AlertDialog dialog = createDialog(translate("connection.network"))
                .setPositiveButton(translate("ok"), null)
                .show();
        final View ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        ok.setOnClickListener(v -> {
            final String portNumber = port.getText().toString();
            final boolean custom = customTokenServer.isChecked();
            final String url = custom ? customTokenServerUrl.getText().toString().trim() : "";
            final List<String> servers = turnServers.stream().map(field -> field.getText().toString().trim()).collect(Collectors.toList());
            ok.setEnabled(false);
            // the URL validation resolves host names: not allowed on the UI thread
            new Thread(() -> {
                final String error = validate(portNumber, custom, url, servers);
                ok.post(() -> {
                    ok.setEnabled(true);
                    if (error != null) {
                        new AlertDialog.Builder(context).setMessage(error).setPositiveButton(translate("ok"), null).show();
                        return;
                    }
                    dialog.dismiss();
                    onOk.accept(new NetworkAssistantEngineConfiguration(Integer.parseInt(portNumber), url, true, getTurnServerList(servers)));
                });
            }, "NetworkSettingsValidation").start();
        });
    }

    private static String validate(String portNumber, boolean custom, String tokenServerUrl, List<String> servers) {
        if (portNumber.isEmpty()) {
            return translate("connection.settings.emptyPortNumber");
        }
        if (!isValidPortNumber(portNumber)) {
            return translate("connection.settings.invalidPortNumber");
        }
        // Android blocks cleartext HTTP
        if (custom && !(tokenServerUrl.startsWith("https://") && isValidUrl(tokenServerUrl) && tokenServerUrl.endsWith("/"))) {
            return translate("connection.settings.invalidTokenServer");
        }
        for (String server : servers) {
            if (!server.isEmpty() && !TURN_ENTRY_REGEX.matcher(server).matches()) {
                return translate("connection.settings.turn.server.invalid");
            }
        }
        return null;
    }

    private static String getTurnServerList(List<String> servers) {
        return servers.stream()
                .filter(server -> !server.isEmpty())
                .distinct()
                .collect(Collectors.joining(","));
    }
}
