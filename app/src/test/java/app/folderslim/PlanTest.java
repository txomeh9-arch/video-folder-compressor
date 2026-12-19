package app.folderslim;

import org.junit.Test;

import static org.junit.Assert.*;

public class PlanTest {
    static Video source(long size, long duration) {
        return new Video("clip", "a.mp4", size, 10, duration, 1920, 1080, true, "video/mp4");
    }

    static Options goal(Options.Mode mode, int value) {
        return new Options(mode, value, 720, 30, false, 1);
    }

    @Test public void budgetIncludesAudioAndMuxing() {
        Plan p = Plan.of(source(600_000_000, 600_000), goal(Options.Mode.SIZE, 50));
        assertNull(p.skip());
        assertEquals(50_000_000, p.limit());
        assertEquals(96_000, p.audioRate());
        assertTrue(p.estimate() < p.limit());
        assertTrue(p.estimate() > 45_000_000);
        assertTrue(p.accepts(50_000_000, 600_000_000));
        assertFalse(p.accepts(50_000_001, 600_000_000));
        Plan next = p.retry(56_000_000, 600_000);
        assertNotNull(next);
        assertTrue(next.videoRate() < p.videoRate());
        assertEquals(p.limit(), next.limit());
        assertNull(p.retry(40_000_000, 600_000));
    }

    @Test public void percentageIsPerVideoAndNeverRoundsUp() {
        Options opts = goal(Options.Mode.PERCENT, 29);
        assertEquals(29_000_000L, Plan.of(source(100_000_000, 60_000), opts).limit());
        assertEquals(58_000_000L, Plan.of(source(200_000_001, 60_000), opts).limit());
        assertEquals(5_800_000_000L, Plan.of(source(20_000_000_000L, 60_000), opts).limit());
    }

    @Test public void noAudioOrUpscalingAndPortraitPreserved() {
        Video small = new Video("clip", "a.mp4", 10_000_000, 0, 5_000, 640, 360, false, null);
        Plan p = Plan.of(small, Options.DEFAULT);
        assertEquals(0, p.outputHeight());
        assertEquals(0, p.audioRate());
        Video portrait = new Video("clip", "a.mp4", 10_000_000, 0, 5_000, 1080, 1920, true, null);
        assertEquals(1280, Plan.of(portrait, Options.DEFAULT).outputHeight());
    }

    @Test public void skipUnknownUnattainableAndAlreadySmall() {
        Options opts = goal(Options.Mode.SIZE, 5);
        assertNotNull(Plan.of(source(0, 10_000), opts).skip());
        assertNotNull(Plan.of(source(9_000_000, 0), opts).skip());
        assertNotNull(Plan.of(source(5_000_000, 60_000), opts).skip());
        assertNotNull(Plan.of(source(500_000_000, 3_600_000), opts).skip());
    }

    @Test public void rateIsInKbpsAndOutputMustShrink() {
        Video src = source(10_000_000, 10_000);
        Plan p = Plan.of(src, goal(Options.Mode.RATE, 800));
        assertEquals(800_000, p.videoRate());
        assertFalse(p.accepts(0, src.bytes()));
        assertFalse(p.accepts(src.bytes(), src.bytes()));
        assertTrue(p.accepts(1_000_000, src.bytes()));
        assertNotNull(Plan.of(src, goal(Options.Mode.RATE, 10_000)).skip());
    }

    @Test public void invalidSettingsRejected() {
        assertThrows(IllegalArgumentException.class, () -> goal(Options.Mode.PERCENT, 100));
        assertThrows(IllegalArgumentException.class, () -> goal(Options.Mode.SIZE, 0));
        assertThrows(IllegalArgumentException.class, () -> goal(Options.Mode.RATE, 100_001));
    }
}
