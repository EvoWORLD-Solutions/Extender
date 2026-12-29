package com.android.internal.compat10;

import android.annotation.Nullable;
import android.content.ContentProviderOperation;
import android.content.ContentProviderResult;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.IContentProvider;
import android.content.Intent;
import android.content.OperationApplicationException;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.FileUtils;
import android.os.IBinder;
import android.os.ICancellationSignal;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.text.TextUtils;
import android.util.ArrayMap;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Android 10 names for KitKat "media" and "downloads" storage. KitKat has no downloads table, no pending file, and
 * want path of new file, not folder and name
 * @hide
 */
final class KkMedia implements IContentProvider {
    private final IContentProvider mKk;
    private final boolean mMedia;
    // Android 10 column -> what to ask KitKat
    private final ArrayMap<String, String> mColumns = new ArrayMap<>();

    // wrap provider if it is one of these two
    static IContentProvider of(String name, IContentProvider kk) {
        if (kk == null || !(name.equals("media") || name.equals("downloads"))) return kk;
        return new KkMedia(kk, name.equals("media"));
    }

    private KkMedia(IContentProvider kk, boolean media) {
        mKk = kk;
        mMedia = media;
        if (media) {
            final int root = root().length() + 2;  // SQL count from 1, and the slash
            mColumns.put("relative_path", "substr(_data," + root + ",length(_data)-" + (root - 1)
                    + "-length(coalesce(_display_name,'')))");
            mColumns.put("volume_name", "'external_primary'");
            for (String zero : new String[] {"is_pending", "is_trashed", "is_audiobook"}) mColumns.put(zero, "0");
            mColumns.put("is_download", "_data LIKE '" + root() + "/Download/%'");
            for (String none : new String[] {"date_expires", "owner_package_name", "download_uri", "referer_uri",
                    "primary_directory", "secondary_directory", "group_id", "document_id", "instance_id",
                    "original_document_id", "_hash", "genre", "title_resource_uri", "color_standard", "color_transfer",
                    "color_range"}) {
                mColumns.put(none, "NULL");
            }
        } else {
            mColumns.put("local_filename", "_data");
            mColumns.put("media_type", "mimetype");
            mColumns.put("total_size", "total_bytes");
            mColumns.put("last_modified_timestamp", "lastmod");
            mColumns.put("bytes_so_far", "current_bytes");
            mColumns.put("local_uri", "'placeholder'");
            mColumns.put("reason", "'placeholder'");
        }
    }

    private static String root() { return Environment.getExternalStorageDirectory().getPath(); }

    @Override public IBinder asBinder() { return mKk.asBinder(); }

    // names
    private static boolean isDownloads(Uri uri) {
        final List<String> s = uri.getPathSegments();
        return s.size() > 1 && s.get(1).equals("downloads");
    }

    private Uri uri(Uri uri) {
        if (!mMedia) return uri;
        final List<String> s = uri.getPathSegments();
        final boolean rename = s.size() > 0 && s.get(0).equals("external_primary") || isDownloads(uri);
        final boolean pending = uri.getQuery() != null && uri.getQuery().contains("include");
        if (!rename && !pending) return uri;
        final Uri.Builder b = uri.buildUpon();
        if (rename) {
            b.path(null);
            for (int i = 0; i < s.size(); i++) {
                b.appendPath(i == 0 && s.get(0).equals("external_primary") ? "external"
                        : i == 1 && s.get(1).equals("downloads") ? "file" : s.get(i));
            }
        }
        if (pending) {
            b.clearQuery();
            for (String name : uri.getQueryParameterNames()) {
                if (!name.startsWith("include")) b.appendQueryParameter(name, uri.getQueryParameter(name));
            }
        }
        return b.build();
    }

    private String sql(String s) {
        if (TextUtils.isEmpty(s) || !mMedia) return s;
        for (Map.Entry<String, String> e : mColumns.entrySet()) {
            if (s.contains(e.getKey())) {
                s = Pattern.compile("\\b" + e.getKey() + "\\b").matcher(s)
                        .replaceAll(java.util.regex.Matcher.quoteReplacement("(" + e.getValue() + ")"));
            }
        }
        return s;
    }

    private ContentValues values(ContentValues in) {
        final ContentValues v = new ContentValues(in);
        if (mMedia) {
            for (String c : mColumns.keySet()) v.remove(c);
        } else {
            v.remove("flags");
        }
        return v;
    }

    // calls
    @Override public Cursor query(String pkg, Uri url, @Nullable String[] projection, @Nullable Bundle args,
            @Nullable ICancellationSignal signal) throws RemoteException {
        final String[] columns = projection != null ? projection.clone() : null;
        for (int i = 0; columns != null && i < columns.length; i++) {
            final String other = mColumns.get(columns[i]);
            if (other != null) columns[i] = other + " AS " + columns[i];
        }
        final Bundle b = args != null ? new Bundle(args) : new Bundle();
        String where = sql(b.getString(ContentResolver.QUERY_ARG_SQL_SELECTION));
        if (mMedia && isDownloads(url) && url.getPathSegments().size() == 2) {
            final String only = "(" + mColumns.get("is_download") + ")";
            where = TextUtils.isEmpty(where) ? only : only + " AND (" + where + ")";
        }
        b.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, where);
        b.putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER,
                sql(b.getString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER)));
        return mKk.query(pkg, uri(url), columns, b, signal);
    }

    @Override public String getType(Uri url) throws RemoteException { return mKk.getType(uri(url)); }

    @Override public Uri insert(String pkg, Uri url, ContentValues in) throws RemoteException {
        final ContentValues v = values(in != null ? in : new ContentValues());
        if (mMedia) path(url, in, v);
        final Uri result = mKk.insert(pkg, uri(url), v);
        if (result == null || !mMedia || !isDownloads(url)) return result;
        return url.buildUpon().clearQuery().appendPath(result.getLastPathSegment()).build();
    }

    // choose path of new file, same as Android 10 storage
    private static void path(Uri url, ContentValues in, ContentValues v) {
        final List<String> s = url.getPathSegments();
        if (in == null || s.size() < 2 || s.get(0).equals("internal") || v.containsKey("_data")) return;
        String folder = in.getAsString("relative_path");
        if (TextUtils.isEmpty(folder)) {
            switch (s.get(1)) {
                case "downloads": case "file": folder = Environment.DIRECTORY_DOWNLOADS; break;
                case "images": folder = Environment.DIRECTORY_PICTURES; break;
                case "video": folder = Environment.DIRECTORY_MOVIES; break;
                case "audio": folder = Environment.DIRECTORY_MUSIC; break;
                default: return;
            }
        }
        if (s.contains("thumbnails") || s.contains("albumart") || s.contains("playlists")) return;
        String name = in.getAsString("_display_name");
        if (TextUtils.isEmpty(name)) name = in.getAsString("title");
        if (TextUtils.isEmpty(name)) name = String.valueOf(System.currentTimeMillis());
        final File parent = new File(root(), folder.replace("../", ""));
        parent.mkdirs();
        File file;
        try {
            final String mime = in.getAsString("mime_type");
            file = mime != null ? FileUtils.buildUniqueFile(parent, mime, FileUtils.buildValidFatFilename(name))
                    : FileUtils.buildUniqueFile(parent, FileUtils.buildValidFatFilename(name));
        } catch (FileNotFoundException e) {
            file = new File(parent, System.currentTimeMillis() + "_" + FileUtils.buildValidFatFilename(name));
        }
        v.put("_data", file.getPath());
        v.put("_display_name", file.getName());
        if (!v.containsKey("title")) v.put("title", file.getName());
    }

    @Override public int bulkInsert(String pkg, Uri url, ContentValues[] in) throws RemoteException {
        final ContentValues[] v = new ContentValues[in.length];
        for (int i = 0; i < in.length; i++) {
            v[i] = values(in[i]);
            if (mMedia) path(url, in[i], v[i]);
        }
        return mKk.bulkInsert(pkg, uri(url), v);
    }

    @Override public int delete(String pkg, Uri url, String where, String[] args) throws RemoteException {
        File file = null;
        if (mMedia && isDownloads(url) && url.getPathSegments().size() > 2) file = file(pkg, url);
        final int n = mKk.delete(pkg, uri(url), sql(where), args);
        if (file != null) file.delete();  // KitKat delete only file of picture and video
        return n;
    }

    private File file(String pkg, Uri url) throws RemoteException {
        try (Cursor c = mKk.query(pkg, uri(url), new String[] {"_data"}, null, null)) {
            return c != null && c.moveToFirst() && c.getString(0) != null ? new File(c.getString(0)) : null;
        }
    }

    @Override public int update(String pkg, Uri url, ContentValues in, String where, String[] args)
            throws RemoteException {
        final ContentValues v = values(in);
        if (mMedia) {
            final Integer pending = in.getAsInteger("is_pending");
            if (pending != null && pending == 0) {
                final File f = file(pkg, url);
                if (f != null && f.length() > 0) {
                    v.put("_size", f.length());
                    v.put("date_modified", f.lastModified() / 1000);
                }
            }
            // file keep its name, so database must keep it too
            v.remove("_display_name");
            if (v.size() == 0) return 1;
        }
        return mKk.update(pkg, uri(url), v, sql(where), args);
    }

    @Override public ParcelFileDescriptor openFile(String pkg, Uri url, String mode, ICancellationSignal signal,
            IBinder token) throws RemoteException, FileNotFoundException {
        return mKk.openFile(pkg, uri(url), mode, signal, token);
    }

    @Override public AssetFileDescriptor openAssetFile(String pkg, Uri url, String mode, ICancellationSignal signal)
            throws RemoteException, FileNotFoundException {
        return mKk.openAssetFile(pkg, uri(url), mode, signal);
    }

    @Override public AssetFileDescriptor openTypedAssetFile(String pkg, Uri url, String type, Bundle opts,
            ICancellationSignal signal) throws RemoteException, FileNotFoundException {
        return mKk.openTypedAssetFile(pkg, uri(url), type, opts, signal);
    }

    @Override public String[] getStreamTypes(Uri url, String filter) throws RemoteException {
        return mKk.getStreamTypes(uri(url), filter);
    }

    @Override public ContentProviderResult[] applyBatch(String pkg, String authority,
            ArrayList<ContentProviderOperation> operations) throws RemoteException, OperationApplicationException {
        return mKk.applyBatch(pkg, authority, operations);
    }

    @Override public Bundle call(String pkg, String authority, String method, @Nullable String arg,
            @Nullable Bundle extras) throws RemoteException {
        final Bundle out = new Bundle();
        switch (method) {
            case "get_version":
                out.putString(Intent.EXTRA_TEXT, "compat10");
                return out;
            case "create_external_public_dir":
                Environment.getExternalStoragePublicDirectory(extras.getString("dir_type")).mkdirs();
                return out;
            case "scan_file": {
                final Uri file = extras.getParcelable(Intent.EXTRA_STREAM);
                if (file != null && "file".equals(file.getScheme())) {
                    android.app.ActivityThread.currentApplication().sendBroadcast(
                            new Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, file));
                }
                return out;
            }
        }
        return mKk.call(pkg, authority, method, arg, extras);
    }

    @Override public ICancellationSignal createCancellationSignal() throws RemoteException {
        return mKk.createCancellationSignal();
    }

    @Override public Uri canonicalize(String pkg, Uri url) throws RemoteException { return url; }

    @Override public Uri uncanonicalize(String pkg, Uri url) throws RemoteException { return url; }

    @Override public boolean refresh(String pkg, Uri url, @Nullable Bundle args, ICancellationSignal signal) {
        return true;
    }
}
