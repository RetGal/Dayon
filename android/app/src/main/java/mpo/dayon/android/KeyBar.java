package mpo.dayon.android;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ToggleButton;

import java.util.HashMap;
import java.util.Map;

/**
 * The keys missing on a soft keyboard. Modifiers apply to the next key, a long press locks them.
 */
@SuppressLint("ViewConstructor") // not used in layout files
class KeyBar extends HorizontalScrollView {
    private static final int HEIGHT_DP = 48;

    private final RemoteKeyboard keyboard;
    private final LinearLayout keys;
    private final Map<Integer, ToggleButton> modifierButtons = new HashMap<>();

    /**
     * @param windowsKeyCode depends on the operating system of the assisted
     */
    KeyBar(Context context, RemoteKeyboard keyboard, int windowsKeyCode) {
        super(context);
        this.keyboard = keyboard;
        setBackgroundColor(context.getColor(android.R.color.background_light));
        keys = new LinearLayout(context);
        addView(keys);
        addKey("Esc", KeyMapping.VK_ESCAPE);
        addKey("Tab", KeyMapping.VK_TAB);
        addModifier("Ctrl", KeyMapping.VK_CONTROL);
        addModifier("Alt", KeyMapping.VK_ALT);
        addModifier(windowsKeyCode == KeyMapping.VK_META ? "Cmd" : "Win", windowsKeyCode);
        addKey("\u2190", KeyMapping.VK_LEFT);
        addKey("\u2191", KeyMapping.VK_UP);
        addKey("\u2193", KeyMapping.VK_DOWN);
        addKey("\u2192", KeyMapping.VK_RIGHT);
        addKey("Del", KeyMapping.VK_DELETE);
        addKey("Home", KeyMapping.VK_HOME);
        addKey("End", KeyMapping.VK_END);
        addKey("PgUp", KeyMapping.VK_PAGE_UP);
        addKey("PgDn", KeyMapping.VK_PAGE_DOWN);
        addKey("Ins", KeyMapping.VK_INSERT);
        for (int i = 0; i < 12; i++) {
            addKey("F" + (i + 1), KeyMapping.VK_F1 + i);
        }
        keyboard.setChangeListener(this::update);
    }

    int getBarHeight() {
        return dp(HEIGHT_DP);
    }

    /**
     * Shows which modifiers are held: checked, and bold if locked
     */
    private void update() {
        modifierButtons.forEach((keyCode, button) -> {
            button.setChecked(keyboard.isHeld(keyCode));
            button.setTypeface(keyboard.isLocked(keyCode) ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        });
    }

    private void addKey(String label, int keyCode) {
        final Button button = new Button(getContext());
        button.setText(label);
        button.setOnClickListener(v -> keyboard.type(keyCode));
        add(button);
    }

    private void addModifier(String label, int keyCode) {
        final ToggleButton button = new ToggleButton(getContext());
        button.setTextOn(label);
        button.setTextOff(label);
        button.setText(label);
        button.setOnClickListener(v -> keyboard.toggleModifier(keyCode, false));
        button.setOnLongClickListener(v -> {
            keyboard.toggleModifier(keyCode, true);
            return true;
        });
        modifierButtons.put(keyCode, button);
        add(button);
    }

    private void add(Button button) {
        button.setAllCaps(false);
        // the soft keyboard belongs to the screen
        button.setFocusable(false);
        button.setMinWidth(0);
        button.setMinimumWidth(dp(HEIGHT_DP));
        button.setPadding(dp(8), 0, dp(8), 0);
        keys.addView(button, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, getBarHeight()));
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics());
    }
}
