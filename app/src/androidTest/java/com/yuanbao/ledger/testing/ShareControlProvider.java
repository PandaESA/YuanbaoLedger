package com.yuanbao.ledger.testing;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import java.io.InputStream;
import java.security.MessageDigest;
import org.json.JSONObject;

/** Test-only observation endpoint. Probes always run as the receiving app's UID. */
public final class ShareControlProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }
    public static JSONObject probe(Context context, Uri uri) throws Exception {
        JSONObject result = new JSONObject();
        result.put("uid", android.os.Process.myUid());
        result.put("pid", android.os.Process.myPid());
        result.put("uri", uri.toString());
        result.put("readGranted", context.checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED);
        result.put("writeGranted", context.checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED);
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[16384]; int count; long size = 0;
            while ((count = input.read(buffer)) != -1) { digest.update(buffer, 0, count); size += count; }
            StringBuilder hash = new StringBuilder();
            for (byte value : digest.digest()) hash.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
            result.put("readable", true); result.put("bytes", size); result.put("sha256", hash.toString());
        } catch (SecurityException denied) { result.put("readable", false); }
        if (result.optBoolean("readable")) {
            try (InputStream input = context.getContentResolver().openInputStream(uri)) {
                BitmapFactory.Options bounds = new BitmapFactory.Options(); bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeStream(input, null, bounds);
                result.put("width", bounds.outWidth); result.put("height", bounds.outHeight);
            }
        }
        // rw does not truncate or modify the file even if a broken grant permits opening.
        try (ParcelFileDescriptor descriptor = context.getContentResolver().openFileDescriptor(uri, "rw")) {
            result.put("writeDenied", false);
        } catch (SecurityException denied) { result.put("writeDenied", true); }
        return result;
    }
    @Override public Bundle call(String method, String arg, Bundle extras) {
        long identity = Binder.clearCallingIdentity();
        try {
            JSONObject result;
            if (method.equals("reset")) {
                getContext().getSharedPreferences("share-audit", 0).edit().clear().commit();
                result = new JSONObject();
            } else if (method.equals("probe")) result = probe(getContext(), Uri.parse(arg));
            else result = new JSONObject(getContext().getSharedPreferences("share-audit", 0).getString("result", "{}"));
            Bundle bundle = new Bundle(); bundle.putString("json", result.toString()); return bundle;
        } catch (Exception error) { throw new IllegalStateException(error); }
        finally { Binder.restoreCallingIdentity(identity); }
    }
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        MatrixCursor result = new MatrixCursor(new String[]{"json"});
        result.addRow(new Object[]{call("state", null, null).getString("json")}); return result;
    }
    @Override public String getType(Uri uri) { return "application/json"; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
}
