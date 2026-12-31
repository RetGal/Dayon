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

import static mpo.dayon.common.babylon.Babylon.translate;

/**
 * What the settings dialogs have in common: a scrollable column of titled fields.
 */
abstract class SettingsDialog {
    final Context context;
    final LinearLayout panel;

    SettingsDialog(Context context) {
        this.context = context;
        panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        final int padding = dp(20);
        panel.setPadding(padding, padding / 2, padding, 0);
    }

    void addTitle(String text) {
        final TextView title = new TextView(context);
        title.setText(text);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, dp(16), 0, 0);
        panel.addView(title);
    }

    RadioButton addRadio(RadioGroup group, String text) {
        final RadioButton radio = new RadioButton(context);
        radio.setId(View.generateViewId());
        radio.setText(text);
        group.addView(radio);
        return radio;
    }

    int dp(int value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.getResources().getDisplayMetrics());
    }

    /**
     * @return without the ok button
     */
    AlertDialog.Builder createDialog(String title) {
        // scrolls on small screens in landscape
        final ScrollView scroll = new ScrollView(context);
        scroll.addView(panel);
        return new AlertDialog.Builder(context)
                .setTitle(title)
                .setView(scroll)
                .setNegativeButton(translate("cancel"), null);
    }
}
