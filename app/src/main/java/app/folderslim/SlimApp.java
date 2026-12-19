package app.folderslim;

import android.app.Application;
import android.content.Intent;
import android.content.UriPermission;
import android.os.Handler;
import android.os.Looper;

import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class SlimApp extends Application {
    final Handler main = new Handler(Looper.getMainLooper());
    final ExecutorService disk = Executors.newSingleThreadExecutor();
    private Journal journal;
    Runnable listener;
    Batch batch;
    boolean loading = true, running, scanning, recursive, checkpointError;
    String tree, status = "读取任务…";
    Folders.Scan scan;
    boolean[] selected;
    Options options = Options.DEFAULT;
    private volatile int generation;
    private boolean saving, dirty;

    @Override public void onCreate() {
        super.onCreate();
        journal = new Journal(this);
        disk.execute(() -> {
            File[] abandoned = getCacheDir().listFiles((dir, name) -> name.startsWith("slim-") && name.endsWith(".mp4"));
            if (abandoned != null) for (File temp : abandoned) temp.delete();
            try {
                Batch restored = journal.load();
                main.post(() -> {
                    loading = false;
                    batch = restored;
                    if (batch != null) {
                        tree = batch.tree;
                        options = batch.options;
                    }
                    status = batch == null ? "" : batch.summary().left() > 0
                            ? "任务已暂停，可以继续" : "上次处理结果";
                    changed();
                });
            } catch (Exception e) {
                main.post(() -> {
                    loading = false;
                    status = "读取上次任务失败，请重新选择文件夹";
                    changed();
                });
            }
        });
    }

    void changed() {
        if (listener != null) listener.run();
    }

    // Only immutable copies cross the thread boundary. Coalesce checkpoints during short clips.
    void checkpoint() {
        if (saving) {
            dirty = true;
            return;
        }
        saving = true;
        Batch snapshot = null;
        if (batch != null) {
            snapshot = new Batch(batch.tree, batch.options);
            for (Job src : batch.jobs) {
                Job copy = new Job(src.video);
                copy.state = src.state;
                copy.written = src.written;
                copy.note = src.note;
                copy.output = src.output;
                snapshot.jobs.add(copy);
            }
        }
        Batch frozen = snapshot;
        disk.execute(() -> {
            try {
                if (frozen == null) journal.clear();
                else journal.write(Journal.encode(frozen));
            } catch (IOException | RuntimeException e) {
                main.post(() -> { checkpointError = true; changed(); });
            } finally {
                main.post(() -> {
                    saving = false;
                    if (dirty) {
                        dirty = false;
                        checkpoint();
                    }
                });
            }
        });
    }

    void scan(String location) {
        if (running || loading) return;
        reset(location);
        tree = location;
        scanning = true;
        int ticket = generation;
        boolean include = recursive;
        status = "正在列出视频…";
        changed();
        disk.execute(() -> {
            try {
                Folders.Scan found = new Folders(this, location).scan(include, new Folders.Observer() {
                    @Override public boolean cancelled() { return ticket != generation; }
                    @Override public void scanned(int count, int total) {
                        main.post(() -> {
                            if (cancelled()) return;
                            status = "分析视频  " + count + " / " + total;
                            changed();
                        });
                    }
                });
                main.post(() -> {
                    if (ticket != generation) return;
                    scan = found;
                    selected = new boolean[scan.videos().size()];
                    java.util.Arrays.fill(selected, true);
                    scanning = false;
                    status = selected.length == 0 ? "当前范围没有视频" : "";
                    changed();
                });
            } catch (Exception e) {
                main.post(() -> {
                    if (ticket != generation) return;
                    scanning = false;
                    status = "无法扫描，请重新授权可读写的本地目录";
                    changed();
                });
            }
        });
    }

    void clear() {
        if (running) return;
        reset(null);
        changed();
    }

    private void reset(String keep) {
        generation++;
        scanning = false;
        scan = null;
        selected = null;
        tree = null;
        status = "";
        batch = null;
        checkpointError = false;
        checkpoint();
        for (UriPermission p : getContentResolver().getPersistedUriPermissions()) {
            if (p.getUri().toString().equals(keep)) continue;
            try {
                getContentResolver().releasePersistableUriPermission(p.getUri(),
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (SecurityException ignored) { /* Already revoked. */ }
        }
    }

    void begin(Options opts) {
        if (running || scan == null) return;
        Batch pending = new Batch(tree, opts);
        List<Video> files = scan.videos();
        for (int i = 0; i < selected.length; i++) {
            if (!selected[i]) continue;
            Video v = files.get(i);
            Job job = new Job(v);
            String reason = skip(v, opts);
            if (reason != null) job.set(Job.State.SKIPPED, reason);
            pending.jobs.add(job);
        }
        if (pending.jobs.isEmpty()) return;
        batch = pending;
        options = opts;
        scan = null;
        selected = null;
        resume();
    }

    String skip(Video v, Options opts) {
        if (scan.existing().contains(FileNames.output(v, opts))) return "相同设置已导出";
        return Plan.of(v, opts).skip();
    }

    void resume() {
        if (running || batch == null) return;
        batch.next = 0;
        checkpoint();
        if (batch.summary().left() == 0) {
            status = "无需转码";
            changed();
            return;
        }
        running = true;
        status = "准备输出目录…";
        changed();
        try {
            ContextCompat.startForegroundService(this, new Intent(this, BatchCompressionService.class)
                    .setAction(BatchCompressionService.START));
        } catch (RuntimeException e) {
            halted("系统暂时无法启动后台任务，请回到前台重试");
        }
    }

    void halted(String message) {
        running = false;
        status = message;
        checkpoint();
        changed();
    }
}
