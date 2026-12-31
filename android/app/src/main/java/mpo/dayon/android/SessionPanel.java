package mpo.dayon.android;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Insets;
import android.view.Gravity;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;

import mpo.dayon.assistant.control.ControlEngine;

/**
 * The assisted screen, with the key bar on top of the soft keyboard as long as that is shown. Created anew for
 * every connection.
 */
@SuppressLint("ViewConstructor") // not used in layout files
class SessionPanel extends FrameLayout {
    private final RemoteKeyboard keyboard;
    private final ScreenView screen;
    private final KeyBar keyBar;

    SessionPanel(Context context, SessionService session) {
        super(context);
        final ControlEngine controlEngine = session.getControlEngine();
        keyboard = new RemoteKeyboard(controlEngine);
        screen = new ScreenView(context, session.getScreen(), controlEngine, keyboard);
        keyBar = new KeyBar(context, keyboard, session.getWindowsKeyCode());
        keyBar.setVisibility(GONE);
        addView(screen);
        addView(keyBar, new LayoutParams(LayoutParams.MATCH_PARENT, keyBar.getBarHeight(), Gravity.BOTTOM));
    }

    void showKeyboard() {
        screen.requestFocus();
        getContext().getSystemService(InputMethodManager.class).showSoftInput(screen, 0);
    }

    /**
     * To be called with the insets of the window: the soft keyboard covers the panel instead of shrinking it.
     */
    void onWindowInsetsChanged(WindowInsets insets) {
        final boolean keyboardVisible = insets.isVisible(WindowInsets.Type.ime());
        final int keyboardHeight = insets.getInsets(WindowInsets.Type.ime()).bottom;
        // in landscape the navigation bar or the camera may be at the side
        final Insets sides = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        keyBar.setPadding(sides.left, 0, sides.right, 0);
        keyBar.setVisibility(keyboardVisible ? VISIBLE : GONE);
        keyBar.setTranslationY(-keyboardHeight);
        screen.setCoveredHeight(keyboardVisible ? keyboardHeight + keyBar.getBarHeight() : 0);
        if (!keyboardVisible) {
            // nobody would notice that they are still held
            keyboard.releaseModifiers();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        keyboard.releaseModifiers();
    }
}
