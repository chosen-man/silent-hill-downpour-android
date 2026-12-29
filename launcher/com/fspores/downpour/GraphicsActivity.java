package com.fspores.downpour;

import android.graphics.Typeface;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import com.fspores.downpour.core.*;
import com.fspores.downpour.ui.*;

/** Graphics / tuning screen -> cvars.txt + env (applied by GameActivity). */
public class GraphicsActivity extends LocaleHelper.LocalizedActivity {

    private static final int BG = 0xFF0A0A0C;
    private boolean editing;
    private static final int CARD = 0xFF16161B;
    private static final int TEXT = 0xFFDDDDDD;
    private static final int DIM = 0xFF888888;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.systemBars(this);
        buildUi();
    }

    private void buildUi() {
        LinearLayout root = Ui.column(this);
        root.addView(Ui.title(this, getString(R.string.graphics_title)));

        TextView note = new TextView(this);
        note.setText(R.string.graphics_note);
        note.setTextSize(12);
        note.setTextColor(DIM);
        note.setPadding(Ui.dp(this, 0), Ui.dp(this, 2), Ui.dp(this, 0), Ui.dp(this, 7));
        root.addView(note);

        chk(root, R.string.fps_overlay, R.string.fps_overlay_sub,
                CvarsStore.get(this, "fps_overlay", false),
                v -> CvarsStore.set(this, "fps_overlay", v));
        chk(root, R.string.memexport_coherent, R.string.memexport_coherent_sub,
                CvarsStore.get(this, "memexport_coherent", false),
                v -> CvarsStore.set(this, "memexport_coherent", v));

        // --- target frame rate: dynamic resolution keeps it automatically ---
        TextView fpsLabel = new TextView(this);
        fpsLabel.setText(R.string.target_fps);
        fpsLabel.setTextSize(14);
        fpsLabel.setTextColor(TEXT);
        fpsLabel.setPadding(Ui.dp(this, 0), Ui.dp(this, 8), Ui.dp(this, 0), Ui.dp(this, 2));
        root.addView(fpsLabel);
        final int[] FPS = {30, 60};
        android.widget.Spinner fps = new android.widget.Spinner(this);
        fps.setAdapter(new android.widget.ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{getString(R.string.target_fps_30), getString(R.string.target_fps_60)}));
        int curFps = CvarsStore.getStr(this, "target_fps", "30").equals("60") ? 1 : 0;
        fps.setSelection(curFps);
        final boolean[] firstFps = {true};
        fps.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                if (firstFps[0]) { firstFps[0] = false; return; }
                CvarsStore.setStr(GraphicsActivity.this, "target_fps", Integer.toString(FPS[position]));
            }
            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) { }
        });
        root.addView(fps);
        TextView fpsNote = new TextView(this);
        fpsNote.setText(R.string.target_fps_sub);
        fpsNote.setTextSize(12);
        fpsNote.setTextColor(DIM);
        fpsNote.setPadding(Ui.dp(this, 0), Ui.dp(this, 2), Ui.dp(this, 0), Ui.dp(this, 0));
        root.addView(fpsNote);

        chk(root, R.string.async_shaders, R.string.async_shaders_sub,
                CvarsStore.get(this, "async_shaders", true),
                v -> CvarsStore.set(this, "async_shaders", v));

        // --- present effect (how the guest frame is scaled to the screen) ---
        TextView peLabel = new TextView(this);
        peLabel.setText(R.string.present_effect);
        peLabel.setTextSize(14);
        peLabel.setTextColor(TEXT);
        peLabel.setPadding(Ui.dp(this, 0), Ui.dp(this, 8), Ui.dp(this, 0), Ui.dp(this, 2));
        root.addView(peLabel);
        final String[] EFFECTS = {"bilinear", "cas", "sgsr"};
        android.widget.Spinner pe = new android.widget.Spinner(this);
        pe.setAdapter(new android.widget.ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, EFFECTS));
        String curEff = CvarsStore.getStr(this, "present_effect", "bilinear");
        for (int i = 0; i < EFFECTS.length; i++) if (EFFECTS[i].equals(curEff)) pe.setSelection(i);
        final boolean[] firstPe = {true};
        pe.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                if (firstPe[0]) { firstPe[0] = false; return; }
                CvarsStore.setStr(GraphicsActivity.this, "present_effect", EFFECTS[position]);
            }
            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) { }
        });
        root.addView(pe);
        TextView peNote = new TextView(this);
        peNote.setText(R.string.present_effect_sub);
        peNote.setTextSize(12);
        peNote.setTextColor(DIM);
        peNote.setPadding(Ui.dp(this, 0), Ui.dp(this, 2), Ui.dp(this, 0), Ui.dp(this, 0));
        root.addView(peNote);

        chk(root, R.string.turbo, R.string.turbo_sub,
                CvarsStore.get(this, "turbo", false),
                v -> CvarsStore.set(this, "turbo", v));

        TextView tuLabel = new TextView(this);
        tuLabel.setText(R.string.tu_debug);
        tuLabel.setTextSize(13);
        tuLabel.setTypeface(Typeface.DEFAULT_BOLD);
        tuLabel.setTextColor(TEXT);
        tuLabel.setPadding(Ui.dp(this, 0), Ui.dp(this, 10), Ui.dp(this, 0), Ui.dp(this, 2));
        root.addView(tuLabel);

        EditText tu = new EditText(this);
        tu.setText(CvarsStore.getStr(this, "tu_debug", ""));
        tu.setTextColor(TEXT);
        tu.setTextSize(13);
        tu.setBackgroundColor(CARD);
        tu.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
        root.addView(tu);
        tu.setOnFocusChangeListener((v, has) -> {
            if (!has) CvarsStore.setStr(this, "tu_debug", ((EditText) v).getText().toString().trim());
        });

        chk(root, R.string.touch_controls, R.string.touch_controls_sub,
                CvarsStore.get(this, "touch_controls", false),
                v -> CvarsStore.set(this, "touch_controls", v));
        // size of the on-screen buttons
        TextView sizeLabel = new TextView(this);
        sizeLabel.setText(R.string.touch_size);
        sizeLabel.setTextSize(14);
        sizeLabel.setTextColor(TEXT);
        sizeLabel.setPadding(Ui.dp(this, 0), Ui.dp(this, 8), Ui.dp(this, 0), Ui.dp(this, 2));
        root.addView(sizeLabel);
        final String[] SIZES = {"0.8", "1.0", "1.2", "1.4"};
        final String[] SIZE_LABELS = {"80%", "100%", "120%", "140%"};
        android.widget.Spinner size = new android.widget.Spinner(this);
        size.setAdapter(new android.widget.ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, SIZE_LABELS));
        String curSize = CvarsStore.getStr(this, "touch_size", "1.0");
        int curIdx = 1;
        for (int i = 0; i < SIZES.length; i++) if (SIZES[i].equals(curSize)) curIdx = i;
        size.setSelection(curIdx);
        final boolean[] firstSize = {true};
        size.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                if (firstSize[0]) { firstSize[0] = false; return; }
                CvarsStore.setStr(GraphicsActivity.this, "touch_size", SIZES[position]);
            }
            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) { }
        });
        root.addView(size);
        Button edit = Ui.button(this, getString(R.string.touch_edit_layout), Ui.CARD, 14);
        edit.setOnClickListener(v -> showLayoutEditor());
        Ui.add(root, edit, 4);
        chk(root, R.string.band_detect, R.string.band_detect_sub,
                CvarsStore.get(this, "band_detect", false),
                v -> CvarsStore.set(this, "band_detect", v));

        Button save = Ui.button(this, getString(R.string.save), Ui.ACCENT, 14);
        save.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = Ui.dp(this, 13);
        save.setLayoutParams(p);
        save.setOnClickListener(v -> {
            CvarsStore.setStr(this, "tu_debug", tu.getText().toString().trim());
            finish();
        });
        root.addView(save);

        Ui.showColumn(this, root);
    }

    /** Back from the full-screen editor: rebuild the settings screen. */
    @Override
    public void onBackPressed() {
        if (editing) { editing = false; buildUi(); return; }
        super.onBackPressed();
    }

    /** Full-screen layout editor: the real overlay in edit mode over a dark "game" background.
     *  Vertical: [pad area] / [−  Element 100%  +] / [Reset] [Done] — the pad never covers the controls. */
    private void showLayoutEditor() {
        final LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setBackgroundColor(0xFF06110D);
        // pad area: everything above the control bars
        final android.widget.FrameLayout area = new android.widget.FrameLayout(this);
        final TouchControlsView pad = new TouchControlsView(this);
        pad.setPreviewOnly(true);
        area.addView(pad, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT, android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
        column.addView(area, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        pad.post(() -> pad.setEditMode(true));
        editing = true;

        // per-element size bar
        final TextView selLabel = new TextView(this);
        selLabel.setTextColor(TEXT); selLabel.setTextSize(15); selLabel.setGravity(android.view.Gravity.CENTER);
        selLabel.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); selLabel.setMaxLines(2);
        final Button minus = Ui.button(this, "−", Ui.CARD, 20);
        final Button plus = Ui.button(this, "+", Ui.CARD, 20);
        LinearLayout sizeBar = new LinearLayout(this);
        sizeBar.setOrientation(LinearLayout.HORIZONTAL);
        sizeBar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        sizeBar.setBackgroundColor(0xFF101014);
        sizeBar.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        sizeBar.addView(minus, new LinearLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 44)));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        slp.setMargins(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
        sizeBar.addView(selLabel, slp);
        sizeBar.addView(plus, new LinearLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 44)));
        column.addView(sizeBar);

        // reset / done
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 10));
        Button reset = Ui.button(this, getString(R.string.touch_edit_reset_btn), Ui.CARD, 14);
        Button done = Ui.button(this, getString(R.string.touch_edit_done), Ui.ACCENT, 14);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        rp.rightMargin = Ui.dp(this, 6);
        bar.addView(reset, rp);
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        dp.leftMargin = Ui.dp(this, 6);
        bar.addView(done, dp);
        column.addView(bar);

        View.OnClickListener resize = v -> {
            String key = selectedKey != null ? selectedKey : pad.defaultSelection();
            selectedKey = key;
            pad.highlight(key);
            int pct = pad.getSizePercent(key) + (v == plus ? 10 : -10);
            pad.setSizePercent(key, pct);
            selLabel.setText(elementName(key) + " · " + pad.getSizePercent(key) + "%");
            Log.i("TouchEdit", "size " + key + " -> " + pct + "%");
        };
        minus.setOnClickListener(resize);
        plus.setOnClickListener(resize);
        pad.setEditorListener(key -> {
            selectedKey = key;
            selLabel.setText(key == null ? getString(R.string.touch_edit_pick) : elementName(key) + " · " + pad.getSizePercent(key) + "%");
        });
        selLabel.setText(getString(R.string.touch_el_left_stick) + " · " + pad.getSizePercent("left") + "%");
        pad.highlight("left");
        reset.setOnClickListener(v -> {
            pad.resetLayoutPublic(); selectedKey = "left"; pad.highlight("left");
            selLabel.setText(getString(R.string.touch_el_left_stick) + " · " + pad.getSizePercent("left") + "%");
        });
        done.setOnClickListener(v -> { pad.savePositionsPublic(); editing = false; buildUi(); });
        setContentView(column);
    }

    private String selectedKey;

    private String elementName(String key) {
        if ("left".equals(key)) return getString(R.string.touch_el_left_stick);
        if ("right".equals(key)) return getString(R.string.touch_el_right_stick);
        if ("dpad".equals(key)) return getString(R.string.touch_el_dpad);
        if ("b100".equals(key)) return "LT";
        if ("b101".equals(key)) return "RT";
        if (key == null) return "";
        switch (Integer.parseInt(key.substring(1))) {
            case 0: return "A"; case 1: return "B"; case 2: return "X"; case 3: return "Y";
            case 4: return "Back"; case 6: return "Start"; case 9: return "LB"; case 10: return "RB";
            default: return key;
        }
    }

    private void chk(LinearLayout root, int titleRes, int subRes, boolean val, final Cb cb) {
        CheckBox c = new CheckBox(this);
        c.setText(titleRes);
        c.setTextSize(14);
        c.setTextColor(TEXT);
        c.setChecked(val);
        c.setOnCheckedChangeListener((b, v) -> cb.run(v));
        c.setPadding(Ui.dp(this, 0), Ui.dp(this, 5), Ui.dp(this, 0), Ui.dp(this, 0));
        root.addView(c);

        TextView s = new TextView(this);
        s.setText(subRes);
        s.setTextSize(12);
        s.setTextColor(DIM);
        s.setPadding(Ui.dp(this, 19), Ui.dp(this, 0), Ui.dp(this, 0), Ui.dp(this, 0));
        root.addView(s);
    }

    private interface Cb {
        void run(boolean v);
    }
}
