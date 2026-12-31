package com.umilan.irremote;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * Tiny renderer for <a href="https://lucide.dev/icons/">Lucide</a> icons in a
 * resource-free Android build. Each icon is the raw SVG path data from Lucide
 * (24x24 viewBox, 2px round stroke). A minimal path parser turns the "d"
 * strings into {@link Path}s and {@link IconDrawable} strokes them in Lucide's
 * style, scaled to fit the button.
 *
 * Supported path commands: M m L l H h V v C c S s A a Z z (no Q/T/exponents —
 * none of the bundled icons use them). Elliptical arcs assume x-axis-rotation 0,
 * which holds for every bundled icon.
 */
final class Lucide {
    private Lucide() {}

    // ---- icon data (verbatim Lucide path "d" strings) ---------------------
    // tools
    static final String[] POINTER = { "M4.037 4.688a.495.495 0 0 1 .651-.651l16 6.5a.5.5 0 0 1-.063.947l-6.124 1.58a2 2 0 0 0-1.438 1.435l-1.579 6.126a.5.5 0 0 1-.947.063z" };
    static final String[] PENCIL  = { "M21.174 6.812a1 1 0 0 0-3.986-3.987L3.842 16.174a2 2 0 0 0-.5.83l-1.321 4.352a.5.5 0 0 0 .623.622l4.353-1.32a2 2 0 0 0 .83-.497z", "m15 5 4 4" };
    static final String[] SLASH   = { "M22 2 2 22" };
    static final String[] SQUARE  = { "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z" };
    static final String[] CIRCLE  = { "M12 2a10 10 0 1 0 0 20 10 10 0 1 0 0-20z" };
    static final String[] ERASER  = { "m7 21-4.3-4.3c-1-1-1-2.5 0-3.4l9.6-9.6c1-1 2.5-1 3.4 0l5.6 5.6c1 1 1 2.5 0 3.4L13 21", "M22 21H7", "m5 11 9 9" };
    // actions
    static final String[] UNDO       = { "M3 7v6h6", "M21 17a9 9 0 0 0-9-9 9 9 0 0 0-6 2.3L3 13" };
    static final String[] REDO       = { "M21 7v6h-6", "M3 17a9 9 0 0 1 9-9 9 9 0 0 1 6 2.3L21 13" };
    static final String[] TRASH      = { "M3 6h18", "M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6", "M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2", "M10 11v6", "M14 11v6" };
    static final String[] X          = { "M18 6 6 18", "M6 6l12 12" };
    static final String[] ARROW_UP   = { "M5 3h14", "m18 13-6-6-6 6", "M12 7v14" };
    static final String[] ARROW_DOWN = { "M12 17V3", "m6 11 6 6 6-6", "M19 21H5" };
    // top bar
    static final String[] FRAME      = { "M22 3H2v18h20V3z", "M2 9h20", "M2 15h20", "M8 3v18", "M16 3v18" };
    static final String[] MINIMIZE   = { "M8 3v3a2 2 0 0 1-2 2H3", "M21 8h-3a2 2 0 0 1-2-2V3", "M3 16h3a2 2 0 0 1 2 2v3", "M16 21v-3a2 2 0 0 1 2-2h3" };
    static final String[] FULLSCREEN = { "M3 7V5a2 2 0 0 1 2-2h2", "M17 3h2a2 2 0 0 1 2 2v2", "M21 17v2a2 2 0 0 1-2 2h-2", "M7 21H5a2 2 0 0 1-2-2v-2" };
    static final String[] CAMERA   = { "M14.5 4h-5L7 7H4a2 2 0 0 0-2 2v9a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2V9a2 2 0 0 0-2-2h-3l-2.5-3z", "M12 17a4 4 0 1 0 0-8 4 4 0 0 0 0 8z" };
    static final String[] GLOBE    = { "M12 2a10 10 0 1 0 0 20 10 10 0 1 0 0-20z", "M2 12h20", "M12 2a15.3 15.3 0 0 1 4 10 15.3 15.3 0 0 1-4 10 15.3 15.3 0 0 1-4-10 15.3 15.3 0 0 1 4-10z" };
    static final String[] LINK     = { "M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71", "M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71" };
    static final String[] SETTINGS = { "M12.22 2h-.44a2 2 0 0 0-2 2v.18a2 2 0 0 1-1 1.73l-.43.25a2 2 0 0 1-2 0l-.15-.08a2 2 0 0 0-2.73.73l-.22.38a2 2 0 0 0 .73 2.73l.15.1a2 2 0 0 1 1 1.72v.51a2 2 0 0 1-1 1.74l-.15.09a2 2 0 0 0-.73 2.73l.22.38a2 2 0 0 0 2.73.73l.15-.08a2 2 0 0 1 2 0l.43.25a2 2 0 0 1 1 1.73V20a2 2 0 0 0 2 2h.44a2 2 0 0 0 2-2v-.18a2 2 0 0 1 1-1.73l.43-.25a2 2 0 0 1 2 0l.15.08a2 2 0 0 0 2.73-.73l.22-.39a2 2 0 0 0-.73-2.73l-.15-.08a2 2 0 0 1-1-1.74v-.5a2 2 0 0 1 1-1.74l.15-.09a2 2 0 0 0 .73-2.73l-.22-.38a2 2 0 0 0-2.73-.73l-.15.08a2 2 0 0 1-2 0l-.43-.25a2 2 0 0 1-1-1.73V4a2 2 0 0 0-2-2z", "M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6z" };
    static final String[] REFRESH  = { "M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8", "M21 3v5h-5", "M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16", "M8 16H3v5" };
    static final String[] PLUS     = { "M5 12h14", "M12 5v14" };
    static final String[] MINUS    = { "M5 12h14" };
    static final String[] MENU     = { "M4 6h16", "M4 12h16", "M4 18h16" };

    // ---- drawable ---------------------------------------------------------

    static final class IconDrawable extends Drawable {
        private final Path[] paths;
        private final Paint paint;
        private final int size;
        private final Matrix m = new Matrix();

        IconDrawable(float px, int color, String[] d) {
            size = Math.round(px);
            paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.6f * px / 24f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor(color);
            paths = new Path[d.length];
            for (int i = 0; i < d.length; i++) paths[i] = parse(d[i]);
        }

        @Override public int getIntrinsicWidth()  { return size; }
        @Override public int getIntrinsicHeight() { return size; }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float s = Math.min(b.width(), b.height()) / 24f;
            m.reset();
            m.postScale(s, s);
            m.postTranslate(b.left + (b.width() - 24 * s) / 2f, b.top + (b.height() - 24 * s) / 2f);
            int sc = c.save();
            c.concat(m);
            for (Path p : paths) c.drawPath(p, paint);
            c.restoreToCount(sc);
        }

        @Override public void setAlpha(int a) { paint.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    // ---- SVG path parser --------------------------------------------------

    static Path parse(String d) {
        Path path = new Path();
        int[] pos = { 0 };
        int n = d.length();
        char cmd = 0;
        float curX = 0, curY = 0, startX = 0, startY = 0, ctrlX = 0, ctrlY = 0;
        char prevCmd = 0;
        while (pos[0] < n) {
            skipSep(d, pos);
            if (pos[0] >= n) break;
            char ch = d.charAt(pos[0]);
            if (isCmd(ch)) { cmd = ch; pos[0]++; }
            // else: implicit repeat of previous command (M->L, m->l)

            switch (cmd) {
                case 'M': curX = num(d, pos); curY = num(d, pos); path.moveTo(curX, curY);
                          startX = curX; startY = curY; cmd = 'L'; break;
                case 'm': curX += num(d, pos); curY += num(d, pos); path.moveTo(curX, curY);
                          startX = curX; startY = curY; cmd = 'l'; break;
                case 'L': curX = num(d, pos); curY = num(d, pos); path.lineTo(curX, curY); break;
                case 'l': curX += num(d, pos); curY += num(d, pos); path.lineTo(curX, curY); break;
                case 'H': curX = num(d, pos); path.lineTo(curX, curY); break;
                case 'h': curX += num(d, pos); path.lineTo(curX, curY); break;
                case 'V': curY = num(d, pos); path.lineTo(curX, curY); break;
                case 'v': curY += num(d, pos); path.lineTo(curX, curY); break;
                case 'C': {
                    float x1 = num(d, pos), y1 = num(d, pos), x2 = num(d, pos), y2 = num(d, pos),
                          x = num(d, pos), y = num(d, pos);
                    path.cubicTo(x1, y1, x2, y2, x, y); ctrlX = x2; ctrlY = y2; curX = x; curY = y; break;
                }
                case 'c': {
                    float x1 = curX + num(d, pos), y1 = curY + num(d, pos),
                          x2 = curX + num(d, pos), y2 = curY + num(d, pos),
                          x = curX + num(d, pos), y = curY + num(d, pos);
                    path.cubicTo(x1, y1, x2, y2, x, y); ctrlX = x2; ctrlY = y2; curX = x; curY = y; break;
                }
                case 'S': {
                    float rx = reflect(curX, ctrlX, prevCmd), ry = reflect(curY, ctrlY, prevCmd);
                    float x2 = num(d, pos), y2 = num(d, pos), x = num(d, pos), y = num(d, pos);
                    path.cubicTo(rx, ry, x2, y2, x, y); ctrlX = x2; ctrlY = y2; curX = x; curY = y; break;
                }
                case 's': {
                    float rx = reflect(curX, ctrlX, prevCmd), ry = reflect(curY, ctrlY, prevCmd);
                    float x2 = curX + num(d, pos), y2 = curY + num(d, pos),
                          x = curX + num(d, pos), y = curY + num(d, pos);
                    path.cubicTo(rx, ry, x2, y2, x, y); ctrlX = x2; ctrlY = y2; curX = x; curY = y; break;
                }
                case 'A': case 'a': {
                    float rx = num(d, pos), ry = num(d, pos), rot = num(d, pos);
                    int fa = (int) num(d, pos), fs = (int) num(d, pos);
                    float ex = num(d, pos), ey = num(d, pos);
                    if (cmd == 'a') { ex += curX; ey += curY; }
                    arc(path, curX, curY, rx, ry, rot, fa, fs, ex, ey);
                    curX = ex; curY = ey; break;
                }
                case 'Z': case 'z': path.close(); curX = startX; curY = startY; break;
                default: pos[0]++; // unknown — skip a char to avoid a loop
            }
            prevCmd = cmd;
            if (cmd == 'Z' || cmd == 'z') cmd = 0;
        }
        return path;
    }

    private static float reflect(float cur, float ctrl, char prev) {
        char p = Character.toUpperCase(prev);
        return (p == 'C' || p == 'S') ? 2 * cur - ctrl : cur;
    }

    private static void arc(Path path, float x1, float y1, float rx, float ry,
                            float rotDeg, int fa, int fs, float x2, float y2) {
        if (rx == 0 || ry == 0) { path.lineTo(x2, y2); return; }
        rx = Math.abs(rx); ry = Math.abs(ry);
        double phi = Math.toRadians(rotDeg % 360.0);
        double cosP = Math.cos(phi), sinP = Math.sin(phi);
        double dx = (x1 - x2) / 2.0, dy = (y1 - y2) / 2.0;
        double x1p =  cosP * dx + sinP * dy;
        double y1p = -sinP * dx + cosP * dy;
        double rxs = rx * rx, rys = ry * ry, x1ps = x1p * x1p, y1ps = y1p * y1p;
        double lam = x1ps / rxs + y1ps / rys;
        if (lam > 1) { double s = Math.sqrt(lam); rx *= s; ry *= s; rxs = rx * rx; rys = ry * ry; }
        double sign = (fa != fs) ? 1 : -1;
        double numr = rxs * rys - rxs * y1ps - rys * x1ps;
        if (numr < 0) numr = 0;
        double co = sign * Math.sqrt(numr / (rxs * y1ps + rys * x1ps));
        double cxp = co * (rx * y1p / ry);
        double cyp = co * (-ry * x1p / rx);
        double cx = cosP * cxp - sinP * cyp + (x1 + x2) / 2.0;
        double cy = sinP * cxp + cosP * cyp + (y1 + y2) / 2.0;
        double ux = (x1p - cxp) / rx, uy = (y1p - cyp) / ry;
        double vx = (-x1p - cxp) / rx, vy = (-y1p - cyp) / ry;
        double theta1 = Math.toDegrees(Math.atan2(uy, ux));
        double dtheta = Math.toDegrees(Math.atan2(ux * vy - uy * vx, ux * vx + uy * vy));
        if (fs == 0 && dtheta > 0) dtheta -= 360;
        if (fs == 1 && dtheta < 0) dtheta += 360;
        RectF oval = new RectF((float) (cx - rx), (float) (cy - ry), (float) (cx + rx), (float) (cy + ry));
        path.arcTo(oval, (float) theta1, (float) dtheta);
    }

    private static boolean isCmd(char c) { return "MmLlHhVvCcSsAaZzQqTt".indexOf(c) >= 0; }

    private static void skipSep(String s, int[] pos) {
        int i = pos[0], n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            if (c == ' ' || c == ',' || c == '\t' || c == '\n' || c == '\r') i++;
            else break;
        }
        pos[0] = i;
    }

    /** Read one SVG number, honouring run-ons like ".5.5" and "-.5". */
    private static float num(String s, int[] pos) {
        skipSep(s, pos);
        int i = pos[0], n = s.length(), start = i;
        if (i < n && (s.charAt(i) == '-' || s.charAt(i) == '+')) i++;
        boolean dot = false;
        while (i < n) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') i++;
            else if (c == '.' && !dot) { dot = true; i++; }
            else break;
        }
        pos[0] = i;
        if (i == start) { pos[0] = i + 1; return 0; } // defensive
        return Float.parseFloat(s.substring(start, i));
    }
}
