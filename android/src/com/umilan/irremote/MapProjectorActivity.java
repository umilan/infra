package com.umilan.irremote;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import java.util.ArrayList;

/**
 * Projector role (M1): fullscreen black display that
 *   - shows a calibration frame (bright border + 4 numbered colored corners) on command, and
 *   - renders live freehand strokes streamed from the phone over Bluetooth.
 *
 * It is a "dumb" renderer: all geometry arrives in normalised 0..1 coordinates
 * and is scaled to this screen. Tap the screen (air-mouse / USB mouse) to toggle
 * the frame locally for a quick test without the phone.
 *
 * Wire protocol (newline-delimited, see BtLink):
 *   HELLO &lt;w&gt; &lt;h&gt;        (sent by us on connect)
 *   FRAME 1 | FRAME 0      show / hide the calibration frame
 *   CLR                   clear all strokes
 *   DN &lt;argbHex&gt; &lt;wDp&gt; &lt;nx&gt; &lt;ny&gt;   begin a stroke
 *   MV &lt;nx&gt; &lt;ny&gt;          extend the current stroke
 *   UP                    end the current stroke
 */
public class MapProjectorActivity extends Activity implements BtLink.Listener {

    private Board board;
    private BtLink link;
    private boolean resumed;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        board = new Board(this);
        setContentView(board);
        hideSystemUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        startServer();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        if (link != null) { link.close(); link = null; }
    }

    private void startServer() {
        board.setReady(false);
        board.clearDiag();
        board.setStatus("Waiting for phone\u2026  (pair + connect from the controller)");
        board.addDiag("Starting Bluetooth server\u2026");
        link = BtLink.serve(this);
    }

    /** R key: tear down a stuck link and relisten. Recovers when the projector
     *  stops responding without the phone having to leave this screen. */
    private void restartLink() {
        if (link != null) { link.close(); link = null; }
        board.resetTransient();
        board.setStatus("Restarting Bluetooth\u2026");
        // small delay so the socket/server fully close before we relisten
        board.postDelayed(new Runnable() {
            @Override public void run() { if (resumed && link == null) startServer(); }
        }, 400);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
    }

    /**
     * Projector-side keyboard shortcuts (air-mouse / USB keyboard / remote):
     *   1-9  show/hide layer n        0  show/hide all layers
     *   F    toggle calibration frame
     *   [ ]  projection opacity down / up
     *   R    restart / reconnect the Bluetooth link (recover from a freeze)
     *
     *   Animation row (endless; press the same key again to stop; any manual key
     *   above cancels it):
     *     Q  mute sweep   — one layer muted at a time (/ is an alias)
     *     W  spotlight    — only one layer visible at a time
     *     E  peel         — hide top-down, looping
     *     T  build        — reveal bottom-up, looping
     *     Y  fade         — breathe the projection opacity
     *     U  strobe       — flash the whole projection on/off
     *     I  flash        — flash single layers against black
     *     O  random mute  — a random layer muted each beat
     *     P  wave         — a sliding window of visible layers
     */
    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_R) { restartLink(); return true; }   // R stays = restart link
        if (board != null) {
            // QWERTYUIOP = animation sequences (press same key again to stop).
            switch (keyCode) {
                case KeyEvent.KEYCODE_Q: board.startAnim(Board.A_MUTE);   return true; // mute one layer at a time
                case KeyEvent.KEYCODE_W: board.startAnim(Board.A_REVEAL); return true; // spotlight one layer
                case KeyEvent.KEYCODE_E: board.startAnim(Board.A_PEEL);   return true; // peel top-down, looping
                case KeyEvent.KEYCODE_T: board.startAnim(Board.A_BUILD);  return true; // build bottom-up, looping
                case KeyEvent.KEYCODE_Y: board.startAnim(Board.A_FADE);   return true; // fade / breathe
                case KeyEvent.KEYCODE_U: board.startAnim(Board.A_STROBE); return true; // strobe whole projection
                case KeyEvent.KEYCODE_I: board.startAnim(Board.A_FLASH);  return true; // flash single layers
                case KeyEvent.KEYCODE_O: board.startAnim(Board.A_RANDOM); return true; // random mute
                case KeyEvent.KEYCODE_P: board.startAnim(Board.A_WAVE);   return true; // sliding window
                case KeyEvent.KEYCODE_SLASH:
                case KeyEvent.KEYCODE_NUMPAD_DIVIDE: board.startAnim(Board.A_MUTE); return true; // '/' alias = Q
                default: break;
            }
            // Manual controls cancel any running animation first.
            if (keyCode >= KeyEvent.KEYCODE_1 && keyCode <= KeyEvent.KEYCODE_9) {
                board.cancelAnim(); board.toggleLayer(keyCode - KeyEvent.KEYCODE_1); return true;
            }
            if (keyCode >= KeyEvent.KEYCODE_NUMPAD_1 && keyCode <= KeyEvent.KEYCODE_NUMPAD_9) {
                board.cancelAnim(); board.toggleLayer(keyCode - KeyEvent.KEYCODE_NUMPAD_1); return true;
            }
            switch (keyCode) {
                case KeyEvent.KEYCODE_0:
                case KeyEvent.KEYCODE_NUMPAD_0:       board.cancelAnim(); board.toggleAll(); return true;
                case KeyEvent.KEYCODE_F:              board.cancelAnim(); board.toggleFrameKey(); return true;
                case KeyEvent.KEYCODE_LEFT_BRACKET:   board.cancelAnim(); board.stepAlpha(-26); return true;
                case KeyEvent.KEYCODE_RIGHT_BRACKET:  board.cancelAnim(); board.stepAlpha(+26); return true;
                default: break;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
              | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
              | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
              | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
              | View.SYSTEM_UI_FLAG_FULLSCREEN
              | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    // ---- BtLink.Listener (main thread) ------------------------------------

    @Override public void onConnected(String remoteName) {
        board.setStatus("Socket from " + remoteName + " \u2014 handshaking\u2026");
        board.addDiag("Socket from " + remoteName + " \u2014 awaiting heartbeat");
        if (link != null) link.send("HELLO " + board.getWidth() + " " + board.getHeight());
    }

    @Override public void onStatus(String msg) { board.addDiag(msg); }

    @Override public void onReady(String remoteName) {
        board.addDiag("Heartbeat OK \u2014 link live");
        board.setStatus("Connected: " + remoteName);
        board.setReady(true);                                // now show the artwork
    }

    @Override public void onClosed(String reason) {
        board.setReady(false);
        board.addDiag("Closed: " + reason);
        board.setStatus("Disconnected (" + reason + ")");
        link = null;
        // auto-restart so the phone can reconnect without leaving this screen
        if (resumed) board.postDelayed(new Runnable() {
            @Override public void run() { if (resumed && link == null) startServer(); }
        }, 800);
    }

    @Override public void onLine(String line) {
        if (line.startsWith("SCENE")) { board.setScene(Shape.decodeScene(line)); return; }
        String[] t = line.split(" ");
        if (t.length == 0) return;
        try {
            switch (t[0]) {
                case "FRAME": board.setFrame("1".equals(t[1])); break;
                case "CLR":   board.clear(); break;
                case "DN":    board.begin(parseColor(t[1]), Float.parseFloat(t[2]),
                                          Float.parseFloat(t[3]), Float.parseFloat(t[4])); break;
                case "MV":    board.extend(Float.parseFloat(t[1]), Float.parseFloat(t[2])); break;
                case "UP":    board.end(); break;
                default: break;
            }
        } catch (Exception ignore) { /* tolerate a malformed line */ }
    }

    private static int parseColor(String hex) {
        return (int) Long.parseLong(hex, 16);
    }

    // ---- the fullscreen canvas --------------------------------------------

    private static class Stroke {
        int color; float wPx; final Path path = new Path(); boolean started;
    }

    private static class Board extends View {
        private final ArrayList<Stroke> strokes = new ArrayList<>();   // live (in-progress) pen overlay
        private final ArrayList<Shape> scene = new ArrayList<>();       // committed objects (z-ordered)
        private Stroke current;
        private boolean frameOn;
        private String status = "";
        private final float density;

        // Pairing/diagnostics screen: shown until a bidirectional heartbeat is
        // confirmed, so we never jump to a blank "connected" board that isn't
        // actually receiving anything.
        private boolean ready;
        private final java.util.ArrayList<String> diagLog = new java.util.ArrayList<>();
        private final Paint diagP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint diagTitle = new Paint(Paint.ANTI_ALIAS_FLAG);

        // keyboard-driven state (projector remote / USB keyboard)
        private final java.util.HashSet<Integer> hidden = new java.util.HashSet<>(); // hidden layer indices (0-based)
        private int projAlpha = 255;          // [ and ] adjust overall projection opacity

        // --- animation engine (QWERTYUIOP performance row) ---
        static final int A_NONE = 0, A_MUTE = 1, A_REVEAL = 2, A_PEEL = 3, A_BUILD = 4,
                         A_FADE = 5, A_STROBE = 6, A_FLASH = 7, A_RANDOM = 8, A_WAVE = 9;
        private int animMode = A_NONE;
        private int animStep;
        private int fadeDir = -1;
        private Runnable animTick;

        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint frame = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bracket = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint statusP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint checkP = new Paint();   // crisp B/W calibration squares (no AA)

        // corner colours foreshadow M2.5 auto-detect: TL red, TR green, BR blue, BL yellow
        private final int[] cornerColors = {0xFFFF1744, 0xFF00E676, 0xFF2979FF, 0xFFFFEA00};

        Board(Context c) {
            super(c);
            density = c.getResources().getDisplayMetrics().density;
            setBackgroundColor(Color.BLACK);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            fillP.setStyle(Paint.Style.FILL);
            frame.setStyle(Paint.Style.STROKE);
            frame.setColor(Color.WHITE);
            frame.setStrokeWidth(3 * density);
            bracket.setStyle(Paint.Style.STROKE);
            bracket.setStrokeCap(Paint.Cap.BUTT);
            label.setColor(Color.WHITE);
            label.setTextSize(22 * density);
            label.setFakeBoldText(true);
            statusP.setColor(0xCCFFFFFF);
            statusP.setTextSize(13 * density);
            checkP.setStyle(Paint.Style.FILL);
            diagP.setColor(0xFFCFE8FF); diagP.setTextSize(13 * density);
            diagTitle.setColor(0xFFFFFFFF); diagTitle.setTextSize(20 * density); diagTitle.setFakeBoldText(true);
        }

        void setStatus(String s) { status = s; invalidate(); }
        void setFrame(boolean on) { frameOn = on; invalidate(); }

        void setReady(boolean r) { ready = r; invalidate(); }
        boolean isReady() { return ready; }
        void addDiag(String m) {
            diagLog.add(m);
            while (diagLog.size() > 16) diagLog.remove(0);
            invalidate();
        }
        void clearDiag() { diagLog.clear(); invalidate(); }

        void setScene(java.util.List<Shape> shapes) {
            scene.clear(); scene.addAll(shapes);
            // drop any hidden-layer indices that no longer exist
            java.util.Iterator<Integer> it = hidden.iterator();
            while (it.hasNext()) if (it.next() >= scene.size()) it.remove();
            invalidate();
        }

        void clear() {
            strokes.clear(); scene.clear(); current = null;
            hidden.clear(); stopAnim();
            invalidate();
        }

        /** Drop transient view state on a restart, but keep the committed scene
         *  (the phone resends it on reconnect anyway). */
        void resetTransient() {
            strokes.clear(); current = null;
            hidden.clear(); stopAnim();
            projAlpha = 255; frameOn = false;
            invalidate();
        }

        // ---- keyboard shortcuts -------------------------------------------

        /** Keys 1..9 : show/hide layer i (0-based). */
        void toggleLayer(int i) {
            if (i < 0) return;
            if (i >= scene.size()) { setStatus("No layer " + (i + 1)); return; }
            if (hidden.contains(i)) { hidden.remove(i); setStatus("Layer " + (i + 1) + " shown"); }
            else                    { hidden.add(i);    setStatus("Layer " + (i + 1) + " hidden"); }
            invalidate();
        }

        /** Key 0 : show/hide every layer. */
        void toggleAll() {
            if (hidden.isEmpty()) {
                for (int i = 0; i < scene.size(); i++) hidden.add(i);
                setStatus("All layers hidden");
            } else {
                hidden.clear();
                setStatus("All layers shown");
            }
            invalidate();
        }

        /** Key F : toggle the calibration frame. */
        void toggleFrameKey() { setFrame(!frameOn); setStatus(frameOn ? "Calibration frame" : ""); }

        /** Keys [ and ] : step projection opacity. */
        void stepAlpha(int d) {
            projAlpha = Math.max(0, Math.min(255, projAlpha + d));
            setStatus("Projection opacity " + Math.round(projAlpha * 100f / 255f) + "%");
            invalidate();
        }

        /** Start an endless animation (A_* mode). Pressing the same mode again stops
         *  it. Each tick fully drives the hidden-layer set and/or projection opacity. */
        void startAnim(int mode) {
            if (animMode == mode) { cancelAnim(); return; }   // same key again toggles off
            stopAnim();
            if (scene.isEmpty()) { setStatus("No layers to animate"); return; }
            animMode = mode; animStep = 0; fadeDir = -1;
            hidden.clear(); projAlpha = 255;
            setStatus(animName(mode) + " \u25B6");
            animTick = new Runnable() {
                @Override public void run() {
                    if (animMode == A_NONE) return;
                    tickAnim();
                    postDelayed(this, intervalFor(animMode));
                }
            };
            post(animTick);
        }

        /** Stop any animation and restore full, steady visibility. */
        void cancelAnim() {
            boolean was = animMode != A_NONE;
            stopAnim();
            hidden.clear(); projAlpha = 255;
            if (was) setStatus("");
            invalidate();
        }

        /** Halt the ticking without touching the visible state (callers reset it). */
        private void stopAnim() {
            if (animTick != null) { removeCallbacks(animTick); animTick = null; }
            animMode = A_NONE;
        }

        private long intervalFor(int mode) {
            switch (mode) {
                case A_FADE:   return 55;     // smooth breathe
                case A_STROBE: return 110;    // flash whole projection
                case A_FLASH:  return 90;     // flash single layers
                case A_RANDOM: return 350;
                case A_WAVE:   return 450;
                default:       return 500;    // mute / reveal / peel / build (2x the old 1s peel)
            }
        }

        private String animName(int m) {
            switch (m) {
                case A_MUTE:   return "Mute sweep";
                case A_REVEAL: return "Spotlight";
                case A_PEEL:   return "Peel";
                case A_BUILD:  return "Build";
                case A_FADE:   return "Fade";
                case A_STROBE: return "Strobe";
                case A_FLASH:  return "Flash";
                case A_RANDOM: return "Random mute";
                case A_WAVE:   return "Wave";
                default:       return "";
            }
        }

        private void tickAnim() {
            int n = scene.size();
            if (n <= 0) { cancelAnim(); return; }
            switch (animMode) {
                case A_MUTE:                                  // one layer muted at a time, others visible
                    hidden.clear();
                    hidden.add(animStep % n);
                    animStep = (animStep + 1) % n;
                    break;
                case A_REVEAL:                                // spotlight: only one layer visible
                    hidden.clear();
                    for (int i = 0; i < n; i++) if (i != animStep % n) hidden.add(i);
                    animStep = (animStep + 1) % n;
                    break;
                case A_PEEL: {                                // cumulative hide from the top down, then reset
                    hidden.clear();
                    int k = animStep % (n + 1);
                    for (int i = 0; i < k; i++) hidden.add(n - 1 - i);
                    animStep = (animStep + 1) % (n + 1);
                    break;
                }
                case A_BUILD: {                               // cumulative reveal from the bottom up
                    hidden.clear();
                    int shown = animStep % (n + 1);
                    for (int i = shown; i < n; i++) hidden.add(i);
                    animStep = (animStep + 1) % (n + 1);
                    break;
                }
                case A_FADE:                                  // breathe the overall opacity
                    projAlpha += fadeDir * 22;
                    if (projAlpha <= 40)  { projAlpha = 40;  fadeDir = 1; }
                    if (projAlpha >= 255) { projAlpha = 255; fadeDir = -1; }
                    break;
                case A_STROBE:                                // flash the whole projection on/off
                    projAlpha = (projAlpha == 255) ? 0 : 255;
                    break;
                case A_FLASH:                                 // flash one layer against black, advancing
                    hidden.clear();
                    if ((animStep & 1) == 0) {                // even tick: everything off
                        for (int i = 0; i < n; i++) hidden.add(i);
                    } else {                                  // odd tick: one layer on
                        int on = (animStep / 2) % n;
                        for (int i = 0; i < n; i++) if (i != on) hidden.add(i);
                    }
                    animStep++;
                    break;
                case A_RANDOM:                                // a random single layer muted each tick
                    hidden.clear();
                    hidden.add((int) (Math.random() * n));
                    break;
                case A_WAVE: {                                // sliding window of visible layers
                    hidden.clear();
                    int win = Math.max(1, n / 3);
                    for (int i = 0; i < n; i++) {
                        int rel = ((i - animStep) % n + n) % n;
                        if (rel >= win) hidden.add(i);
                    }
                    animStep = (animStep + 1) % n;
                    break;
                }
                default: break;
            }
            invalidate();
        }

        void begin(int color, float wDp, float nx, float ny) {
            current = new Stroke();
            current.color = color;
            current.wPx = Math.max(1f, wDp * density);
            current.path.moveTo(nx * getWidth(), ny * getHeight());
            current.started = true;
            strokes.add(current);
            invalidate();
        }

        void extend(float nx, float ny) {
            if (current != null) {
                current.path.lineTo(nx * getWidth(), ny * getHeight());
                invalidate();
            }
        }

        // committed pen stroke now arrives via SCENE, so drop the live overlay
        void end() { strokes.clear(); current = null; invalidate(); }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (!ready) { drawDiagnostics(c, w, h); return; }   // stay on pairing screen until heartbeat
            if (frameOn) {
                // Calibration mode: hide all painted content; show only the
                // high-contrast corner markers on black, so the projected frame
                // is easy to photograph and align.
                c.drawColor(Color.BLACK);
                drawFrame(c);
            } else {
                // overall projection opacity ([ and ]); 6-arg saveLayerAlpha works on API 19
                int layer = (projAlpha < 255)
                        ? c.saveLayerAlpha(0, 0, w, h, projAlpha, Canvas.ALL_SAVE_FLAG) : -1;
                for (int i = 0; i < scene.size(); i++) {
                    if (hidden.contains(i)) continue;           // keys 1-9 / 0 hide layers
                    scene.get(i).draw(c, 0, 0, w, h, density, stroke, fillP);
                }
                for (Stroke s : strokes) {
                    stroke.setStyle(Paint.Style.STROKE);
                    stroke.setColor(s.color);
                    stroke.setStrokeWidth(s.wPx);
                    c.drawPath(s.path, stroke);
                }
                if (layer >= 0) c.restoreToCount(layer);
            }
            if (status != null && status.length() > 0) {
                c.drawText(status, 16 * density, 22 * density, statusP);
            }
        }

        /** Pairing / diagnostics screen: a readable log of the connection handshake,
         *  shown until a bidirectional heartbeat flips us to the live board. */
        private void drawDiagnostics(Canvas c, int w, int h) {
            c.drawColor(0xFF0A1020);                             // dark blue = "not live yet"
            float x = 40 * density;
            float y = 56 * density;
            c.drawText("Projection \u2014 pairing", x, y, diagTitle);
            y += 30 * density;
            c.drawText("Waiting for a confirmed heartbeat from the phone before showing artwork.",
                       x, y, diagP);
            y += 30 * density;
            if (status != null && status.length() > 0) { c.drawText(status, x, y, diagP); y += 24 * density; }
            y += 6 * density;
            for (String s : diagLog) { c.drawText(s, x, y, diagP); y += 19 * density; }
            String id = adapterId();
            if (id.length() > 0) c.drawText(id, x, h - 28 * density, diagP);
        }

        private String adapterId() {
            try {
                android.bluetooth.BluetoothAdapter a = android.bluetooth.BluetoothAdapter.getDefaultAdapter();
                if (a != null) return "This projector: \"" + a.getName() + "\"   " + a.getAddress();
            } catch (Throwable ignore) {}
            return "";
        }

        private void drawFrame(Canvas c) {
            int w = getWidth(), h = getHeight();
            float t = 3 * density;
            c.drawRect(t, t, w - t, h - t, frame);         // white full-screen border
            float cell = 22 * density;
            // 2x2 black/white checkerboards whose OUTER corner sits EXACTLY on each
            // screen corner — that vertex is the point to tap during calibration.
            checker(c, t, t, +1, +1, cell);                // 1 TL
            checker(c, w - t, t, -1, +1, cell);            // 2 TR
            checker(c, w - t, h - t, -1, -1, cell);        // 3 BR
            checker(c, t, h - t, +1, -1, cell);            // 4 BL
            float m = 2 * cell + 8 * density;              // place numbers just inboard of the markers
            c.drawText("1", t + m, t + m + 14 * density, label);
            c.drawText("2", w - t - m - 14 * density, t + m + 14 * density, label);
            c.drawText("3", w - t - m - 14 * density, h - t - m, label);
            c.drawText("4", t + m, h - t - m, label);
        }

        // 2x2 checkerboard with its outer corner at (x,y), growing inward along
        // (dx,dy). A white backing + white outline keep the two black cells
        // visible against the black screen (otherwise they'd vanish into it).
        private void checker(Canvas c, float x, float y, int dx, int dy, float cell) {
            float xo = x + dx * 2 * cell, yo = y + dy * 2 * cell;
            float l = Math.min(x, xo), tp = Math.min(y, yo), rr = Math.max(x, xo), bb = Math.max(y, yo);
            checkP.setStyle(Paint.Style.FILL);
            checkP.setColor(Color.WHITE);
            c.drawRect(l, tp, rr, bb, checkP);
            checkP.setColor(Color.BLACK);
            for (int r = 0; r < 2; r++) {
                for (int col = 0; col < 2; col++) {
                    if ((r + col) % 2 == 0) continue;      // white cells = backing (corner cell stays white)
                    float x0 = x + dx * cell * col, x1 = x0 + dx * cell;
                    float y0 = y + dy * cell * r,   y1 = y0 + dy * cell;
                    c.drawRect(Math.min(x0, x1), Math.min(y0, y1),
                               Math.max(x0, x1), Math.max(y0, y1), checkP);
                }
            }
            // white outline so black cells meeting the tile edge stay delineated
            float sw = 2 * density;
            checkP.setStyle(Paint.Style.STROKE);
            checkP.setStrokeWidth(sw);
            checkP.setColor(Color.WHITE);
            c.drawRect(l + sw / 2, tp + sw / 2, rr - sw / 2, bb - sw / 2, checkP);
        }

        // local test toggle via air-mouse / USB mouse tap
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getAction() == MotionEvent.ACTION_DOWN) { setFrame(!frameOn); return true; }
            return super.onTouchEvent(e);
        }
    }
}
