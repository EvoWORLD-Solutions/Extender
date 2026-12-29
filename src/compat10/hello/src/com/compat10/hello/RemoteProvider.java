package com.compat10.hello;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Process;

// run in second process too, KitKat activity manager connect the two
public class RemoteProvider extends ContentProvider {
    @Override public boolean onCreate() {
        return true;
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        final MatrixCursor c = new MatrixCursor(new String[] {"name", "value"});
        c.addRow(new Object[] {"pid", Process.myPid()});
        c.addRow(new Object[] {"asked", uri.getLastPathSegment()});
        return c;
    }

    @Override public String getType(Uri uri) {
        return "vnd.android.cursor.dir/vnd.compat10";
    }

    @Override public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override public int delete(Uri uri, String selection, String[] args) {
        return 0;
    }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        return 0;
    }
}
