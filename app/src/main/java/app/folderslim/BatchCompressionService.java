package app.folderslim;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** All state transitions and Transformer calls are serialized on the application looper. */
public final class BatchCompressionService extends Service {
    static final String START = "start", PAUSE = "pause", STOP = "stop";
    private static final int ID = 73;
    private static final String CHANNEL = "compression";

    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    private final Map<Job, Slot> slots = new HashMap<>();
    private SlimApp app;
    private Batch batch;
    private OutputFolder output;
    private PowerManager.WakeLock wake;
    private int concurrency = 1, saving;
    private long started, initialMs;
    private boolean active, stopping, cancelled, limited;
    private volatile boolean abortWrites;
    private String ending;
    private Job serialRetry;

    private static final class Slot {
        final Job job;
        final String name;
        Plan plan;
        Transcoder engine;
        File temp;
        long since;
        boolean secondPass;
        volatile long size;

        Slot(Job job, Options options) {
            this.job = job;
            plan = Plan.of(job.video, options);
            name = FileNames.output(job.video, options);
        }

        void cleanup() {
            if (temp != null) temp.delete();
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        app = (SlimApp) getApplication();
        if (Build.VERSION.SDK_INT >= 26) {
            manager().createNotificationChannel(new NotificationChannel(CHANNEL,
                    getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW));
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (active) {
            if (STOP.equals(action) || PAUSE.equals(action)) end(STOP.equals(action), null);
            return START_NOT_STICKY;
        }
        if (!START.equals(action) || !app.running || app.batch == null) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        batch = app.batch;
        active = true;
        started = SystemClock.elapsedRealtime();
        initialMs = batch.summary().completeMs();
        try {
            Notification progress = notification(batch.summary());
            if (Build.VERSION.SDK_INT >= 35) {
                // Core 1.17's ServiceCompat masks out the Android 15 mediaProcessing flag.
                startForeground(ID, progress, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING);
            } else if (Build.VERSION.SDK_INT >= 29) {
                startForeground(ID, progress, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(ID, progress);
            }
            wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                    "FolderSlim:compression");
            wake.acquire(6 * 60 * 60 * 1000L);
        } catch (RuntimeException e) {
            finish("无法启动前台服务，请检查系统后台限制 (" + e.getClass().getSimpleName() + ")");
            return START_NOT_STICKY;
        }
        writer.execute(() -> {
            try {
                OutputFolder folder = new OutputFolder(new Folders(this, batch.tree));
                int capacity = Transcoder.capacity(batch.options);
                app.main.post(() -> {
                    if (!active || stopping) return;
                    output = folder;
                    concurrency = capacity;
                    limited = capacity < batch.options.parallelism();
                    pump();
                    if (active) tick.run();
                });
            } catch (IOException | RuntimeException e) {
                app.main.post(() -> finish("无法准备输出目录，请检查写入权限与可用空间"));
            }
        });
        return START_NOT_STICKY;
    }

    private void pump() {
        if (!active) return;
        if (stopping) {
            if (saving == 0) finish(ending);
            return;
        }
        // Keep one spare slot to overlap the next export with the bounded write queue.
        while (slots.size() - saving < concurrency && slots.size() < concurrency + 1) {
            Job job = serialRetry != null ? serialRetry : batch.take();
            serialRetry = null;
            if (job == null) break;
            Slot s = new Slot(job, batch.options);
            if (s.plan.skip() != null || output.exists(s.name)) {
                job.set(Job.State.SKIPPED, s.plan.skip() != null ? s.plan.skip() : "相同设置已导出");
                continue;
            }
            slots.put(job, s);
            job.set(Job.State.ENCODING, "检查源文件");
            app.disk.execute(() -> {
                try {
                    output.checkSource(job.video);
                    if (getCacheDir().getUsableSpace() < s.plan.estimate() + 16_000_000L) {
                        throw new IOException("手机临时空间不足");
                    }
                    app.main.post(() -> encode(s));
                } catch (Exception e) {
                    app.main.post(() -> complete(s, Job.State.ERROR, error(e)));
                }
            });
        }
        if (slots.isEmpty()) finish("处理结束");
        else app.changed();
    }

    private boolean live(Slot s) { return active && slots.get(s.job) == s; }

    private void encode(Slot s) {
        if (!live(s) || stopping) return;
        s.cleanup();
        s.temp = new File(getCacheDir(), "slim-" + UUID.randomUUID() + ".mp4");
        s.since = SystemClock.elapsedRealtime();
        s.job.progress = 0;
        s.job.set(Job.State.ENCODING, s.secondPass ? "超限，降码率重试" : "准备转码");
        try {
            s.engine = new Transcoder(this, batch.options, s.plan, new Transcoder.Listener() {
                @Override public void completed(Transcoder.Result result) {
                    if (!live(s) || s.engine == null) return;
                    s.engine = null;
                    exported(s, result);
                }

                @Override public void failed(String message, boolean codecFailure) {
                    if (!live(s) || s.engine == null) return;
                    s.engine = null;
                    rejected(s, message, codecFailure);
                }
            });
            s.engine.start(s.job.video, batch.options, s.plan, s.temp);
        } catch (RuntimeException e) {
            if (s.engine != null) s.engine.cancel();
            s.engine = null;
            rejected(s, "启动转码失败，请尝试 H.264", true);
        }
    }

    private void rejected(Slot s, String message, boolean codecFailure) {
        if (!live(s)) return;
        if (codecFailure && concurrency > 1) {
            concurrency = 1;
            limited = true;
            s.cleanup();
            slots.remove(s.job);
            s.job.set(Job.State.WAITING, "并行资源不足，等待单路重试");
            serialRetry = s.job;
            pump();
        } else {
            complete(s, Job.State.ERROR, message);
        }
    }

    private void exported(Slot s, Transcoder.Result result) {
        Video v = s.job.video;
        long elapsed = Math.max(1, SystemClock.elapsedRealtime() - s.since);
        long bytes = s.temp.length();
        if (!result.valid() || bytes <= 0) {
            complete(s, Job.State.ERROR, "视频或音轨导出不完整");
            return;
        }
        if (!s.plan.accepts(bytes, v.bytes())) {
            Plan retry = s.plan.retry(bytes, v.ms());
            if (retry != null && !s.secondPass) {
                s.secondPass = true;
                s.plan = retry;
                app.main.post(() -> encode(s));
            } else if (s.plan.limit() > 0 && bytes > s.plan.limit()) {
                complete(s, Job.State.ERROR, "仍超上限，未保存，请提高目标大小");
            } else {
                complete(s, Job.State.SKIPPED, "实际没有变小");
            }
            return;
        }
        s.job.set(Job.State.SAVING, "正在写入 " + Plan.bytes(bytes));
        s.job.progress = 98;
        saving++;
        writer.execute(() -> {
            try {
                String uri = output.save(s.temp, s.name, new OutputFolder.Progress() {
                    @Override public void check() {
                        if (abortWrites || Thread.currentThread().isInterrupted()) throw new CancellationException();
                    }
                    @Override public void copied(long bytes) { s.size = bytes; }
                });
                String note = Plan.bytes(bytes) + " · 减少 " + Math.round(100d * (1 - bytes / (double) v.bytes()))
                        + "% · " + Transcoder.speed(v.ms(), elapsed) + " · "
                        + Math.round(result.frames() * 1000d / elapsed) + " 帧/秒\n"
                        + result.codec() + " · " + result.encoder();
                app.main.post(() -> {
                    if (!live(s)) return;
                    s.job.written = bytes;
                    s.job.output = uri;
                    complete(s, Job.State.DONE, note);
                });
            } catch (Exception e) {
                app.main.post(() -> {
                    if (!live(s)) return;
                    if (stopping) interrupted(s);
                    else complete(s, Job.State.ERROR, error(e));
                });
            } finally {
                s.cleanup();
            }
        });
        pump();
    }

    private static String error(Exception e) {
        if (e instanceof SecurityException) return "没有访问权限，请重新选择文件夹";
        if (e instanceof IOException && e.getMessage() != null && e.getMessage().matches("[\\p{IsHan}，、 ]+"))
            return e.getMessage();
        return "无法读写，请检查目录、剩余空间和文件权限";
    }

    private void complete(Slot s, Job.State state, String note) {
        if (!live(s)) return;
        if (s.job.state == Job.State.SAVING) saving--;
        slots.remove(s.job);
        s.cleanup();
        s.job.set(state, note);
        app.checkpoint();
        pump();
    }

    private void interrupted(Slot s) {
        complete(s, cancelled ? Job.State.CANCELLED : Job.State.WAITING, cancelled ? "已停止" : "继续时重新处理本条");
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!active || stopping) return;
            long now = SystemClock.elapsedRealtime();
            for (Slot s : slots.values()) {
                if (s.engine != null) {
                    long elapsed = Math.max(1, now - s.since);
                    int p = Math.min(98, s.engine.progress());
                    s.job.progress = p;
                    long media = (long) (s.job.video.ms() * (p / 100d));
                    s.job.note = (s.secondPass ? "超限重试 · " : "") + Transcoder.speed(media, elapsed)
                            + " · 已生成 " + Plan.bytes(s.temp.length());
                } else if (s.job.state == Job.State.SAVING) {
                    s.job.note = "写入 " + Plan.bytes(s.size) + " / " + Plan.bytes(s.temp.length());
                }
            }
            Batch.Summary report = batch.summary();
            long processed = report.completeMs() - initialMs;
            String eta = processed > 0 && now - started >= 2000
                    ? " · 约剩 " + Plan.time((long) ((report.totalMs() - report.completeMs())
                    * ((now - started) / (double) processed))) : "";
            app.status = "转码 " + (slots.size() - saving) + " · 写入 " + saving
                    + (limited ? " · 已限 " + concurrency + " 路" : "") + eta;
            app.changed();
            if (Build.VERSION.SDK_INT < 33 || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                manager().notify(ID, notification(report));
            }
            app.main.postDelayed(this, 1000);
        }
    };

    private void end(boolean stop, String reason) {
        if (!active || stopping) return;
        stopping = true;
        cancelled = stop;
        abortWrites = true;
        ending = reason != null ? reason : stop ? "已停止" : "已暂停，继续时重做中断的文件";
        app.main.removeCallbacks(tick);
        if (stop) {
            for (Job j : batch.jobs) {
                if (j.state == Job.State.WAITING) j.set(Job.State.CANCELLED, "已停止");
            }
        }
        for (Slot s : new ArrayList<>(slots.values())) {
            if (s.job.state == Job.State.SAVING) continue;
            slots.remove(s.job);
            if (s.engine != null) s.engine.cancel();
            s.cleanup();
            s.job.set(stop ? Job.State.CANCELLED : Job.State.WAITING, "已中断");
        }
        app.status = "正在清理未完成的副本…";
        app.changed();
        pump();
    }

    private void finish(String message) {
        if (!active) return;
        active = false;
        abortWrites = true;
        app.main.removeCallbacks(tick);
        for (Slot s : slots.values()) {
            if (s.engine != null) s.engine.cancel();
            if (s.job.state != Job.State.SAVING) s.cleanup();
            s.job.recover();
        }
        slots.clear();
        if (wake != null && wake.isHeld()) wake.release();
        app.halted(message);
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onTimeout(int startId, int type) {
        finish("系统后台时限已到，回到应用可继续");
    }

    @Override public void onDestroy() {
        finish("任务中断，未完成的文件可继续");
        writer.shutdownNow();
        super.onDestroy();
    }

    private NotificationManager manager() { return getSystemService(NotificationManager.class); }

    private Notification notification(Batch.Summary summary) {
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        return new NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_task)
                .setContentTitle(getString(R.string.app_name)).setOnlyAlertOnce(true)
                .setContentText("已处理 " + (batch.jobs.size() - summary.left()) + " / " + batch.jobs.size())
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), flags))
                .setOngoing(true).setProgress(100, summary.percent(), false)
                .addAction(android.R.drawable.ic_media_pause, "暂停", PendingIntent.getService(this, 1,
                        new Intent(this, BatchCompressionService.class).setAction(PAUSE), flags))
                .build();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
