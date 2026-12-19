package app.folderslim;

import java.util.ArrayList;
import java.util.List;

final class Batch {
    final String tree;
    final Options options;
    final List<Job> jobs = new ArrayList<>();
    int next;

    Batch(String tree, Options options) {
        this.tree = tree;
        this.options = options;
    }

    Job take() {
        while (next < jobs.size()) {
            Job job = jobs.get(next++);
            if (job.state == Job.State.WAITING) return job;
        }
        return null;
    }

    void retryErrors() {
        for (Job j : jobs) {
            if (j.state == Job.State.ERROR || j.state == Job.State.CANCELLED) {
                j.set(Job.State.WAITING, "");
            }
        }
        next = 0;
    }

    Summary summary() {
        int done = 0, skipped = 0, failed = 0, cancelled = 0, left = 0;
        long source = 0, output = 0, totalMs = 0, completeMs = 0;
        for (Job j : jobs) {
            long weight = Math.max(1, j.video.ms());
            totalMs += weight;
            completeMs += j.finished() ? weight : (long) (weight * (j.progress / 100d));
            switch (j.state) {
                case DONE -> {
                    done++;
                    source += j.video.bytes();
                    output += j.written;
                }
                case SKIPPED -> skipped++;
                case ERROR -> failed++;
                case CANCELLED -> cancelled++;
                default -> left++;
            }
        }
        return new Summary(done, skipped, failed, cancelled, left, source, output, totalMs, completeMs);
    }

    record Summary(int done, int skipped, int failed, int cancelled, int left, long source,
                   long output, long totalMs, long completeMs) {
        int percent() {
            if (totalMs == 0) return 0;
            return left == 0 ? 100 : Math.min(99, (int) (completeMs * 100d / totalMs));
        }
        String report() {
            return "完成 " + done + "   跳过 " + skipped + "   失败 " + failed
                    + (cancelled > 0 ? "   取消 " + cancelled : "")
                    + (left > 0 ? "   剩余 " + left : "")
                    + (done > 0 ? "\n" + Plan.bytes(source) + " → " + Plan.bytes(output)
                    + "   副本小了 " + Plan.bytes(source - output) : "");
        }
    }
}
