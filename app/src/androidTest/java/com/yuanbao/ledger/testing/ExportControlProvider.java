package com.yuanbao.ledger.testing;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import java.nio.file.Files;
import java.util.Base64;

/** Only test fixtures are accessible. Never packaged in the application's APK. */
public final class ExportControlProvider extends ContentProvider {
    @Override public boolean onCreate(){BlockingDocumentsProvider.init(getContext());return true;}
    @Override public Bundle call(String method,String arg,Bundle extras){
        try {
            Bundle result=new Bundle();
            if(method.equals("reset")) BlockingDocumentsProvider.reset();
            else if(method.equals("arm")) BlockingDocumentsProvider.nextMode=arg;
            else if(method.equals("create")) {
                BlockingDocumentsProvider.Doc d=BlockingDocumentsProvider.create(extras.getString("name","test.csv"),extras.getString("mime","text/csv"),arg);
                BlockingDocumentsProvider.grant(d);result.putString("uri",BlockingDocumentsProvider.uri(d).toString());result.putString("id",d.id);
            } else if (method.equals("csvSource")) {
                BlockingDocumentsProvider.Doc doc = BlockingDocumentsProvider.create(
                        extras.getString("name", "external.csv"), "text/csv", "normal");
                Files.write(doc.file.toPath(), Base64.getDecoder().decode(extras.getString("base64")));
                result.putString("id", doc.id);
            } else if (method.equals("revokeRead")) {
                revokeFixturePermission(arg, result, true);
            } else if (method.equals("revoke")) {
                revokeFixturePermission(arg, result, false);
            } else if(method.equals("release")) for(BlockingDocumentsProvider.Doc d:BlockingDocumentsProvider.DOCS.values()) if(arg==null || d.id.equals(arg)){ d.abort=extras!=null && extras.getBoolean("abort");d.gate.open(); }
            result.putString("json",BlockingDocumentsProvider.state().toString());return result;
        }catch(Exception e){throw new IllegalStateException(e);}
    }
    private void revokeFixturePermission(String id, Bundle result, boolean readOnly) throws PackageManager.NameNotFoundException {
        BlockingDocumentsProvider.Doc doc = BlockingDocumentsProvider.DOCS.get(id);
        if (doc == null) throw new IllegalArgumentException("Unknown fixture document");
        Uri uri = BlockingDocumentsProvider.uri(doc);
        int read = Intent.FLAG_GRANT_READ_URI_PERMISSION;
        int write = Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        int mode = readOnly ? read : write;
        String key = readOnly ? "readGranted" : "writeGranted";
        long caller = Binder.clearCallingIdentity();
        try {
            int appUid = getContext().getPackageManager().getApplicationInfo("com.yuanbao.ledger", 0).uid;
            boolean before = getContext().checkUriPermission(uri, -1, appUid, mode) == PackageManager.PERMISSION_GRANTED;
            getContext().revokeUriPermission(uri, readOnly ? read : read | write);
            boolean after = getContext().checkUriPermission(uri, -1, appUid, mode) == PackageManager.PERMISSION_GRANTED;
            result.putBoolean(key + "Before", before);
            result.putBoolean(key + "After", after);
        } finally {
            Binder.restoreCallingIdentity(caller);
        }
    }
    @Override public Cursor query(Uri uri,String[] projection,String selection,String[] args,String sort){
        try{MatrixCursor r=new MatrixCursor(new String[]{"json"});r.addRow(new Object[]{BlockingDocumentsProvider.state().toString()});return r;}catch(Exception e){throw new IllegalStateException(e);}
    }
    @Override public String getType(Uri uri){return "application/json";}
    @Override public Uri insert(Uri uri,ContentValues values){throw new UnsupportedOperationException();}
    @Override public int update(Uri uri,ContentValues values,String selection,String[] args){throw new UnsupportedOperationException();}
    @Override public int delete(Uri uri,String selection,String[] args){throw new UnsupportedOperationException();}
}
