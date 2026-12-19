package app.folderslim;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;

final class SettingsDialog {
    private static final int[] EDGES = {0, 480, 720, 1080, 1440};
    private static final int[] FPS = {0, 24, 30, 60};
    private static final String[] HELP = {
            "根据原码率、输出尺寸和编码估算。实际没有变小就不保存。",
            "1–102400 MB，按单条视频计算。原片已达标会跳过。1 MB = 100 万字节。",
            "1–99，输入 60 表示每个副本不超过对应原片的 60%。",
            "100–100000 kbps，仅设置视频码率，音频和封装另计。"
    };

    static void show(Activity owner, SlimApp app) {
        Options o = app.options;
        View content = owner.getLayoutInflater().inflate(R.layout.options, null);
        Spinner mode = spinner(content, R.id.mode, o.mode().ordinal(),
                "智能压缩", "每条大小上限 · MB", "原大小比例 · %", "视频码率 · kbps");
        Spinner edge = spinner(content, R.id.edge, index(EDGES, o.edge()),
                "保持原尺寸", "480p", "720p", "1080p", "1440p");
        Spinner fps = spinner(content, R.id.fps, index(FPS, o.fps()),
                "保持原帧率", "24 fps", "30 fps", "60 fps");
        Spinner codec = spinner(content, R.id.codec, o.hevc() ? 1 : 0,
                "H.264 · 兼容优先", "H.265 · 需要设备支持");
        Spinner workers = spinner(content, R.id.workers, o.parallelism() - 1,
                "1 路 · 稳定", "2 路", "3 路");
        EditText input = content.findViewById(R.id.value);
        TextView help = content.findViewById(R.id.modeHelp);
        String[] values = {"", "50", "60", "2000"};
        if (o.value() > 0) values[o.mode().ordinal()] = Integer.toString(o.value());
        mode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            int last = -1;
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (last == pos) return;
                if (last > 0) values[last] = input.getText().toString();
                last = pos;
                input.setVisibility(pos == 0 ? View.GONE : View.VISIBLE);
                input.setText(values[pos]);
                input.setError(null);
                input.selectAll();
                help.setText(HELP[pos]);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        AlertDialog dialog = new AlertDialog.Builder(owner)
                .setTitle(R.string.settings).setView(content)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("更新预估", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int pos = mode.getSelectedItemPosition();
            try {
                int value = pos == 0 ? 0 : Integer.parseInt(input.getText().toString());
                app.options = new Options(Options.Mode.values()[pos], value,
                        EDGES[edge.getSelectedItemPosition()], FPS[fps.getSelectedItemPosition()],
                        codec.getSelectedItemPosition() == 1, workers.getSelectedItemPosition() + 1);
            } catch (IllegalArgumentException e) {
                input.setError(HELP[pos]);
                input.requestFocus();
                return;
            }
            dialog.dismiss();
            app.changed();
        });
    }

    private static int index(int[] values, int value) {
        for (int i = 0; i < values.length; i++) if (values[i] == value) return i;
        return 0;
    }

    private static Spinner spinner(View root, int id, int pos, String... items) {
        Spinner spinner = root.findViewById(id);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(root.getContext(),
                android.R.layout.simple_spinner_item, items);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(pos);
        return spinner;
    }
}
