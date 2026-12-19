package app.folderslim;

record Options(Mode mode, int value, int edge, int fps, boolean hevc, int parallelism) {
    enum Mode { AUTO, SIZE, PERCENT, RATE }

    static final Options DEFAULT = new Options(Mode.AUTO, 0, 720, 30, false, 1);

    Options {
        boolean valid = switch (mode) {
            case AUTO -> value == 0;
            case SIZE -> value >= 1 && value <= 102400;
            case PERCENT -> value >= 1 && value <= 99;
            case RATE -> value >= 100 && value <= 100000;
        };
        if (!valid || parallelism < 1 || parallelism > 3 || edge < 0 || fps < 0)
            throw new IllegalArgumentException("请检查压缩参数");
    }

    String codec() { return hevc ? "H.265" : "H.264"; }
    String mime() { return hevc ? "video/hevc" : "video/avc"; }

    String description() {
        String goal = switch (mode) {
            case AUTO -> "智能压缩";
            case SIZE -> "最多 " + value + " MB";
            case PERCENT -> "原大小的 " + value + "%";
            case RATE -> value + " kbps";
        };
        return goal + " · " + (edge == 0 ? "原尺寸" : edge + "p") + " · "
                + (fps == 0 ? "原帧率" : fps + " fps") + " · " + codec();
    }
}
