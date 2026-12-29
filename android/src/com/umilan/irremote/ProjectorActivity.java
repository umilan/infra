package com.umilan.irremote;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Projector remote (微影 Y8Pro). Codes discovered with the scanner:
 * standard NEC, address 0x00. These are baked in so the projector works
 * out of the box; use the scanner to discover the ones still unknown
 * (Menu, Source, Home proper).
 */
public class ProjectorActivity extends Activity {

    private static final int ADDR = 0x00;   // NEC address for this projector

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Projector remote");

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("Y8Pro projector  (NEC addr 0x00)");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        title.setPadding(0, 0, 0, dp(10));
        root.addView(title);

        if (!Ir.has(this)) {
            TextView warn = new TextView(this);
            warn.setText("\u26a0 No IR emitter on this device.\n");
            warn.setTextColor(Color.RED);
            root.addView(warn);
        }

        // Power (full width)
        root.addView(bigKey("POWER", 0x18));

        // Volume row
        root.addView(row(key("Vol \u2212", 0x19), key("Mute", 0x04), key("Vol +", 0x14)));

        // D-pad
        root.addView(row(spacer(), key("\u25b2\nUp", 0x46), spacer()));
        root.addView(row(key("\u25c0 Left", 0x47), key("OK", 0x55), key("Right \u25b6", 0x15)));
        root.addView(row(spacer(), key("\u25bc\nDown", 0x16), spacer()));

        // Navigation row
        root.addView(row(key("Back / Home", 0x0D), key("Exit", 0x40), key("Fn (0x0F)", 0x0F)));

        // Discover more
        TextView more = new TextView(this);
        more.setText("\nSome keys (Menu, Source, real Home) aren't mapped yet \u2014 "
                + "find them with the scanner, then tell which command does what.");
        more.setTextColor(Color.DKGRAY);
        more.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        root.addView(more);

        Button scan = new Button(this);
        scan.setText("Open scanner (find more codes)");
        scan.setAllCaps(false);
        scan.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(ProjectorActivity.this, ScannerActivity.class));
            }
        });
        root.addView(scan);

        ScrollView s = new ScrollView(this);
        s.addView(root);
        setContentView(s);
    }

    private void send(final int cmd) {
        new Thread(new Runnable() {
            @Override public void run() {
                try { Ir.transmit(ProjectorActivity.this, Ir.CARRIER_HZ, Ir.nec(ADDR, cmd)); }
                catch (Exception e) { postToast("send failed: " + e.getMessage()); }
            }
        }).start();
    }

    // ---- UI builders ------------------------------------------------------

    private LinearLayout row(View... cells) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        for (View c : cells) r.addView(c);
        return r;
    }

    private Button key(String label, final int cmd) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setGravity(Gravity.CENTER);
        btn.setMinHeight(dp(64));
        btn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { send(cmd); }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(4), dp(4), dp(4), dp(4));
        btn.setLayoutParams(lp);
        return btn;
    }

    private Button bigKey(String label, final int cmd) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setMinHeight(dp(56));
        btn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { send(cmd); }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(4), dp(4), dp(4), dp(8));
        btn.setLayoutParams(lp);
        return btn;
    }

    private Space spacer() {
        Space sp = new Space(this);
        sp.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
        return sp;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private void postToast(final String s) {
        runOnUiThread(new Runnable() {
            @Override public void run() { Toast.makeText(ProjectorActivity.this, s, Toast.LENGTH_SHORT).show(); }
        });
    }
}
