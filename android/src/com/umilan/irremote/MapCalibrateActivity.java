package com.umilan.irremote;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.media.ExifInterface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;

/**
 * M2 calibration: show the reference photo, let the user drag 4 handles onto the
 * projected frame's corners (coloured to match the projector's corner brackets:
 * 1 red TL, 2 green TR, 3 blue BR, 4 yellow BL). A zoom loupe shows the pixels
 * under the active handle so placement is precise even on an angled photo.
 *
 * Returns the 4 corners normalised to the photo (float[8], TL,TR,BR,BL) plus the
 * photo path; the controller uses them to perspective-rectify the draw pad.
 */
public class MapCalibrateActivity extends Activity {

    public static final String EXTRA_PHOTO = "photo";
    public static final String EXTRA_CORNERS = "corners";

    static final int[] CORNER_COLORS = {0xFFFF1744, 0xFF00E676, 0xFF2979FF, 0xFFFFEA00};

    private CornerView cornerView;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String path = getIntent().getStringExtra(EXTRA_PHOTO);
        Bitmap bmp = loadScaled(path, 1600);
        if (bmp == null) {
            Toast.makeText(this, "Couldn't load the photo.", Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF000000);

        TextView hint = new TextView(this);
        hint.setText("Drag each coloured handle onto its projected corner: "
                + "1 red = top-left, 2 green = top-right, 3 blue = bottom-right, 4 yellow = bottom-left.");
        hint.setTextColor(0xFFECECEC);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        int p = dp(8);
        hint.setPadding(p, p, p, p);
        root.addView(hint);

        cornerView = new CornerView(this, bmp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(cornerView, lp);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(p, p, p, p);
        Button retake = barBtn("Retake", new View.OnClickListener() {
            @Override public void onClick(View v) { setResult(RESULT_CANCELED); finish(); }
        });
        Button done = barBtn("Use this calibration", new View.OnClickListener() {
            @Override public void onClick(View v) { accept(); }
        });
        bar.addView(retake);
        bar.addView(done);
        root.addView(bar);

        setContentView(root);
    }

    private void accept() {
        float[] corners = cornerView.normalizedCorners();
        Intent out = new Intent();
        out.putExtra(EXTRA_PHOTO, getIntent().getStringExtra(EXTRA_PHOTO));
        out.putExtra(EXTRA_CORNERS, corners);
        setResult(RESULT_OK, out);
        finish();
    }

    // ---- the corner-placement surface -------------------------------------

    private static class CornerView extends View {
        private final Bitmap bmp;
        private final float density;
        private final RectF fit = new RectF();        // where the bitmap is drawn
        private final float[] cx = new float[4];       // handle positions, in VIEW px
        private final float[] cy = new float[4];
        private int active = -1;
        private boolean placed;

        private final Paint img = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint handle = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint loupeRing = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cross = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint num = new Paint(Paint.ANTI_ALIAS_FLAG);
        private BitmapShader shader;
        private final Matrix shaderM = new Matrix();
        private final Paint loupeFill = new Paint(Paint.ANTI_ALIAS_FLAG);

        CornerView(Context c, Bitmap b) {
            super(c);
            bmp = b;
            density = c.getResources().getDisplayMetrics().density;
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(2 * density);
            line.setColor(0xFFFFFFFF);
            handle.setStyle(Paint.Style.STROKE);
            handle.setStrokeWidth(3 * density);
            loupeRing.setStyle(Paint.Style.STROKE);
            loupeRing.setStrokeWidth(3 * density);
            loupeRing.setColor(0xFFFFFFFF);
            cross.setStrokeWidth(1.5f * density);
            num.setColor(Color.WHITE);
            num.setTextSize(16 * density);
            num.setFakeBoldText(true);
            shader = new BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            loupeFill.setShader(shader);
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            float bw = bmp.getWidth(), bh = bmp.getHeight();
            float s = Math.min(w / bw, h / bh);
            float dw = bw * s, dh = bh * s;
            float left = (w - dw) / 2f, top = (h - dh) / 2f;
            fit.set(left, top, left + dw, top + dh);
            if (!placed) {
                // start the handles a little inside each corner of the photo
                float ix = fit.width() * 0.12f, iy = fit.height() * 0.12f;
                cx[0] = fit.left + ix;  cy[0] = fit.top + iy;
                cx[1] = fit.right - ix; cy[1] = fit.top + iy;
                cx[2] = fit.right - ix; cy[2] = fit.bottom - iy;
                cx[3] = fit.left + ix;  cy[3] = fit.bottom - iy;
                placed = true;
            }
        }

        @Override protected void onDraw(Canvas c) {
            c.drawColor(0xFF000000);
            c.drawBitmap(bmp, null, fit, img);
            // quad outline
            for (int i = 0; i < 4; i++) {
                int j = (i + 1) % 4;
                line.setColor(0xCCFFFFFF);
                c.drawLine(cx[i], cy[i], cx[j], cy[j], line);
            }
            // handles
            float r = 16 * density;
            for (int i = 0; i < 4; i++) {
                handle.setColor(CORNER_COLORS[i]);
                c.drawCircle(cx[i], cy[i], r, handle);
                cross.setColor(CORNER_COLORS[i]);
                c.drawLine(cx[i] - r, cy[i], cx[i] + r, cy[i], cross);
                c.drawLine(cx[i], cy[i] - r, cx[i], cy[i] + r, cross);
                c.drawText(String.valueOf(i + 1), cx[i] + r + 2 * density, cy[i] - r, num);
            }
            if (active >= 0) drawLoupe(c, active);
        }

        private void drawLoupe(Canvas c, int i) {
            float R = 56 * density;              // loupe radius
            float zoom = 3.0f;
            float lx = R + 12 * density;         // loupe sits top-left, or top-right if handle is there
            float ly = R + 12 * density;
            if (cx[i] < getWidth() * 0.5f) lx = getWidth() - R - 12 * density;
            // map so the pixel under the handle lands at the loupe centre, magnified
            shaderM.reset();
            // view px -> bitmap px
            float s = bmp.getWidth() / fit.width();
            shaderM.postTranslate(-fit.left, -fit.top);
            shaderM.postScale(s, s);
            // bitmap px -> loupe (centre on handle, zoom)
            float bxh = (cx[i] - fit.left) * s;
            float byh = (cy[i] - fit.top) * s;
            Matrix m2 = new Matrix();
            m2.postTranslate(-bxh, -byh);
            m2.postScale(zoom, zoom);
            m2.postTranslate(lx, ly);
            shaderM.postConcat(m2);
            shader.setLocalMatrix(shaderM);
            c.drawCircle(lx, ly, R, loupeFill);
            c.drawCircle(lx, ly, R, loupeRing);
            // crosshair at loupe centre in the handle's colour
            cross.setColor(CORNER_COLORS[i]);
            c.drawLine(lx - R, ly, lx + R, ly, cross);
            c.drawLine(lx, ly - R, lx, ly + R, cross);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            float x = e.getX(), y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    active = nearest(x, y);
                    moveActive(x, y);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    moveActive(x, y);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    active = -1;
                    invalidate();
                    return true;
            }
            return super.onTouchEvent(e);
        }

        private int nearest(float x, float y) {
            int best = 0; float bd = Float.MAX_VALUE;
            for (int i = 0; i < 4; i++) {
                float d = (x - cx[i]) * (x - cx[i]) + (y - cy[i]) * (y - cy[i]);
                if (d < bd) { bd = d; best = i; }
            }
            return best;
        }

        private void moveActive(float x, float y) {
            if (active < 0) return;
            cx[active] = clamp(x, fit.left, fit.right);
            cy[active] = clamp(y, fit.top, fit.bottom);
            invalidate();
        }

        private static float clamp(float v, float lo, float hi) {
            return v < lo ? lo : (v > hi ? hi : v);
        }

        /** Corners normalised to the photo (0..1), order TL,TR,BR,BL. */
        float[] normalizedCorners() {
            float[] out = new float[8];
            for (int i = 0; i < 4; i++) {
                out[i * 2]     = (cx[i] - fit.left) / fit.width();
                out[i * 2 + 1] = (cy[i] - fit.top) / fit.height();
            }
            return out;
        }
    }

    // ---- bitmap loading (downscaled + EXIF-rotated) -----------------------

    static Bitmap loadScaled(String path, int maxDim) {
        if (path == null) return null;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, o);
            int sample = 1;
            int big = Math.max(o.outWidth, o.outHeight);
            while (big / sample > maxDim) sample *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;
            Bitmap bm = BitmapFactory.decodeFile(path, o);
            if (bm == null) return null;
            return applyExif(bm, path);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Bitmap applyExif(Bitmap bm, String path) {
        try {
            ExifInterface ex = new ExifInterface(path);
            int or = ex.getAttributeInt(ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL);
            int deg = 0;
            if (or == ExifInterface.ORIENTATION_ROTATE_90) deg = 90;
            else if (or == ExifInterface.ORIENTATION_ROTATE_180) deg = 180;
            else if (or == ExifInterface.ORIENTATION_ROTATE_270) deg = 270;
            if (deg != 0) {
                Matrix m = new Matrix();
                m.postRotate(deg);
                Bitmap r = Bitmap.createBitmap(bm, 0, 0, bm.getWidth(), bm.getHeight(), m, true);
                if (r != bm) bm.recycle();
                return r;
            }
        } catch (IOException ignore) {}
        return bm;
    }

    private Button barBtn(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setGravity(Gravity.CENTER);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(4), 0, dp(4), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
