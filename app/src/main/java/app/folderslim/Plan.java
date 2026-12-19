package app.folderslim;

import java.util.Locale;

/** One plan shared by preview, encoder and final size validation. MB is decimal. */
record Plan(int videoRate, int audioRate, int outputHeight, long estimate, long limit, String skip) {
    static final int MIN_VIDEO = 100_000;
    private static final double HEADROOM = 0.94;
    private static final double OVERHEAD = 1.015;

    private static Plan skipped(String reason) {
        return new Plan(0, 0, 0, 0, 0, reason);
    }

    static Plan of(Video v, Options o) {
        if (v.bytes() <= 0) return skipped("原大小未知，无法核对压缩效果");
        long cap = switch (o.mode()) {
            case SIZE -> o.value() * 1_000_000L;
            case PERCENT -> v.bytes() / 100 * o.value() + v.bytes() % 100 * o.value() / 100;
            default -> 0;
        };
        if (o.mode() == Options.Mode.SIZE && v.bytes() <= cap) return skipped("已在大小上限内");
        if (v.ms() <= 0 || v.shortSide() <= 0) return skipped("无法读取时长或分辨率");
        double sourceRate = v.bytes() * 8000d / v.ms();
        boolean capped = o.mode() == Options.Mode.SIZE || o.mode() == Options.Mode.PERCENT;
        double budget = capped ? cap * 8000d / v.ms() * HEADROOM : sourceRate * 0.76;
        int audio = !v.audio() ? 0 : budget < 240_000 ? 48_000 : budget < 400_000 ? 64_000 : 96_000;
        if (o.mode() == Options.Mode.RATE && v.audio()) audio = 96_000;

        int side = o.edge() == 0 ? v.shortSide() : Math.min(v.shortSide(), o.edge());
        int height = side == v.shortSide() ? 0
                : Math.max(2, 2 * (int) Math.round(v.height() * (double) side / v.shortSide() / 2));
        int maxRate = side <= 480 ? 1_000_000 : side <= 720 ? 2_000_000
                : side <= 1080 ? 4_000_000 : side <= 1440 ? 8_000_000 : 20_000_000;
        if (o.hevc()) maxRate = maxRate * 3 / 4;
        if (o.fps() == 60 || o.fps() == 0) maxRate = maxRate * 3 / 2;
        int rate = o.mode() == Options.Mode.RATE ? o.value() * 1000
                : (int) Math.min(maxRate, budget - audio);
        if (rate < MIN_VIDEO) {
            if (capped) return skipped("目标过小，建议至少 "
                    + bytes((long) Math.ceil((MIN_VIDEO + audio) * v.ms() / 8000d / HEADROOM)));
            return skipped("原码率已经很低");
        }
        long estimate = estimate(rate, audio, v.ms());
        if (estimate >= v.bytes()) return skipped("预计不会变小");
        return new Plan(rate, audio, height, estimate, cap, null);
    }

    private static long estimate(int video, int audio, long ms) {
        return (long) Math.ceil((video + (double) audio) * ms / 8000d * OVERHEAD);
    }

    boolean accepts(long actual, long source) {
        return skip == null && actual > 0 && actual < source && (limit == 0 || actual <= limit);
    }

    Plan retry(long actual, long ms) {
        if (limit <= 0 || actual <= limit || videoRate <= MIN_VIDEO) return null;
        int rate = Math.max(MIN_VIDEO,
                (int) ((videoRate + audioRate) * (double) limit / actual * 0.90 - audioRate));
        return new Plan(rate, audioRate, outputHeight, estimate(rate, audioRate, ms), limit, null);
    }

    static String bytes(long n) {
        if (n >= 1_000_000_000L) return String.format(Locale.ROOT, "%.2f GB", n / 1e9);
        if (n >= 1_000_000) return String.format(Locale.ROOT, "%.1f MB", n / 1e6);
        if (n >= 1000) return String.format(Locale.ROOT, "%.1f KB", n / 1e3);
        return n + " B";
    }

    static String time(long ms) {
        long s = Math.max(0, ms / 1000);
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s/3600, s/60%60, s%60)
                : String.format(Locale.ROOT, "%02d:%02d", s/60, s%60);
    }
}
