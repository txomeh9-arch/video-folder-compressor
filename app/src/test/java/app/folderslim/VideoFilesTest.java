package app.folderslim;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class VideoFilesTest {
    @Test
    public void detectsMimeTypeAndExtension() {
        assertTrue(VideoFiles.isVideo("video/mp4", "no-extension"));
        assertTrue(VideoFiles.isVideo(null, "clip.MKV"));
        assertFalse(VideoFiles.isVideo("image/jpeg", "photo.jpg"));
    }

    @Test
    public void createsSafeBaseNames() {
        assertEquals("holiday", VideoFiles.safeBaseName("holiday.mp4"));
        assertEquals("a_b", VideoFiles.safeBaseName("a:b.mov"));
        assertEquals("video", VideoFiles.safeBaseName(null));
    }
}
