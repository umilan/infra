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
import android.graphics.RectF;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Controller role (M3): full shape editor that streams a scene to the projector
 * over Bluetooth.
 *
 * Tools: Pen (freehand), Rect, Oval, Line, Select (move / resize / reorder).
 * Style: colour palette, fill on/off. Selection: bring to Front / send to Back /
 * Delete (= z-order layering). The reference photo (M2) is perspective-rectified
 * under the drawing area so shapes land precisely on the wall.
 *
 * Pen streams a live overlay (DN/MV/UP) for responsiveness; every committed
 * change re-sends the whole scene (SCENE|...), which the projector renders.
 */
public class MapControllerActivity extends Activity implements BtLink.Listener {

    private static final int REQ_ENABLE_BT = 10, REQ_PHOTO = 11, REQ_CALIB = 12;

    private static final int PEN = 0, RECT = 1, OVAL = 2, LINE = 3, SELECT = 4;

    private static final int[] PALETTE = {
            0xFFFFFFFF, 0xFFFF1744, 0xFF00E676, 0xFF2979FF,
            0xFFFFEA00, 0xFF00E5FF, 0xFFE040FB, 0xFFFF6D00
    };

    private BtLink link;
    private boolean connected;
    private int colorIdx = 1;
    private boolean fillOn;
    private float strokeDp = 3f;
    private int tool = PEN;

    private TextView statusView;
    private Button connectBtn, frameBtn, colorBtn, fillBtn;
    private final Button[] toolBtns = new Button[5];
    private LinearLayout selRow;
    private boolean frameOn;
    private long lastSceneSend;
    private Pad pad;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Mapping controller");

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        // row 1: connection + scene
        LinearLayout row1 = row();
        connectBtn = barButton(row1, "Connect", new View.OnClickListener() {
            @Override public void onClick(View v) { pickDevice(); } });
        frameBtn = barButton(row1, "Frame", new View.OnClickListener() {
            @Override public void onClick(View v) { toggleFrame(); } });
        barButton(row1, "Calib", new View.OnClickListener() {
            @Override public void onClick(View v) { takePhoto(); } })
            .setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) { pad.clearCalibration(); return true; } });
        barButton(row1, "Clear", new View.OnClickListener() {
            @Override public void onClick(View v) { doClear(); } });
        barButton(row1, "Fit", new View.OnClickListener() {
            @Override public void onClick(View v) { pad.resetView(); } });
        root.addView(row1);

        // row 2: tools + style
        LinearLayout row2 = row();
        toolBtns[PEN]    = toolButton(row2, "Pen", PEN);
        toolBtns[RECT]   = toolButton(row2, "Rect", RECT);
        toolBtns[OVAL]   = toolButton(row2, "Oval", OVAL);
        toolBtns[LINE]   = toolButton(row2, "Line", LINE);
        toolBtns[SELECT] = toolButton(row2, "Select", SELECT);
        colorBtn = barButton(row2, "Color", new View.OnClickListener() {
            @Override public void onClick(View v) { cycleColor(); } });
        fillBtn = barButton(row2, "Fill off", new View.OnClickListener() {
            @Override public void onClick(View v) { toggleFill(); } });
        root.addView(row2);

        // row 3: selection actions (shown only when something is selected)
        selRow = row();
        barButton(selRow, "To front", new View.OnClickListener() {
            @Override public void onClick(View v) { pad.bringSelFront(); } });
        barButton(selRow, "To back", new View.OnClickListener() {
            @Override public void onClick(View v) { pad.sendSelBack(); } });
        barButton(selRow, "Delete", new View.OnClickListener() {
            @Override public void onClick(View v) { pad.deleteSelected(); } });
        selRow.setVisibility(View.GONE);
        root.addView(selRow);

        statusView = new TextView(this);
        statusView.setText("Not connected. Pair in Bluetooth settings, then Connect.");
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        statusView.setTextColor(0xFF616161);
        statusView.setPadding(dp(10), 0, dp(10), dp(2));
        root.addView(statusView);

        pad = new Pad(this);
        pad.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(pad);

        setContentView(root);
        applyColorSwatch();
        highlightTool();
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
            new AlertDialog.Builder(this).setTitle("No paired devices")
                    .setMessage("Pair the projector in Android's Bluetooth settings first.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        final String[] names = new String[devs.size()];
        for (int i = 0; i < devs.size(); i++) {
            BluetoothDevice d = devs.get(i);
            String n = d.getName();
            names[i] = (n == null ? "(unnamed)" : n) + "\n" + d.getAddress();
        }
        new AlertDialog.Builder(this).setTitle("Connect to projector")
                .setItems(names, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dlg, int which) { connectTo(devs.get(which)); }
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
                Intent i = new Intent(this, MapCalibrateActivity.class);
                i.putExtra(MapCalibrateActivity.EXTRA_PHOTO, PhotoProvider.photoFile(this).getAbsolutePath());
                startActivityForResult(i, REQ_CALIB);
            }
            return;
        }
        if (req == REQ_CALIB && res == RESULT_OK && data != null) {
            String path = data.getStringExtra(MapCalibrateActivity.EXTRA_PHOTO);
            float[] corners = data.getFloatArrayExtra(MapCalibrateActivity.EXTRA_CORNERS);
            Bitmap bmp = MapCalibrateActivity.loadScaled(path, 1600);
            if (bmp != null && corners != null) {
                pad.setCalibration(bmp, corners);
                statusView.setText("Calibrated \u2014 draw on the straightened view (long-press Calib to clear).");
            }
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
            toast("Shoot the wall with the frame showing.");
            startActivityForResult(i, REQ_PHOTO);
        } catch (Exception e) { toast("Camera error: " + e.getMessage()); }
    }

    // ---- BtLink.Listener (main thread) ------------------------------------

    @Override public void onConnected(String remoteName) {
        connected = true;
        statusView.setText("Connected: " + remoteName);
        frameBtn.setEnabled(true);
        link.send("FRAME " + (frameOn ? "1" : "0"));
        sendSceneNow();
    }

    @Override public void onClosed(String reason) {
        connected = false; link = null;
        statusView.setText("Disconnected (" + reason + "). Tap Connect to retry.");
        frameBtn.setEnabled(false);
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

    // ---- scene sync -------------------------------------------------------

    void sendSceneNow() {
        lastSceneSend = SystemClock.uptimeMillis();
        if (connected && link != null) link.send(Shape.encodeScene(pad.scene));
    }

    void sendSceneThrottled() {
        long now = SystemClock.uptimeMillis();
        if (now - lastSceneSend >= 90) sendSceneNow();
    }

    // ---- controls ---------------------------------------------------------

    private void toggleFrame() {
        frameOn = !frameOn;
        frameBtn.setText(frameOn ? "Frame \u2713" : "Frame");
        pad.setFrame(frameOn);
        if (connected) link.send("FRAME " + (frameOn ? "1" : "0"));
    }

    private void doClear() {
        pad.clearAll();
        if (connected) link.send("CLR");
    }

    private void setTool(int t) { tool = t; highlightTool(); }

    private void highlightTool() {
        for (int i = 0; i < toolBtns.length; i++) {
            if (toolBtns[i] == null) continue;
            toolBtns[i].getBackground().setColorFilter(
                    i == tool ? 0xFF1565C0 : 0xFFDDDDDD, android.graphics.PorterDuff.Mode.MULTIPLY);
            toolBtns[i].setTextColor(i == tool ? Color.WHITE : Color.BLACK);
        }
    }

    private void cycleColor() {
        colorIdx = (colorIdx + 1) % PALETTE.length;
        applyColorSwatch();
        pad.applyColorToSelection();
    }

    private void applyColorSwatch() {
        int c = PALETTE[colorIdx];
        colorBtn.getBackground().setColorFilter(c, android.graphics.PorterDuff.Mode.MULTIPLY);
        colorBtn.setTextColor(luminance(c) > 0.6 ? Color.BLACK : Color.WHITE);
    }

    private void toggleFill() {
        fillOn = !fillOn;
        fillBtn.setText(fillOn ? "Fill on" : "Fill off");
        pad.applyFillToSelection();
    }

    private int currentColor() { return PALETTE[colorIdx]; }
    private int currentFill()  { return (PALETTE[colorIdx] & 0x00FFFFFF) | 0x99000000; }

    void onSelectionChanged(boolean has) {
        selRow.setVisibility(has ? View.VISIBLE : View.GONE);
    }

    // ---- the editor surface ----------------------------------------------

    private class Pad extends View {
        final ArrayList<Shape> scene = new ArrayList<>();
        private int sel = -1;

        private float aspect = 16f / 9f;
        private boolean showFrame;
        private final RectF area = new RectF();
        private final float density;

        // calibration photo
        private Bitmap photo;
        private float[] cornersNorm;
        private final Matrix warp = new Matrix();
        private boolean haveCal;

        // in-progress gesture state
        private int gesture;                 // 0 none, 1 create, 2 move, 3 resize, 4 pen
        private float[] startPts;            // selected shape pts at gesture start
        private float sx, sy;                // start touch (normalised)
        private float fixX, fixY;            // fixed opposite corner (resize)
        private float bMinX, bMinY, bMaxX, bMaxY;   // start bbox (resize)
        private final ArrayList<Float> penPts = new ArrayList<>();

        // local view transform (zoom/pan aid; does NOT change the projected scene)
        private float zoom = 1f, panX = 0f, panY = 0f;
        private ScaleGestureDetector scaleDet;
        private boolean multi, ignoreTouch;
        private float prevFocusX, prevFocusY;

        private final Paint sp = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fp = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint framePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint img = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Paint selPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Pad(Context c) {
            super(c);
            density = c.getResources().getDisplayMetrics().density;
            sp.setStrokeCap(Paint.Cap.ROUND); sp.setStrokeJoin(Paint.Join.ROUND);
            fp.setStyle(Paint.Style.FILL);
            framePaint.setStyle(Paint.Style.STROKE);
            framePaint.setColor(0xFF9E9E9E); framePaint.setStrokeWidth(2 * density);
            bg.setColor(0xFF101010);
            selPaint.setStyle(Paint.Style.STROKE); selPaint.setColor(0xFF40C4FF);
            selPaint.setStrokeWidth(2 * density);
            selPaint.setPathEffect(new android.graphics.DashPathEffect(new float[]{8 * density, 6 * density}, 0));
            handlePaint.setStyle(Paint.Style.FILL); handlePaint.setColor(0xFF40C4FF);

            scaleDet = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector d) {
                    float nz = clampZoom(zoom * d.getScaleFactor());
                    float fx = d.getFocusX(), fy = d.getFocusY();
                    panX = fx - (fx - panX) * (nz / zoom);
                    panY = fy - (fy - panY) * (nz / zoom);
                    zoom = nz;
                    clampPan(); invalidate();
                    return true;
                }
            });
        }

        void setAspect(float a) { aspect = a; recomputeArea(); invalidate(); }
        void setFrame(boolean on) { showFrame = on; invalidate(); }

        void clearAll() { scene.clear(); setSel(-1); invalidate(); }

        void setCalibration(Bitmap b, float[] corners) { photo = b; cornersNorm = corners; rebuildWarp(); invalidate(); }
        void clearCalibration() { photo = null; cornersNorm = null; haveCal = false; invalidate(); statusView.setText("Calibration cleared."); }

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
            super.onSizeChanged(w, h, ow, oh); recomputeArea();
        }

        // ---- z-order + style on the selection ----

        private void setSel(int i) { sel = i; onSelectionChanged(i >= 0); }

        void bringSelFront() { if (sel < 0) return; Shape s = scene.remove(sel); scene.add(s); setSel(scene.size() - 1); sendSceneNow(); invalidate(); }
        void sendSelBack()   { if (sel < 0) return; Shape s = scene.remove(sel); scene.add(0, s); setSel(0); sendSceneNow(); invalidate(); }
        void deleteSelected() { if (sel < 0) return; scene.remove(sel); setSel(-1); sendSceneNow(); invalidate(); }

        void applyColorToSelection() {
            if (sel < 0) return;
            Shape s = scene.get(sel); s.stroke = currentColor();
            if (s.hasFill) s.fill = currentFill();
            sendSceneNow(); invalidate();
        }

        void applyFillToSelection() {
            if (sel < 0) return;
            Shape s = scene.get(sel); s.hasFill = fillOn; s.fill = currentFill();
            sendSceneNow(); invalidate();
        }

        // ---- drawing ----

        @Override protected void onDraw(Canvas c) {
            if (area.width() == 0) recomputeArea();
            c.drawColor(0xFF1C1C1C);
            int vs = c.save();
            c.translate(panX, panY);
            c.scale(zoom, zoom);
            c.drawRect(area, bg);
            if (haveCal && photo != null) {
                int save = c.save(); c.clipRect(area); c.drawBitmap(photo, warp, img); c.restoreToCount(save);
            }
            for (Shape s : scene) s.draw(c, area.left, area.top, area.width(), area.height(), density, sp, fp);
            c.drawRect(area, framePaint);
            if (showFrame) drawCorners(c);
            if (sel >= 0 && sel < scene.size()) drawSelection(scene.get(sel), c);
            c.restoreToCount(vs);
        }

        private void drawCorners(Canvas c) {
            int[] cc = {0xFFFF1744, 0xFF00E676, 0xFF2979FF, 0xFFFFEA00};
            float r = 9 * density;
            float[][] p = {{area.left, area.top}, {area.right, area.top}, {area.right, area.bottom}, {area.left, area.bottom}};
            sp.setStyle(Paint.Style.FILL);
            for (int i = 0; i < 4; i++) { sp.setColor(cc[i]); c.drawCircle(p[i][0], p[i][1], r, sp); }
        }

        private void drawSelection(Shape s, Canvas c) {
            float x1 = area.left + s.minX() * area.width(), y1 = area.top + s.minY() * area.height();
            float x2 = area.left + s.maxX() * area.width(), y2 = area.top + s.maxY() * area.height();
            c.drawRect(x1, y1, x2, y2, selPaint);
            float r = 7 * density;
            c.drawRect(x1 - r, y1 - r, x1 + r, y1 + r, handlePaint);
            c.drawRect(x2 - r, y1 - r, x2 + r, y1 + r, handlePaint);
            c.drawRect(x2 - r, y2 - r, x2 + r, y2 + r, handlePaint);
            c.drawRect(x1 - r, y2 - r, x1 + r, y2 + r, handlePaint);
        }

        // ---- touch ----

        @Override public boolean onTouchEvent(MotionEvent e) {
            scaleDet.onTouchEvent(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    multi = false; ignoreTouch = false;
                    startContent(e.getX(0), e.getY(0));
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:        // 2nd finger: start pan/zoom
                    cancelGesture();
                    multi = true;
                    prevFocusX = (e.getX(0) + e.getX(1)) / 2f;
                    prevFocusY = (e.getY(0) + e.getY(1)) / 2f;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (multi && e.getPointerCount() >= 2) {
                        float fx = (e.getX(0) + e.getX(1)) / 2f, fy = (e.getY(0) + e.getY(1)) / 2f;
                        panX += fx - prevFocusX; panY += fy - prevFocusY;
                        prevFocusX = fx; prevFocusY = fy;
                        clampPan(); invalidate();
                    } else if (!multi && !ignoreTouch) {
                        moveContent(e.getX(0), e.getY(0));
                    }
                    return true;
                case MotionEvent.ACTION_POINTER_UP:
                    if (e.getPointerCount() <= 2) { multi = false; ignoreTouch = true; }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!ignoreTouch) up();
                    multi = false; ignoreTouch = false;
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    cancelGesture(); multi = false; ignoreTouch = false; return true;
            }
            return true;
        }

        // screen px -> content px (undo zoom/pan) -> normalised, then dispatch
        private void startContent(float px, float py) {
            float cx = (px - panX) / zoom, cy = (py - panY) / zoom;
            down(cx, cy, clamp((cx - area.left) / area.width()), clamp((cy - area.top) / area.height()));
        }

        private void moveContent(float px, float py) {
            float cx = (px - panX) / zoom, cy = (py - panY) / zoom;
            move(clamp((cx - area.left) / area.width()), clamp((cy - area.top) / area.height()));
        }

        private void cancelGesture() {
            if (gesture == 1 && sel >= 0 && sel < scene.size()) { scene.remove(sel); setSel(-1); sendSceneNow(); }
            if (gesture == 4) { penPts.clear(); if (connected) link.send("UP"); }
            gesture = 0; startPts = null; invalidate();
        }

        void resetView() { zoom = 1f; panX = 0f; panY = 0f; clampPan(); invalidate(); }

        private float clampZoom(float z) { return z < 1f ? 1f : (z > 8f ? 8f : z); }

        private void clampPan() {
            float vw = getWidth(), vh = getHeight();
            if (vw == 0 || vh == 0) return;
            float aw = area.width() * zoom, ah = area.height() * zoom;
            if (aw >= vw) {
                panX = Math.max(vw - area.right * zoom, Math.min(-area.left * zoom, panX));
            } else { panX = (vw - aw) / 2f - area.left * zoom; }
            if (ah >= vh) {
                panY = Math.max(vh - area.bottom * zoom, Math.min(-area.top * zoom, panY));
            } else { panY = (vh - ah) / 2f - area.top * zoom; }
        }

        private void down(float px, float py, float nx, float ny) {
            sx = nx; sy = ny;
            if (tool == PEN) {
                gesture = 4; penPts.clear(); penPts.add(nx); penPts.add(ny);
                if (connected) link.send(fmt("DN %s %s %s %s",
                        Integer.toHexString(currentColor()), f(strokeDp), f(nx), f(ny)));
                return;
            }
            if (tool == SELECT) {
                // resize handle on the current selection?
                if (sel >= 0 && sel < scene.size()) {
                    int corner = handleAt(scene.get(sel), px, py);
                    if (corner >= 0) { beginResize(corner); return; }
                }
                int hit = hitTest(nx, ny);
                setSel(hit);
                if (hit >= 0) { gesture = 2; startPts = scene.get(hit).copyPts(); }
                invalidate();
                return;
            }
            // create a shape
            char type = tool == RECT ? 'R' : tool == OVAL ? 'O' : 'L';
            Shape s = new Shape(type, currentColor(), fillOn && type != 'L', currentFill(),
                    strokeDp, new float[]{nx, ny, nx, ny});
            scene.add(s); setSel(scene.size() - 1); gesture = 1;
            invalidate();
        }

        private void move(float nx, float ny) {
            switch (gesture) {
                case 4: {   // pen
                    int n = penPts.size();
                    float lx = penPts.get(n - 2), ly = penPts.get(n - 1);
                    if (Math.abs(nx - lx) + Math.abs(ny - ly) > 0.004f) {
                        penPts.add(nx); penPts.add(ny);
                        if (connected) link.send(fmt("MV %s %s", f(nx), f(ny)));
                        invalidate();
                    }
                    return;
                }
                case 1: {   // creating rect/oval/line
                    Shape s = scene.get(sel); s.pts[2] = nx; s.pts[3] = ny;
                    sendSceneThrottled(); invalidate(); return;
                }
                case 2: {   // move
                    scene.get(sel).translateFrom(startPts, nx - sx, ny - sy);
                    sendSceneThrottled(); invalidate(); return;
                }
                case 3: {   // resize
                    float x0 = Math.min(fixX, nx), y0 = Math.min(fixY, ny);
                    float x1 = Math.max(fixX, nx), y1 = Math.max(fixY, ny);
                    scene.get(sel).remapFrom(startPts, bMinX, bMinY, bMaxX, bMaxY, x0, y0, x1, y1);
                    sendSceneThrottled(); invalidate(); return;
                }
            }
        }

        private void up() {
            if (gesture == 4) {               // commit pen
                float[] p = new float[penPts.size() < 4 ? 4 : penPts.size()];
                for (int i = 0; i < penPts.size(); i++) p[i] = penPts.get(i);
                if (penPts.size() < 4) { p[0] = penPts.get(0); p[1] = penPts.get(1); p[2] = p[0] + 0.001f; p[3] = p[1]; }
                scene.add(new Shape('P', currentColor(), false, 0, strokeDp, p));
                sendSceneNow();
                if (connected) link.send("UP");
            } else if (gesture == 1) {        // finished a shape; drop if too tiny
                Shape s = scene.get(sel);
                if (Math.abs(s.pts[2] - s.pts[0]) < 0.01f && Math.abs(s.pts[3] - s.pts[1]) < 0.01f) {
                    scene.remove(sel); setSel(-1);
                }
                sendSceneNow();
            } else if (gesture == 2 || gesture == 3) {
                sendSceneNow();
            }
            gesture = 0; startPts = null; invalidate();
        }

        private void beginResize(int corner) {
            Shape s = scene.get(sel);
            bMinX = s.minX(); bMinY = s.minY(); bMaxX = s.maxX(); bMaxY = s.maxY();
            // opposite corner stays fixed
            switch (corner) {
                case 0: fixX = bMaxX; fixY = bMaxY; break;  // dragging TL
                case 1: fixX = bMinX; fixY = bMaxY; break;  // TR
                case 2: fixX = bMinX; fixY = bMinY; break;  // BR
                default: fixX = bMaxX; fixY = bMinY; break; // BL
            }
            startPts = s.copyPts(); gesture = 3;
        }

        private int handleAt(Shape s, float px, float py) {
            float x1 = area.left + s.minX() * area.width(), y1 = area.top + s.minY() * area.height();
            float x2 = area.left + s.maxX() * area.width(), y2 = area.top + s.maxY() * area.height();
            float r = 22 * density / zoom;   // keep tap tolerance constant on screen
            float[][] h = {{x1, y1}, {x2, y1}, {x2, y2}, {x1, y2}};
            for (int i = 0; i < 4; i++) if (Math.abs(px - h[i][0]) < r && Math.abs(py - h[i][1]) < r) return i;
            return -1;
        }

        private int hitTest(float nx, float ny) {
            for (int i = scene.size() - 1; i >= 0; i--) if (scene.get(i).contains(nx, ny, 0.02f)) return i;
            return -1;
        }

        private float clamp(float v) { return v < 0 ? 0 : (v > 1 ? 1 : v); }
    }

    // ---- utils ------------------------------------------------------------

    private static String fmt(String f, Object... a) { return String.format(Locale.US, f, a); }
    private static String f(float v) { return String.format(Locale.US, "%.5f", v); }

    private static double luminance(int c) {
        return (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) / 255.0;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(dp(4), dp(3), dp(4), 0);
        return r;
    }

    private Button toolButton(LinearLayout parent, String text, final int t) {
        return barButton(parent, text, new View.OnClickListener() {
            @Override public void onClick(View v) { setTool(t); }
        });
    }

    private Button barButton(LinearLayout parent, String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        b.setPadding(0, 0, 0, 0);
        b.setGravity(Gravity.CENTER);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(2), 0, dp(2), 0);
        b.setLayoutParams(lp);
        parent.addView(b);
        return b;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
