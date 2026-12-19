package app.folderslim;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import java.util.Arrays;

public final class MainActivity extends Activity {
    private static final int PICK = 42;
    private SlimApp app;
    private VideoAdapter rows;
    private ListView list;
    private Button primary, secondary, pick, all, invert;
    private CheckBox recursive;
    private TextView directory, summary, params, warning, count, status;
    private ProgressBar progress;
    private final Runnable refresh = this::render;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        app = (SlimApp) getApplication();
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_main);
        View root = findViewById(R.id.root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            var bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        WindowCompat.getInsetsController(getWindow(), root).setAppearanceLightNavigationBars(true);
        list = findViewById(R.id.list);
        View header = getLayoutInflater().inflate(R.layout.header, list, false);
        list.addHeaderView(header, null, false);
        rows = new VideoAdapter(app);
        list.setAdapter(rows);
        list.setOnItemClickListener((p, v, position, id) -> item(position - list.getHeaderViewsCount()));
        directory = header.findViewById(R.id.directory);
        summary = header.findViewById(R.id.summary);
        params = header.findViewById(R.id.params);
        warning = header.findViewById(R.id.warning);
        count = header.findViewById(R.id.count);
        all = header.findViewById(R.id.all);
        all.setOnClickListener(v -> {
            if (app.selected == null) return;
            Arrays.fill(app.selected, true);
            render();
        });
        invert = header.findViewById(R.id.invert);
        invert.setOnClickListener(v -> {
            if (app.selected == null) return;
            for (int i = 0; i < app.selected.length; i++) app.selected[i] = !app.selected[i];
            render();
        });
        recursive = header.findViewById(R.id.recursive);
        recursive.setOnClickListener(v -> {
            app.recursive = recursive.isChecked();
            if (app.tree != null) app.scan(app.tree);
        });
        pick = header.findViewById(R.id.pick);
        pick.setOnClickListener(v -> choose());
        primary = findViewById(R.id.primary);
        secondary = findViewById(R.id.secondary);
        status = findViewById(R.id.status);
        progress = findViewById(R.id.progress);
    }

    @Override protected void onStart() {
        super.onStart();
        app.listener = refresh;
        render();
    }

    @Override protected void onStop() {
        if (app.listener == refresh) app.listener = null;
        super.onStop();
    }

    private void item(int i) {
        if (i < 0 || i >= rows.getCount()) return;
        if (app.batch == null) {
            app.selected[i] = !app.selected[i];
            render();
        } else {
            Job job = app.batch.jobs.get(i);
            if (job.state != Job.State.DONE || job.output.isEmpty()) return;
            try {
                startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(job.output), "video/mp4")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            } catch (RuntimeException e) {
                toast("无法打开，请到 Compressed 文件夹查看");
            }
        }
    }

    private void choose() {
        if (app.running || app.loading || app.scanning) return;
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                    .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION), PICK);
        } catch (RuntimeException e) {
            toast("未找到可用的系统文件选择器");
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != PICK || result != RESULT_OK || data == null || data.getData() == null || app.running) return;
        Uri folder = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(folder,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            app.scan(folder.toString());
            list.setSelection(0);
        } catch (RuntimeException e) {
            toast("此目录不支持持续读写授权，请选择本地子文件夹");
        }
    }

    private void render() {
        boolean busy = app.scanning || app.loading;
        boolean batch = app.batch != null;
        boolean preview = app.scan != null;
        pick.setVisibility(!busy && !app.running && (batch || preview) ? View.VISIBLE : View.GONE);
        recursive.setVisibility(!batch && !busy ? View.VISIBLE : View.GONE);
        recursive.setChecked(app.recursive);
        all.setVisibility(preview && rows.getCount() > 0 ? View.VISIBLE : View.GONE);
        invert.setVisibility(all.getVisibility());
        params.setText(app.options.description() + " · " + app.options.parallelism() + " 路");
        String dir = getString(R.string.welcome);
        if (app.tree != null) {
            dir = DocumentsContract.getTreeDocumentId(Uri.parse(app.tree));
            dir = dir.substring(dir.lastIndexOf('/') + 1);
        }
        directory.setText(dir);
        String alert = app.checkpointError ? "保存进度失败，请检查手机空间。退出前请先确认结果。" : "";
        if (preview && app.scan.unreadable() > 0) alert = app.scan.unreadable() + " 个子目录无法读取";
        warning.setText(alert);
        warning.setVisibility(alert.isEmpty() ? View.GONE : View.VISIBLE);
        progress.setVisibility(busy || batch ? View.VISIBLE : View.GONE);
        progress.setIndeterminate(busy);
        primary.setEnabled(!app.loading);
        secondary.setVisibility(busy ? View.GONE : View.VISIBLE);
        status.setText(app.status);
        if (batch) {
            renderBatch();
        } else {
            action(secondary, R.string.settings, () -> SettingsDialog.show(this, app));
            if (preview && rows.getCount() > 0) {
                VideoAdapter.Preview p = rows.preview();
                count.setText("已选 " + p.selected() + " / " + rows.getCount());
                summary.setText(p.ready() == 0 ? "没有需要压缩的视频"
                        : Plan.bytes(p.input()) + " → 约 " + Plan.bytes(p.output()));
                status.setText("待压缩 " + p.ready() + " 条 · 跳过 " + (p.selected() - p.ready()) + " 条"
                        + (p.ready() > 0 ? " · 预计写入 " + Plan.bytes(p.output()) : ""));
                action(primary, R.string.start, this::begin);
                primary.setEnabled(p.ready() > 0);
            } else {
                summary.setText(busy ? app.status : preview ? "未找到视频" : "先看预估，再决定压哪些");
                count.setText("");
                if (app.scanning) action(primary, android.R.string.cancel, app::clear);
                else action(primary, R.string.pick, this::choose);
            }
        }
        status.setVisibility(status.length() == 0 ? View.GONE : View.VISIBLE);
        primary.setAlpha(primary.isEnabled() ? 1f : .48f);
        rows.notifyDataSetChanged();
    }

    private void renderBatch() {
        Batch.Summary stats = app.batch.summary();
        summary.setText(stats.report());
        count.setText(stats.done() > 0 ? "处理记录 · 点击已完成项播放" : getString(R.string.result));
        progress.setProgress(stats.percent());
        status.setText(stats.percent() + "%  " + app.status);
        if (app.running) {
            action(primary, R.string.pause, () -> signal(BatchCompressionService.PAUSE));
            action(secondary, R.string.stop, () -> confirm("停止未完成的任务？",
                    "已导出的副本将保留。", () -> signal(BatchCompressionService.STOP)));
            return;
        }
        action(secondary, R.string.clear, () -> confirm("清除任务记录并释放目录授权？",
                "原片和已导出的副本都将保留。", () -> { app.clear(); list.setSelection(0); }));
        if (stats.left() > 0) {
            action(primary, R.string.resume, app::resume);
        } else if (stats.failed() + stats.cancelled() > 0) {
            action(primary, R.string.retry, () -> { app.batch.retryErrors(); app.resume(); });
        } else {
            action(primary, R.string.again, () -> { app.scan(app.tree); list.setSelection(0); });
        }
    }

    private void begin() {
        app.begin(app.options);
        list.setSelection(0);
        if (app.running && Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED && !getPreferences(MODE_PRIVATE).getBoolean("asked", false)) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("asked", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
        }
    }

    private void signal(String action) {
        if (app.running) startService(new Intent(this, BatchCompressionService.class).setAction(action));
    }

    private static void action(Button b, int label, Runnable r) {
        b.setText(label);
        b.setOnClickListener(v -> r.run());
    }

    private void confirm(String title, String message, Runnable ok) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d, i) -> ok.run()).show();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
