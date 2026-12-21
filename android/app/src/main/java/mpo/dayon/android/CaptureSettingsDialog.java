package mpo.dayon.android;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.function.Consumer;

import mpo.dayon.common.capture.CaptureEngineConfiguration;
import mpo.dayon.common.capture.Gray8Bits;

import static mpo.dayon.common.babylon.Babylon.translate;

/**
 * True colors or gray levels, and the capture tick from slow (left) to fast (right).
 */
class CaptureSettingsDialog {
    private static final Gray8Bits[] GRAY_LEVELS = {Gray8Bits.X_128, Gray8Bits.X_64, Gray8Bits.X_32};
    private static final int TICK_MIN = 50;
    private static final int TICK_MAX = 1000;
    private static final int TICK_STEP = 50;

    private final Context context;
    private final LinearLayout panel;
    private final RadioButton colors;
    private final RadioButton[] grays = new RadioButton[GRAY_LEVELS.length];
    private final SeekBar tick;

    CaptureSettingsDialog(Context context, CaptureEngineConfiguration configuration) {
        this.context = context;
        panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        final int padding = dp(20);
        panel.setPadding(padding, padding / 2, padding, 0);

        final RadioGroup group = new RadioGroup(context);
        colors = addRadio(group, translate("colors"));
        // gray levels the desktop allows below 32 are not offered
        boolean grayChecked = false;
        for (int i = 0; i < GRAY_LEVELS.length; i++) {
            grays[i] = addRadio(group, translate("grays") + ": " + GRAY_LEVELS[i].getLevels());
            if (!configuration.isCaptureColors() && configuration.getCaptureQuantization() == GRAY_LEVELS[i]) {
                group.check(grays[i].getId());
                grayChecked = true;
            }
        }
        if (!grayChecked) {
            group.check(configuration.isCaptureColors() ? colors.getId() : grays[0].getId());
        }
        panel.addView(group);

        final TextView tickTitle = addTitle("");
        tick = new SeekBar(context);
        tick.setMax((TICK_MAX - TICK_MIN) / TICK_STEP);
        tick.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                final int millis = toTick(progress);
                final String text = translate("tick") + ": " + (millis < 1000 ? millis + "ms" : "1s");
                tickTitle.setText(text);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                // nothing to do
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                // nothing to do
            }
        });
        tick.setProgress(Math.round((TICK_MAX - (float) configuration.getCaptureTick()) / TICK_STEP));
        panel.addView(tick);
    }

    private static int toTick(int progress) {
        return TICK_MAX - progress * TICK_STEP;
    }

    private TextView addTitle(String text) {
        final TextView title = new TextView(context);
        title.setText(text);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, dp(16), 0, 0);
        panel.addView(title);
        return title;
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
        new AlertDialog.Builder(context)
                .setTitle(translate("capture"))
                .setView(panel)
                .setPositiveButton(translate("ok"), (dialog, which) -> onOk.accept(
                        new CaptureEngineConfiguration(toTick(tick.getProgress()), getGrayLevels(), colors.isChecked())))
                .setNegativeButton(translate("cancel"), null)
                .show();
    }

    private Gray8Bits getGrayLevels() {
        for (int i = 0; i < grays.length; i++) {
            if (grays[i].isChecked()) {
                return GRAY_LEVELS[i];
            }
        }
        // unused with colors
        return Gray8Bits.X_128;
    }
}
