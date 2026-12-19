package app.folderslim;

/** Display dimensions already account for rotation. Unknown size, time or dimensions use zero. */
record Video(String uri, String name, long bytes, long modified, long ms, int width, int height,
             boolean audio, String mime) {
    int shortSide() {
        return Math.min(width, height);
    }
}
