package app.folderslim;

import android.database.Cursor;
import android.database.MatrixCursor;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsProvider;
import android.provider.DocumentsContract.Document;

import java.io.File;
import java.io.FileNotFoundException;

/** Narrow, debug-only DocumentsContract fixture. No roots are advertised to the system picker. */
public final class SampleDocuments extends DocumentsProvider {
    static final String ID = "app.folderslim.fixture";

    @Override public boolean onCreate() { return true; }

    @Override public Cursor queryRoots(String[] projection) {
        return new MatrixCursor(projection != null ? projection : new String[0]);
    }

    private File resolve(String id) throws FileNotFoundException {
        if (id == null || !id.matches("sample(-[a-f0-9]+)?(/[a-zA-Z0-9_.-]+)*") || id.contains(".."))
            throw new FileNotFoundException();
        return new File(getContext().getCacheDir(), id);
    }

    @Override public boolean isChildDocument(String parent, String child) {
        return child.startsWith(parent + "/");
    }

    @Override public String getDocumentType(String id) throws FileNotFoundException {
        if (resolve(id).isDirectory()) return Document.MIME_TYPE_DIR;
        return id.endsWith(".mp4") ? "video/mp4" : "application/octet-stream";
    }

    private void add(MatrixCursor cursor, String id) throws FileNotFoundException {
        File file = resolve(id);
        if (!file.exists()) throw new FileNotFoundException();
        MatrixCursor.RowBuilder row = cursor.newRow();
        for (String column : cursor.getColumnNames()) {
            switch (column) {
                case Document.COLUMN_DOCUMENT_ID -> row.add(id);
                case Document.COLUMN_DISPLAY_NAME -> row.add(file.getName());
                case Document.COLUMN_MIME_TYPE -> row.add(getDocumentType(id));
                case Document.COLUMN_SIZE -> row.add(file.length());
                case Document.COLUMN_LAST_MODIFIED -> row.add(file.lastModified());
                default -> row.add(null);
            }
        }
    }

    private MatrixCursor cursor(String[] projection) {
        return new MatrixCursor(projection != null ? projection :
                new String[] {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
                        Document.COLUMN_SIZE, Document.COLUMN_MIME_TYPE});
    }

    @Override public Cursor queryDocument(String id, String[] projection) throws FileNotFoundException {
        MatrixCursor cursor = cursor(projection);
        add(cursor, id);
        return cursor;
    }

    @Override public Cursor queryChildDocuments(String parent, String[] projection, String sort)
            throws FileNotFoundException {
        MatrixCursor cursor = cursor(projection);
        File[] files = resolve(parent).listFiles();
        if (files != null) for (File f : files) add(cursor, parent + "/" + f.getName());
        return cursor;
    }

    @Override public String createDocument(String parent, String mime, String name) throws FileNotFoundException {
        String id = parent + "/" + name;
        File f = resolve(id);
        if (f.exists()) throw new FileNotFoundException();
        if (Document.MIME_TYPE_DIR.equals(mime) && !f.mkdir()) throw new FileNotFoundException();
        return id;
    }

    @Override public String renameDocument(String id, String name) throws FileNotFoundException {
        String dest = id.substring(0, id.lastIndexOf('/') + 1) + name;
        if (resolve(dest).exists() || !resolve(id).renameTo(resolve(dest))) throw new FileNotFoundException();
        return dest;
    }

    @Override public void deleteDocument(String id) throws FileNotFoundException {
        if (!resolve(id).delete()) throw new FileNotFoundException();
    }

    @Override public ParcelFileDescriptor openDocument(String id, String mode, CancellationSignal signal)
            throws FileNotFoundException {
        return ParcelFileDescriptor.open(resolve(id), ParcelFileDescriptor.parseMode(mode));
    }
}
