package app.folderslim;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;

final class Folders {
    static final String OUTPUT = "Compressed";

    record Entry(Uri uri, String name, String mime, long bytes, long modified) {
        boolean folder() { return Document.MIME_TYPE_DIR.equals(mime); }
    }
    record Scan(List<Video> videos, Set<String> existing, int unreadable) {}
    private record Dir(Uri uri, String path) {}
    interface Observer {
        void scanned(int n, int total);
        boolean cancelled();
    }

    private final Context context;
    final ContentResolver resolver;
    final Uri root;

    Folders(Context context, String tree) {
        this.context = context;
        resolver = context.getContentResolver();
        Uri uri = Uri.parse(tree);
        root = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri));
    }

    private static final String[] COLUMNS = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED};

    private static Entry entry(Uri tree, Cursor cursor) {
        Uri uri = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0));
        return new Entry(uri, cursor.isNull(1) ? "video" : cursor.getString(1), cursor.getString(2),
                cursor.isNull(3) ? 0 : cursor.getLong(3), cursor.isNull(4) ? 0 : cursor.getLong(4));
    }

    Entry stat(Uri uri) throws IOException {
        try (Cursor c = resolver.query(uri, COLUMNS, null, null, null)) {
            if (c == null || !c.moveToFirst()) throw new IOException("文件不存在或授权失效");
            return entry(root, c);
        }
    }

    List<Entry> children(Uri folder) throws IOException {
        Uri uri = DocumentsContract.buildChildDocumentsUriUsingTree(root, DocumentsContract.getDocumentId(folder));
        List<Entry> entries = new ArrayList<>();
        try (Cursor c = resolver.query(uri, COLUMNS, null, null, null)) {
            if (c == null) throw new IOException("无法列出文件夹");
            while (c.moveToNext()) entries.add(entry(root, c));
        }
        return entries;
    }

    Scan scan(boolean recursive, Observer observer) throws IOException {
        List<Entry> candidates = new ArrayList<>();
        Set<Uri> seen = new HashSet<>();
        Set<String> existing = new HashSet<>();
        ArrayDeque<Dir> pending = new ArrayDeque<>();
        pending.add(new Dir(root, ""));
        int unreadable = 0;
        while (!pending.isEmpty()) {
            Dir dir = pending.removeFirst();
            if (!seen.add(dir.uri())) continue;
            if (observer.cancelled()) throw new CancellationException();
            List<Entry> files;
            try {
                files = children(dir.uri());
            } catch (IOException | SecurityException e) {
                if (root.equals(dir.uri())) throw e;
                unreadable++;
                continue;
            }
            for (Entry e : files) {
                if (e.folder()) {
                    if (OUTPUT.equalsIgnoreCase(e.name())) {
                        if (root.equals(dir.uri())) {
                            for (Entry out : children(e.uri())) {
                                if (!out.folder() && out.bytes() > 0) existing.add(out.name());
                            }
                        }
                    } else if (recursive) {
                        pending.add(new Dir(e.uri(), dir.path() + e.name() + "/"));
                    }
                } else if (VideoFiles.isVideo(e.mime(), e.name()) && seen.add(e.uri())) {
                    candidates.add(new Entry(e.uri(), dir.path() + e.name(), e.mime(), e.bytes(), e.modified()));
                }
            }
        }
        Collections.sort(candidates, (a, b) -> a.name().compareToIgnoreCase(b.name()));
        List<Video> result = new ArrayList<>();
        observer.scanned(0, candidates.size());
        for (Entry e : candidates) {
            if (observer.cancelled()) throw new CancellationException();
            result.add(inspect(e));
            if (result.size() % 10 == 0) observer.scanned(result.size(), candidates.size());
        }
        return new Scan(result, existing, unreadable);
    }

    private static long number(MediaMetadataRetriever reader, int key) {
        try {
            return Long.parseLong(reader.extractMetadata(key));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private Video inspect(Entry e) {
        MediaMetadataRetriever reader = new MediaMetadataRetriever();
        try {
            reader.setDataSource(context, e.uri());
            long duration = number(reader, MediaMetadataRetriever.METADATA_KEY_DURATION);
            int w = (int) number(reader, MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
            int h = (int) number(reader, MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            boolean rotated = number(reader, MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0;
            boolean audio = "yes".equals(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO));
            return new Video(e.uri().toString(), e.name(), e.bytes(), e.modified(), duration,
                    rotated ? h : w, rotated ? w : h, audio, e.mime());
        } catch (RuntimeException ignored) {
            return new Video(e.uri().toString(), e.name(), e.bytes(), e.modified(), 0, 0, 0, false, e.mime());
        } finally {
            try { reader.release(); } catch (IOException | RuntimeException ignored) {}
        }
    }
}
