package cn.lanprint.assistant;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/** Grants the system installer read-only access to exactly one verified private APK. */
public final class UpdateApkProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri uri) {
        UpdateInstaller.checkUri(uri);
        return UpdateInstaller.MIME;
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
            String[] selectionArgs, String sortOrder) {
        UpdateInstaller.checkUri(uri);
        if (selection != null || selectionArgs != null || sortOrder != null)
            throw new IllegalArgumentException("更新安装包不支持查询条件");
        File file;
        try { file = UpdateInstaller.checkedFile(getContext()); }
        catch (IOException e) { throw new IllegalStateException(e.getMessage(), e); }
        String[] columns = projection == null
            ? new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
        MatrixCursor cursor = new MatrixCursor(columns, 1);
        Object[] values = new Object[columns.length];
        for (int i = 0; i < columns.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(columns[i])) values[i] = UpdateInstaller.FILENAME;
            else if (OpenableColumns.SIZE.equals(columns[i])) values[i] = file.length();
        }
        cursor.addRow(values);
        return cursor;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        UpdateInstaller.checkUri(uri);
        if (!"r".equals(mode)) throw new SecurityException("更新安装包只允许读取");
        try {
            File file = UpdateInstaller.checkedFile(getContext());
            ParcelFileDescriptor opened = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
            try { UpdateInstaller.checkOpened(opened); return opened; }
            catch (IOException e) { opened.close(); throw e; }
        } catch (IOException e) {
            FileNotFoundException error = new FileNotFoundException(e.getMessage());
            error.initCause(e);
            throw error;
        }
    }

    @Override public Uri insert(Uri uri, ContentValues values) {
        throw new SecurityException("更新安装包只允许读取");
    }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new SecurityException("更新安装包只允许读取");
    }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new SecurityException("更新安装包只允许读取");
    }
}
