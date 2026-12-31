package com.umilan.irremote;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One drawable object in a projection-mapping scene, shared by the controller
 * (authoring) and the projector (rendering). Geometry is stored normalised 0..1
 * so it is resolution-independent; each side scales into its own drawing area.
 *
 * Wire form (one scene per line):
 *   SCENE|obj|obj|...     obj = type:strokeHex:fillHex|-:wDp:c0,c1,c2,...
 * The scene's list order is the z-order (later = on top).
 */
public class Shape {

    public char type;        // 'P' freehand polyline, 'R' rect, 'O' oval, 'L' line
    public int stroke;       // ARGB
    public boolean hasFill;
    public int fill;         // ARGB (used when hasFill)
    public float wDp;        // stroke width, dp (base; also the fallback width)
    public float[] pts;      // normalised 0..1; R/O/L use [x1,y1,x2,y2]
    public float[] widths;   // 'P' only, optional: per-point width in dp (pressure)

    public Shape() {}

    public Shape(char type, int stroke, boolean hasFill, int fill, float wDp, float[] pts) {
        this.type = type; this.stroke = stroke; this.hasFill = hasFill;
        this.fill = fill; this.wDp = wDp; this.pts = pts;
    }

    // ---- bounding box (normalised) ----------------------------------------

    public float minX() { float m = pts[0]; for (int i = 0; i < pts.length; i += 2) m = Math.min(m, pts[i]); return m; }
    public float maxX() { float m = pts[0]; for (int i = 0; i < pts.length; i += 2) m = Math.max(m, pts[i]); return m; }
    public float minY() { float m = pts[1]; for (int i = 1; i < pts.length; i += 2) m = Math.min(m, pts[i]); return m; }
    public float maxY() { float m = pts[1]; for (int i = 1; i < pts.length; i += 2) m = Math.max(m, pts[i]); return m; }

    public boolean contains(float x, float y, float margin) {
        return x >= minX() - margin && x <= maxX() + margin
            && y >= minY() - margin && y <= maxY() + margin;
    }

    public float[] copyPts() { return pts.clone(); }

    public Shape copy() {
        Shape s = new Shape(type, stroke, hasFill, fill, wDp, pts.clone());
        if (widths != null) s.widths = widths.clone();
        return s;
    }

    public void translateFrom(float[] src, float dx, float dy) {
        for (int i = 0; i < pts.length; i += 2) { pts[i] = src[i] + dx; pts[i + 1] = src[i + 1] + dy; }
    }

    /** Remap src points from oldBox to newBox proportionally into this.pts (for resize). */
    public void remapFrom(float[] src, float ox0, float oy0, float ox1, float oy1,
                          float nx0, float ny0, float nx1, float ny1) {
        float ow = ox1 - ox0, oh = oy1 - oy0;
        if (Math.abs(ow) < 1e-5f) ow = (ow < 0 ? -1e-5f : 1e-5f);
        if (Math.abs(oh) < 1e-5f) oh = (oh < 0 ? -1e-5f : 1e-5f);
        for (int i = 0; i < src.length; i += 2) {
            float fx = (src[i] - ox0) / ow, fy = (src[i + 1] - oy0) / oh;
            pts[i] = nx0 + fx * (nx1 - nx0);
            pts[i + 1] = ny0 + fy * (ny1 - ny0);
        }
    }

    // ---- draw -------------------------------------------------------------

    public void draw(Canvas c, float ox, float oy, float w, float h, float density, Paint sp, Paint fp) {
        boolean doStroke = wDp > 0.001f;   // width 0 = no outline (fill only, for R/O)
        sp.setStyle(Paint.Style.STROKE);
        sp.setColor(stroke);
        sp.setStrokeWidth(Math.max(1f, wDp * density));
        switch (type) {
            case 'P': {
                int np = pts.length / 2;
                if (hasFill && np >= 3) {
                    // closed freehand loop: fill the enclosed area
                    Path fillPath = new Path();
                    for (int i = 0; i + 1 < pts.length; i += 2) {
                        float x = ox + pts[i] * w, y = oy + pts[i + 1] * h;
                        if (i == 0) fillPath.moveTo(x, y); else fillPath.lineTo(x, y);
                    }
                    fillPath.close();
                    fp.setColor(fill);
                    c.drawPath(fillPath, fp);
                }
                if (!doStroke) break;
                if (widths != null && widths.length >= np && np >= 2) {
                    // variable width: stroke each segment with the mean of its endpoint widths
                    for (int i = 0; i + 3 < pts.length; i += 2) {
                        int k = i / 2;
                        float seg = (widths[k] + widths[k + 1]) * 0.5f;
                        sp.setStrokeWidth(Math.max(1f, seg * density));
                        c.drawLine(ox + pts[i] * w, oy + pts[i + 1] * h,
                                   ox + pts[i + 2] * w, oy + pts[i + 3] * h, sp);
                    }
                } else {
                    Path path = new Path();
                    for (int i = 0; i + 1 < pts.length; i += 2) {
                        float x = ox + pts[i] * w, y = oy + pts[i + 1] * h;
                        if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
                    }
                    c.drawPath(path, sp);
                }
                break;
            }
            case 'L':
                if (doStroke) c.drawLine(ox + pts[0] * w, oy + pts[1] * h, ox + pts[2] * w, oy + pts[3] * h, sp);
                break;
            case 'R': {
                float x1 = ox + Math.min(pts[0], pts[2]) * w, y1 = oy + Math.min(pts[1], pts[3]) * h;
                float x2 = ox + Math.max(pts[0], pts[2]) * w, y2 = oy + Math.max(pts[1], pts[3]) * h;
                if (hasFill) { fp.setColor(fill); c.drawRect(x1, y1, x2, y2, fp); }
                if (doStroke) c.drawRect(x1, y1, x2, y2, sp);
                break;
            }
            case 'O': {
                float x1 = ox + Math.min(pts[0], pts[2]) * w, y1 = oy + Math.min(pts[1], pts[3]) * h;
                float x2 = ox + Math.max(pts[0], pts[2]) * w, y2 = oy + Math.max(pts[1], pts[3]) * h;
                RectF r = new RectF(x1, y1, x2, y2);
                if (hasFill) { fp.setColor(fill); c.drawOval(r, fp); }
                if (doStroke) c.drawOval(r, sp);
                break;
            }
        }
    }

    // ---- serialisation ----------------------------------------------------

    public static String encodeScene(List<Shape> shapes) {
        StringBuilder sb = new StringBuilder("SCENE");
        for (Shape s : shapes) { sb.append('|'); s.encode(sb); }
        return sb.toString();
    }

    private void encode(StringBuilder sb) {
        sb.append(type).append(':')
          .append(Integer.toHexString(stroke)).append(':')
          .append(hasFill ? Integer.toHexString(fill) : "-").append(':')
          .append(f(wDp)).append(':');
        for (int i = 0; i < pts.length; i++) { if (i > 0) sb.append(','); sb.append(f(pts[i])); }
        if (type == 'P' && widths != null && widths.length > 0) {
            sb.append(':');
            for (int i = 0; i < widths.length; i++) { if (i > 0) sb.append(','); sb.append(f(widths[i])); }
        }
    }

    public static List<Shape> decodeScene(String line) {
        List<Shape> out = new ArrayList<>();
        String[] parts = line.split("\\|");
        for (int k = 1; k < parts.length; k++) {
            String[] fd = parts[k].split(":");
            if (fd.length < 5) continue;
            try {
                Shape s = new Shape();
                s.type = fd[0].charAt(0);
                s.stroke = (int) Long.parseLong(fd[1], 16);
                if ("-".equals(fd[2])) { s.hasFill = false; }
                else { s.hasFill = true; s.fill = (int) Long.parseLong(fd[2], 16); }
                s.wDp = Float.parseFloat(fd[3]);
                String[] cs = fd[4].split(",");
                float[] p = new float[cs.length];
                for (int i = 0; i < cs.length; i++) p[i] = Float.parseFloat(cs[i]);
                s.pts = p;
                if (s.type == 'P' && fd.length >= 6) {
                    String[] ws = fd[5].split(",");
                    float[] wv = new float[ws.length];
                    for (int i = 0; i < ws.length; i++) wv[i] = Float.parseFloat(ws[i]);
                    s.widths = wv;
                }
                if (p.length >= 2) out.add(s);
            } catch (Exception ignore) {}
        }
        return out;
    }

    private static String f(float v) { return String.format(Locale.US, "%.4f", v); }
}
