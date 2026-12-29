package com.fspores.downpour;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import java.util.ArrayList;
import java.util.List;

/**
 * On-screen Xbox-layout gamepad drawn over the game surface. Writes to a virtual SDL joystick
 * (VID/PID 0x1209/0xDF03), which the runtime's SDL input driver merges into Player 1 — so the
 * game sees a normal pad and a physical controller keeps working at the same time.
 *
 * Layout: left stick (movement) bottom-left, right stick (camera) bottom-right, face buttons
 * A/B/X/Y in the Xbox diamond above the right stick, LB/RB above them, Start/Back at the top
 * center, D-pad on the left. Left/center areas are also touch-steerable: the left stick is
 * "floating" — it appears where the thumb lands inside the left zone.
 */
public final class TouchControlsView extends View {

    // ---- native bridge (app-src/main.cpp) ----
    private static native boolean nativeAttach();
    private static native void nativeDetach();
    private static native void nativeAxis(int axis, float value);
    private static native void nativeButton(int button, boolean down);

    // SDL_GamepadButton order == button_mask bit order used by the virtual joystick
    private static final int B_SOUTH = 0, B_EAST = 1, B_WEST = 2, B_NORTH = 3, B_BACK = 4, B_GUIDE = 5,
            B_START = 6, B_LSTICK = 7, B_RSTICK = 8, B_LSHOULDER = 9, B_RSHOULDER = 10,
            B_DUP = 11, B_DDOWN = 12, B_DLEFT = 13, B_DRIGHT = 14;
    // SDL_GamepadAxis order
    private static final int A_LX = 0, A_LY = 1, A_RX = 2, A_RY = 3, A_LT = 4, A_RT = 5;
    // Trigger "buttons" (ids outside the SDL button range): they drive the trigger axes instead.
    private static final int T_LEFT = 100, T_RIGHT = 101;

    private static final float STICK_RADIUS_DP = 66f, KNOB_DP = 34f, BUTTON_DP = 30f, FACE_DP = 42f;
    private static final float DEADZONE = 0.12f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float density;

    private static final class Stick {
        float cx, cy;         // base center (pixels); for the left one it moves to where the thumb landed)
        int pointer = -1;
        float x, y;           // -1..1
        boolean floating;
        float homeX, homeY;   // rest position (fractions of the view)
        float size = 1f;      // per-stick size multiplier
        float radiusDp() { return STICK_RADIUS_DP * size; }
    }
    private static final class Button {
        final int id; final String label; float fx, fy; float sizeDp; final float defSizeDp;
        int pointer = -1; boolean down;
        Button(int id, String label, float fx, float fy, float sizeDp) { this.id = id; this.label = label; this.fx = fx; this.fy = fy; this.sizeDp = sizeDp; this.defSizeDp = sizeDp; }
        float cx, cy, r;
    }
    private final Stick left = new Stick(), right = new Stick();
    private final List<Button> buttons = new ArrayList<>();

    private boolean attached;
    private boolean editMode;
    /** Button/stick size multiplier from the "touch_size" setting (1.0 = default). */
    private float scale = 1f;

    public void setSizeScale(float s) {
        scale = s <= 0f ? 1f : s;
        if (getWidth() > 0) onSizeChanged(getWidth(), getHeight(), getWidth(), getHeight());
        invalidate();
    }
    private int dragging = -1;        // pointer id of the element being dragged in edit mode
    private Object dragTarget;        // Stick or Button
    private float dragStartX, dragStartY; private boolean dragMoved;
    private EditorListener editListener;

    /** The editor screen listens for selection changes to show the per-element size controls. */
    public interface EditorListener { void onSelected(String key); }

    public void setEditorListener(EditorListener l) { editListener = l; }
    private android.content.SharedPreferences prefs;

    public TouchControlsView(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        prefs = c.getSharedPreferences("shd_settings", Context.MODE_PRIVATE);
        scale = prefs.getFloat("touch_size", 1f);
        setClickable(true); setFocusable(false);
        left.floating = true;  left.homeX = 0.13f; left.homeY = 0.80f;
        right.floating = false; right.homeX = 0.84f; right.homeY = 0.72f;
        // Xbox diamond above the right stick
        buttons.add(new Button(B_SOUTH, "A", 0.84f, 0.47f, 42f));
        buttons.add(new Button(B_EAST, "B", 0.93f, 0.54f, 42f));
        buttons.add(new Button(B_WEST, "X", 0.75f, 0.54f, 42f));
        buttons.add(new Button(B_NORTH, "Y", 0.84f, 0.35f, 42f));
        buttons.add(new Button(B_LSHOULDER, "LB", 0.70f, 0.30f, 32f));
        buttons.add(new Button(B_RSHOULDER, "RB", 0.95f, 0.26f, 32f));
        buttons.add(new Button(T_LEFT, "LT", 0.70f, 0.21f, 32f));
        buttons.add(new Button(T_RIGHT, "RT", 0.95f, 0.17f, 32f));
        buttons.add(new Button(B_START, "☰", 0.57f, 0.07f, 26f));
        buttons.add(new Button(B_BACK, "▮▮", 0.43f, 0.07f, 26f));
    }

    /** One-piece D-pad: a centre and a size; the four directions are hit quadrants around it. */
    private static final class Dpad {
        float fx = 0.30f, fy = 0.63f;   // centre, fractions of the view
        float size = 1f;                // multiplier of the default span
        float cx, cy, arm, t;            // pixels: centre, half-span, arm thickness
        int pointer = -1;               // pointer id currently pressing a direction
        int pressed = -1;               // SDL button currently down (B_DUP..B_DRIGHT) or -1
    }
    private final Dpad dpad = new Dpad();

    // ---- lifecycle ----

    /** Layout editor / preview: drawn without the game, never touches the native pad. */
    private boolean previewOnly;

    public void setPreviewOnly(boolean on) { previewOnly = on; }

    public void attach() {
        if (previewOnly) return;
        if (attached) return;
        attached = nativeAttach();
        android.util.Log.i("Touch", attached ? "virtual gamepad attached" : "virtual gamepad attach FAILED");
    }

    public void detach() {
        if (!attached) return;
        releaseAll();
        nativeDetach();
        attached = false;
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        left.cx = w * left.homeX; left.cy = h * left.homeY;
        right.cx = w * right.homeX; right.cy = h * right.homeY;
        left.homeX = prefs.getFloat("touch_lx", left.homeX); left.homeY = prefs.getFloat("touch_ly", left.homeY);
        right.homeX = prefs.getFloat("touch_rx", right.homeX); right.homeY = prefs.getFloat("touch_ry", right.homeY);
        left.cx = w * left.homeX; left.cy = h * left.homeY;
        right.cx = w * right.homeX; right.cy = h * right.homeY;
        left.size = prefs.getFloat("touch_lsize", 1f); right.size = prefs.getFloat("touch_rsize", 1f);
        dpad.fx = prefs.getFloat("touch_dx", dpad.fx); dpad.fy = prefs.getFloat("touch_dy", dpad.fy); dpad.size = prefs.getFloat("touch_dsize", 1f);
        dpad.cx = w * dpad.fx; dpad.cy = h * dpad.fy;
        dpad.arm = 56f * density * scale * dpad.size; dpad.t = dpad.arm * 0.42f;
        left.cx = w * left.homeX; left.cy = h * left.homeY;
        right.cx = w * right.homeX; right.cy = h * right.homeY;
        for (Button b : allButtons()) {
            String k = "touch_b" + b.id + "_";
            b.fx = prefs.getFloat(k + "x", b.fx); b.fy = prefs.getFloat(k + "y", b.fy);
            b.sizeDp = b.defSizeDp * prefs.getFloat(k + "size", 1f);
            b.cx = w * b.fx; b.cy = h * b.fy; b.r = b.sizeDp * density * 0.5f * scale;
        }
    }

    // ---- edit mode: drag elements, long-press = reset to the default layout ----

    /** Hidden state used while a physical pad is active: not drawn, input passes through until a tap "wakes" it. */
    private boolean sleeping;

    public void setSleeping(boolean on) {
        sleeping = on;
        setAlpha(on ? 0f : 1f);
        if (on) releaseAll();
        invalidate();
    }

    public boolean isSleeping() { return sleeping; }

    public void savePositionsPublic() { savePositions(); }

    /** The element under (x, y) in edit mode, or null. */
    private String keyOf(Object o) {
        if (o instanceof Button) return "b" + ((Button) o).id;
        if (o == left) return "left";
        if (o == right) return "right";
        if (o == dpad) return "dpad";
        return null;
    }

    public String pickAt(float x, float y) {
        for (Button b : allButtons()) if (Math.hypot(x - b.cx, y - b.cy) <= b.r * 1.4f) return "b" + b.id;
        for (Stick st : new Stick[]{left, right}) if (Math.hypot(x - st.cx, y - st.cy) <= st.radiusDp() * density * scale * 1.4f) return st == left ? "left" : "right";
        if (inDpad(x, y)) return "dpad";
        return null;
    }

    private Object elementByKey(String key) {
        if ("left".equals(key)) return left;
        if ("right".equals(key)) return right;
        if ("dpad".equals(key)) return dpad;
        if (key.startsWith("b")) { int id = Integer.parseInt(key.substring(1)); for (Button b : allButtons()) if (b.id == id) return b; }
        return null;
    }

    /** Per-element size in percent (100 = default), or -1 when the key is unknown. */
    public int getSizePercent(String key) {
        Object o = elementByKey(key);
        if (o instanceof Button) return Math.round(((Button) o).sizeDp / ((Button) o).defSizeDp * 100f);
        if (o instanceof Stick) return Math.round(((Stick) o).size * 100f);
        if (o == dpad) return Math.round(dpad.size * 100f);
        return -1;
    }

    /** Sets one element's size (clamped 60–200%) and saves it. */
    public void setSizePercent(String key, int percent) {
        float f = Math.max(0.6f, Math.min(2f, percent / 100f));
        Object o = elementByKey(key);
        if (o instanceof Button) ((Button) o).sizeDp = ((Button) o).defSizeDp * f;
        else if (o instanceof Stick) ((Stick) o).size = f;
        else if (o == dpad) dpad.size = f;
        else return;
        savePositions();          // first: onSizeChanged() re-reads the sizes from the prefs
        onSizeChanged(getWidth(), getHeight(), getWidth(), getHeight());
        invalidate();
    }

    public void highlight(String key) { selectedKey = key; invalidate(); }
    private String selectedKey;

    /** What "−/+" act on when the user has not picked anything yet: the last selection, else the left stick. */
    public String defaultSelection() { return selectedKey != null ? selectedKey : "left"; }
    public boolean isAttachedPublic() { return attached; }
    public void resetLayoutPublic() { resetLayout(); }

    public void setEditMode(boolean on) {
        editMode = on;
        invalidate();
        if (on && getContext() != null) android.widget.Toast.makeText(getContext(),
                com.fspores.downpour.R.string.touch_edit_hint, android.widget.Toast.LENGTH_LONG).show();
    }

    private void savePositions() {
        android.content.SharedPreferences.Editor e = prefs.edit();
        e.putFloat("touch_lx", left.homeX).putFloat("touch_ly", left.homeY);
        e.putFloat("touch_rx", right.homeX).putFloat("touch_ry", right.homeY);
        for (Button b : allButtons()) e.putFloat("touch_b" + b.id + "_x", b.fx).putFloat("touch_b" + b.id + "_y", b.fy)
                .putFloat("touch_b" + b.id + "_size", b.sizeDp / b.defSizeDp);
        e.putFloat("touch_lsize", left.size).putFloat("touch_rsize", right.size);
        e.putFloat("touch_dx", dpad.fx).putFloat("touch_dy", dpad.fy).putFloat("touch_dsize", dpad.size);
        e.apply();
    }

    private void resetLayout() {
        android.content.SharedPreferences.Editor e = prefs.edit();
        for (String k : new String[]{"touch_lx", "touch_ly", "touch_rx", "touch_ry", "touch_lsize", "touch_rsize", "touch_dx", "touch_dy", "touch_dsize"}) e.remove(k);
        for (Button b : allButtons()) { e.remove("touch_b" + b.id + "_x"); e.remove("touch_b" + b.id + "_y"); e.remove("touch_b" + b.id + "_size"); }
        e.apply();
        left.homeX = 0.13f; left.homeY = 0.80f; right.homeX = 0.84f; right.homeY = 0.72f;
        left.size = 1f; right.size = 1f; dpad.fx = 0.30f; dpad.fy = 0.63f; dpad.size = 1f;
        float[][] def = {{0.84f, 0.47f}, {0.93f, 0.54f}, {0.75f, 0.54f}, {0.84f, 0.35f}, {0.70f, 0.30f}, {0.95f, 0.26f}, {0.70f, 0.21f}, {0.95f, 0.17f}, {0.57f, 0.07f}, {0.43f, 0.07f}};
        int i = 0;
        for (Button b : allButtons()) { b.fx = def[i][0]; b.fy = def[i][1]; b.sizeDp = b.defSizeDp; b.cx = getWidth() * b.fx; b.cy = getHeight() * b.fy; b.r = b.sizeDp * density * 0.5f * scale; i++; }
        left.cx = getWidth() * left.homeX; left.cy = getHeight() * left.homeY;
        right.cx = getWidth() * right.homeX; right.cy = getHeight() * right.homeY;
        dpad.cx = getWidth() * dpad.fx; dpad.cy = getHeight() * dpad.fy;
        dpad.arm = 56f * density * scale * dpad.size; dpad.t = dpad.arm * 0.42f;
        invalidate();
    }

    /** In edit mode: pick the nearest element to (x, y) and start dragging it. */
    private boolean editPick(float x, float y, int pointerId) {
        Object best = null; double bestD = Double.MAX_VALUE;
        for (Button b : allButtons()) { double d = Math.hypot(x - b.cx, y - b.cy) - b.r; if (d < bestD && d < 48 * density) { bestD = d; best = b; } }
        for (Stick st : new Stick[]{left, right}) { double d = Math.hypot(x - st.cx, y - st.cy) - st.radiusDp() * density; if (d < bestD && d < 48 * density) { bestD = d; best = st; } }
        if (inDpad(x, y)) { double d = Math.hypot(x - dpad.cx, y - dpad.cy) - dpad.arm; if (d < bestD) { bestD = d; best = dpad; } }
        if (best == null) {
            // nothing close: keep the current selection so the size buttons keep working
            if (selectedKey != null) { Object o = elementByKey(selectedKey); if (o != null) best = o; }
            if (best == null) { invalidate(); return false; }
        }
        dragTarget = best;
        dragging = pointerId;
        dragStartX = x; dragStartY = y; dragMoved = false;
        selectedKey = keyOf(best);
        if (editListener != null) editListener.onSelected(selectedKey);
        invalidate();
        return true;
    }

    private void editMove(float x, float y) {
        if (Math.hypot(x - dragStartX, y - dragStartY) > 8 * density) dragMoved = true;
        if (!dragMoved) return;
        float w = Math.max(1, getWidth()), h = Math.max(1, getHeight());
        float fx = Math.min(0.98f, Math.max(0.02f, x / w)), fy = Math.min(0.98f, Math.max(0.02f, y / h));
        if (dragTarget instanceof Button) { Button b = (Button) dragTarget; b.fx = fx; b.fy = fy; b.cx = x; b.cy = y; }
        else if (dragTarget == left) { left.homeX = fx; left.homeY = fy; left.cx = x; left.cy = y; }
        else if (dragTarget == right) { right.homeX = fx; right.homeY = fy; right.cx = x; right.cy = y; }
        else if (dragTarget == dpad) { dpad.fx = fx; dpad.fy = fy; dpad.cx = x; dpad.cy = y; }
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        detach();
        super.onDetachedFromWindow();
    }

    @Override
    public boolean performClick() { return super.performClick(); }

    // ---- input ----

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!attached && !previewOnly) attach();
        if (sleeping) {
            // the first touch anywhere wakes the on-screen pad; that touch itself is not a button press
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { sleeping = false; setAlpha(1f); invalidate(); }
            return true;
        }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                int i = e.getActionIndex();
                float x = e.getX(i), y = e.getY(i);
                int id = e.getPointerId(i);
                if (editMode) { if (dragging < 0) editPick(x, y, id); break; }
                Button b = hitButton(x, y);
                if (b != null) { b.pointer = id; b.down = true; pressButton(b, true); break; }
                if (dpad.pointer < 0 && inDpad(x, y)) { dpad.pointer = id; setDpadDir(dpadDir(x, y)); break; }
                if (hitStick(right, x, y) && right.pointer < 0) { right.pointer = id; moveStick(right, x, y, false); break; }
                // the left stick is floating: anywhere in the left third of the screen below the D-pad
                if (left.pointer < 0 && x < getWidth() * 0.45f && y > getHeight() * 0.40f) {
                    left.pointer = id; left.cx = x; left.cy = y; moveStick(left, x, y, true);
                }
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                for (int i = 0; i < e.getPointerCount(); i++) {
                    int id = e.getPointerId(i);
                    if (editMode && id == dragging) { editMove(e.getX(i), e.getY(i)); continue; }
                    if (id == left.pointer) moveStick(left, e.getX(i), e.getY(i), true);
                    else if (id == right.pointer) moveStick(right, e.getX(i), e.getY(i), false);
                    else if (id == dpad.pointer) setDpadDir(dpadDir(e.getX(i), e.getY(i)));
                }
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                int i = e.getActionIndex(); int id = e.getPointerId(i);
                if (editMode && id == dragging) {
                    dragging = -1; dragTarget = null;
                    if (dragMoved) savePositions();
                    android.widget.Toast.makeText(getContext(), com.fspores.downpour.R.string.touch_edit_saved, android.widget.Toast.LENGTH_SHORT).show();
                    break;
                }
                for (Button b : allButtons()) if (b.pointer == id) { b.pointer = -1; b.down = false; pressButton(b, false); }
                if (id == dpad.pointer) { dpad.pointer = -1; setDpadDir(-1); }
                if (id == left.pointer) { left.pointer = -1; resetStick(left); left.cx = getWidth() * left.homeX; left.cy = getHeight() * left.homeY; }
                if (id == right.pointer) { right.pointer = -1; resetStick(right); }
                break;
            }
            case MotionEvent.ACTION_CANCEL:
                releaseAll();
                break;
            default:
                break;
        }
        invalidate();
        return true;
    }

    private void moveStick(Stick s, float x, float y, boolean floating) {
        float dx = x - s.cx, dy = y - s.cy;
        float r = s.radiusDp() * density * scale;
        float len = (float) Math.hypot(dx, dy);
        if (len > r) { dx *= r / len; dy *= r / len; }
        s.x = snap(dx / r); s.y = snap(dy / r);
        if (!previewOnly) { nativeAxis(s == left ? A_LX : A_RX, s.x); nativeAxis(s == left ? A_LY : A_RY, s.y); }
    }

    private static float snap(float v) { return Math.abs(v) < DEADZONE ? 0f : v; }

    private void pressButton(Button b, boolean down) {
        if (previewOnly) return;
        if (b.id == T_LEFT) nativeAxis(A_LT, down ? 1f : 0f);
        else if (b.id == T_RIGHT) nativeAxis(A_RT, down ? 1f : 0f);
        else nativeButton(b.id, down);
    }

    private boolean inDpad(float x, float y) {
        return Math.abs(x - dpad.cx) <= dpad.arm * 1.15f && Math.abs(y - dpad.cy) <= dpad.arm * 1.15f;
    }

    /** 0 = up, 1 = down, 2 = left, 3 = right, -1 = released (dead centre). */
    private int dpadDir(float x, float y) {
        float dx = x - dpad.cx, dy = y - dpad.cy;
        if (Math.hypot(dx, dy) < dpad.arm * 0.22f) return -1;
        return Math.abs(dx) > Math.abs(dy) ? (dx > 0 ? 3 : 2) : (dy > 0 ? 1 : 0);
    }

    private void setDpadDir(int dir) {
        if (dir == dpad.pressed) return;
        if (dpad.pressed >= 0 && !previewOnly) nativeButton(DPAD_BUTTONS[dpad.pressed], false);
        dpad.pressed = dir;
        if (dir >= 0 && !previewOnly) nativeButton(DPAD_BUTTONS[dir], true);
        invalidate();
    }

    private void resetStick(Stick s) {
        s.x = 0; s.y = 0;
        if (!previewOnly) { nativeAxis(s == left ? A_LX : A_RX, 0f); nativeAxis(s == left ? A_LY : A_RY, 0f); }
    }

    private boolean hitStick(Stick s, float x, float y) {
        float r = s.radiusDp() * density * scale * 1.5f;
        return Math.hypot(x - s.cx, y - s.cy) <= r;
    }

    private Button hitButton(float x, float y) {
        for (Button b : allButtons()) {
            float r = b.r * 1.35f;
            if (Math.hypot(x - b.cx, y - b.cy) <= r) return b;
        }
        return null;
    }

    private List<Button> allButtons() {
        return buttons;
    }

    private static final int[] DPAD_BUTTONS = {B_DUP, B_DDOWN, B_DLEFT, B_DRIGHT};
    private static final String[] DPAD_ARROWS = {"▲", "▼", "◀", "▶"};

    private void releaseAll() {
        for (Button b : allButtons()) if (b.down) { b.down = false; b.pointer = -1; pressButton(b, false); }
        left.pointer = -1; right.pointer = -1; dpad.pointer = -1; setDpadDir(-1);
        resetStick(left); resetStick(right);
    }

    // ---- drawing ----

    @Override
    protected void onDraw(Canvas c) {
        float alpha = editMode ? 1f : 0.78f;

        paint.setAntiAlias(true);
        // sticks
        drawStick(c, left, alpha);
        drawStick(c, right, alpha);
        for (Button b : allButtons()) drawButton(c, b, alpha);
        drawDpad(c, alpha);
        if (editMode && selectedKey != null) {
            Object o = elementByKey(selectedKey);
            float cx = 0, cy = 0, r = 0;
            if (o instanceof Button) { Button b = (Button) o; cx = b.cx; cy = b.cy; r = b.r * 1.5f; }
            else if (o instanceof Stick) { Stick st = (Stick) o; cx = st.cx; cy = st.cy; r = st.radiusDp() * density * scale * 1.4f; }
            else if (o == dpad) { cx = dpad.cx; cy = dpad.cy; r = dpad.arm * 1.25f; }
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(3 * density);
            paint.setColor(Color.argb(230, 212, 160, 23));
            c.drawCircle(cx, cy, r, paint);
        }
    }

    // ---- Xbox 360 look: coloured domed face buttons, grey shoulder "bumper" pills, a one-piece d-pad ----

    private static int faceColor(int id) {
        switch (id) {
            case B_SOUTH: return 0xFF5CAD3F;   // A green
            case B_EAST:  return 0xFFD23A2F;   // B red
            case B_WEST:  return 0xFF3B7BD6;   // X blue
            case B_NORTH: return 0xFFE8B923;   // Y yellow
            default:      return 0xFF2B2B2E;
        }
    }

    private void drawStick(Canvas c, Stick s, float a) {
        float r = s.radiusDp() * density * scale, k = KNOB_DP * density * scale * s.size;
        boolean active = s.pointer >= 0;
        // well (dished base) with a soft rim shadow
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb((int) (110 * a), 0, 0, 0));
        c.drawCircle(s.cx, s.cy + 2 * density, r, paint);
        paint.setColor(Color.argb((int) (150 * a), 34, 34, 38));
        c.drawCircle(s.cx, s.cy, r, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.5f * density);
        paint.setColor(Color.argb((int) (120 * a), 95, 95, 100));
        c.drawCircle(s.cx, s.cy, r, paint);
        // knob: dark rubber with a lighter top (gradient)
        float kx = s.cx + s.x * r, ky = s.cy + s.y * r;
        android.graphics.RadialGradient g = new android.graphics.RadialGradient(kx - k * 0.35f, ky - k * 0.35f, k * 1.3f,
                new int[]{Color.argb((int) (255 * a), 92, 92, 98), Color.argb((int) (255 * a), 24, 24, 28)},
                new float[]{0f, 1f}, android.graphics.Shader.TileMode.CLAMP);
        paint.setShader(g);
        c.drawCircle(kx, ky, k, paint);
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2 * density);
        paint.setColor(Color.argb((int) ((active ? 230 : 150) * a), 255, 255, 255));
        c.drawCircle(kx, ky, k, paint);
        // dimple in the middle
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb((int) (70 * a), 0, 0, 0));
        c.drawCircle(kx, ky, k * 0.42f, paint);
    }

    private void drawButton(Canvas c, Button b, float a) {
        boolean face = b.id <= B_NORTH;
        boolean shoulder = b.id == B_LSHOULDER || b.id == B_RSHOULDER || b.id == T_LEFT || b.id == T_RIGHT;
        boolean trigger = b.id == T_LEFT || b.id == T_RIGHT;
        boolean system = b.id == B_START || b.id == B_BACK || b.id == B_GUIDE;
        float press = b.down ? 1f : 0f;
        if (shoulder) {
            // a wide low "bumper": rounded rectangle, grey with a highlight bevel
            float w = b.r * 2.4f, h = b.r * 1.15f;
            android.graphics.RectF rr = new android.graphics.RectF(b.cx - w / 2, b.cy - h / 2 + press * 2 * density, b.cx + w / 2, b.cy + h / 2 + press * 2 * density);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb((int) (255 * a), trigger ? 70 : 58, trigger ? 70 : 58, trigger ? 76 : 64));
            c.drawRoundRect(rr, h * 0.45f, h * 0.45f, paint);
            paint.setColor(Color.argb((int) (255 * a), b.down ? 92 : (trigger ? 92 : 78), b.down ? 92 : (trigger ? 92 : 78), b.down ? 92 : (trigger ? 100 : 86)));
            c.drawRoundRect(new android.graphics.RectF(rr.left, rr.top, rr.right, rr.top + h * 0.55f), h * 0.45f, h * 0.45f, paint);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(1.5f * density);
            paint.setColor(Color.argb((int) (170 * a), 150, 150, 158));
            c.drawRoundRect(rr, h * 0.45f, h * 0.45f, paint);
        } else if (system) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb((int) (255 * a), 44, 44, 50));
            c.drawOval(new android.graphics.RectF(b.cx - b.r * 0.75f, b.cy - b.r * 0.5f, b.cx + b.r * 0.75f, b.cy + b.r * 0.5f), paint);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(1.5f * density);
            paint.setColor(Color.argb((int) (160 * a), 150, 150, 158));
            c.drawOval(new android.graphics.RectF(b.cx - b.r * 0.75f, b.cy - b.r * 0.5f, b.cx + b.r * 0.75f, b.cy + b.r * 0.5f), paint);
        } else {
            // face button: coloured dome with a top highlight ring and a drop shadow
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb((int) (90 * a), 0, 0, 0));
            c.drawCircle(b.cx, b.cy + 2.5f * density + press * 2 * density, b.r, paint);
            int col = faceColor(b.id);
            android.graphics.RadialGradient g = new android.graphics.RadialGradient(b.cx - b.r * 0.35f, b.cy - b.r * 0.4f - press * 2 * density, b.r * 1.4f,
                    new int[]{lighten(col, b.down ? 0.15f : 0.35f), col},
                    new float[]{0f, 1f}, android.graphics.Shader.TileMode.CLAMP);
            paint.setShader(g);
            c.drawCircle(b.cx, b.cy + press * 2 * density, b.r, paint);
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2 * density);
            paint.setColor(Color.argb((int) (200 * a), 255, 255, 255));
            c.drawCircle(b.cx, b.cy + press * 2 * density, b.r, paint);
            paint.setColor(Color.argb((int) (90 * a), 0, 0, 0));
            paint.setStrokeWidth(1.5f * density);
            c.drawCircle(b.cx, b.cy + press * 2 * density, b.r * 0.72f, paint);
        }
        // label
        text.setAntiAlias(true);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        text.setTextSize(face ? b.r * 1.0f : b.r * 0.6f);
        text.setColor(Color.argb((int) (250 * a), 255, 255, 255));
        if (face) {
            // a dark outline so the letter reads on the bright dome
            text.setStyle(Paint.Style.STROKE); text.setStrokeWidth(2.2f * density); text.setColor(Color.argb((int) (160 * a), 0, 0, 0));
            c.drawText(b.label, b.cx, b.cy + b.r * 0.36f + press * 2 * density, text);
            text.setStyle(Paint.Style.FILL); text.setColor(Color.argb((int) (255 * a), 255, 255, 255));
        }
        c.drawText(b.label, b.cx, b.cy + b.r * (face ? 0.36f : 0.22f) + press * 2 * density, text);
        text.setTypeface(android.graphics.Typeface.DEFAULT);
    }

    private static int lighten(int color, float amount) {
        int r = (int) (((color >> 16) & 0xFF) + (255 - ((color >> 16) & 0xFF)) * amount);
        int g = (int) (((color >> 8) & 0xFF) + (255 - ((color >> 8) & 0xFF)) * amount);
        int b = (int) ((color & 0xFF) + (255 - (color & 0xFF)) * amount);
        return Color.argb(255, r, g, b);
    }

    /** The D-pad: one cross; the pressed direction lights up. */
    private void drawDpad(Canvas c, float a) {
        float cx = dpad.cx, cy = dpad.cy, arm = dpad.arm, t = dpad.t;
        android.graphics.Path cross = new android.graphics.Path();
        cross.moveTo(cx - t / 2, cy - arm); cross.lineTo(cx + t / 2, cy - arm); cross.lineTo(cx + t / 2, cy - t / 2);
        cross.lineTo(cx + arm, cy - t / 2); cross.lineTo(cx + arm, cy + t / 2); cross.lineTo(cx + t / 2, cy + t / 2);
        cross.lineTo(cx + t / 2, cy + arm); cross.lineTo(cx - t / 2, cy + arm); cross.lineTo(cx - t / 2, cy + t / 2);
        cross.lineTo(cx - arm, cy + t / 2); cross.lineTo(cx - arm, cy - t / 2); cross.lineTo(cx - t / 2, cy - t / 2);
        cross.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb((int) (90 * a), 0, 0, 0));
        c.save(); c.translate(0, 2 * density); c.drawPath(cross, paint); c.restore();
        paint.setColor(Color.argb((int) (255 * a), 52, 52, 58));
        c.drawPath(cross, paint);
        paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(1.5f * density);
        paint.setColor(Color.argb((int) (170 * a), 165, 165, 172));
        c.drawPath(cross, paint);
        paint.setColor(Color.argb((int) (70 * a), 255, 255, 255));
        c.drawLine(cx - t / 2, cy - arm + 1, cx - t / 2, cy - t / 2, paint);
        c.drawLine(cx - t / 2, cy - t / 2, cx - arm + 1, cy - t / 2, paint);
        float r = arm * 0.36f;
        float[][] pos = {{cx, cy - arm * 0.68f}, {cx, cy + arm * 0.68f}, {cx - arm * 0.68f, cy}, {cx + arm * 0.68f, cy}};
        if (dpad.pressed >= 0) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb((int) (170 * a), 235, 235, 240));
            c.drawCircle(pos[dpad.pressed][0], pos[dpad.pressed][1], r, paint);
        }
        text.setAntiAlias(true); text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(arm * 0.42f); text.setColor(Color.argb((int) (215 * a), 240, 240, 245));
        for (int i = 0; i < 4; i++) c.drawText(DPAD_ARROWS[i], pos[i][0], pos[i][1] + arm * 0.14f, text);
    }


    private void drawPlainCircle(Canvas c, Button b, float a) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb((int) (120 * a), 46, 46, 52));
        c.drawCircle(b.cx, b.cy, b.r, paint);
        paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(2 * density);
        paint.setColor(Color.argb((int) (170 * a), 255, 255, 255));
        c.drawCircle(b.cx, b.cy, b.r, paint);
    }

    /** Convenience: attach the overlay to the game's view hierarchy. */
    public static TouchControlsView addTo(ViewGroup parent) {
        TouchControlsView v = new TouchControlsView(parent.getContext());
        parent.addView(v, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return v;
    }
}
