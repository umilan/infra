package com.umilan.irremote;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Bundle;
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
        board.setStatus("Waiting for phone\u2026  (pair + connect from the controller)");
        link = BtLink.serve(this);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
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
        board.setStatus("Connected: " + remoteName);
        link.send("HELLO " + board.getWidth() + " " + board.getHeight());
    }

    @Override public void onClosed(String reason) {
        board.setStatus("Disconnected (" + reason + ")");
        link = null;
        // auto-restart so the phone can reconnect without leaving this screen
        if (resumed) board.postDelayed(new Runnable() {
            @Override public void run() { if (resumed && link == null) startServer(); }
        }, 800);
    }

    @Override public void onLine(String line) {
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
        private final ArrayList<Stroke> strokes = new ArrayList<>();
        private Stroke current;
        private boolean frameOn;
        private String status = "";
        private final float density;

        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint frame = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint statusP = new Paint(Paint.ANTI_ALIAS_FLAG);

        // corner colours foreshadow M2.5 auto-detect: TL red, TR green, BR blue, BL yellow
        private final int[] cornerColors = {0xFFFF1744, 0xFF00E676, 0xFF2979FF, 0xFFFFEA00};

        Board(Context c) {
            super(c);
            density = c.getResources().getDisplayMetrics().density;
            setBackgroundColor(Color.BLACK);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            frame.setStyle(Paint.Style.STROKE);
            frame.setColor(Color.WHITE);
            frame.setStrokeWidth(3 * density);
            label.setColor(Color.WHITE);
            label.setTextSize(22 * density);
            label.setFakeBoldText(true);
            statusP.setColor(0xCCFFFFFF);
            statusP.setTextSize(13 * density);
        }

        void setStatus(String s) { status = s; invalidate(); }
        void setFrame(boolean on) { frameOn = on; invalidate(); }

        void clear() { strokes.clear(); current = null; invalidate(); }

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

        void end() { current = null; }

        @Override protected void onDraw(Canvas c) {
            for (Stroke s : strokes) {
                stroke.setColor(s.color);
                stroke.setStrokeWidth(s.wPx);
                c.drawPath(s.path, stroke);
            }
            if (frameOn) drawFrame(c);
            if (status != null && status.length() > 0) {
                c.drawText(status, 16 * density, 22 * density, statusP);
            }
        }

        private void drawFrame(Canvas c) {
            int w = getWidth(), h = getHeight();
            float in = 2 * density;
            c.drawRect(in, in, w - in, h - in, frame);
            float r = 16 * density, m = 26 * density;
            float[][] p = {{m, m}, {w - m, m}, {w - m, h - m}, {m, h - m}};
            for (int i = 0; i < 4; i++) {
                dot.setColor(cornerColors[i]);
                c.drawCircle(p[i][0], p[i][1], r, dot);
                c.drawText(String.valueOf(i + 1), p[i][0] - 6 * density, p[i][1] + 8 * density, label);
            }
        }

        // local test toggle via air-mouse / USB mouse tap
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getAction() == MotionEvent.ACTION_DOWN) { setFrame(!frameOn); return true; }
            return super.onTouchEvent(e);
        }
    }
}
