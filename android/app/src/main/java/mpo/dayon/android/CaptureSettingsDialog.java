package mpo.dayon.android;

import android.content.Context;
import android.widget.RadioButton;
import android.widget.RadioGroup;

import java.util.function.Consumer;

import mpo.dayon.common.capture.CaptureEngineConfiguration;
import mpo.dayon.common.capture.Gray8Bits;

import static mpo.dayon.common.babylon.Babylon.translate;

/**
 * Simplified version of the desktop settings: true colors or 128 gray levels, and three capture ticks.
 */
class CaptureSettingsDialog extends SettingsDialog {
    private static final Gray8Bits GRAY_LEVELS = Gray8Bits.X_128;
    // millis, from fast to slow, including the default of 200
    private static final int[] TICKS = {50, 200, 500};

    private final RadioButton colors;
    private final RadioButton[] ticks = new RadioButton[TICKS.length];

    CaptureSettingsDialog(Context context, CaptureEngineConfiguration configuration) {
        super(context);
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

    void show(Consumer<CaptureEngineConfiguration> onOk) {
        createDialog(translate("capture"))
                .setPositiveButton(translate("ok"), (dialog, which) -> onOk.accept(
                        new CaptureEngineConfiguration(getTick(), GRAY_LEVELS, colors.isChecked())))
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
