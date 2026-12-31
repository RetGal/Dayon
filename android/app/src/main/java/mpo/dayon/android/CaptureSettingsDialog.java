package mpo.dayon.android;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.function.Consumer;

import mpo.dayon.common.capture.CaptureEngineConfiguration;
import mpo.dayon.common.capture.Gray8Bits;

import static mpo.dayon.common.babylon.Babylon.translate;

/**
 * Simplified version of the desktop settings: true colors or 128 gray levels, and three capture ticks.
 */
class CaptureSettingsDialog {
    private static final Gray8Bits GRAY_LEVELS = Gray8Bits.X_128;
    // millis, from fast to slow, including the default of 200
    private static final int[] TICKS = {50, 200, 500};

    private final Context context;
    private final LinearLayout panel;
    private final RadioButton colors;
    private final RadioButton[] ticks = new RadioButton[TICKS.length];

    CaptureSettingsDialog(Context context, CaptureEngineConfiguration configuration) {
        this.context = context;
        panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        final int padding = dp(20);
        panel.setPadding(padding, padding / 2, padding, 0);

        final RadioGroup colorGroup = new RadioGroup(context);
        colors = addRadio(colorGroup, translate("colors"));
        final RadioButton grays = addRadio(colorGroup, translate("grays") + ": " + GRAY_LEVELS.getLevels());
        colorGroup.check(configuration.isCaptureColors() ? colors.getId() : grays.getId());
        panel.addView(colorGroup);

        addTitle(translate("tick"));
        final RadioGroup tickGroup = new RadioGroup(context);
        for (int i = 0; i < TICKS.length; i++) {
            ticks[i] = addRadio(tickGroup, TICKS[i] + " ms");
        }
        tickGroup.check(ticks[nearestTick(configuration.getCaptureTick())].getId());
        panel.addView(tickGroup);
    }

    /**
     * @return the index of the offered tick closest to the given one, which might stem from a former version
     */
    private static int nearestTick(int millis) {
        int nearest = 0;
        for (int i = 1; i < TICKS.length; i++) {
            if (Math.abs(TICKS[i] - millis) < Math.abs(TICKS[nearest] - millis)) {
                nearest = i;
            }
        }
        return nearest;
    }

    private void addTitle(String text) {
        final TextView title = new TextView(context);
        title.setText(text);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, dp(16), 0, 0);
        panel.addView(title);
    }

    private RadioButton addRadio(RadioGroup group, String text) {
        final RadioButton radio = new RadioButton(context);
        radio.setId(View.generateViewId());
        radio.setText(text);
        group.addView(radio);
        return radio;
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.getResources().getDisplayMetrics());
    }

    void show(Consumer<CaptureEngineConfiguration> onOk) {
        // scrolls on small screens in landscape
        final ScrollView scroll = new ScrollView(context);
        scroll.addView(panel);
        new AlertDialog.Builder(context)
                .setTitle(translate("capture"))
                .setView(scroll)
                .setPositiveButton(translate("ok"), (dialog, which) -> onOk.accept(
                        new CaptureEngineConfiguration(getTick(), GRAY_LEVELS, colors.isChecked())))
                .setNegativeButton(translate("cancel"), null)
                .show();
    }

    private int getTick() {
        for (int i = 0; i < ticks.length; i++) {
            if (ticks[i].isChecked()) {
                return TICKS[i];
            }
        }
        // one of them is always checked
        return TICKS[0];
    }
}
