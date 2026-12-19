package app.folderslim;

import android.app.Instrumentation;
import android.content.Intent;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.SystemClock;
import android.provider.DocumentsContract;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class CompressionTest {
    private final Instrumentation device = InstrumentationRegistry.getInstrumentation();
    private final SlimApp app = (SlimApp) device.getTargetContext().getApplicationContext();

    private void waitForIdle() {
        long end = SystemClock.uptimeMillis() + 120_000;
        AtomicBoolean idle = new AtomicBoolean();
        while (SystemClock.uptimeMillis() < end) {
            device.runOnMainSync(() -> idle.set(!app.loading && !app.scanning && !app.running));
            if (idle.get()) return;
            SystemClock.sleep(150);
        }
        fail("Timed out: " + app.status);
    }

    @Test public void compressFolderAndSkipSecondExport() throws Exception {
        String id = "sample-" + UUID.randomUUID().toString().replace("-", "");
        String tree = DocumentsContract.buildTreeDocumentUri(SampleDocuments.ID, id).toString();
        File folder = new File(app.getCacheDir(), id);
        assertTrue(new File(folder, "sub").mkdirs());
        File video = new File(folder, "sub/clip.mp4");
        try (InputStream in = device.getContext().getAssets().open("sample.mp4");
             FileOutputStream out = new FileOutputStream(video)) {
            byte[] buffer = new byte[32768];
            int n;
            while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
        }
        long original = video.length();
        assertTrue(original > 1_000_000);
        MainActivity activity = (MainActivity) device.startActivitySync(new Intent(app, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            waitForIdle();
            device.runOnMainSync(() -> {
                app.recursive = true;
                app.scan(tree);
            });
            waitForIdle();
            assertNotNull(app.status, app.scan);
            assertEquals(1, app.scan.videos().size());
            Video v = app.scan.videos().get(0);
            assertTrue(v.audio());
            assertEquals("sub/clip.mp4", v.name());
            Options options = new Options(Options.Mode.SIZE, 1, 480, 30, false, 1);
            assertNull(app.skip(v, options));
            device.runOnMainSync(() -> app.begin(options));
            waitForIdle();
            Job result = app.batch.jobs.get(0);
            assertEquals(app.status + " / " + result.note, Job.State.DONE, result.state);
            assertTrue(result.written > 0 && result.written <= 1_000_000);
            assertEquals(original, video.length());
            assertEquals(1, new File(folder, "Compressed").listFiles().length);
            MediaMetadataRetriever metadata = new MediaMetadataRetriever();
            try {
                metadata.setDataSource(app, Uri.parse(result.output));
                assertEquals("yes", metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO));
                assertEquals("480", metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
                long ms = Long.parseLong(metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                assertTrue("duration " + ms, Math.abs(ms - v.ms()) < 300);
                long frames = Long.parseLong(metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT));
                assertTrue("frames " + frames, frames > 0 && frames <= 30 * ms / 1000 + 2);
            } finally {
                metadata.release();
            }
            device.runOnMainSync(() -> app.scan(tree));
            waitForIdle();
            assertEquals(1, app.scan.videos().size());
            assertEquals("相同设置已导出", app.skip(app.scan.videos().get(0), options));
        } finally {
            device.runOnMainSync(() -> {
                app.clear();
                activity.finish();
            });
        }
    }
}
