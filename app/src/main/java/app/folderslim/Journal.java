package app.folderslim;

import android.content.Context;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Application-private checkpoint. Never include it in backup, notifications or analytics. */
final class Journal {
    private final AtomicFile file;

    Journal(Context context) {
        file = new AtomicFile(new File(context.getNoBackupFilesDir(), "queue.json"));
    }

    static byte[] encode(Batch b) {
        Options o = b.options;
        try {
            JSONObject root = new JSONObject().put("tree", b.tree).put("mode", o.mode().name())
                    .put("value", o.value()).put("edge", o.edge()).put("fps", o.fps())
                    .put("hevc", o.hevc()).put("parallel", o.parallelism());
            JSONArray jobs = new JSONArray();
            for (Job j : b.jobs) {
                Video v = j.video;
                jobs.put(new JSONArray().put(v.uri()).put(v.name()).put(v.bytes()).put(v.modified())
                        .put(v.ms()).put(v.width()).put(v.height()).put(v.audio()).put(v.mime())
                        .put(j.state.name()).put(j.written).put(j.note).put(j.output));
            }
            return root.put("jobs", jobs).toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException impossible) {
            throw new IllegalArgumentException(impossible);
        }
    }

    synchronized void write(byte[] bytes) throws IOException {
        FileOutputStream stream = file.startWrite();
        try {
            stream.write(bytes);
            file.finishWrite(stream);
        } catch (IOException e) {
            file.failWrite(stream);
            throw e;
        }
    }

    synchronized Batch load() throws IOException, JSONException {
        byte[] bytes;
        try {
            bytes = file.readFully();
        } catch (FileNotFoundException empty) {
            return null;
        }
        JSONObject root = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        Options o = new Options(Options.Mode.valueOf(root.getString("mode")), root.getInt("value"),
                root.getInt("edge"), root.getInt("fps"), root.getBoolean("hevc"), root.getInt("parallel"));
        Batch b = new Batch(root.getString("tree"), o);
        JSONArray jobs = root.getJSONArray("jobs");
        for (int i = 0; i < jobs.length(); i++) {
            JSONArray v = jobs.getJSONArray(i);
            Job j = new Job(new Video(v.getString(0), v.getString(1), v.getLong(2), v.getLong(3),
                    v.getLong(4), v.getInt(5), v.getInt(6), v.getBoolean(7), v.optString(8)));
            j.state = Job.State.valueOf(v.getString(9));
            j.written = v.getLong(10);
            j.note = v.getString(11);
            j.output = v.getString(12);
            j.recover();
            b.jobs.add(j);
        }
        return b;
    }

    synchronized void clear() { file.delete(); }
}
