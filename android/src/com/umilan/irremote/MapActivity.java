package com.umilan.irremote;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Projection Mapping — role picker (M1).
 *
 * The same APK runs on both devices. Install it on the projector AND on your
 * phone, pair them once in Android's Bluetooth settings, then:
 *   - on the PROJECTOR pick "This is the projector" (fullscreen display + BT server)
 *   - on the PHONE pick "This is the controller" (connects + draws)
 *
 * No Wi-Fi is used at any point, so the projector stays offline.
 */
public class MapActivity extends Activity {

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Projection Mapping");

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("Projection Mapping (Bluetooth)");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        root.addView(title);

        TextView intro = new TextView(this);
        intro.setText("Same app on both devices, linked over Bluetooth \u2014 no Wi-Fi, "
                + "projector stays offline.\n\n"
                + "1. Pair the phone and projector in Bluetooth settings (once).\n"
                + "2. On the PROJECTOR, open this app and tap \u201cprojector\u201d.\n"
                + "3. On the PHONE, tap \u201ccontroller\u201d and connect.\n");
        intro.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        intro.setTextColor(0xFF424242);
        intro.setPadding(0, dp(8), 0, dp(8));
        root.addView(intro);

        root.addView(bigButton("This is the PROJECTOR  (display)", 0xFF1565C0,
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(MapActivity.this, MapProjectorActivity.class));
            }
        }));

        root.addView(bigButton("This is the CONTROLLER  (phone)", 0xFF2E7D32,
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(MapActivity.this, MapControllerActivity.class));
            }
        }));

        TextView note = new TextView(this);
        note.setText("\nM1 proof: calibration frame + live freehand over Bluetooth. "
                + "Corner correction and shapes come next.");
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        note.setTextColor(0xFF9E9E9E);
        root.addView(note);

        root.addView(makeButton("Open Bluetooth settings (to pair)", new View.OnClickListener() {
            @Override public void onClick(View v) {
                try { startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); }
                catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
            }
        }));

        ScrollView s = new ScrollView(this);
        s.addView(root);
        setContentView(s);
    }

    private Button bigButton(String text, int color, View.OnClickListener l) {
        Button btn = makeButton(text, l);
        btn.setMinHeight(dp(72));
        btn.getBackground().setColorFilter(color, android.graphics.PorterDuff.Mode.MULTIPLY);
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        return btn;
    }

    private Button makeButton(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        b.setLayoutParams(lp);
        return b;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
