package com.xinle.care;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.util.Log;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/**
 * 极简备份文件 Provider：把 content://com.xinle.care.backup/files/<文件名>
 * 映射到应用外部专属 Download 目录，供「打开备份」跳转使用。
 * 等价于 androidx FileProvider 的最小实现，保持工程零第三方依赖。
 * 仅允许按文件名读取，禁止路径穿越。
 */
public class BackupProvider extends ContentProvider {
    private static final String TAG = "XinleCare";
    private static final String AUTHORITY = "com.xinle.care.backup";

    private File baseDir() {
        File d = getContext().getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        return d != null ? d : getContext().getFilesDir();
    }

    /** 只接受纯文件名，拒绝任何带路径成分的名字。 */
    private File resolve(String name) throws FileNotFoundException {
        if (name == null || name.length() == 0
                || name.contains("/") || name.contains("\\") || name.contains("..")) {
            throw new FileNotFoundException("bad backup name");
        }
        File f = new File(baseDir(), name);
        if (!f.isFile()) throw new FileNotFoundException(name);
        return f;
    }

    @Override public boolean onCreate() { return true; }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = resolve(uri.getLastPathSegment());
        try {
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.parseMode(mode));
        } catch (IOException e) {
            Log.w(TAG, "open backup failed: " + uri, e);
            throw new FileNotFoundException(f.getName());
        }
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String sel, String[] args, String sort) {
        File f;
        try {
            f = resolve(uri.getLastPathSegment());
        } catch (FileNotFoundException e) {
            return null;
        }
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

    @Override public String getType(Uri uri) { return "application/json"; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String sel, String[] args) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String sel, String[] args) { return 0; }
}
