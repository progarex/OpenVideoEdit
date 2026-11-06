package org.libreframe.app;

import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.DocumentsProvider;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class ServiceExportProvider extends DocumentsProvider {
    public static final String AUTHORITY = "org.libreframe.app.test.serviceoutput";
    private final Set<String> opening = ConcurrentHashMap.newKeySet();

    @Override public boolean onCreate() { return true; }

    @Override public Cursor queryRoots(String[] projection) {
        return new MatrixCursor(projection != null ? projection : new String[]{DocumentsContract.Root.COLUMN_ROOT_ID});
    }

    @Override public Cursor queryChildDocuments(String parent, String[] projection, String order) {
        return new MatrixCursor(projection != null ? projection : new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID});
    }

    @Override public boolean isChildDocument(String parent, String id) {
        return "root".equals(parent) && output(id).isFile();
    }

    @Override public Cursor queryDocument(String id, String[] projection) throws FileNotFoundException {
        File file = output(id);
        String[] columns = projection != null ? projection : new String[]{
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_FLAGS
        };
        if (!file.isFile()) return new MatrixCursor(columns);
        Object[] values = new Object[columns.length];
        for (int i = 0; i < columns.length; i++) {
            if (DocumentsContract.Document.COLUMN_DOCUMENT_ID.equals(columns[i])) values[i] = id;
            if (DocumentsContract.Document.COLUMN_DISPLAY_NAME.equals(columns[i])) values[i] = id;
            if (DocumentsContract.Document.COLUMN_MIME_TYPE.equals(columns[i])) {
                values[i] = id.endsWith(".srt") ? "application/x-subrip" : id.endsWith(".vtt") ? "text/vtt" : "video/mp4";
            }
            if (DocumentsContract.Document.COLUMN_SIZE.equals(columns[i])) values[i] = file.length();
            if (DocumentsContract.Document.COLUMN_FLAGS.equals(columns[i])) {
                values[i] = DocumentsContract.Document.FLAG_SUPPORTS_WRITE | DocumentsContract.Document.FLAG_SUPPORTS_DELETE;
            }
        }
        MatrixCursor cursor = new MatrixCursor(columns);
        cursor.addRow(values);
        return cursor;
    }

    @Override public ParcelFileDescriptor openDocument(String id, String mode, CancellationSignal signal)
            throws FileNotFoundException {
        File file = output(id);
        if (mode.contains("w") && id.startsWith("held-")) {
            opening.add(id);
            long deadline = SystemClock.elapsedRealtime() + 120000;
            while (opening.contains(id)) {
                if (SystemClock.elapsedRealtime() >= deadline) {
                    opening.remove(id);
                    throw new FileNotFoundException("Qualification host did not release the held output.");
                }
                SystemClock.sleep(25);
            }
        }
        if (mode.contains("w") && id.startsWith("slow-")) {
            opening.add(id);
            try { SystemClock.sleep(2500); } finally { opening.remove(id); }
        }
        if (!file.isFile()) throw new FileNotFoundException(id);
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode));
    }

    @Override public void deleteDocument(String id) throws FileNotFoundException {
        if (id.contains("refuse-")) throw new FileNotFoundException("Provider refused output cleanup.");
        File file = output(id);
        if (file.exists() && !file.delete()) throw new FileNotFoundException("Output could not be deleted.");
    }

    @Override public Bundle call(String method, String argument, Bundle extras) {
        if ("fixture-opening".equals(method)) {
            Bundle result = new Bundle();
            result.putBoolean("opening", opening.contains(argument));
            return result;
        }
        if ("fixture-create".equals(method)) {
            try {
                File file = output(argument);
                if (!file.createNewFile()) throw new IOException("Fixture already exists.");
                return Bundle.EMPTY;
            } catch (IOException error) {
                throw new IllegalStateException(error);
            }
        }
        if ("fixture-cleanup".equals(method)) {
            opening.remove(argument);
            File file = output(argument);
            if (file.exists() && !file.delete()) throw new IllegalStateException("Fixture cleanup failed.");
            return Bundle.EMPTY;
        }
        if ("fixture-unblock".equals(method)) {
            opening.remove(argument);
            return Bundle.EMPTY;
        }
        return super.call(method, argument, extras);
    }

    private File output(String id) {
        if (id == null || !id.matches("(slow-|held-)?(refuse-)?[0-9a-f-]{36}\\.(mp4|srt|vtt)")) {
            throw new IllegalArgumentException("Invalid output fixture identity.");
        }
        File directory = new File(getContext().getFilesDir(), "service-export-fixtures");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IllegalStateException("Cannot create output fixtures.");
        return new File(directory, id);
    }
}
