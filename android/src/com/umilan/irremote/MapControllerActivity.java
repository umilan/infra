package com.umilan.irremote;

import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.ClipData;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Controller role (M1): connect to the projector over Bluetooth and stream live
 * freehand strokes, plus toggle the calibration frame and clear the canvas.
 *
 * The draw area is letterboxed to the projector's aspect ratio (default 16:9,
 * corrected when the projector's HELLO arrives) so what you draw lands in the
 * same relative place on the wall. Coordinates are sent normalised 0..1.
 */
public class MapControllerActivity extends Activity implements BtLink.Listener {

    private static final int REQ_ENABLE_BT = 10;
    private static final int REQ_PHOTO = 11;
    private static final int REQ_CALIB = 12;

    private static final int[] PALETTE = {
            0xFFFFFFFF, 0xFFFF1744, 0xFF00E676, 0xFF2979FF,
            0xFFFFEA00, 0xFF00E5FF, 0xFFE040FB, 0xFFFF6D00
    };

    private BtLink link;
    private boolean connected;
    private int colorIdx = 1;            // start on red (white is index 0)
    private float strokeDp = 3f;

    private TextView statusView;
    private Button connectBtn, frameBtn, colorBtn;
    private boolean frameOn;
    private Pad pad;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Mapping controller");

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(dp(6), dp(6), dp(6), dp(6));

        connectBtn = barButton("Connect", new View.OnClickListener() {
            @Override public void onClick(View v) { pickDevice(); }
        });
        frameBtn = barButton("Frame", new View.OnClickListener() {
            @Override public void onClick(View v) { toggleFrame(); }
        });
        Button clearBtn = barButton("Clear", new View.OnClickListener() {
            @Override public void onClick(View v) { doClear(); }
        });
        Button calibBtn = barButton("Calib", new View.OnClickListener() {
            @Override public void onClick(View v) { takePhoto(); }
        });
        calibBtn.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) { pad.clearCalibration(); return true; }
        });
        colorBtn = barButton("Color", new View.OnClickListener() {
            @Override public void onClick(View v) { cycleColor(); }
        });
        applyColorSwatch();

        bar.addView(connectBtn);
        bar.addView(frameBtn);
        bar.addView(clearBtn);
        bar.addView(calibBtn);
        bar.addView(colorBtn);
        root.addView(bar);

        statusView = new TextView(this);
        statusView.setText("Not connected. Pair in Bluetooth settings, then Connect.");
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        statusView.setTextColor(0xFF616161);
        statusView.setPadding(dp(10), 0, dp(10), dp(4));
        root.addView(statusView);

        pad = new Pad(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        pad.setLayoutParams(lp);
        root.addView(pad);

        setContentView(root);
        setButtonsEnabled(false);
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (link != null) { link.close(); link = null; }
    }

    // ---- connect ----------------------------------------------------------

    private void pickDevice() {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null) { toast("No Bluetooth on this phone."); return; }
        if (!a.isEnabled()) {
            startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_ENABLE_BT);
            return;
        }
        final ArrayList<BluetoothDevice> devs = new ArrayList<>(a.getBondedDevices());
        if (devs.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle("No paired devices")
                    .setMessage("Pair the projector in Android's Bluetooth settings first, "
                            + "then come back and Connect.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        final String[] names = new String[devs.size()];
        for (int i = 0; i < devs.size(); i++) {
            BluetoothDevice d = devs.get(i);
            String n = d.getName();
            names[i] = (n == null ? "(unnamed)" : n) + "\n" + d.getAddress();
        }
        new AlertDialog.Builder(this)
                .setTitle("Connect to projector")
                .setItems(names, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dlg, int which) {
                        connectTo(devs.get(which));
                    }
                }).show();
    }

    private void connectTo(BluetoothDevice dev) {
        if (link != null) link.close();
        statusView.setText("Connecting to " + dev.getName() + "\u2026");
        link = BtLink.connect(dev, this);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_ENABLE_BT) { pickDevice(); return; }
        if (req == REQ_PHOTO) {
            if (res == RESULT_OK) {
                String path = PhotoProvider.photoFile(this).getAbsolutePath();
                Intent i = new Intent(this, MapCalibrateActivity.class);
                i.putExtra(MapCalibrateActivity.EXTRA_PHOTO, path);
                startActivityForResult(i, REQ_CALIB);
            }
            return;
        }
        if (req == REQ_CALIB) {
            if (res == RESULT_OK && data != null) {
                String path = data.getStringExtra(MapCalibrateActivity.EXTRA_PHOTO);
                float[] corners = data.getFloatArrayExtra(MapCalibrateActivity.EXTRA_CORNERS);
                Bitmap bmp = MapCalibrateActivity.loadScaled(path, 1600);
                if (bmp != null && corners != null) {
                    pad.setCalibration(bmp, corners);
                    statusView.setText("Calibrated \u2014 drawing on the straightened view. "
                            + "Long-press Calib to clear.");
                }
            }
            return;
        }
    }

    private void takePhoto() {
        try {
            Uri uri = PhotoProvider.photoUri();
            Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            i.putExtra(MediaStore.EXTRA_OUTPUT, uri);
            i.setClipData(ClipData.newRawUri("", uri));
            i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (i.resolveActivity(getPackageManager()) == null) { toast("No camera app found."); return; }
            toast("Point the frame on the wall, then shoot.");
            startActivityForResult(i, REQ_PHOTO);
        } catch (Exception e) {
            toast("Camera error: " + e.getMessage());
        }
    }

    // ---- BtLink.Listener (main thread) ------------------------------------

    @Override public void onConnected(String remoteName) {
        connected = true;
        statusView.setText("Connected: " + remoteName + "  \u2014 draw on the pad below.");
        setButtonsEnabled(true);
        // push current frame state so both sides agree
        link.send("FRAME " + (frameOn ? "1" : "0"));
    }

    @Override public void onClosed(String reason) {
        connected = false;
        link = null;
        statusView.setText("Disconnected (" + reason + "). Tap Connect to retry.");
        setButtonsEnabled(false);
    }

    @Override public void onLine(String line) {
        String[] t = line.split(" ");
        if (t.length >= 3 && "HELLO".equals(t[0])) {
            try {
                int w = Integer.parseInt(t[1]), h = Integer.parseInt(t[2]);
                if (w > 0 && h > 0) pad.setAspect(w / (float) h);
            } catch (NumberFormatException ignore) {}
        }
    }

    // ---- controls ---------------------------------------------------------

    private void toggleFrame() {
        frameOn = !frameOn;
        frameBtn.setText(frameOn ? "Frame \u2713" : "Frame");
        pad.setFrame(frameOn);
        if (connected) link.send("FRAME " + (frameOn ? "1" : "0"));
    }

    private void doClear() {
        pad.clear();
        if (connected) link.send("CLR");
    }

    private void cycleColor() {
        colorIdx = (colorIdx + 1) % PALETTE.length;
        applyColorSwatch();
    }

    private void applyColorSwatch() {
        int c = PALETTE[colorIdx];
        colorBtn.getBackground().setColorFilter(c, android.graphics.PorterDuff.Mode.MULTIPLY);
        colorBtn.setTextColor(luminance(c) > 0.6 ? Color.BLACK : Color.WHITE);
    }

    private int currentColor() { return PALETTE[colorIdx]; }

    private void setButtonsEnabled(boolean on) {
        frameBtn.setEnabled(on);
        colorBtn.setEnabled(true);   // colour is a local setting, always usable
    }

    // ---- drawing pad ------------------------------------------------------

    private class Pad extends View {
        private final ArrayList<int[]> doneMeta = new ArrayList<>();   // {color, wPxInt}
        private final ArrayList<Path> donePaths = new ArrayList<>();
        private Path cur;
        private int curColor; private float curWpx;
        private float aspect = 16f / 9f;
        private boolean showFrame;
        private final RectF area = new RectF();
        private final float density;

        // calibration: rectified reference photo shown under the drawing area
        private Bitmap photo;
        private float[] cornersNorm;         // 4 corners normalised to the photo
        private final Matrix warp = new Matrix();
        private boolean haveCal;

        private final Paint sp = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint framePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint img = new Paint(Paint.FILTER_BITMAP_FLAG);

        Pad(Context c) {
            super(c);
            density = c.getResources().getDisplayMetrics().density;
            sp.setStyle(Paint.Style.STROKE);
            sp.setStrokeCap(Paint.Cap.ROUND);
            sp.setStrokeJoin(Paint.Join.ROUND);
            framePaint.setStyle(Paint.Style.STROKE);
            framePaint.setColor(0xFF9E9E9E);
            framePaint.setStrokeWidth(2 * density);
            bg.setColor(0xFF101010);
        }

        void setAspect(float a) { aspect = a; requestLayout(); recomputeArea(); invalidate(); }
        void setFrame(boolean on) { showFrame = on; invalidate(); }
        void clear() { donePaths.clear(); doneMeta.clear(); cur = null; invalidate(); }

        void setCalibration(Bitmap b, float[] corners) {
            photo = b; cornersNorm = corners; rebuildWarp(); invalidate();
        }

        void clearCalibration() {
            photo = null; cornersNorm = null; haveCal = false; invalidate();
            statusView.setText("Calibration cleared.");
        }

        private void rebuildWarp() {
            if (photo == null || cornersNorm == null || area.width() == 0) { haveCal = false; return; }
            float[] src = new float[8];
            for (int i = 0; i < 4; i++) {
                src[i * 2]     = cornersNorm[i * 2]     * photo.getWidth();
                src[i * 2 + 1] = cornersNorm[i * 2 + 1] * photo.getHeight();
            }
            float[] dst = { area.left, area.top, area.right, area.top,
                            area.right, area.bottom, area.left, area.bottom };
            warp.reset();
            haveCal = warp.setPolyToPoly(src, 0, dst, 0, 4);
        }

        private void recomputeArea() {
            int w = getWidth(), h = getHeight();
            float aw = w, ah = w / aspect;
            if (ah > h) { ah = h; aw = h * aspect; }
            float left = (w - aw) / 2f, top = (h - ah) / 2f;
            area.set(left, top, left + aw, top + ah);
            rebuildWarp();
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            recomputeArea();
        }

        @Override protected void onDraw(Canvas c) {
            if (area.width() == 0) recomputeArea();
            c.drawColor(0xFF1C1C1C);
            c.drawRect(area, bg);
            if (haveCal && photo != null) {
                int save = c.save();
                c.clipRect(area);
                c.drawBitmap(photo, warp, img);
                c.restoreToCount(save);
            }
            for (int i = 0; i < donePaths.size(); i++) {
                int[] m = doneMeta.get(i);
                sp.setColor(m[0]); sp.setStrokeWidth(m[1]);
                c.drawPath(donePaths.get(i), sp);
            }
            if (cur != null) { sp.setColor(curColor); sp.setStrokeWidth(curWpx); c.drawPath(cur, sp); }
            c.drawRect(area, framePaint);
            if (showFrame) {
                int[] cc = {0xFFFF1744, 0xFF00E676, 0xFF2979FF, 0xFFFFEA00};
                float r = 9 * density;
                float[][] p = {{area.left, area.top}, {area.right, area.top},
                               {area.right, area.bottom}, {area.left, area.bottom}};
                for (int i = 0; i < 4; i++) { sp.setStyle(Paint.Style.FILL); sp.setColor(cc[i]);
                    c.drawCircle(p[i][0], p[i][1], r, sp); }
                sp.setStyle(Paint.Style.STROKE);
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            float nx = (e.getX() - area.left) / area.width();
            float ny = (e.getY() - area.top) / area.height();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (nx < 0 || nx > 1 || ny < 0 || ny > 1) return true;
                    curColor = currentColor();
                    curWpx = Math.max(1f, strokeDp * density);
                    cur = new Path();
                    cur.moveTo(e.getX(), e.getY());
                    if (connected) link.send(fmt("DN %s %s %s %s",
                            Integer.toHexString(curColor), f(strokeDp), f(clamp(nx)), f(clamp(ny))));
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (cur != null) {
                        cur.lineTo(e.getX(), e.getY());
                        if (connected) link.send(fmt("MV %s %s", f(clamp(nx)), f(clamp(ny))));
                        invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (cur != null) {
                        donePaths.add(cur); doneMeta.add(new int[]{curColor, (int) curWpx});
                        cur = null;
                        if (connected) link.send("UP");
                        invalidate();
                    }
                    return true;
            }
            return super.onTouchEvent(e);
        }

        private float clamp(float v) { return v < 0 ? 0 : (v > 1 ? 1 : v); }
    }

    // ---- utils ------------------------------------------------------------

    private static String fmt(String f, Object... a) { return String.format(Locale.US, f, a); }
    private static String f(float v) { return String.format(Locale.US, "%.5f", v); }

    private static double luminance(int c) {
        return (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) / 255.0;
    }

    private Button barButton(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setGravity(Gravity.CENTER);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(3), 0, dp(3), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
