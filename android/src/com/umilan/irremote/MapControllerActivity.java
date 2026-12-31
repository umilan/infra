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
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Locale;

/**
 * Controller role (M3 + UX): shape editor that streams a scene to the projector
 * over Bluetooth. Tools: Pen / Rect / Oval / Line / Select. Style: colour
 * dropdown, fill on/off, stroke width. Edit: move/resize, z-order (front/back),
 * delete, undo/redo, clear. View: pinch-zoom + two-finger pan, Fit, Hide UI.
 * Reference photo (M2) is perspective-rectified under the drawing area.
 */
public class MapControllerActivity extends Activity implements BtLink.Listener {

    private static final int REQ_ENABLE_BT = 10, REQ_PHOTO = 11, REQ_CALIB = 12;
    private static final int PEN = 0, RECT = 1, OVAL = 2, LINE = 3, SELECT = 4, ERASER = 5;

    private static final int[] PALETTE = {
            0xFFFFFFFF, 0xFF000000, 0xFFFF1744, 0xFF00E676,
            0xFF2979FF, 0xFFFFEA00, 0xFF00E5FF, 0xFFE040FB
    };
    private static final int[] WIDTHS = {0, 1, 2, 4, 6, 10, 16};
    private static final int BTN_BG = 0xFF2E2E2E, BTN_FG = 0xFFECECEC;

    private BtLink link;
    private boolean connected;                   // socket open
    private boolean ready;                       // heartbeat confirmed both ways
    private String peerName;                     // remote device name once connected
    private BluetoothDevice lastDevice;          // for one-tap reconnect / refresh
    private android.app.AlertDialog connectDlg;  // live pairing/diagnostics dialog
    private TextView connectLog;                 // its scrolling log view
    private int strokeIdx = 2, fillIdx = 4;      // red stroke, blue fill (black is now index 1)
    private boolean fillOn = true;
    private boolean syncingFill;   // guards the Fill checkbox while code toggles it
    private int widthIdx = 3;
    private float strokeDp = WIDTHS[3];
    private int tool = PEN;
    private boolean penPressure = true;

    private TextView statusView, widthValue;
    private Button webBtn, restoreBtn, fitBtn;
    private LinearLayout selSection, pressureRow;
    private View fillHeaderView, fillSwatchView, strokeHeaderView, strokeSwatchView;
    private TextView selectHint;
    private android.widget.CheckBox pressureCheck;
    private android.widget.CheckBox fillCheck;
    private WebServer web;
    private final Button[] toolBtns = new Button[6];
    private final View[] fillSw = new View[8], strokeSw = new View[8];
    private LinearLayout topBar, sidebar;
    private View dragHandle;
    private int sidebarW;
    private boolean frameOn, uiHidden;
    private long lastSceneSend;
    private Pad pad;

    private final ArrayList<ArrayList<Shape>> history = new ArrayList<>();
    private int histIdx = -1;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        pad = new Pad(this);

        // ---- top action bar: view / connection + scene actions (stretched to full width) ----
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setBackgroundColor(0xFF0A0A0A);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(4), dp(2), dp(4), dp(2));

        // tools live in the top bar now (icon + tiny label, stretched to fill)
        toolBtns[SELECT] = iconBar(topBar, Lucide.POINTER, "Select", new Runnable() { public void run() { setTool(SELECT); } });
        toolBtns[PEN]    = iconBar(topBar, Lucide.PENCIL,  "Pen",    new Runnable() { public void run() { setTool(PEN); } });
        toolBtns[LINE]   = iconBar(topBar, Lucide.SLASH,   "Line",   new Runnable() { public void run() { setTool(LINE); } });
        toolBtns[RECT]   = iconBar(topBar, Lucide.SQUARE,  "Rect",   new Runnable() { public void run() { setTool(RECT); } });
        toolBtns[OVAL]   = iconBar(topBar, Lucide.CIRCLE,  "Oval",   new Runnable() { public void run() { setTool(OVAL); } });
        toolBtns[ERASER] = iconBar(topBar, Lucide.ERASER,  "Eraser", new Runnable() { public void run() { setTool(ERASER); } });
        barSep(topBar);
        fitBtn = iconBar(topBar, Lucide.MINIMIZE, "Fit", new Runnable() { public void run() { pad.resetView(); } });
        iconBar(topBar, Lucide.FULLSCREEN, "Hide UI", new Runnable() { public void run() { toggleHideUi(); } });
        iconBar(topBar, Lucide.CAMERA, "Calib", new Runnable() { public void run() { takePhoto(); } })
            .setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) { pad.clearCalibration(); return true; } });
        webBtn = iconBar(topBar, Lucide.GLOBE, "Web", new Runnable() { public void run() { toggleWeb(); } });
        iconBar(topBar, Lucide.SETTINGS, "Settings", new Runnable() { public void run() { showSettings(); } });
        barSep(topBar);
        iconBar(topBar, Lucide.UNDO, "Undo", new Runnable() { public void run() { undo(); } });
        iconBar(topBar, Lucide.REDO, "Redo", new Runnable() { public void run() { redo(); } });
        iconBar(topBar, Lucide.X, "Clear", new Runnable() { public void run() { doClear(); } })
            .setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) { pad.clearAll(); wire("CLR"); toast("Cleared"); return true; } });

        // ---- left sidebar: responsive & scroll-free (Fill / Stroke + selection actions) ----
        // Grids flex to share the remaining height; cells are weighted so they
        // grow and shrink with the sidebar width when the divider is dragged.
        sidebar = new LinearLayout(this);
        sidebar.setOrientation(LinearLayout.VERTICAL);
        sidebar.setBackgroundColor(0xFF161616);
        sidebar.setPadding(0, dp(2), 0, dp(3));

        fillHeaderView = fillHeader(sidebar);
        fillSwatchView = swatchFlex(sidebar, fillSw, true, 2f);

        strokeHeaderView = strokeHeader(sidebar);
        strokeSwatchView = swatchFlex(sidebar, strokeSw, false, 2f);

        // Shown in the Select tool when nothing is selected (the colour pickers are
        // hidden then, since there's nothing to recolour).
        selectHint = new TextView(this);
        selectHint.setText("Select an object to edit it");
        selectHint.setTextColor(0xFF8A8A8A);
        selectHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        selectHint.setPadding(dp(12), dp(16), dp(12), dp(8));
        selectHint.setVisibility(View.GONE);
        sidebar.addView(selectHint);

        // selection actions — only shown while something is selected
        selSection = new LinearLayout(this);
        selSection.setOrientation(LinearLayout.VERTICAL);
        sectionLabel(selSection, "Selection");
        LinearLayout actRow = new LinearLayout(this);
        actRow.setOrientation(LinearLayout.HORIZONTAL);
        actRow.setPadding(dp(6), 0, dp(6), dp(3));
        actionCell(actRow, Lucide.ARROW_UP,   "Front",  new Runnable() { public void run() { pad.bringSelFront(); } });
        actionCell(actRow, Lucide.ARROW_DOWN, "Back",   new Runnable() { public void run() { pad.sendSelBack(); } });
        actionCell(actRow, Lucide.TRASH,      "Delete", new Runnable() { public void run() { pad.deleteSelected(); } });
        selSection.addView(actRow);
        selSection.setVisibility(View.GONE);
        sidebar.addView(selSection);

        // pen-pressure toggle — only shown for the Pen and Eraser tools
        pressureRow = new LinearLayout(this);
        pressureRow.setOrientation(LinearLayout.HORIZONTAL);
        pressureRow.setGravity(Gravity.CENTER_VERTICAL);
        pressureRow.setPadding(dp(10), dp(4), dp(8), dp(4));
        pressureCheck = new android.widget.CheckBox(this);
        pressureCheck.setChecked(penPressure);
        pressureCheck.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(android.widget.CompoundButton bv, boolean on) { penPressure = on; }
        });
        TextView pl = new TextView(this);
        pl.setText("Pressure");
        pl.setTextColor(0xFF8A8A8A);
        pl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        pressureRow.addView(pl, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        pressureRow.addView(pressureCheck);
        sidebar.addView(pressureRow);

        // status (connection / web URL) lives in Settings now, not the sidebar
        statusView = new TextView(this);
        statusView.setText("Not connected.");

        updatePressureVisible();

        sidebarW = dp(156);
        dragHandle = new View(this);
        dragHandle.setBackgroundColor(0xFF2A2A2A);
        dragHandle.setOnTouchListener(new View.OnTouchListener() {
            float startX; int startW;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = e.getRawX(); startW = sidebar.getLayoutParams().width; return true;
                    case MotionEvent.ACTION_MOVE: {
                        int nw = Math.max(dp(104), Math.min(dp(320), (int) (startW + (e.getRawX() - startX))));
                        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) sidebar.getLayoutParams();
                        lp.width = nw; sidebar.setLayoutParams(lp); sidebarW = nw; return true;
                    }
                }
                return true;
            }
        });

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.addView(sidebar, new LinearLayout.LayoutParams(sidebarW, LinearLayout.LayoutParams.MATCH_PARENT));
        body.addView(dragHandle, new LinearLayout.LayoutParams(dp(8), LinearLayout.LayoutParams.MATCH_PARENT));
        body.addView(pad, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(topBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        root.addView(body, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // floating restore button, visible only while the UI is hidden
        // Hidden-UI menu button: transparent square, white icon only, top-left corner.
        restoreBtn = new Button(this);
        restoreBtn.setBackground(null);
        restoreBtn.setMinWidth(0); restoreBtn.setMinimumWidth(0);
        restoreBtn.setMinHeight(0); restoreBtn.setMinimumHeight(0);
        restoreBtn.setPadding(0, 0, 0, 0);
        restoreBtn.setGravity(Gravity.CENTER);
        restoreBtn.setCompoundDrawablesWithIntrinsicBounds(
                new Lucide.IconDrawable(dp(24), 0xFFFFFFFF, Lucide.MENU), null, null, null);
        restoreBtn.setVisibility(View.GONE);
        restoreBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleHideUi(); } });
        FrameLayout.LayoutParams rlp = new FrameLayout.LayoutParams(dp(40), dp(40));
        rlp.gravity = Gravity.TOP | Gravity.START;
        rlp.setMargins(dp(4), dp(4), 0, 0);
        restoreBtn.setLayoutParams(rlp);

        FrameLayout frame = new FrameLayout(this);
        frame.addView(root, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        frame.addView(restoreBtn);
        setContentView(frame);

        highlightTool();
        refreshSwatches();
        updateFitEnabled();
        updateFillSwatchesEnabled();
        updatePickersVisibility();
        recordHistory();   // initial empty state
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        dismissConnectDialog();
        if (link != null) { link.close(); link = null; }
        if (web != null) { web.close(); web = null; }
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
        lastDevice = dev;
        connected = false; ready = false;
        statusView.setText("Connecting to " + dev.getName() + "\u2026");
        showConnectDialog(dev);
        link = BtLink.connect(dev, this);
    }

    /** Live pairing / diagnostics dialog. Stays up (showing the handshake log)
     *  until a bidirectional heartbeat lands; auto-closes on success. */
    private void showConnectDialog(BluetoothDevice dev) {
        connectLog = new TextView(this);
        connectLog.setText("Connecting to " + dev.getName() + "\n");
        connectLog.setTextColor(0xFFDDDDDD);
        connectLog.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        connectLog.setTypeface(android.graphics.Typeface.MONOSPACE);
        connectLog.setPadding(dp(16), dp(12), dp(16), dp(12));
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(connectLog);
        connectDlg = new AlertDialog.Builder(this)
                .setTitle("Pairing with projector")
                .setView(sv)
                .setNegativeButton("Close", null)
                .create();
        connectDlg.show();
    }

    private void connectDiag(String line) {
        if (connectLog == null) return;
        connectLog.append(line + "\n");
    }

    private void dismissConnectDialog() {
        if (connectDlg != null) { try { connectDlg.dismiss(); } catch (Exception ignore) {} connectDlg = null; }
        connectLog = null;
    }

    /** Reconnect / refresh: drop any current link and connect afresh to the last
     *  projector (or pick one if none is remembered). Use when the projector froze. */
    private void reconnect() {
        if (link != null) { link.close(); link = null; }
        connected = false; ready = false;
        if (lastDevice != null) connectTo(lastDevice);
        else pickDevice();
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
                statusView.setText("Calibrated.");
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
        connected = true; ready = false; peerName = remoteName;
        statusView.setText("Handshaking with " + remoteName + "\u2026");
        connectDiag("\u2713 socket open \u2014 waiting for heartbeat\u2026");
        // push state now; the real "go" is onReady, but sending early is harmless
        if (link != null) { link.send("FRAME " + (frameOn ? "1" : "0")); sendSceneNow(); }
    }

    @Override public void onStatus(String msg) { connectDiag(msg); }

    @Override public void onReady(String remoteName) {
        connected = true; ready = true; peerName = remoteName;
        statusView.setText("Connected: " + remoteName);
        connectDiag("\u2713 heartbeat confirmed \u2014 link live");
        toast("Connected: " + remoteName);
        dismissConnectDialog();
        // resend so the projector (which only shows artwork once ready) has the scene
        if (link != null) { link.send("FRAME " + (frameOn ? "1" : "0")); sendSceneNow(); }
    }

    @Override public void onClosed(String reason) {
        connected = false; ready = false; link = null;
        statusView.setText("Disconnected: " + reason);
        connectDiag("\u2717 closed: " + reason);
        toast("Disconnected: " + reason);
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

    // ---- scene sync + history --------------------------------------------

    void sendSceneNow() {
        lastSceneSend = SystemClock.uptimeMillis();
        String scene = Shape.encodeScene(pad.scene);
        if (connected && link != null) link.send(scene);
        if (web != null) {
            web.broadcast(scene);
            web.setSnapshot(new String[]{ "FRAME " + (frameOn ? "1" : "0"), scene });
        }
    }

    void sendSceneThrottled() {
        if (SystemClock.uptimeMillis() - lastSceneSend >= 90) sendSceneNow();
    }

    /** Send one wire line to every active destination (Bluetooth projector + web receivers). */
    private void wire(String line) {
        if (connected && link != null) link.send(line);
        if (web != null) web.broadcast(line);
    }

    /** Push to projector AND record an undo point (for discrete, committed edits). */
    void commit() { sendSceneNow(); recordHistory(); }

    private void recordHistory() {
        while (history.size() > histIdx + 1) history.remove(history.size() - 1);
        ArrayList<Shape> snap = new ArrayList<>();
        for (Shape s : pad.scene) snap.add(s.copy());
        history.add(snap); histIdx = history.size() - 1;
        if (history.size() > 60) { history.remove(0); histIdx--; }
    }

    private void undo() { if (histIdx > 0) { histIdx--; restoreHistory(); } else { toast("Nothing to undo"); } }
    private void redo() { if (histIdx < history.size() - 1) { histIdx++; restoreHistory(); } else { toast("Nothing to redo"); } }

    private void restoreHistory() {
        pad.scene.clear();
        for (Shape s : history.get(histIdx)) pad.scene.add(s.copy());
        pad.setSelNone();
        sendSceneNow();
        pad.invalidate();
    }

    // ---- controls ---------------------------------------------------------

    private void toggleFrame() {
        frameOn = !frameOn;
        pad.setFrame(frameOn);
        wire("FRAME " + (frameOn ? "1" : "0"));
        updateWebSnapshot();
    }

    private void doClear() {
        new AlertDialog.Builder(this).setTitle("Clear all?")
                .setMessage("Remove every shape from the scene?")
                .setPositiveButton("Clear", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        pad.clearAll();
                        wire("CLR");
                    }
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void toggleWeb() {
        if (web != null) {
            web.close(); web = null;
            setBtnColor(webBtn, BTN_BG); webBtn.setTextColor(BTN_FG);
            statusView.setText("Web receiver stopped.");
            return;
        }
        try {
            web = WebServer.start();
            updateWebSnapshot();
            setBtnColor(webBtn, 0xFF2E7D32); webBtn.setTextColor(Color.WHITE);
            final String u = web.url();
            statusView.setText("Web: " + u);
            new AlertDialog.Builder(this).setTitle("Web receiver running")
                    .setMessage("Open this in any browser on the same Wi\u2011Fi:\n\n" + u
                            + "\n\nIt shows a live, receive\u2011only view of your drawing. Leave this screen open while projecting.")
                    .setPositiveButton("OK", null).show();
        } catch (Exception e) {
            web = null;
            toast("Could not start web server: " + e.getMessage());
        }
    }

    private void updateWebSnapshot() {
        if (web != null) web.setSnapshot(new String[]{ "FRAME " + (frameOn ? "1" : "0"), Shape.encodeScene(pad.scene) });
    }

    private void setTool(int t) {
        boolean enteringPen = (t == PEN && tool != PEN);
        tool = t;
        // Freehand draw doesn't fill by default — turn Fill off when picking Pen.
        // (Re-enable Fill to auto-close & fill a circular stroke.)
        if (enteringPen && fillOn && fillCheck != null) {
            syncingFill = true; fillCheck.setChecked(false); syncingFill = false;
            fillOn = false;
        }
        highlightTool();
        updatePressureVisible();
        updateFillSwatchesEnabled();
        updatePickersVisibility();
    }

    /** Fit only makes sense once the user has zoomed in; grey it out otherwise. */
    void updateFitEnabled() {
        if (fitBtn == null) return;
        boolean z = pad != null && pad.isZoomed();
        fitBtn.setEnabled(z);
        fitBtn.setAlpha(z ? 1f : 0.35f);
    }

    private void highlightTool() {
        for (int i = 0; i < toolBtns.length; i++) {
            if (toolBtns[i] == null) continue;
            setBtnColor(toolBtns[i], i == tool ? 0xFF1565C0 : BTN_BG);
            toolBtns[i].setTextColor(BTN_FG);
        }
    }

    private GradientDrawable roundedBg(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(5));
        return g;
    }

    private static void setBtnColor(Button b, int color) {
        android.graphics.drawable.Drawable d = b.getBackground();
        if (d instanceof GradientDrawable) ((GradientDrawable) d).setColor(color);
    }

    // ---- palette + width ----

    private void selectStroke(int i) { strokeIdx = i; refreshSwatches(); pad.applyStrokeColorToSelection(); }
    private void selectFill(int i)   { fillIdx = i; refreshSwatches(); pad.applyFillColorToSelection(); }

    private void paintSwatch(View sw, int color, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(5));
        g.setStroke(dp(on ? 3 : 1), on ? 0xFFFFFFFF : 0xFF555555);
        sw.setBackground(g);
    }

    private void refreshSwatches() {
        for (int i = 0; i < PALETTE.length; i++) {
            if (fillSw[i] != null)   paintSwatch(fillSw[i],   PALETTE[i], i == fillIdx);
            if (strokeSw[i] != null) paintSwatch(strokeSw[i], PALETTE[i], i == strokeIdx);
        }
    }

    private void stepWidth(int d) {
        widthIdx = Math.max(0, Math.min(WIDTHS.length - 1, widthIdx + d));
        strokeDp = WIDTHS[widthIdx];
        if (widthValue != null) widthValue.setText(String.valueOf((int) strokeDp));
        pad.applyWidthToSelection();
    }

    private void toggleHideUi() {
        uiHidden = !uiHidden;
        int vis = uiHidden ? View.GONE : View.VISIBLE;
        topBar.setVisibility(vis);
        sidebar.setVisibility(vis);
        if (dragHandle != null) dragHandle.setVisibility(vis);
        restoreBtn.setVisibility(uiHidden ? View.VISIBLE : View.GONE);
    }

    // ---- self-update (same mechanism as the launcher) ----

    private void checkForUpdates(final boolean manual) {
        if (manual) toast("Checking for updates\u2026");
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final Updater.Info info = Updater.check(MapControllerActivity.this);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (info.newer) showUpdateDialog(info);
                            else if (manual) toast("Up to date (v" + appVersion() + ")");
                        }
                    });
                } catch (final Exception e) {
                    if (manual) runOnUiThread(new Runnable() { @Override public void run() { toast("Update check failed: " + e.getMessage()); } });
                }
            }
        }).start();
    }

    private void showUpdateDialog(final Updater.Info info) {
        new AlertDialog.Builder(this).setTitle("Update available")
                .setMessage("Version " + info.versionName + " is available (you have v"
                        + appVersion() + ").\n\nDownload and install now?")
                .setPositiveButton("Install", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        toast("Downloading v" + info.versionName + "\u2026");
                        new Thread(new Runnable() {
                            @Override public void run() {
                                try {
                                    final File apk = Updater.download(MapControllerActivity.this, info);
                                    runOnUiThread(new Runnable() { @Override public void run() { Updater.install(MapControllerActivity.this, apk); } });
                                } catch (final Exception e) {
                                    runOnUiThread(new Runnable() { @Override public void run() { toast("Download failed: " + e.getMessage()); } });
                                }
                            }
                        }).start();
                    }
                })
                .setNegativeButton("Later", null).show();
    }

    private String appVersion() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (Exception e) { return "?"; }
    }

    private void showSettings() {
        int p = dp(16);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(p, p, p, p);
        final AlertDialog[] dlg = new AlertDialog[1];

        // Frame guides toggle
        final android.widget.CheckBox fr = new android.widget.CheckBox(this);
        fr.setText("  Show frame guides");
        fr.setChecked(frameOn);
        fr.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(android.widget.CompoundButton bv, boolean on) {
                if (on != frameOn) toggleFrame();
            }
        });
        box.addView(fr);

        // Connect to projector — becomes a live status line once connected.
        String connLabel = ready    ? "\u2713 Connected: " + peerName + "   (tap to disconnect)"
                         : connected ? "Handshaking\u2026   (tap to cancel)"
                         :             "Connect to projector\u2026";
        box.addView(dialogButton(connLabel,
            new Runnable() { public void run() {
                dlg[0].dismiss();
                if (connected && link != null) link.close(); else pickDevice();
            } }));

        // Reconnect / refresh — recover when the projector freezes or drops out
        box.addView(dialogButton("Reconnect / refresh projector",
            new Runnable() { public void run() { dlg[0].dismiss(); reconnect(); } }));

        // Check for update
        box.addView(dialogButton("Check for update",
            new Runnable() { public void run() { dlg[0].dismiss(); checkForUpdates(true); } }));

        // Clear the calibration reference image
        box.addView(dialogButton("Clear calibration image",
            new Runnable() { public void run() { dlg[0].dismiss(); pad.clearCalibration(); } }));

        // Reference image <-> drawing opacity (crossfade). Centre = both fully
        // visible; drag toward Image to fade the drawing, toward Drawing to fade
        // the reference photo.
        TextView blendLabel = new TextView(this);
        blendLabel.setText("Opacity:  Image \u25C0\u2015\u25B6 Drawing");
        blendLabel.setTextColor(0xFFAAAAAA);
        blendLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        blendLabel.setPadding(0, dp(14), 0, 0);
        box.addView(blendLabel);
        android.widget.SeekBar blend = new android.widget.SeekBar(this);
        blend.setMax(100);
        blend.setProgress(Math.round(pad.imgBlend * 100));
        blend.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(android.widget.SeekBar sb, int v, boolean fromUser) { pad.setImageBlend(v / 100f); }
            public void onStartTrackingTouch(android.widget.SeekBar sb) {}
            public void onStopTrackingTouch(android.widget.SeekBar sb) {}
        });
        box.addView(blend);

        // Status + web URL (moved here from the sidebar)
        TextView info = new TextView(this);
        String webLine = (web != null) ? ("Web: " + web.url()) : "Web receiver: off";
        info.setText(statusView.getText() + "\n" + webLine + "\nApp v" + appVersion());
        info.setTextColor(0xFFAAAAAA);
        info.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        info.setPadding(0, dp(12), 0, 0);
        box.addView(info);

        // Wrap in a ScrollView so every control is reachable in landscape, where
        // the dialog is shorter than its content.
        android.widget.ScrollView scroller = new android.widget.ScrollView(this);
        scroller.addView(box);
        dlg[0] = new AlertDialog.Builder(this).setTitle("Settings").setView(scroller)
                .setPositiveButton("Done", null).create();
        dlg[0].show();
    }

    /** A full-width button for use inside the Settings dialog. */
    private Button dialogButton(String text, final Runnable r) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setBackground(roundedBg(BTN_BG));
        b.setTextColor(BTN_FG);
        b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { r.run(); } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }

    private int currentColor() { return PALETTE[strokeIdx]; }
    private int currentFill()  { return PALETTE[fillIdx]; }

    // ---- sidebar section builders ----

    private void sectionLabel(LinearLayout p, String t) {
        TextView tv = new TextView(this);
        tv.setText(t);
        tv.setTextColor(0xFF8A8A8A);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setPadding(dp(10), dp(6), dp(8), dp(2));
        p.addView(tv);
    }

    private LinearLayout fillHeader(LinearLayout p) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(6), dp(10), dp(2));
        TextView tv = new TextView(this);
        tv.setText("Fill");
        tv.setTextColor(0xFF8A8A8A);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        row.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        fillCheck = new android.widget.CheckBox(this);
        fillCheck.setChecked(fillOn);
        fillCheck.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(android.widget.CompoundButton bv, boolean on) {
                fillOn = on; updateFillSwatchesEnabled();
                if (!syncingFill) pad.applyFillToSelection();
            }
        });
        row.addView(fillCheck);
        p.addView(row);
        return row;
    }

    private LinearLayout strokeHeader(LinearLayout p) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(6), dp(6), dp(2));
        TextView tv = new TextView(this);
        tv.setText("Stroke");
        tv.setTextColor(0xFF8A8A8A);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        row.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button minus = stepIcon(Lucide.MINUS, new Runnable() { public void run() { stepWidth(-1); } });
        widthValue = new TextView(this);
        widthValue.setText(String.valueOf((int) strokeDp));
        widthValue.setTextColor(BTN_FG);
        widthValue.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        widthValue.setGravity(Gravity.CENTER);
        widthValue.setMinWidth(dp(22));
        widthValue.setPadding(dp(6), 0, dp(6), 0);
        Button plus = stepIcon(Lucide.PLUS, new Runnable() { public void run() { stepWidth(+1); } });
        row.addView(minus); row.addView(widthValue); row.addView(plus);
        p.addView(row);
        return row;
    }

    private void swatchGrid(LinearLayout parent, final View[] arr, final boolean isFill) {
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(dp(8), 0, dp(8), dp(2));
        LinearLayout row = null;
        for (int i = 0; i < PALETTE.length; i++) {
            if (i % 4 == 0) { row = new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL); rows.addView(row); }
            final int idx = i;
            View sw = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(28), dp(28));
            lp.setMargins(dp(3), dp(3), dp(3), dp(3));
            sw.setLayoutParams(lp);
            sw.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { if (isFill) selectFill(idx); else selectStroke(idx); }
            });
            arr[i] = sw;
            row.addView(sw);
        }
        parent.addView(rows);
    }

    void onSelectionChanged(boolean has) {
        if (selSection != null) selSection.setVisibility(has ? View.VISIBLE : View.GONE);
        updatePickersVisibility();
    }

    /** Hide the Fill/Stroke pickers (and show a hint) in the Select tool when
     *  nothing is selected — there's nothing to recolour then. */
    private void updatePickersVisibility() {
        boolean showPickers = (tool != SELECT) || (pad != null && pad.hasSelection());
        int pv = showPickers ? View.VISIBLE : View.GONE;
        if (fillHeaderView  != null) fillHeaderView.setVisibility(pv);
        if (fillSwatchView  != null) fillSwatchView.setVisibility(pv);
        if (strokeHeaderView != null) strokeHeaderView.setVisibility(pv);
        if (strokeSwatchView != null) strokeSwatchView.setVisibility(pv);
        if (selectHint != null) selectHint.setVisibility(showPickers ? View.GONE : View.VISIBLE);
    }

    private void updatePressureVisible() {
        if (pressureRow != null)
            pressureRow.setVisibility((tool == PEN || tool == ERASER) ? View.VISIBLE : View.GONE);
    }

    // ---- the editor surface ----------------------------------------------

    private class Pad extends View {
        final ArrayList<Shape> scene = new ArrayList<>();
        private int sel = -1;                                       // single active shape (for move/resize handles)
        private final ArrayList<Shape> selShapes = new ArrayList<>(); // full selection (1 via tap, many via lasso)
        private float lx0, ly0, lx1, ly1;                           // lasso rectangle, normalised

        private float aspect = 16f / 9f;
        private boolean showFrame;
        private final RectF area = new RectF();
        private final float density;

        private Bitmap photo;
        private float[] cornersNorm;
        private final Matrix warp = new Matrix();
        private boolean haveCal;
        // Crossfade between the reference image and the drawn content.
        // 0 = image emphasised (drawing fades), 1 = drawing emphasised (image fades),
        // 0.5 = both fully opaque.
        float imgBlend = 0.5f;

        private int gesture;                 // 0 none, 1 create, 2 move, 3 resize, 4 pen, 5 erase, 6 line endpoint
        private int dragEnd;                  // which line endpoint is being dragged (gesture 6): 0 or 1
        private float[] startPts;
        private float sx, sy;
        private float fixX, fixY;
        private float bMinX, bMinY, bMaxX, bMaxY;
        private final ArrayList<Float> penPts = new ArrayList<>();
        private final ArrayList<Float> penWid = new ArrayList<>();
        private float curPressure = 1f;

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
        private final Paint lassoStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint lassoFill = new Paint(Paint.ANTI_ALIAS_FLAG);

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
            lassoStroke.setStyle(Paint.Style.STROKE); lassoStroke.setColor(0xFF40C4FF);
            lassoStroke.setStrokeWidth(1.5f * density);
            lassoStroke.setPathEffect(new android.graphics.DashPathEffect(new float[]{6 * density, 4 * density}, 0));
            lassoFill.setStyle(Paint.Style.FILL); lassoFill.setColor(0x2240C4FF);

            scaleDet = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector d) {
                    float nz = clampZoom(zoom * d.getScaleFactor());
                    float fx = d.getFocusX(), fy = d.getFocusY();
                    panX = fx - (fx - panX) * (nz / zoom);
                    panY = fy - (fy - panY) * (nz / zoom);
                    zoom = nz; clampPan(); invalidate();
                    updateFitEnabled();
                    return true;
                }
            });
        }

        void setAspect(float a) { aspect = a; recomputeArea(); invalidate(); }
        void setFrame(boolean on) { showFrame = on; invalidate(); }
        boolean hasSelection() { return !selShapes.isEmpty(); }
        void setSelNone() { setSel(-1); }

        void clearAll() { scene.clear(); setSel(-1); commit(); invalidate(); }

        void setCalibration(Bitmap b, float[] corners) { photo = b; cornersNorm = corners; rebuildWarp(); invalidate(); }
        void setImageBlend(float b) { imgBlend = b < 0 ? 0 : (b > 1 ? 1 : b); invalidate(); }
        void clearCalibration() { photo = null; cornersNorm = null; haveCal = false; invalidate(); statusView.setText("Calibration cleared."); }

        private void rebuildWarp() {
            if (photo == null || cornersNorm == null || area.width() == 0) { haveCal = false; return; }
            float[] src = new float[8];
            for (int i = 0; i < 4; i++) {
                src[i * 2]     = cornersNorm[i * 2]     * photo.getWidth();
                src[i * 2 + 1] = cornersNorm[i * 2 + 1] * photo.getHeight();
            }
            float[] dst = { area.left, area.top, area.right, area.top, area.right, area.bottom, area.left, area.bottom };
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

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) { super.onSizeChanged(w, h, ow, oh); recomputeArea(); }

        // ---- z-order / style on selection ----

        private void setSel(int i) {
            sel = i;
            selShapes.clear();
            if (i >= 0 && i < scene.size()) selShapes.add(scene.get(i));
            onSelectionChanged(!selShapes.isEmpty());
        }

        /** Multi-selection (from a lasso). sel is set only when exactly one shape is
         *  selected, so move/resize handles stay single-shape. */
        private void setMultiSelection(java.util.List<Shape> list) {
            selShapes.clear(); selShapes.addAll(list);
            sel = (list.size() == 1) ? scene.indexOf(list.get(0)) : -1;
            onSelectionChanged(!selShapes.isEmpty());
        }

        void bringSelFront() {
            if (selShapes.isEmpty()) return;
            ArrayList<Shape> moved = new ArrayList<>(selShapes);
            scene.removeAll(moved); scene.addAll(moved);
            setMultiSelection(moved); commit(); invalidate();
        }
        void sendSelBack() {
            if (selShapes.isEmpty()) return;
            ArrayList<Shape> moved = new ArrayList<>(selShapes);
            scene.removeAll(moved); scene.addAll(0, moved);
            setMultiSelection(moved); commit(); invalidate();
        }
        void deleteSelected() {
            if (selShapes.isEmpty()) return;
            scene.removeAll(selShapes); setSel(-1); commit(); invalidate();
        }

        void applyStrokeColorToSelection() {
            if (selShapes.isEmpty()) return;
            for (Shape s : selShapes) s.stroke = currentColor();
            commit(); invalidate();
        }
        void applyFillColorToSelection() {
            if (selShapes.isEmpty()) return;
            for (Shape s : selShapes) { s.fill = currentFill(); s.hasFill = true; }
            commit(); invalidate();
        }
        void applyFillToSelection() {
            if (selShapes.isEmpty()) return;
            for (Shape s : selShapes) { s.hasFill = fillOn; s.fill = currentFill(); }
            commit(); invalidate();
        }
        void applyWidthToSelection() {
            if (selShapes.isEmpty()) return;
            for (Shape s : selShapes) s.wDp = strokeDp;
            commit(); invalidate();
        }

        // ---- drawing ----

        @Override protected void onDraw(Canvas c) {
            if (area.width() == 0) recomputeArea();
            c.drawColor(0xFF1C1C1C);
            int vs = c.save();
            c.translate(panX, panY); c.scale(zoom, zoom);
            c.drawRect(area, bg);
            if (haveCal && photo != null) {
                img.setAlpha(Math.round(255 * Math.min(1f, 2f * (1f - imgBlend))));  // image fades toward the drawing end
                int save = c.save(); c.clipRect(area); c.drawBitmap(photo, warp, img); c.restoreToCount(save);
                img.setAlpha(255);
            }
            int drawAlpha = Math.round(255 * Math.min(1f, 2f * imgBlend));            // drawing fades toward the image end
            int sceneLayer = (drawAlpha < 255) ? c.saveLayerAlpha(area, drawAlpha) : -1;
            for (Shape s : scene) s.draw(c, area.left, area.top, area.width(), area.height(), density, sp, fp);
            if (sceneLayer >= 0) c.restoreToCount(sceneLayer);
            if (gesture == 4 && penPts.size() >= 2) drawLivePen(c);   // in-progress freehand
            c.drawRect(area, framePaint);
            if (showFrame) drawCorners(c);
            for (Shape s : selShapes) drawSelOutline(s, c);                 // outline every selected shape
            if (selShapes.size() == 1 && sel >= 0 && sel < scene.size())
                drawHandles(scene.get(sel), c);                              // handles only for a single selection
            if (gesture == 7) drawLasso(c);
            c.restoreToCount(vs);
        }

        private final android.graphics.Path livePath = new android.graphics.Path();

        private void drawLivePen(Canvas c) {
            sp.setStyle(Paint.Style.STROKE);
            sp.setColor(currentColor());
            if (penPressure && penWid.size() * 2 >= penPts.size() && penPts.size() >= 4) {
                // variable width: one segment at a time, mean of endpoint widths
                for (int i = 0; i + 3 < penPts.size(); i += 2) {
                    int k = i / 2;
                    float seg = (penWid.get(k) + penWid.get(k + 1)) * 0.5f;
                    sp.setStrokeWidth(Math.max(1f, seg * density));
                    c.drawLine(area.left + penPts.get(i) * area.width(), area.top + penPts.get(i + 1) * area.height(),
                               area.left + penPts.get(i + 2) * area.width(), area.top + penPts.get(i + 3) * area.height(), sp);
                }
            } else {
                livePath.reset();
                for (int i = 0; i + 1 < penPts.size(); i += 2) {
                    float x = area.left + penPts.get(i) * area.width();
                    float y = area.top + penPts.get(i + 1) * area.height();
                    if (i == 0) livePath.moveTo(x, y); else livePath.lineTo(x, y);
                }
                sp.setStrokeWidth(Math.max(1f, penW() * density));
                c.drawPath(livePath, sp);
            }
        }

        private float penW() {
            if (!penPressure) return strokeDp;
            float f = curPressure;
            if (f < 0.15f) f = 0.15f; if (f > 1.6f) f = 1.6f;
            return strokeDp * f;
        }

        private void eraseAt(float nx, float ny) {
            int hit = hitTest(nx, ny);
            if (hit >= 0) {
                scene.remove(hit);
                if (sel == hit) setSel(-1); else if (sel > hit) setSel(sel - 1);
                sendSceneThrottled(); invalidate();
            }
        }

        private void drawCorners(Canvas c) {
            int[] cc = {0xFFFF1744, 0xFF00E676, 0xFF2979FF, 0xFFFFEA00};
            float r = 9 * density;
            float[][] p = {{area.left, area.top}, {area.right, area.top}, {area.right, area.bottom}, {area.left, area.bottom}};
            sp.setStyle(Paint.Style.FILL);
            for (int i = 0; i < 4; i++) { sp.setColor(cc[i]); c.drawCircle(p[i][0], p[i][1], r, sp); }
        }

        /** Dashed outline (or line) marking a selected shape — no handles. */
        private void drawSelOutline(Shape s, Canvas c) {
            if (s.type == 'L') {
                float ax = area.left + s.pts[0] * area.width(), ay = area.top + s.pts[1] * area.height();
                float bx = area.left + s.pts[2] * area.width(), by = area.top + s.pts[3] * area.height();
                c.drawLine(ax, ay, bx, by, selPaint);
                return;
            }
            float x1 = area.left + s.minX() * area.width(), y1 = area.top + s.minY() * area.height();
            float x2 = area.left + s.maxX() * area.width(), y2 = area.top + s.maxY() * area.height();
            c.drawRect(x1, y1, x2, y2, selPaint);
        }

        /** Drag handles for a single selected shape (endpoints for a line, else corners). */
        private void drawHandles(Shape s, Canvas c) {
            float r = 8 * density;
            if (s.type == 'L') {
                float ax = area.left + s.pts[0] * area.width(), ay = area.top + s.pts[1] * area.height();
                float bx = area.left + s.pts[2] * area.width(), by = area.top + s.pts[3] * area.height();
                c.drawCircle(ax, ay, r, handlePaint);
                c.drawCircle(bx, by, r, handlePaint);
                return;
            }
            float x1 = area.left + s.minX() * area.width(), y1 = area.top + s.minY() * area.height();
            float x2 = area.left + s.maxX() * area.width(), y2 = area.top + s.maxY() * area.height();
            r = 7 * density;
            c.drawRect(x1 - r, y1 - r, x1 + r, y1 + r, handlePaint);
            c.drawRect(x2 - r, y1 - r, x2 + r, y1 + r, handlePaint);
            c.drawRect(x2 - r, y2 - r, x2 + r, y2 + r, handlePaint);
            c.drawRect(x1 - r, y2 - r, x1 + r, y2 + r, handlePaint);
        }

        private void drawLasso(Canvas c) {
            float X1 = area.left + Math.min(lx0, lx1) * area.width(), Y1 = area.top + Math.min(ly0, ly1) * area.height();
            float X2 = area.left + Math.max(lx0, lx1) * area.width(), Y2 = area.top + Math.max(ly0, ly1) * area.height();
            c.drawRect(X1, Y1, X2, Y2, lassoFill);
            c.drawRect(X1, Y1, X2, Y2, lassoStroke);
        }

        // ---- touch (zoom/pan + draw) ----

        @Override public boolean onTouchEvent(MotionEvent e) {
            scaleDet.onTouchEvent(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    multi = false; ignoreTouch = false;
                    curPressure = e.getPressure(0);
                    startContent(e.getX(0), e.getY(0));
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                    cancelGesture(); multi = true;
                    prevFocusX = (e.getX(0) + e.getX(1)) / 2f;
                    prevFocusY = (e.getY(0) + e.getY(1)) / 2f;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (multi && e.getPointerCount() >= 2) {
                        float fx = (e.getX(0) + e.getX(1)) / 2f, fy = (e.getY(0) + e.getY(1)) / 2f;
                        panX += fx - prevFocusX; panY += fy - prevFocusY;
                        prevFocusX = fx; prevFocusY = fy; clampPan(); invalidate();
                    } else if (!multi && !ignoreTouch) {
                        curPressure = e.getPressure(0);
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

        private void startContent(float px, float py) {
            float cx = (px - panX) / zoom, cy = (py - panY) / zoom;
            down(cx, cy, clamp((cx - area.left) / area.width()), clamp((cy - area.top) / area.height()));
        }
        private void moveContent(float px, float py) {
            float cx = (px - panX) / zoom, cy = (py - panY) / zoom;
            move(clamp((cx - area.left) / area.width()), clamp((cy - area.top) / area.height()));
        }

        private void cancelGesture() {
            if (gesture == 1 && sel >= 0 && sel < scene.size()) { scene.remove(sel); setSel(-1); commit(); }
            if (gesture == 4) { penPts.clear(); penWid.clear(); wire("UP"); }
            gesture = 0; startPts = null; invalidate();
        }

        void resetView() { zoom = 1f; panX = 0f; panY = 0f; clampPan(); invalidate(); updateFitEnabled(); }
        boolean isZoomed() { return zoom > 1.001f; }
        private float clampZoom(float z) { return z < 1f ? 1f : (z > 8f ? 8f : z); }
        private void clampPan() {
            float vw = getWidth(), vh = getHeight();
            if (vw == 0 || vh == 0) return;
            float aw = area.width() * zoom, ah = area.height() * zoom;
            if (aw >= vw) panX = Math.max(vw - area.right * zoom, Math.min(-area.left * zoom, panX));
            else panX = (vw - aw) / 2f - area.left * zoom;
            if (ah >= vh) panY = Math.max(vh - area.bottom * zoom, Math.min(-area.top * zoom, panY));
            else panY = (vh - ah) / 2f - area.top * zoom;
        }

        private void down(float px, float py, float nx, float ny) {
            sx = nx; sy = ny;
            if (tool == PEN) {
                gesture = 4; penPts.clear(); penPts.add(nx); penPts.add(ny);
                penWid.clear(); penWid.add(penW());
                wire(fmt("DN %s %s %s %s", Integer.toHexString(currentColor()), f(penW()), f(nx), f(ny)));
                invalidate();
                return;
            }
            if (tool == ERASER) { gesture = 5; eraseAt(nx, ny); return; }
            if (tool == SELECT) {
                // handle / endpoint editing only applies to a single selected shape
                if (selShapes.size() == 1 && sel >= 0 && sel < scene.size()) {
                    Shape s = scene.get(sel);
                    if (s.type == 'L') {
                        // a line is edited by its two endpoints, not a bounding box
                        int end = lineHandleAt(s, px, py);
                        if (end >= 0) { dragEnd = end; startPts = s.copyPts(); gesture = 6; invalidate(); return; }
                    } else {
                        int corner = handleAt(s, px, py);
                        if (corner >= 0) { beginResize(corner); return; }
                    }
                }
                int hit = hitTest(nx, ny);
                if (hit >= 0) {
                    setSel(hit);                                 // tap a shape → single-select + move
                    gesture = 2; startPts = scene.get(hit).copyPts();
                } else {
                    setSel(-1);                                  // tap empty space → start a lasso
                    gesture = 7; lx0 = lx1 = nx; ly0 = ly1 = ny;
                }
                invalidate();
                return;
            }
            char type = tool == RECT ? 'R' : tool == OVAL ? 'O' : 'L';
            Shape s = new Shape(type, currentColor(), fillOn && type != 'L', currentFill(), strokeDp, new float[]{nx, ny, nx, ny});
            scene.add(s); setSel(scene.size() - 1); gesture = 1; invalidate();
        }

        private void move(float nx, float ny) {
            switch (gesture) {
                case 4: {
                    int n = penPts.size();
                    float lx = penPts.get(n - 2), ly = penPts.get(n - 1);
                    if (Math.abs(nx - lx) + Math.abs(ny - ly) > 0.004f) {
                        penPts.add(nx); penPts.add(ny);
                        penWid.add(penW());
                        wire(fmt("MV %s %s", f(nx), f(ny)));
                        invalidate();
                    }
                    return;
                }
                case 5: eraseAt(nx, ny); return;
                case 1: { Shape s = scene.get(sel); s.pts[2] = nx; s.pts[3] = ny; sendSceneThrottled(); invalidate(); return; }
                case 2: { scene.get(sel).translateFrom(startPts, nx - sx, ny - sy); sendSceneThrottled(); invalidate(); return; }
                case 3: {
                    float x0 = Math.min(fixX, nx), y0 = Math.min(fixY, ny), x1 = Math.max(fixX, nx), y1 = Math.max(fixY, ny);
                    scene.get(sel).remapFrom(startPts, bMinX, bMinY, bMaxX, bMaxY, x0, y0, x1, y1);
                    sendSceneThrottled(); invalidate(); return;
                }
                case 6: {   // drag one endpoint of a line freely
                    Shape s = scene.get(sel);
                    s.pts[dragEnd * 2] = nx; s.pts[dragEnd * 2 + 1] = ny;
                    sendSceneThrottled(); invalidate(); return;
                }
                case 7: { lx1 = nx; ly1 = ny; invalidate(); return; }   // grow the lasso
            }
        }

        private void up() {
            if (gesture == 4) {
                int n = penPts.size();
                float[] p0 = new float[n < 4 ? 4 : n];
                for (int i = 0; i < n; i++) p0[i] = penPts.get(i);
                if (n < 4) { p0[0] = penPts.get(0); p0[1] = penPts.get(1); p0[2] = p0[0] + 0.001f; p0[3] = p0[1]; }
                // Fill on + a roughly circular/closed stroke → close the loop and fill it.
                boolean fillLoop = fillOn && n >= 12 && isClosedLoop(p0);
                float[] p = p0;
                if (fillLoop) {
                    p = new float[p0.length + 2];
                    System.arraycopy(p0, 0, p, 0, p0.length);
                    p[p0.length] = p0[0]; p[p0.length + 1] = p0[1];   // snap end back to start
                }
                Shape ps = new Shape('P', currentColor(), fillLoop, currentFill(), strokeDp, p);
                if (penPressure && penWid.size() >= 2) {
                    float[] wv = new float[p.length / 2];
                    for (int i = 0; i < wv.length; i++) wv[i] = penWid.get(Math.min(i, penWid.size() - 1));
                    ps.widths = wv;
                }
                scene.add(ps);
                commit();
                wire("UP");
            } else if (gesture == 5) {
                commit();
            } else if (gesture == 1) {
                Shape s = scene.get(sel);
                if (Math.abs(s.pts[2] - s.pts[0]) < 0.01f && Math.abs(s.pts[3] - s.pts[1]) < 0.01f) { scene.remove(sel); setSel(-1); }
                commit();
            } else if (gesture == 2 || gesture == 3 || gesture == 6) {
                commit();
            } else if (gesture == 7) {
                selectInLasso();
            }
            gesture = 0; startPts = null; invalidate();
        }

        /** Select every shape whose bounding box intersects the lasso rectangle. */
        private void selectInLasso() {
            float rx0 = Math.min(lx0, lx1), ry0 = Math.min(ly0, ly1);
            float rx1 = Math.max(lx0, lx1), ry1 = Math.max(ly0, ly1);
            ArrayList<Shape> picked = new ArrayList<>();
            if (rx1 - rx0 > 0.005f || ry1 - ry0 > 0.005f) {       // ignore an accidental tap
                for (Shape s : scene) {
                    if (rx0 <= s.maxX() && rx1 >= s.minX() && ry0 <= s.maxY() && ry1 >= s.minY())
                        picked.add(s);
                }
            }
            setMultiSelection(picked);
        }

        private void beginResize(int corner) {
            Shape s = scene.get(sel);
            bMinX = s.minX(); bMinY = s.minY(); bMaxX = s.maxX(); bMaxY = s.maxY();
            switch (corner) {
                case 0: fixX = bMaxX; fixY = bMaxY; break;
                case 1: fixX = bMinX; fixY = bMaxY; break;
                case 2: fixX = bMinX; fixY = bMinY; break;
                default: fixX = bMaxX; fixY = bMinY; break;
            }
            startPts = s.copyPts(); gesture = 3;
        }

        /** Hit-test a line's two endpoint handles; returns 0, 1, or -1. */
        private int lineHandleAt(Shape s, float px, float py) {
            float ax = area.left + s.pts[0] * area.width(), ay = area.top + s.pts[1] * area.height();
            float bx = area.left + s.pts[2] * area.width(), by = area.top + s.pts[3] * area.height();
            float r = 22 * density / zoom;
            if (Math.abs(px - ax) < r && Math.abs(py - ay) < r) return 0;
            if (Math.abs(px - bx) < r && Math.abs(py - by) < r) return 1;
            return -1;
        }

        /** True when a freehand stroke's ends meet, i.e. it forms a closed loop. */
        private boolean isClosedLoop(float[] p) {
            float minx = p[0], maxx = p[0], miny = p[1], maxy = p[1];
            for (int i = 0; i < p.length; i += 2) {
                minx = Math.min(minx, p[i]);     maxx = Math.max(maxx, p[i]);
                miny = Math.min(miny, p[i + 1]); maxy = Math.max(maxy, p[i + 1]);
            }
            float diag = (float) Math.hypot(maxx - minx, maxy - miny);
            if (diag < 0.05f) return false;      // too small to be a deliberate loop
            float gap = (float) Math.hypot(p[0] - p[p.length - 2], p[1] - p[p.length - 1]);
            return gap <= 0.28f * diag;
        }

        private int handleAt(Shape s, float px, float py) {
            float x1 = area.left + s.minX() * area.width(), y1 = area.top + s.minY() * area.height();
            float x2 = area.left + s.maxX() * area.width(), y2 = area.top + s.maxY() * area.height();
            float r = 22 * density / zoom;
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

    /** Wrap a Runnable as a click listener, to keep the button list terse. */
    private View.OnClickListener click(final Runnable r) {
        return new View.OnClickListener() { @Override public void onClick(View v) { r.run(); } };
    }

    private Button toolButton(LinearLayout parent, String text, final int t) {
        return sideButton(parent, text, new View.OnClickListener() { @Override public void onClick(View v) { setTool(t); } });
    }

    /** A full-width button stacked in the vertical sidebar (icon + left-aligned label). */
    private Button sideButton(LinearLayout parent, String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        b.setPadding(dp(8), 0, dp(2), 0);
        b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        b.setMinimumHeight(dp(40));
        b.setBackground(roundedBg(BTN_BG));
        b.setTextColor(BTN_FG);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(3), dp(2), dp(3), 0);
        b.setLayoutParams(lp);
        parent.addView(b);
        return b;
    }

    private void gap(LinearLayout parent) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(6)));
        parent.addView(v);
    }

    /** A compact button for the horizontal top action bar. */
    private Button barButton(LinearLayout parent, String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setPadding(dp(10), 0, dp(10), 0);
        b.setMinimumHeight(dp(40));
        b.setBackground(roundedBg(BTN_BG));
        b.setTextColor(BTN_FG);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(4), 0, 0, 0);
        b.setLayoutParams(lp);
        parent.addView(b);
        return b;
    }

    private Button stepBtn(String text, final Runnable r) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setPadding(0, 0, 0, 0);
        b.setBackground(roundedBg(BTN_BG));
        b.setTextColor(BTN_FG);
        b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { r.run(); } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(40), dp(34));
        lp.setMargins(dp(2), 0, dp(2), 0);
        b.setLayoutParams(lp);
        return b;
    }

    /** Stroke-width stepper button: a square the size of a colour swatch, with a +/- icon. */
    private Button stepIcon(String[] icon, final Runnable r) {
        Button b = new Button(this);
        b.setMinWidth(0); b.setMinimumWidth(0); b.setMinHeight(0); b.setMinimumHeight(0);
        b.setPadding(0, 0, 0, 0);
        b.setGravity(Gravity.CENTER);
        b.setBackground(roundedBg(BTN_BG));
        b.setCompoundDrawablePadding(0);
        b.setCompoundDrawablesWithIntrinsicBounds(null, new Lucide.IconDrawable(dp(16), BTN_FG, icon), null, null);
        b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { r.run(); } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(34), dp(34));   // swatch-sized square
        lp.setMargins(dp(3), 0, dp(3), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private Button actionBtn(LinearLayout row, String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setPadding(0, 0, 0, 0);
        b.setMinimumHeight(dp(42));
        b.setBackground(roundedBg(BTN_BG));
        b.setTextColor(BTN_FG);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(3), dp(3), dp(3), 0);
        b.setLayoutParams(lp);
        row.addView(b);
        return b;
    }

    private LinearLayout rowH(LinearLayout parent) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(dp(6), 0, dp(6), 0);
        parent.addView(r);
        return r;
    }

    /** A top-bar button: Lucide icon above a tiny text label. */
    private Button iconBar(LinearLayout parent, String[] icon, String label, final Runnable r) {
        Button b = new Button(this);
        b.setBackground(roundedBg(BTN_BG));
        b.setMinWidth(0); b.setMinimumWidth(0); b.setMinHeight(0); b.setMinimumHeight(0);
        b.setPadding(dp(6), dp(2), dp(6), dp(1));
        b.setGravity(Gravity.CENTER);
        b.setCompoundDrawablesWithIntrinsicBounds(null, new Lucide.IconDrawable(dp(16), BTN_FG, icon), null, null);
        b.setCompoundDrawablePadding(dp(1));
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8);
        b.setTextColor(BTN_FG);
        b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { r.run(); } });
        // weight 1 so the buttons stretch to share the whole top-bar width
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        lp.setMargins(dp(2), 0, dp(2), 0);
        b.setLayoutParams(lp);
        parent.addView(b);
        return b;
    }

    /** A thin vertical separator between button groups in the top bar. */
    private void barSep(LinearLayout parent) {
        View v = new View(this);
        v.setBackgroundColor(0xFF333333);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(1), dp(26));
        lp.setMargins(dp(6), 0, dp(2), 0);
        v.setLayoutParams(lp);
        parent.addView(v);
    }

    /** A flexible grid column container that takes a weighted share of the sidebar height. */
    private LinearLayout flexCol(LinearLayout parent, float weight) {
        LinearLayout g = new LinearLayout(this);
        g.setOrientation(LinearLayout.VERTICAL);
        g.setPadding(dp(6), 0, dp(6), 0);
        parent.addView(g, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, weight));
        return g;
    }

    /** A grid row that shares its column's height equally. */
    private LinearLayout flexRow(LinearLayout container) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        container.addView(r, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        return r;
    }

    private void flexSpacer(LinearLayout row) {
        View v = new View(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        lp.setMargins(dp(2), dp(2), dp(2), dp(2));
        v.setLayoutParams(lp);
        row.addView(v);
    }

    /** A tool icon cell that fills its weighted slot (responsive to the sidebar width). */
    private Button iconToolCell(LinearLayout row, String[] icon, final String label, final int t) {
        Button b = new Button(this);
        b.setBackground(roundedBg(BTN_BG));
        b.setMinWidth(0); b.setMinimumWidth(0); b.setMinHeight(0); b.setMinimumHeight(0);
        b.setPadding(0, 0, 0, 0);
        b.setGravity(Gravity.CENTER);
        b.setCompoundDrawablesWithIntrinsicBounds(new Lucide.IconDrawable(dp(18), BTN_FG, icon), null, null, null);
        b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { setTool(t); } });
        b.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) { toast(label); return true; } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        lp.setMargins(dp(2), dp(2), dp(2), dp(2));
        b.setLayoutParams(lp);
        row.addView(b);
        return b;
    }

    /** A fixed-height selection-action button (Front / Back / Delete) that fills its weighted slot. */
    private Button actionCell(LinearLayout row, String[] icon, final String label, final Runnable r) {
        Button b = new Button(this);
        b.setBackground(roundedBg(BTN_BG));
        b.setMinWidth(0); b.setMinimumWidth(0); b.setMinHeight(0); b.setMinimumHeight(0);
        b.setPadding(0, 0, 0, 0);
        b.setGravity(Gravity.CENTER);
        b.setCompoundDrawablePadding(0);
        b.setCompoundDrawablesWithIntrinsicBounds(null, new Lucide.IconDrawable(dp(18), BTN_FG, icon), null, null);
        b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { r.run(); } });
        b.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) { toast(label); return true; } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        lp.setMargins(dp(2), dp(2), dp(2), dp(2));
        b.setLayoutParams(lp);
        row.addView(b);
        return b;
    }

    /** The 8-colour palette as a responsive 4-column grid that fills its weighted height. */
    private LinearLayout swatchFlex(LinearLayout parent, final View[] arr, final boolean isFill, float weight) {
        LinearLayout g = flexCol(parent, weight);
        LinearLayout row = null;
        for (int i = 0; i < PALETTE.length; i++) {
            if (i % 4 == 0) { row = flexRow(g); row.setGravity(Gravity.CENTER_VERTICAL); }
            final int idx = i;
            View sw = new SquareView(this);      // height follows width, so swatches stay square
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.gravity = Gravity.CENTER_VERTICAL;
            lp.setMargins(dp(3), dp(3), dp(3), dp(3));
            sw.setLayoutParams(lp);
            sw.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { if (isFill) selectFill(idx); else selectStroke(idx); }
            });
            arr[i] = sw;
            row.addView(sw);
        }
        return g;
    }

    /** A view whose height equals its (weight-assigned) width, so colour swatches
     *  stay square however wide the sidebar is dragged. */
    private static class SquareView extends View {
        SquareView(Context c) { super(c); }
        @Override protected void onMeasure(int wSpec, int hSpec) {
            super.onMeasure(wSpec, hSpec);
            int w = getMeasuredWidth();
            setMeasuredDimension(w, w);
        }
    }

    /** Dim + disable the Fill swatches when Fill is off (e.g. in the Pen tool),
     *  since picking a fill colour then has no effect. */
    private void updateFillSwatchesEnabled() {
        for (View sw : fillSw) {
            if (sw == null) continue;
            sw.setAlpha(fillOn ? 1f : 0.3f);
            sw.setClickable(fillOn);
        }
    }

    /** A fixed-size tool icon, laid out in a wrapping grid like the colour swatches. */
    private Button iconToolGrid(LinearLayout row, String[] icon, final String label, final int t) {
        Button b = new Button(this);
        b.setBackground(roundedBg(BTN_BG));
        b.setMinWidth(0); b.setMinimumWidth(0); b.setMinHeight(0); b.setMinimumHeight(0);
        b.setPadding(0, 0, 0, 0);
        b.setGravity(Gravity.CENTER);
        b.setCompoundDrawablesWithIntrinsicBounds(new Lucide.IconDrawable(dp(18), BTN_FG, icon), null, null, null);
        b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { setTool(t); } });
        b.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) { toast(label); return true; } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(30), dp(30));
        lp.setMargins(dp(2), dp(2), dp(2), dp(2));
        b.setLayoutParams(lp);
        row.addView(b);
        return b;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
