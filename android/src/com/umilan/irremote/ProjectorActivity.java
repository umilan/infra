package com.umilan.irremote;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Projector remote (微影 Y8Pro). Standard NEC, address 0x00, codes found with
 * the scanner. Grid layout + external-keyboard control:
 *   arrows / WASD = D-pad, Enter = OK, Esc = Back.
 */
public class ProjectorActivity extends Activity {

    private static final int ADDR = 0x00;

    // command bytes (NEC addr 0x00)
    private static final int OFF = 0x18, MUTE = 0x04, VOLD = 0x19, VOLU = 0x14,
            UP = 0x46, DOWN = 0x16, LEFT = 0x47, RIGHT = 0x15, OK = 0x55,
            BACK = 0x0D, EXIT = 0x40, FN = 0x0F;

    private static final int NORMAL = 0xFFCDD5D0;     // light grey
    private static final int HILITE = 0xFFB4BCB5;     // D-pad darker

    private TextView status;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Projector remote");

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(12);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("Y8Pro projector  (NEC addr 0x00)");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        root.addView(title);

        if (!Ir.has(this)) {
            TextView warn = new TextView(this);
            warn.setText("\u26a0 No IR emitter on this device.");
            warn.setTextColor(Color.RED);
            root.addView(warn);
        }

        TextView hint = new TextView(this);
        hint.setText("Keyboard: arrows / WASD = D-pad, Enter = OK, Esc = Back.");
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        hint.setTextColor(0xFF616161);
        hint.setPadding(0, dp(4), 0, dp(4));
        root.addView(hint);

        status = new TextView(this);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        status.setTextColor(0xFF2E7D32);
        status.setText(" ");
        root.addView(status);

        // Row 1: Off | Scanner
        LinearLayout r1 = newRow();
        r1.addView(key("Off", OFF, false, false));
        r1.addView(scannerKey());
        root.addView(r1);

        // Row 2: Vol- | Mute | Vol+
        LinearLayout r2 = newRow();
        r2.addView(key("Vol \u2212", VOLD, false, false));
        r2.addView(key("Mute", MUTE, false, false));
        r2.addView(key("Vol +", VOLU, false, false));
        root.addView(r2);

        // Row 3: Back/Home | Up | Fn
        LinearLayout r3 = newRow();
        r3.addView(key("Back / Home", BACK, false, false));
        r3.addView(key("Up", UP, true, false));
        r3.addView(key("Fn (0x0F)", FN, false, false));
        root.addView(r3);

        // Row 4: Left | OK | Right
        LinearLayout r4 = newRow();
        r4.addView(key("Left", LEFT, true, false));
        r4.addView(key("OK", OK, true, true));
        r4.addView(key("Right", RIGHT, true, false));
        root.addView(r4);

        // Row 5: Back/Home | Down | Exit
        LinearLayout r5 = newRow();
        r5.addView(key("Back / Home", BACK, false, false));
        r5.addView(key("Down", DOWN, true, false));
        r5.addView(key("Exit", EXIT, false, false));
        root.addView(r5);

        TextView note = new TextView(this);
        note.setText("\nMenu, Source and a real Home aren't mapped yet \u2014 find them "
                + "with the scanner, then tell which command does what.");
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        note.setTextColor(0xFF616161);
        root.addView(note);

        ScrollView s = new ScrollView(this);
        s.addView(root);
        setContentView(s);
    }

    // ---- external keyboard ------------------------------------------------

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP:    case KeyEvent.KEYCODE_W: fire(UP, "Up"); return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:  case KeyEvent.KEYCODE_S: fire(DOWN, "Down"); return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:  case KeyEvent.KEYCODE_A: fire(LEFT, "Left"); return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_D: fire(RIGHT, "Right"); return true;
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_DPAD_CENTER: fire(OK, "OK"); return true;
            case KeyEvent.KEYCODE_ESCAPE: fire(BACK, "Back"); return true;
            default: return super.onKeyDown(keyCode, event);
        }
    }

    private void fire(int cmd, String name) {
        send(cmd, name + " (key)");
    }

    // ---- sending ----------------------------------------------------------

    private void send(final int cmd, final String name) {
        if (status != null) status.setText("Sent: " + name
                + "  (0x" + Integer.toHexString(cmd) + ")");
        new Thread(new Runnable() {
            @Override public void run() {
                try { Ir.transmit(ProjectorActivity.this, Ir.CARRIER_HZ, Ir.nec(ADDR, cmd)); }
                catch (Exception e) { postToast("send failed: " + e.getMessage()); }
            }
        }).start();
    }

    // ---- UI builders ------------------------------------------------------

    private LinearLayout newRow() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        return r;
    }

    private Button key(final String label, final int cmd, boolean hilite, boolean bold) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setGravity(Gravity.CENTER);
        btn.setMinHeight(dp(84));
        btn.getBackground().setColorFilter(hilite ? HILITE : NORMAL,
                android.graphics.PorterDuff.Mode.MULTIPLY);
        if (bold) btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { send(cmd, label); }
        });
        btn.setLayoutParams(cell());
        return btn;
    }

    private Button scannerKey() {
        Button btn = new Button(this);
        btn.setText("Scanner");
        btn.setAllCaps(false);
        btn.setMinHeight(dp(84));
        btn.getBackground().setColorFilter(NORMAL, android.graphics.PorterDuff.Mode.MULTIPLY);
        btn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(ProjectorActivity.this, ScannerActivity.class));
            }
        });
        btn.setLayoutParams(cell());
        return btn;
    }

    private LinearLayout.LayoutParams cell() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(4), dp(4), dp(4), dp(4));
        return lp;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private void postToast(final String s) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                Toast.makeText(ProjectorActivity.this, s, Toast.LENGTH_SHORT).show();
            }
        });
    }
}
