package com.umilan.irremote;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * NEC code scanner + saved remote, aimed at an unknown projector (微影 Y8Pro).
 *
 * The Note 3 can't *learn* IR (no receiver), and the projector isn't in any
 * code database, so we discover codes by brute force: step through NEC codes,
 * point the phone at the projector, and when it reacts (menu/power/arrows),
 * save that code under a button name. Saved buttons persist and act as a remote.
 */
public class ScannerActivity extends Activity {

    private static final String PREFS = "irremote";
    private static final String KEY = "projector";

    private boolean necExt = false;     // false = standard NEC, true = NEC-extended (16-bit addr)
    private int cmd = 0;                 // current command byte
    private boolean sweepAddr = false;   // also increment address on wrap
    private boolean auto = false;
    private final Handler handler = new Handler();

    private EditText addrEdit;
    private TextView codeView;
    private TextView protoView;
    private Button autoBtn;
    private LinearLayout savedBox;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Projector scanner");

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(14);
        root.setPadding(pad, pad, pad, pad);

        root.addView(label("Point the phone's top edge at the projector.\n"
                + "Step through codes; when the projector reacts, tap the matching "
                + "label below to save it. Try NEC first; if nothing works across "
                + "addresses, switch to NEC-ext.", 13, Color.DKGRAY));

        if (!Ir.has(this)) {
            root.addView(label("\u26a0 No IR emitter on this device.", 15, Color.RED));
        }

        // Protocol + address row
        protoView = label("Protocol: NEC", 15, Color.BLACK);
        root.addView(protoView);
        root.addView(button("Switch protocol (NEC / NEC-ext)", new View.OnClickListener() {
            @Override public void onClick(View v) {
                necExt = !necExt;
                protoView.setText("Protocol: " + (necExt ? "NEC-ext (16-bit addr)" : "NEC"));
                updateCode();
            }
        }));

        LinearLayout addrRow = new LinearLayout(this);
        addrRow.setOrientation(LinearLayout.HORIZONTAL);
        addrRow.addView(label("Address 0x", 15, Color.BLACK));
        addrEdit = new EditText(this);
        addrEdit.setInputType(InputType.TYPE_CLASS_TEXT);
        addrEdit.setText("00");
        addrEdit.setWidth(dp(90));
        addrRow.addView(addrEdit);
        root.addView(addrRow);

        // Current code
        codeView = new TextView(this);
        codeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        codeView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        codeView.setPadding(0, dp(10), 0, dp(6));
        root.addView(codeView);

        // Prev / Send / Next
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.addView(flexButton("\u25c0 Prev", new View.OnClickListener() {
            @Override public void onClick(View v) { cmd = (cmd + 255) & 0xFF; updateCode(); sendCurrent(); }
        }));
        nav.addView(flexButton("Send", new View.OnClickListener() {
            @Override public void onClick(View v) { sendCurrent(); }
        }));
        nav.addView(flexButton("Next \u25b6", new View.OnClickListener() {
            @Override public void onClick(View v) { step(); }
        }));
        root.addView(nav);

        autoBtn = button("Auto sweep \u25b6", new View.OnClickListener() {
            @Override public void onClick(View v) { toggleAuto(); }
        });
        root.addView(autoBtn);

        final Button sweepBtn = button("Sweep address on wrap: OFF", null);
        sweepBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                sweepAddr = !sweepAddr;
                sweepBtn.setText("Sweep address on wrap: " + (sweepAddr ? "ON" : "OFF"));
            }
        });
        root.addView(sweepBtn);

        // Save-as labels
        root.addView(label("\nSave current code as:", 15, Color.BLACK));
        String[] labels = {"Power", "Menu", "OK", "Up", "Down", "Left", "Right",
                "Back", "Vol+", "Vol-", "Source", "Home"};
        LinearLayout grid = null;
        for (int i = 0; i < labels.length; i++) {
            if (i % 3 == 0) {
                grid = new LinearLayout(this);
                grid.setOrientation(LinearLayout.HORIZONTAL);
                root.addView(grid);
            }
            final String name = labels[i];
            grid.addView(flexButton(name, new View.OnClickListener() {
                @Override public void onClick(View v) { save(name); }
            }));
        }

        // Saved remote
        root.addView(label("\nSaved remote (tap to send, long-press to delete):", 15, Color.BLACK));
        savedBox = new LinearLayout(this);
        savedBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(savedBox);

        ScrollView s = new ScrollView(this);
        s.addView(root);
        setContentView(s);

        updateCode();
        renderSaved();
    }

    private int address() {
        try { return Integer.parseInt(addrEdit.getText().toString().trim(), 16); }
        catch (Exception e) { return 0; }
    }

    private int[] encode(int addr, int c) {
        return necExt ? Ir.necExt(addr & 0xFFFF, c) : Ir.nec(addr & 0xFF, c);
    }

    private void updateCode() {
        codeView.setText(String.format("addr=0x%s  cmd=0x%02X (%d)",
                addrEdit == null ? "00" : addrEdit.getText().toString().trim().toUpperCase(),
                cmd, cmd));
    }

    private void step() {
        cmd = (cmd + 1) & 0xFF;
        if (cmd == 0 && sweepAddr) {
            int a = (address() + 1) & (necExt ? 0xFFFF : 0xFF);
            addrEdit.setText(Integer.toHexString(a));
        }
        updateCode();
        sendCurrent();
    }

    private void sendCurrent() {
        final int a = address();
        final int c = cmd;
        new Thread(new Runnable() {
            @Override public void run() {
                try { Ir.transmit(ScannerActivity.this, Ir.CARRIER_HZ, encode(a, c)); }
                catch (Exception e) { postToast("send failed: " + e.getMessage()); }
            }
        }).start();
    }

    private void toggleAuto() {
        auto = !auto;
        autoBtn.setText(auto ? "Auto sweep \u23f8 (running\u2026)" : "Auto sweep \u25b6");
        if (auto) handler.post(sweepRunnable);
        else handler.removeCallbacks(sweepRunnable);
    }

    private final Runnable sweepRunnable = new Runnable() {
        @Override public void run() {
            if (!auto) return;
            step();
            handler.postDelayed(this, 350);
        }
    };

    @Override protected void onPause() {
        super.onPause();
        auto = false;
        handler.removeCallbacks(sweepRunnable);
        if (autoBtn != null) autoBtn.setText("Auto sweep \u25b6");
    }

    // ---- persistence ------------------------------------------------------

    private void save(String name) {
        try {
            SharedPreferences sp = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            JSONArray arr = new JSONArray(sp.getString(KEY, "[]"));
            // replace if same label already exists
            JSONArray out = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                if (!o.getString("label").equals(name)) out.put(o);
            }
            JSONObject o = new JSONObject();
            o.put("label", name);
            o.put("ext", necExt);
            o.put("addr", address());
            o.put("cmd", cmd);
            out.put(o);
            sp.edit().putString(KEY, out.toString()).apply();
            toast("Saved " + name + " = 0x" + Integer.toHexString(cmd));
            renderSaved();
        } catch (Exception e) { toast("save error: " + e.getMessage()); }
    }

    private void renderSaved() {
        savedBox.removeAllViews();
        try {
            SharedPreferences sp = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            final JSONArray arr = new JSONArray(sp.getString(KEY, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                final JSONObject o = arr.getJSONObject(i);
                final boolean ext = o.optBoolean("ext", false);
                final int addr = o.getInt("addr");
                final int c = o.getInt("cmd");
                final String name = o.getString("label");
                Button btn = flexButton(name + "  (0x" + Integer.toHexString(c) + ")",
                        new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        new Thread(new Runnable() {
                            @Override public void run() {
                                int[] p = ext ? Ir.necExt(addr & 0xFFFF, c) : Ir.nec(addr & 0xFF, c);
                                Ir.transmit(ScannerActivity.this, Ir.CARRIER_HZ, p);
                            }
                        }).start();
                    }
                });
                btn.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override public boolean onLongClick(View v) { delete(name); return true; }
                });
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) btn.getLayoutParams();
                lp.weight = 0;
                lp.width = LinearLayout.LayoutParams.MATCH_PARENT;
                savedBox.addView(btn);
            }
            if (arr.length() == 0) {
                savedBox.addView(label("(nothing saved yet)", 13, Color.GRAY));
            }
        } catch (Exception e) { savedBox.addView(label("load error", 13, Color.RED)); }
    }

    private void delete(String name) {
        try {
            SharedPreferences sp = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            JSONArray arr = new JSONArray(sp.getString(KEY, "[]"));
            JSONArray out = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                if (!o.getString("label").equals(name)) out.put(o);
            }
            sp.edit().putString(KEY, out.toString()).apply();
            toast("Deleted " + name);
            renderSaved();
        } catch (Exception e) { toast("delete error"); }
    }

    // ---- tiny UI helpers --------------------------------------------------

    private TextView label(String t, int sp, int color) {
        TextView tv = new TextView(this);
        tv.setText(t);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        return tv;
    }

    private Button button(String t, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(t);
        b.setAllCaps(false);
        if (l != null) b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        b.setLayoutParams(lp);
        return b;
    }

    private Button flexButton(String t, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(t);
        b.setAllCaps(false);
        if (l != null) b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.topMargin = dp(6);
        b.setLayoutParams(lp);
        return b;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
    private void postToast(final String s) {
        runOnUiThread(new Runnable() { @Override public void run() { toast(s); } });
    }
}
