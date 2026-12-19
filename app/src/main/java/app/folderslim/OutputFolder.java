package app.folderslim;

import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

final class OutputFolder {
    interface Progress {
        void check();
        void copied(long bytes);
    }

    private final Folders folder;
    private final Uri directory;
    private final Set<String> names = new HashSet<>();
    private final Set<String> complete = java.util.Collections.synchronizedSet(new HashSet<>());

    OutputFolder(Folders folder) throws IOException {
        this.folder = folder;
        Uri output = null;
        for (Folders.Entry e : folder.children(folder.root)) {
            if (Folders.OUTPUT.equalsIgnoreCase(e.name())) {
                if (!e.folder()) throw new IOException("存在同名文件，请先重命名 Compressed");
                output = e.uri();
                break;
            }
        }
        if (output == null) {
            output = DocumentsContract.createDocument(folder.resolver, folder.root,
                    Document.MIME_TYPE_DIR, Folders.OUTPUT);
        }
        if (output == null || output.equals(folder.root)) throw new IOException("无法创建输出目录");
        directory = output;
        for (Folders.Entry e : folder.children(output)) {
            names.add(e.name());
            if (!e.folder() && e.bytes() > 0) complete.add(e.name());
        }
    }

    boolean exists(String name) { return complete.contains(name); }

    void checkSource(Video v) throws IOException {
        Folders.Entry now = folder.stat(Uri.parse(v.uri()));
        if (now.bytes() != v.bytes() || (v.modified() > 0 && now.modified() != v.modified())) {
            throw new IOException("源文件已变化，请重新扫描");
        }
    }

    String save(File temp, String name, Progress progress) throws IOException {
        progress.check();
        if (names.contains(name)) throw new IOException("同名文件已占用，未覆盖");
        String partName = "slim-" + UUID.randomUUID() + ".part";
        Uri part = DocumentsContract.createDocument(folder.resolver, directory, "application/octet-stream", partName);
        if (part == null) throw new IOException("无法创建临时输出，请检查权限及空间");
        boolean published = false;
        try {
            try (FileInputStream src = new FileInputStream(temp);
                 OutputStream dst = folder.resolver.openOutputStream(part, "w")) {
                if (dst == null) throw new IOException("无法打开输出文件");
                byte[] buffer = new byte[512 * 1024];
                int n;
                long sent = 0;
                while ((n = src.read(buffer)) != -1) {
                    progress.check();
                    dst.write(buffer, 0, n);
                    sent += n;
                    progress.copied(sent);
                }
            }
            progress.check();
            if (folder.stat(part).bytes() != temp.length()) throw new IOException("写入长度校验失败");
            Uri result = DocumentsContract.renameDocument(folder.resolver, part, name);
            if (result == null) throw new IOException("该目录不支持安全重命名，请换本地文件夹");
            published = true;
            names.add(name);
            complete.add(name);
            return result.toString();
        } finally {
            if (!published) {
                try { DocumentsContract.deleteDocument(folder.resolver, part); }
                catch (IOException | RuntimeException ignored) { /* Only an incomplete .part can remain. */ }
            }
        }
    }
}
