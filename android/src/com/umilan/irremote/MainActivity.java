package com.umilan.irremote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.hardware.ConsumerIrManager;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;

/**
 * IR Remote — v1.0 (IR self-test).
 *
 * This first version is the diagnostic: it confirms whether this device/ROM
 * can actually drive the IR emitter before the full universal-remote UI and
 * the self-update mechanism are added in later versions.
 *
 *   1) Reports hasIrEmitter() and the supported carrier-frequency ranges.
 *   2) Fires IR so you can verify the LED physically emits.
 *
 * IR is ~940nm (invisible). To see it, point ANOTHER phone's camera at the
 * top edge of this phone while sending: a working emitter flashes purple/white
 * on that camera.
 */
public class MainActivity extends Activity {

    private static final int CARRIER_HZ = 38000; // common consumer carrier

    private ConsumerIrManager ir;
    private TextView status;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ir = (ConsumerIrManager) getSystemService(Context.CONSUMER_IR_SERVICE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("IR Remote — IR self-test");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        title.setPadding(0, 0, 0, dp(4));
        root.addView(title);

        TextView ver = new TextView(this);
        ver.setText("v" + appVersion());
        ver.setTextColor(Color.GRAY);
        ver.setPadding(0, 0, 0, dp(12));
        root.addView(ver);

        status = new TextView(this);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        status.setTypeface(Typeface.MONOSPACE);
        root.addView(status);

        TextView hint = new TextView(this);
        hint.setText("\nTip: IR is invisible. Point ANOTHER phone's camera at the "
                + "top edge of this phone while sending — a working emitter flashes "
                + "purple/white on that camera.\n");
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        hint.setTextColor(Color.DKGRAY);
        root.addView(hint);

        root.addView(makeButton("Fire visible IR burst (~1s)", new View.OnClickListener() {
            @Override public void onClick(View v) { fireVisibleBurst(); }
        }));

        root.addView(makeButton("Send NEC test code (addr 0x04, cmd 0x08)", new View.OnClickListener() {
            @Override public void onClick(View v) {
                transmit(CARRIER_HZ, buildNec(0x04, 0x08), "NEC 0x04/0x08");
            }
        }));

        root.addView(makeButton("Send Samsung TV POWER (may toggle a Samsung TV)", new View.OnClickListener() {
            @Override public void onClick(View v) {
                transmit(CARRIER_HZ, buildSamsung(0xE0E0, 0x40BF), "Samsung TV power");
            }
        }));

        TextView proj = new TextView(this);
        proj.setText("\nProjector");
        proj.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        proj.setPadding(0, dp(8), 0, 0);
        root.addView(proj);

        root.addView(makeButton("Projector remote (Y8Pro)", new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new android.content.Intent(MainActivity.this, ProjectorActivity.class));
            }
        }));

        root.addView(makeButton("Projector scanner (find \u0026 save IR codes)", new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new android.content.Intent(MainActivity.this, ScannerActivity.class));
            }
        }));

        TextView map = new TextView(this);
        map.setText("\nProjection mapping");
        map.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        map.setPadding(0, dp(8), 0, 0);
        root.addView(map);

        root.addView(makeButton("Projection mapping (Bluetooth paint)", new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new android.content.Intent(MainActivity.this, MapActivity.class));
            }
        }));

        TextView upd = new TextView(this);
        upd.setText("\nUpdates");
        upd.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        upd.setPadding(0, dp(8), 0, 0);
        root.addView(upd);

        root.addView(makeButton("Check for updates", new View.OnClickListener() {
            @Override public void onClick(View v) { checkForUpdates(true); }
        }));

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);

        refreshStatus();

        // Auto-check once on launch; silent unless an update is available.
        checkForUpdates(false);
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

    private void refreshStatus() {
        StringBuilder sb = new StringBuilder();
        if (ir == null) {
            sb.append("ConsumerIrManager: NULL\n");
            sb.append("=> No IR service on this ROM.\n");
        } else {
            boolean has = ir.hasIrEmitter();
            sb.append("hasIrEmitter(): ").append(has).append("\n");
            if (!has) {
                sb.append("=> ROM reports NO usable IR emitter.\n");
                sb.append("   (Missing IR HAL in this LineageOS build,\n");
                sb.append("    or hardware/driver not exposed.)\n");
            } else {
                sb.append("=> IR emitter reported PRESENT.\n");
                try {
                    ConsumerIrManager.CarrierFrequencyRange[] ranges =
                            ir.getCarrierFrequencies();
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
                    sb.append("getCarrierFrequencies() error: ")
                      .append(e.getMessage()).append("\n");
                }
            }
        }
        status.setText(sb.toString());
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

    private Button makeButton(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        b.setLayoutParams(lp);
        return b;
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
