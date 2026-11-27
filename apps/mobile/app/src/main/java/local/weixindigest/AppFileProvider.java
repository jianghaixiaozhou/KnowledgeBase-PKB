package local.weixindigest;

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
import java.io.IOException;

public final class AppFileProvider extends ContentProvider {
    static final String AUTHORITY = "local.weixindigest.fileprovider";
    private static final String APK_PATH = "/updates/riji-update.apk";
    private static final String CAMERA_PATH = "/camera/meal_capture.jpg";
    private static final String PHOTO_NOTE_CAMERA_PATH = "/camera/photo_note_capture.jpg";
    private static final String MIME_APK = "application/vnd.android.package-archive";
    private static final String MIME_JPEG = "image/jpeg";

    static File apkFile(Context context) {
        return new File(new File(context.getCacheDir(), "updates"), "riji-update.apk");
    }

    static Uri apkUri() {
        return Uri.parse("content://" + AUTHORITY + APK_PATH);
    }

    static File cameraFile(Context context) {
        return new File(new File(context.getCacheDir(), "camera"), "meal_capture.jpg");
    }

    static Uri cameraUri() {
        return Uri.parse("content://" + AUTHORITY + CAMERA_PATH);
    }

    static void clearCameraFile(Context context) {
        try {
            File f = cameraFile(context);
            if (f.exists()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        } catch (Exception ignored) {
        }
    }

    static File photoNoteCameraFile(Context context) {
        return new File(new File(context.getCacheDir(), "camera"), "photo_note_capture.jpg");
    }

    static Uri photoNoteCameraUri() {
        return Uri.parse("content://" + AUTHORITY + PHOTO_NOTE_CAMERA_PATH);
    }

    static void clearPhotoNoteCameraFile(Context context) {
        try {
            File f = photoNoteCameraFile(context);
            if (f.exists()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    private File resolveAllowedFile(Uri uri) throws FileNotFoundException {
        Context ctx = getContext();
        if (ctx == null || uri == null || !AUTHORITY.equals(uri.getAuthority())) {
            throw new FileNotFoundException("Unauthorized URI");
        }
        String path = uri.getPath();
        if (APK_PATH.equals(path)) {
            return apkFile(ctx);
        }
        if (CAMERA_PATH.equals(path)) {
            return cameraFile(ctx);
        }
        if (PHOTO_NOTE_CAMERA_PATH.equals(path)) {
            return photoNoteCameraFile(ctx);
        }
        throw new FileNotFoundException("Unknown file path: " + path);
    }

    @Override
    public String getType(Uri uri) {
        if (uri == null || !AUTHORITY.equals(uri.getAuthority())) return null;
        String path = uri.getPath();
        if (APK_PATH.equals(path)) return MIME_APK;
        if (CAMERA_PATH.equals(path) || PHOTO_NOTE_CAMERA_PATH.equals(path)) return MIME_JPEG;
        return null;
    }

    @Override
    public Cursor query(
            Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        File file;
        try {
            file = resolveAllowedFile(uri);
        } catch (FileNotFoundException e) {
            return new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        }
        String[] cols = (projection == null || projection.length == 0)
                ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}
                : projection;
        MatrixCursor cursor = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            String col = cols[i];
            if (OpenableColumns.DISPLAY_NAME.equals(col)) {
                row[i] = file.getName();
            } else if (OpenableColumns.SIZE.equals(col)) {
                row[i] = file.exists() ? file.length() : 0L;
            } else {
                row[i] = null;
            }
        }
        cursor.addRow(row);
        return cursor;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File file = resolveAllowedFile(uri);
        String path = uri.getPath();
        String safeMode = (mode == null || mode.isEmpty()) ? "r" : mode;
        boolean wantsWrite = safeMode.indexOf('w') >= 0 || safeMode.indexOf('t') >= 0 || safeMode.indexOf('a') >= 0;
        if (APK_PATH.equals(path)) {
            if (wantsWrite) {
                throw new SecurityException("APK file is read-only");
            }
            if (!file.exists()) {
                throw new FileNotFoundException("APK not found");
            }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
        }
        // Camera capture file (meal or photo note)
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new FileNotFoundException("Unable to create camera cache directory");
        }
        if (wantsWrite && !file.exists()) {
            try {
                //noinspection ResultOfMethodCallIgnored
                file.createNewFile();
            } catch (IOException ex) {
                throw new FileNotFoundException("Unable to create capture file: " + ex.getMessage());
            }
        }
        int pfdMode = ParcelFileDescriptor.parseMode(safeMode);
        if (wantsWrite) {
            pfdMode |= ParcelFileDescriptor.MODE_CREATE;
        }
        return ParcelFileDescriptor.open(file, pfdMode);
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("Insert not supported");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        if (uri != null && AUTHORITY.equals(uri.getAuthority())) {
            String path = uri.getPath();
            Context ctx = getContext();
            if (ctx != null) {
                File f = null;
                if (CAMERA_PATH.equals(path)) f = cameraFile(ctx);
                else if (PHOTO_NOTE_CAMERA_PATH.equals(path)) f = photoNoteCameraFile(ctx);
                if (f != null && f.exists() && f.delete()) {
                    return 1;
                }
            }
        }
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Update not supported");
    }
}
