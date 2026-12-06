package com.yuanbao.ledger.testing;

import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.ConditionVariable;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.os.ProxyFileDescriptorCallback;
import android.os.storage.StorageManager;
import android.provider.DocumentsContract;
import android.provider.DocumentsProvider;
import android.system.ErrnoException;
import android.system.OsConstants;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONArray;
import org.json.JSONObject;

/** Framework/Java only: this class runs in the test APK's independent process. */
public final class BlockingDocumentsProvider extends DocumentsProvider {
    public static final String AUTHORITY = "com.yuanbao.ledger.test.export-documents";
    static final String ROOT = "root";
    static final ConcurrentHashMap<String, Doc> DOCS = new ConcurrentHashMap<>();
    static volatile String nextMode = "normal";
    static Context app;
    static final class Doc {
        final String id = "doc-" + UUID.randomUUID();
        final String name, mime, mode;
        final File file;
        final ConditionVariable gate = new ConditionVariable(false);
        final AtomicBoolean firstWrite = new AtomicBoolean(false);
        final AtomicInteger opens = new AtomicInteger(), active = new AtomicInteger(), releases = new AtomicInteger(), writes = new AtomicInteger();
        volatile boolean blocked, abort, deleted;
        Doc(String name, String mime, String mode) {
            this.name = name; this.mime = mime; this.mode = mode;
            File directory = new File(app.getFilesDir(), "export-fixtures");
            if (!directory.isDirectory() && !directory.mkdirs()) throw new IllegalStateException("Cannot create fixture directory");
            file = new File(directory, id);
        }
    }
    static synchronized void init(Context context) { app = context.getApplicationContext(); }
    static synchronized Doc create(String name, String mime, String mode) throws IOException {
        Doc doc = new Doc(name, mime, mode);
        if (!doc.file.createNewFile()) throw new IOException("Fixture already exists");
        DOCS.put(doc.id, doc);
        return doc;
    }
    static Uri uri(Doc doc) { return DocumentsContract.buildDocumentUri(AUTHORITY, doc.id); }
    static void grant(Doc doc) { app.grantUriPermission("com.yuanbao.ledger", uri(doc), Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION); }
    static JSONObject state() throws Exception {
        JSONArray records = new JSONArray();
        for (Doc d : DOCS.values()) {
            records.put(new JSONObject().put("id", d.id).put("name", d.name).put("mode", d.mode)
                .put("uri", uri(d).toString()).put("size", d.file.length()).put("exists", d.file.exists())
                .put("deleted", d.deleted).put("blocked", d.blocked).put("opens", d.opens.get())
                .put("active", d.active.get()).put("releases", d.releases.get()).put("writes", d.writes.get())
                .put("sha256", d.file.exists() ? hash(d.file) : ""));
        }
        return new JSONObject().put("documents", records);
    }
    private static String hash(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (FileInputStream input = new FileInputStream(file)) { byte[] buffer = new byte[8192]; int count; while ((count=input.read(buffer))!=-1) digest.update(buffer,0,count); }
        StringBuilder result = new StringBuilder(); for (byte value : digest.digest()) result.append(String.format(java.util.Locale.ROOT,"%02x",value & 255)); return result.toString();
    }
    static void reset() {
        for (Doc d : DOCS.values()) { d.abort=true; d.gate.open(); d.file.delete(); app.revokeUriPermission(uri(d), Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION); }
        DOCS.clear(); nextMode="normal";
    }
    private Doc doc(String id) throws FileNotFoundException {
        Doc d=DOCS.get(id); if(d==null || d.deleted) throw new FileNotFoundException(id); return d;
    }
    @Override public boolean onCreate() { init(getContext()); return true; }
    @Override public Cursor queryRoots(String[] projection) {
        String[] columns=projection!=null?projection:new String[]{DocumentsContract.Root.COLUMN_ROOT_ID, DocumentsContract.Root.COLUMN_DOCUMENT_ID, DocumentsContract.Root.COLUMN_TITLE, DocumentsContract.Root.COLUMN_FLAGS, DocumentsContract.Root.COLUMN_MIME_TYPES};
        MatrixCursor result=new MatrixCursor(columns);
        MatrixCursor.RowBuilder row=result.newRow();
        for(String column:columns) {
            Object value=null;
            if(column.equals(DocumentsContract.Root.COLUMN_ROOT_ID)||column.equals(DocumentsContract.Root.COLUMN_DOCUMENT_ID)) value=ROOT;
            else if(column.equals(DocumentsContract.Root.COLUMN_TITLE)) value="Ledger test exports";
            else if(column.equals(DocumentsContract.Root.COLUMN_FLAGS)) value=DocumentsContract.Root.FLAG_SUPPORTS_CREATE|DocumentsContract.Root.FLAG_SUPPORTS_IS_CHILD;
            else if(column.equals(DocumentsContract.Root.COLUMN_MIME_TYPES)) value="image/png\ntext/csv";
            row.add(column,value);
        }
        return result;
    }
    private void add(MatrixCursor result, String id) throws FileNotFoundException {
        Doc d=ROOT.equals(id)?null:doc(id);
        MatrixCursor.RowBuilder row=result.newRow();
        for(String column:result.getColumnNames()) {
            Object value=null;
            if(column.equals(DocumentsContract.Document.COLUMN_DOCUMENT_ID)) value=id;
            else if(column.equals(DocumentsContract.Document.COLUMN_DISPLAY_NAME)) value=d==null?"Ledger test exports":d.name;
            else if(column.equals(DocumentsContract.Document.COLUMN_MIME_TYPE)) value=d==null?DocumentsContract.Document.MIME_TYPE_DIR:d.mime;
            else if(column.equals(DocumentsContract.Document.COLUMN_SIZE)) value=d==null?0L:d.file.length();
            else if(column.equals(DocumentsContract.Document.COLUMN_FLAGS)) value=d==null?DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE:DocumentsContract.Document.FLAG_SUPPORTS_WRITE|(d.mode.endsWith("_no_delete")?0:DocumentsContract.Document.FLAG_SUPPORTS_DELETE);
            else if(column.equals(DocumentsContract.Document.COLUMN_LAST_MODIFIED)) value=d==null?0L:d.file.lastModified();
            row.add(column,value);
        }
    }
    private static final String[] COLUMNS={DocumentsContract.Document.COLUMN_DOCUMENT_ID,DocumentsContract.Document.COLUMN_DISPLAY_NAME,DocumentsContract.Document.COLUMN_MIME_TYPE,DocumentsContract.Document.COLUMN_FLAGS,DocumentsContract.Document.COLUMN_SIZE,DocumentsContract.Document.COLUMN_LAST_MODIFIED};
    @Override public Cursor queryDocument(String id,String[] projection) throws FileNotFoundException { MatrixCursor r=new MatrixCursor(projection!=null?projection:COLUMNS); add(r,id); return r; }
    @Override public Cursor queryChildDocuments(String parent,String[] projection,String sort) throws FileNotFoundException { MatrixCursor r=new MatrixCursor(projection!=null?projection:COLUMNS); if(ROOT.equals(parent)) for(Doc d:DOCS.values()) if(!d.deleted) add(r,d.id); return r; }
    @Override public boolean isChildDocument(String parent,String child) { return ROOT.equals(parent) && DOCS.containsKey(child); }
    @Override public String createDocument(String parent,String mime,String name) throws FileNotFoundException {
        if(!ROOT.equals(parent)) throw new FileNotFoundException(parent);
        try { String mode=nextMode;nextMode="normal";Doc d=create(name,mime,mode); return d.id; } catch(IOException e) { throw new FileNotFoundException(e.toString()); }
    }
    @Override public void deleteDocument(String id) throws FileNotFoundException {
        Doc d=doc(id);
        if(d.mode.endsWith("_no_delete")) throw new UnsupportedOperationException("Fixture refuses deletion");
        if(d.file.exists() && !d.file.delete()) throw new FileNotFoundException("Cannot remove fixture");
        d.deleted=true;
    }
    @Override public ParcelFileDescriptor openDocument(String id,String mode,CancellationSignal signal) throws FileNotFoundException {
        final Doc d=doc(id);
        if(!mode.contains("w")) return ParcelFileDescriptor.open(d.file,ParcelFileDescriptor.MODE_READ_ONLY);
        final HandlerThread thread=new HandlerThread("export-fixture-"+d.id);thread.start();
        try {
            final RandomAccessFile output=new RandomAccessFile(d.file,"rw");
            if(mode.contains("t")) output.setLength(0);
            d.opens.incrementAndGet();d.active.incrementAndGet();
            return getContext().getSystemService(StorageManager.class).openProxyFileDescriptor(ParcelFileDescriptor.MODE_WRITE_ONLY,new ProxyFileDescriptorCallback() {
                @Override public long onGetSize() throws ErrnoException { try {return output.length();}catch(IOException e){throw new ErrnoException("size",OsConstants.EIO);} }
                @Override public int onWrite(long offset,int size,byte[] data) throws ErrnoException {
                    try {
                        d.writes.incrementAndGet();
                        if(d.firstWrite.compareAndSet(false,true) && (d.mode.equals("pause") || d.mode.startsWith("fail"))) {
                            output.seek(offset);output.write(data,0,Math.max(1,Math.min(128,size/2)));output.getFD().sync();
                            if(d.mode.startsWith("fail")) {
                                int errno = d.mode.startsWith("fail_enospc") ? OsConstants.ENOSPC : OsConstants.EIO;
                                throw new ErrnoException("fixture-write", errno);
                            }
                            d.blocked=true;
                            boolean released=d.gate.block(45000);d.blocked=false;
                            if(!released || d.abort) throw new ErrnoException("fixture-interrupted",OsConstants.EIO);
                        }
                        output.seek(offset);output.write(data,0,size);return size;
                    } catch(IOException e) {throw new ErrnoException("write",OsConstants.EIO);}
                }
                @Override public void onFsync() throws ErrnoException {try {output.getFD().sync();}catch(IOException e){throw new ErrnoException("sync",OsConstants.EIO);} }
                @Override public void onRelease() {try {output.close();}catch(IOException ignored){}finally{d.active.decrementAndGet();d.releases.incrementAndGet();thread.quitSafely();}}
            },new Handler(thread.getLooper()));
        } catch(IOException e) {thread.quitSafely();throw new FileNotFoundException(e.toString());}
    }
}
