package com.umilan.irremote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.ConsumerIrManager;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;

/**
 * IR Remote — home launcher.
 *
 * A single no-scroll page: the projection-mapping roles start with one tap
 * (Controller / Projector, straight into the editor or display), the IR
 * utilities sit in a compact row below, and the long diagnostic + how-to text
 * lives behind the (i) info icons so the page stays clean.
 */
public class MainActivity extends Activity {

    private static final int CARRIER_HZ = 38000; // common consumer carrier
    private static final int BG      = 0xFF121212;
    private static final int CARD    = 0xFF2E2E2E;
    private static final int FG      = 0xFFECECEC;
    private static final int MUTED   = 0xFF9E9E9E;
    private static final int GREEN   = 0xFF2E7D32;
    private static final int BLUE    = 0xFF1565C0;

    private ConsumerIrManager ir;
    private TextView statusLine;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ir = (ConsumerIrManager) getSystemService(Context.CONSUMER_IR_SERVICE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        int pad = dp(16);
        root.setPadding(pad, dp(14), pad, dp(12));

        // ---- header: title + version + IR info ----
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("IR Remote");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView ver = new TextView(this);
        ver.setText("v" + appVersion());
        ver.setTextColor(MUTED);
        ver.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        ver.setPadding(0, 0, dp(8), 0);
        header.addView(ver);
        header.addView(infoIcon(new Runnable() { public void run() { showIrInfo(); } }));
        root.addView(header);

        // ---- projection mapping (primary, one-tap) ----
        root.addView(sectionHeader("Projection mapping", new Runnable() { public void run() { showMapInfo(); } }));

        root.addView(primaryButton("\uD83C\uDFA8  Controller \u2014 draw", GREEN, new Runnable() {
            public void run() { startActivity(new Intent(MainActivity.this, MapControllerActivity.class)); }
        }));
        root.addView(primaryButton("\uD83D\uDCFD  Projector \u2014 display", BLUE, new Runnable() {
            public void run() { startActivity(new Intent(MainActivity.this, MapProjectorActivity.class)); }
        }));
        root.addView(smallButton("\uD83D\uDD17  Pair over Bluetooth\u2026", new Runnable() {
            public void run() {
                try { startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); }
                catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
            }
        }));

        // ---- IR tools (secondary) ----
        root.addView(sectionHeader("IR tools", new Runnable() { public void run() { showIrInfo(); } }));

        LinearLayout irRow = new LinearLayout(this);
        irRow.setOrientation(LinearLayout.HORIZONTAL);
        chip(irRow, "\uD83D\uDD26 Fire", new Runnable() { public void run() { fireVisibleBurst(); } });
        chip(irRow, "NEC", new Runnable() { public void run() { transmit(CARRIER_HZ, buildNec(0x04, 0x08), "NEC 0x04/0x08"); } });
        chip(irRow, "Samsung", new Runnable() { public void run() { transmit(CARRIER_HZ, buildSamsung(0xE0E0, 0x40BF), "Samsung TV power"); } });
        root.addView(irRow);

        LinearLayout irRow2 = new LinearLayout(this);
        irRow2.setOrientation(LinearLayout.HORIZONTAL);
        chip(irRow2, "Projector remote", new Runnable() { public void run() { startActivity(new Intent(MainActivity.this, ProjectorActivity.class)); } });
        chip(irRow2, "Scan codes", new Runnable() { public void run() { startActivity(new Intent(MainActivity.this, ScannerActivity.class)); } });
        root.addView(irRow2);

        // ---- footer: status + updates ----
        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        foot.setPadding(0, dp(14), 0, 0);
        statusLine = new TextView(this);
        statusLine.setTextColor(MUTED);
        statusLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        statusLine.setMaxLines(1);
        foot.addView(statusLine, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button upd = new Button(this);
        upd.setText("Updates");
        upd.setAllCaps(false);
        upd.setTextColor(FG);
        upd.setBackground(roundedBg(CARD));
        upd.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        upd.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { checkForUpdates(true); } });
        foot.addView(upd);
        root.addView(foot);

        setContentView(root);

        statusLine.setText(irSummary());
        checkForUpdates(false); // silent auto-check
    }

    // ---- info dialogs -----------------------------------------------------

    private void showIrInfo() {
        new AlertDialog.Builder(this)
                .setTitle("IR self-test")
                .setMessage(irDiagnostics()
                        + "\nTip: IR is invisible. Point ANOTHER phone's camera at the top "
                        + "edge of this phone while sending \u2014 a working emitter flashes "
                        + "purple/white on that camera.")
                .setPositiveButton("OK", null)
                .show();
    }

    private void showMapInfo() {
        new AlertDialog.Builder(this)
                .setTitle("Projection mapping")
                .setMessage("Draw on this phone (Controller) and the drawing appears on a "
                        + "second screen in real time.\n\n"
                        + "Over Bluetooth (projector stays offline):\n"
                        + "1. Pair the phone and projector in Bluetooth settings (once).\n"
                        + "2. On the PROJECTOR, tap \u201cProjector\u2014display\u201d.\n"
                        + "3. On the PHONE, tap \u201cController\u2014draw\u201d, then Connect.\n\n"
                        + "Over Wi-Fi: in the Controller, tap \u201cWeb\u201d to serve a passive "
                        + "receiver page \u2014 open its URL in any browser to view the projection.")
                .setPositiveButton("OK", null)
                .show();
    }

    // ---- Self-update ------------------------------------------------------

    private void checkForUpdates(final boolean manual) {
        if (manual) toast("Checking for updates\u2026");
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final Updater.Info info = Updater.check(MainActivity.this);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (info.newer) showUpdateDialog(info);
                            else if (manual) toast("Up to date (v" + appVersion() + ")");
                        }
                    });
                } catch (final Exception e) {
                    if (manual) postToast("Update check failed: " + e.getMessage());
                }
            }
        }).start();
    }

    private void showUpdateDialog(final Updater.Info info) {
        new AlertDialog.Builder(this)
                .setTitle("Update available")
                .setMessage("Version " + info.versionName + " is available (you have v"
                        + appVersion() + ").\n\nDownload and install now?")
                .setPositiveButton("Install", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { downloadAndInstall(info); }
                })
                .setNegativeButton("Later", null)
                .show();
    }

    private void downloadAndInstall(final Updater.Info info) {
        toast("Downloading v" + info.versionName + "\u2026");
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final File apk = Updater.download(MainActivity.this, info);
                    runOnUiThread(new Runnable() {
                        @Override public void run() { Updater.install(MainActivity.this, apk); }
                    });
                } catch (Exception e) {
                    postToast("Download failed: " + e.getMessage());
                }
            }
        }).start();
    }

    private String appVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    private String irSummary() {
        if (ir == null) return "No IR service on this ROM";
        if (!ir.hasIrEmitter()) return "IR emitter: not available";
        return "IR emitter: present";
    }

    private String irDiagnostics() {
        StringBuilder sb = new StringBuilder();
        if (ir == null) {
            sb.append("ConsumerIrManager: NULL\n=> No IR service on this ROM.\n");
        } else {
            boolean has = ir.hasIrEmitter();
            sb.append("hasIrEmitter(): ").append(has).append("\n");
            if (!has) {
                sb.append("=> ROM reports NO usable IR emitter.\n");
            } else {
                sb.append("=> IR emitter reported PRESENT.\n");
                try {
                    ConsumerIrManager.CarrierFrequencyRange[] ranges = ir.getCarrierFrequencies();
                    if (ranges != null && ranges.length > 0) {
                        sb.append("Carrier ranges (Hz):\n");
                        for (ConsumerIrManager.CarrierFrequencyRange r : ranges) {
                            sb.append("   ").append(r.getMinFrequency())
                              .append(" - ").append(r.getMaxFrequency()).append("\n");
                        }
                    } else {
                        sb.append("Carrier ranges: (none reported)\n");
                    }
                } catch (Exception e) {
                    sb.append("getCarrierFrequencies() error: ").append(e.getMessage()).append("\n");
                }
            }
        }
        return sb.toString();
    }

    // ---- Transmit helpers -------------------------------------------------

    private void transmit(final int freq, final int[] pattern, final String label) {
        if (ir == null || !ir.hasIrEmitter()) {
            toast("No IR emitter — cannot send.");
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    ir.transmit(freq, pattern);
                    postToast("Sent: " + label);
                } catch (Exception e) {
                    postToast("transmit() failed: " + e.getMessage());
                }
            }
        }).start();
    }

    /** A long, easy-to-see modulated burst: 25 x (20ms on, 20ms off) ~= 1s. */
    private void fireVisibleBurst() {
        int[] pattern = new int[50];
        for (int i = 0; i < pattern.length; i += 2) {
            pattern[i] = 20000;     // 20 ms ON (modulated at carrier)
            pattern[i + 1] = 20000; // 20 ms OFF
        }
        transmit(CARRIER_HZ, pattern, "visible burst");
    }

    // ---- Protocol encoders (durations in microseconds, first slot is ON) --

    /** Standard NEC frame. */
    private int[] buildNec(int address, int command) {
        int data = (address & 0xFF)
                | ((~address & 0xFF) << 8)
                | ((command & 0xFF) << 16)
                | ((~command & 0xFF) << 24);

        ArrayList<Integer> p = new ArrayList<>();
        p.add(9000);  // lead mark
        p.add(4500);  // lead space
        for (int i = 0; i < 32; i++) {
            boolean bit = ((data >> i) & 1) == 1;
            p.add(560);                 // mark
            p.add(bit ? 1690 : 560);    // space
        }
        p.add(560);   // stop mark
        return toIntArray(p);
    }

    /** Samsung protocol. 0xE0E0/0x40BF is a common Samsung TV power toggle. */
    private int[] buildSamsung(int custom16, int data16) {
        int value = ((custom16 & 0xFFFF) << 16) | (data16 & 0xFFFF);

        ArrayList<Integer> p = new ArrayList<>();
        p.add(4500);  // lead mark
        p.add(4500);  // lead space
        for (int i = 31; i >= 0; i--) {   // MSB-first
            boolean bit = ((value >> i) & 1) == 1;
            p.add(560);
            p.add(bit ? 1690 : 560);
        }
        p.add(560);   // stop mark
        return toIntArray(p);
    }

    private static int[] toIntArray(ArrayList<Integer> list) {
        int[] out = new int[list.size()];
        for (int i = 0; i < out.length; i++) out[i] = list.get(i);
        return out;
    }

    // ---- small UI utils ---------------------------------------------------

    private LinearLayout sectionHeader(String label, final Runnable info) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(2), dp(16), 0, dp(4));
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(MUTED);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setAllCaps(true);
        row.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(infoIcon(info));
        return row;
    }

    private Button infoIcon(final Runnable r) {
        Button b = new Button(this);
        b.setText("\u24D8"); // circled i
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        b.setTextColor(FG);
        b.setBackground(roundedBg(CARD));
        b.setPadding(0, 0, 0, 0);
        b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(40), dp(36));
        b.setLayoutParams(lp);
        return b;
    }

    private Button primaryButton(String text, int bg, final Runnable r) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(roundedBg(bg));
        b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(60));
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }

    private Button smallButton(String text, final Runnable r) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(FG);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setBackground(roundedBg(CARD));
        b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(44));
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }

    private void chip(LinearLayout row, String text, final Runnable r) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(FG);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setBackground(roundedBg(CARD));
        b.setPadding(dp(6), 0, dp(6), 0);
        b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        lp.setMargins(row.getChildCount() == 0 ? 0 : dp(6), dp(6), 0, 0);
        b.setLayoutParams(lp);
        row.addView(b);
    }

    private GradientDrawable roundedBg(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(8));
        return g;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private void postToast(final String s) {
        runOnUiThread(new Runnable() {
            @Override public void run() { toast(s); }
        });
    }
}
