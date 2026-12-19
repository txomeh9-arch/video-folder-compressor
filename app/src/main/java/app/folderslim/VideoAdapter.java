package app.folderslim;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.TextView;

final class VideoAdapter extends BaseAdapter {
    private final SlimApp app;
    private Folders.Scan source;
    private Options options;
    private Plan[] plans;
    private String[] skipped;

    VideoAdapter(SlimApp app) { this.app = app; }

    record Preview(int selected, int ready, long input, long output) {}

    Preview preview() {
        if (source != app.scan || options != app.options) {
            source = app.scan;
            options = app.options;
            plans = new Plan[getCount()];
            skipped = new String[getCount()];
            for (int i = 0; i < getCount(); i++) {
                Video v = getItem(i);
                plans[i] = Plan.of(v, options);
                skipped[i] = app.skip(v, options);
            }
        }
        int selected = 0, ready = 0;
        long input = 0, output = 0;
        for (int i = 0; i < getCount(); i++) {
            if (!app.selected[i]) continue;
            selected++;
            if (skipped[i] != null) continue;
            ready++;
            input += getItem(i).bytes();
            output += plans[i].estimate();
        }
        return new Preview(selected, ready, input, output);
    }

    @Override public int getCount() {
        if (app.batch != null) return app.batch.jobs.size();
        return app.scan == null ? 0 : app.scan.videos().size();
    }

    @Override public Video getItem(int i) {
        return app.batch == null ? app.scan.videos().get(i) : app.batch.jobs.get(i).video;
    }

    @Override public long getItemId(int i) { return i; }

    @Override public View getView(int i, View recycled, ViewGroup parent) {
        View row = recycled != null ? recycled
                : LayoutInflater.from(parent.getContext()).inflate(R.layout.row, parent, false);
        TextView name = row.findViewById(R.id.name);
        TextView detail = row.findViewById(R.id.detail);
        TextView result = row.findViewById(R.id.estimate);
        CheckBox check = row.findViewById(R.id.checked);
        Video v = getItem(i);
        name.setText(v.name());
        detail.setText(Plan.time(v.ms()) + " · " + v.width() + " × " + v.height() + " · " + Plan.bytes(v.bytes()));
        int color = R.color.accent;
        if (app.batch == null) {
            check.setVisibility(View.VISIBLE);
            check.setChecked(app.selected[i]);
            if (skipped[i] != null) {
                result.setText("跳过 · " + skipped[i]);
                color = R.color.muted;
            } else {
                result.setText("预计 " + Plan.bytes(plans[i].estimate()) + " · 视频 "
                        + plans[i].videoRate() / 1000 + " kbps");
            }
        } else {
            check.setVisibility(View.GONE);
            Job j = app.batch.jobs.get(i);
            result.setText(j.label() + (j.note.isEmpty() ? "" : " · " + j.note));
            if (j.state == Job.State.ERROR) color = R.color.danger;
            else if (!j.active() && j.state != Job.State.DONE) color = R.color.muted;
        }
        result.setTextColor(app.getColor(color));
        return row;
    }
}
