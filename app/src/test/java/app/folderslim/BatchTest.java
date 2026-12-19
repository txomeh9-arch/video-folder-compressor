package app.folderslim;

import org.junit.Test;
import static org.junit.Assert.*;

public class BatchTest {
    private final Batch batch = new Batch("tree", Options.DEFAULT);

    private Job add(Job.State state, long ms) {
        Job job = new Job(PlanTest.source(2_000_000, ms));
        job.set(state, "");
        batch.jobs.add(job);
        return job;
    }

    @Test public void weightedProgressAndRecovery() {
        Job done = add(Job.State.DONE, 10_000);
        done.written = 800_000;
        Job active = add(Job.State.ENCODING, 90_000);
        active.progress = 50;
        assertEquals(55, batch.summary().percent());
        active.recover();
        done.recover();
        assertEquals(10, batch.summary().percent());
        assertSame(active, batch.take());
        assertNull(batch.take());
        assertEquals(800_000, batch.summary().output());
        assertEquals(2_000_000, batch.summary().source());
    }

    @Test public void retryLeavesCompletedAndSkippedIntact() {
        add(Job.State.DONE, 200);
        add(Job.State.SKIPPED, 100);
        Job error = add(Job.State.ERROR, 40);
        Job cancelled = add(Job.State.CANCELLED, 60);
        assertEquals(100, batch.summary().percent());
        assertEquals(1, batch.summary().failed());
        assertEquals(1, batch.summary().cancelled());
        batch.retryErrors();
        assertSame(error, batch.take());
        assertSame(cancelled, batch.take());
        assertNull(batch.take());
        assertEquals(2, batch.summary().left());
        assertEquals(1, batch.summary().skipped());
    }

    @Test public void stableOutputIdentityIndependentOfWorkerCount() {
        Video v = PlanTest.source(5_000_000, 5_000);
        String first = FileNames.output(v, Options.DEFAULT);
        assertEquals(first, FileNames.output(v, new Options(Options.Mode.AUTO, 0, 720, 30, false, 3)));
        assertNotEquals(first, FileNames.output(v, PlanTest.goal(Options.Mode.SIZE, 1)));
        assertNotEquals(first, FileNames.output(PlanTest.source(5_000_001, 5_000), Options.DEFAULT));
        assertNotEquals(first, FileNames.output(new Video("other", v.name(), v.bytes(), v.modified(),
                v.ms(), v.width(), v.height(), v.audio(), v.mime()), Options.DEFAULT));
    }
}
