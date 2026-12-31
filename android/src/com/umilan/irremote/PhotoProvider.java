package com.umilan.irremote;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Minimal FileProvider replacement for the projection-mapping calibration photo
 * (keeps the app dependency-free). Unlike ApkProvider this one is WRITABLE, so
 * the system camera app (ACTION_IMAGE_CAPTURE + EXTRA_OUTPUT) can write the
 * captured JPEG into our external cache, which we then read back for calibration.
 */
public class PhotoProvider extends ContentProvider {

    public static final String AUTHORITY = "com.umilan.irremote.photoprovider";

    public static File photoFile(Context ctx) {
        return new File(ctx.getExternalCacheDir(), "cal-photo.jpg");
    }

    public static Uri photoUri() {
        return Uri.parse("content://" + AUTHORITY + "/cal-photo.jpg");
    }

    @Override public boolean onCreate() { return true; }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        return ParcelFileDescriptor.open(photoFile(getContext()),
                ParcelFileDescriptor.parseMode(mode == null ? "r" : mode));
    }

    @Override public String getType(Uri uri) { return "image/jpeg"; }

    @Override
    public Cursor query(Uri uri, String[] projection, String sel, String[] args, String sort) {
        File f = photoFile(getContext());
        if (projection == null) {
            projection = new String[] { OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE };
        }
        MatrixCursor c = new MatrixCursor(projection);
        Object[] row = new Object[projection.length];
        for (int i = 0; i < projection.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(projection[i])) row[i] = f.getName();
            else if (OpenableColumns.SIZE.equals(projection[i])) row[i] = f.length();
            else row[i] = null;
        }
        c.addRow(row);
        return c;
    }

    @Override public Uri insert(Uri uri, ContentValues v) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
