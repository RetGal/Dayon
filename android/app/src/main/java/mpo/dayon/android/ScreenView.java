package mpo.dayon.android;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.text.InputType;
import android.view.GestureDetector;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;

import java.util.HashMap;
import java.util.Map;

import mpo.dayon.assistant.control.ControlEngine;
import mpo.dayon.assistant.gui.AssistantFrameListener;
import mpo.dayon.common.capture.Capture;

import static mpo.dayon.android.KeyMapping.CHAR_UNDEFINED;
import static mpo.dayon.android.KeyMapping.VK_BACK_SPACE;
import static mpo.dayon.android.KeyMapping.VK_SHIFT;
import static mpo.dayon.android.KeyMapping.VK_UNDEFINED;

/**
 * The assisted screen, fitted into the view. Tap = left click, long press = right click, long press and drag =
 * drag with the left button held, two finger drag = mouse wheel, pinch = zoom, drag = pan if zoomed in, mouse move
 * otherwise. Keys go to the assisted while focused.
 */
public class ScreenView extends View {
    private static final float WHEEL_STEP_PX = 60f;
    private static final float MAX_ZOOM = 5f;
    // a two finger gesture zooms once its span changed that much, it scrolls otherwise
    private static final float ZOOM_THRESHOLD = 0.15f;
    private static final float SNAP_ZOOM = 1.1f;

    private final Object lock = new Object();
    private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint pointerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix matrix = new Matrix();
    private final Matrix inverse = new Matrix();
    private final GestureDetector gestures;
    private final ScaleGestureDetector scaleGestures;
    private final int touchSlop;
    // android key code => sent key code, so that releases match their presses
    private final Map<Integer, Integer> pressedKeys = new HashMap<>();

    private AssistantFrameListener listener;

    // UI thread only
    private float wheel;
    private float zoom = 1f;
    private float offsetX;
    private float offsetY;
    private float scaleAccumulated;
    private boolean zooming;
    // a gesture that had several fingers never moves the mouse, even after lifting all but one
    private boolean multiTouch;
    private boolean longPressed;
    private boolean dragging;
    private float longPressX;
    private float longPressY;

    // de-compressor thread only
    private byte[] buffer;
    private int[] pixels;
    private int bufferWidth = -1;
    private int bufferHeight = -1;

    // guarded by lock
    private Bitmap bitmap;
    private int mouseX = -1;
    private int mouseY = -1;

    public ScreenView(Context context) {
        super(context);
        setFocusable(true);
        setFocusableInTouchMode(true);
        setBackgroundColor(Color.BLACK);
        pointerPaint.setColor(Color.RED);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        gestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                click(e.getX(), e.getY(), ControlEngine.BUTTON1);
                return true;
            }

            @Override
            public void onLongPress(MotionEvent e) {
                longPressed = true;
                longPressX = e.getX();
                longPressY = e.getY();
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float distanceX, float distanceY) {
                if (e2.getPointerCount() > 1) {
                    if (!zooming) {
                        scroll(e2, distanceY);
                    }
                } else if (multiTouch) {
                    return true;
                } else if (zoom > 1f) {
                    offsetX -= distanceX;
                    offsetY -= distanceY;
                    invalidate();
                } else {
                    final int[] xy = toRemote(e2.getX(), e2.getY());
                    listener.onMouseMove(xy[0], xy[1]);
                }
                return true;
            }
        });
        scaleGestures = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                scaleAccumulated *= detector.getScaleFactor();
                if (zooming) {
                    zoomBy(detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                } else if (Math.abs(scaleAccumulated - 1f) > ZOOM_THRESHOLD) {
                    zooming = true;
                    zoomBy(scaleAccumulated, detector.getFocusX(), detector.getFocusY());
                }
                return true;
            }

            @Override
            public void onScaleEnd(ScaleGestureDetector detector) {
                // fingers close together stop the detector before zoom 1
                if (zoom < SNAP_ZOOM) {
                    zoom = 1f;
                    invalidate();
                }
            }
        });
        // double tap and drag would conflict with double clicks
        scaleGestures.setQuickScaleEnabled(false);
    }

    public void setListener(AssistantFrameListener listener) {
        this.listener = listener;
    }

    /**
     * New session: the next capture is a complete one
     */
    public void reset() {
        synchronized (lock) {
            buffer = null;
            bufferWidth = -1;
            bufferHeight = -1;
            bitmap = null;
            mouseX = -1;
        }
        post(() -> zoom = 1f);
        postInvalidate();
    }

    /**
     * Called from within the de-compressor engine thread (!)
     */
    public void update(Capture capture) {
        final boolean gray = capture.isGray();
        final int width = capture.getWidth();
        final int height = capture.getHeight();
        synchronized (lock) {
            buffer = capture.createScreenBuffer(buffer, bufferWidth, bufferHeight, gray ? 1 : 4);
            bufferWidth = width;
            bufferHeight = height;
            if (pixels == null || pixels.length != width * height) {
                pixels = new int[width * height];
            }
            if (gray) {
                for (int i = 0; i < pixels.length; i++) {
                    final int level = buffer[i] & 0xFF;
                    pixels[i] = 0xFF000000 | level << 16 | level << 8 | level;
                }
            } else {
                // unused, R, G, B
                for (int i = 0, j = 0; i < pixels.length; i++, j += 4) {
                    pixels[i] = 0xFF000000 | (buffer[j + 1] & 0xFF) << 16 | (buffer[j + 2] & 0xFF) << 8 | buffer[j + 3] & 0xFF;
                }
            }
            if (bitmap == null || bitmap.getWidth() != width || bitmap.getHeight() != height) {
                bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            }
            bitmap.setPixels(pixels, 0, width, 0, 0, width, height);
        }
        postInvalidate();
    }

    /**
     * Called from the network receiving thread (!)
     */
    public void setMouseLocation(int x, int y) {
        synchronized (lock) {
            mouseX = x;
            mouseY = y;
        }
        postInvalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        synchronized (lock) {
            if (bitmap == null) {
                return;
            }
            final float scale = zoom * Math.min((float) getWidth() / bitmap.getWidth(), (float) getHeight() / bitmap.getHeight());
            offsetX = clamp(offsetX, getWidth(), bitmap.getWidth() * scale);
            offsetY = clamp(offsetY, getHeight(), bitmap.getHeight() * scale);
            matrix.setScale(scale, scale);
            matrix.postTranslate(offsetX, offsetY);
            matrix.invert(inverse);
            canvas.drawBitmap(bitmap, matrix, bitmapPaint);
            if (mouseX >= 0) {
                final float[] pointer = {mouseX, mouseY};
                matrix.mapPoints(pointer);
                canvas.drawCircle(pointer[0], pointer[1], 6 * getResources().getDisplayMetrics().density, pointerPaint);
            }
        }
    }

    /**
     * Centered if smaller than the view, without blank border otherwise
     */
    private static float clamp(float offset, int viewSize, float contentSize) {
        if (contentSize <= viewSize) {
            return (viewSize - contentSize) / 2;
        }
        return Math.max(viewSize - contentSize, Math.min(0f, offset));
    }

    private void zoomBy(float factor, float focusX, float focusY) {
        final float newZoom = Math.max(1f, Math.min(MAX_ZOOM, zoom * factor));
        // keeps the point under the fingers in place
        offsetX = focusX - (focusX - offsetX) * newZoom / zoom;
        offsetY = focusY - (focusY - offsetY) * newZoom / zoom;
        zoom = newZoom;
        invalidate();
    }

    private void scroll(MotionEvent e, float distanceY) {
        wheel += distanceY;
        final int rotations = (int) (wheel / WHEEL_STEP_PX);
        if (rotations != 0) {
            wheel -= rotations * WHEEL_STEP_PX;
            final int[] xy = toRemote(e.getX(), e.getY());
            listener.onMouseWheeled(xy[0], xy[1], rotations);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (listener == null) {
            return false;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            zooming = false;
            multiTouch = false;
            scaleAccumulated = 1f;
        } else if (event.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN) {
            multiTouch = true;
        }
        scaleGestures.onTouchEvent(event);
        gestures.onTouchEvent(event);
        if (longPressed) {
            onTouchAfterLongPress(event);
        }
        return true;
    }

    /**
     * Dragging presses the left button where the long press happened, lifting without dragging right clicks.
     */
    private void onTouchAfterLongPress(MotionEvent event) {
        final int[] xy = toRemote(event.getX(), event.getY());
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                if (!dragging && Math.hypot(event.getX() - longPressX, event.getY() - longPressY) > touchSlop) {
                    dragging = true;
                    final int[] start = toRemote(longPressX, longPressY);
                    listener.onMouseMove(start[0], start[1]);
                    listener.onMousePressed(start[0], start[1], ControlEngine.BUTTON1);
                }
                if (dragging) {
                    listener.onMouseMove(xy[0], xy[1]);
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (dragging) {
                    listener.onMouseReleased(xy[0], xy[1], ControlEngine.BUTTON1);
                } else if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                    click(longPressX, longPressY, ControlEngine.BUTTON3);
                }
                longPressed = false;
                dragging = false;
                break;
            default:
                break;
        }
    }

    private void click(float x, float y, int button) {
        final int[] xy = toRemote(x, y);
        listener.onMouseMove(xy[0], xy[1]);
        listener.onMousePressed(xy[0], xy[1], button);
        listener.onMouseReleased(xy[0], xy[1], button);
    }

    private int[] toRemote(float x, float y) {
        final float[] xy = {x, y};
        inverse.mapPoints(xy);
        return new int[]{Math.max(0, (int) xy[0]), Math.max(0, (int) xy[1])};
    }

    /**
     * Characters are typed (see type), other keys and shortcuts are pressed and released as they are.
     */
    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (listener == null) {
            return super.onKeyDown(keyCode, event);
        }
        final char keyChar = KeyMapping.toKeyChar(event);
        final boolean shortcut = event.isCtrlPressed() || event.isAltPressed() || event.isMetaPressed();
        if (keyChar != CHAR_UNDEFINED && !Character.isISOControl(keyChar) && !shortcut) {
            type(String.valueOf(keyChar));
            return true;
        }
        final int sent = KeyMapping.toKeyCode(event);
        if (sent == VK_UNDEFINED) {
            return super.onKeyDown(keyCode, event);
        }
        pressedKeys.put(keyCode, sent);
        listener.onKeyPressed(sent, keyChar);
        return true;
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        final Integer sent = pressedKeys.remove(keyCode);
        if (sent == null) {
            return super.onKeyUp(keyCode, event);
        }
        listener.onKeyReleased(sent, KeyMapping.toKeyChar(event));
        return true;
    }

    @Override
    public boolean onKeyMultiple(int keyCode, int repeatCount, KeyEvent event) {
        if (listener == null || event.getCharacters() == null) {
            return super.onKeyMultiple(keyCode, repeatCount, event);
        }
        type(event.getCharacters());
        return true;
    }

    /**
     * Letters, digits and space are pressed by their key code (as the desktop assistant does), with shift
     * for capitals unless it is held anyway; the assisted types anything else as unicode.
     */
    private void type(CharSequence text) {
        for (int i = 0; i < text.length(); i++) {
            final char keyChar = text.charAt(i);
            final int keyCode = KeyMapping.toKeyCode(keyChar);
            final boolean shift = keyCode != VK_UNDEFINED && Character.isUpperCase(keyChar)
                    && !pressedKeys.containsValue(VK_SHIFT);
            if (shift) {
                listener.onKeyPressed(VK_SHIFT, CHAR_UNDEFINED);
            }
            listener.onKeyPressed(keyCode, keyChar);
            listener.onKeyReleased(keyCode, keyChar);
            if (shift) {
                listener.onKeyReleased(VK_SHIFT, CHAR_UNDEFINED);
            }
        }
    }

    @Override
    public boolean onCheckIsTextEditor() {
        return true;
    }

    /**
     * Soft keyboards either send key events or commit text.
     */
    @Override
    public InputConnection onCreateInputConnection(EditorInfo outAttrs) {
        outAttrs.inputType = InputType.TYPE_NULL;
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN | EditorInfo.IME_FLAG_NO_EXTRACT_UI;
        return new BaseInputConnection(this, false) {
            @Override
            public boolean commitText(CharSequence text, int newCursorPosition) {
                if (listener != null) {
                    type(text);
                }
                return true;
            }

            @Override
            public boolean deleteSurroundingText(int beforeLength, int afterLength) {
                for (int i = 0; listener != null && i < beforeLength; i++) {
                    listener.onKeyPressed(VK_BACK_SPACE, CHAR_UNDEFINED);
                    listener.onKeyReleased(VK_BACK_SPACE, CHAR_UNDEFINED);
                }
                return true;
            }
        };
    }
}
