package app.folderslim;

import java.util.Locale;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public final class VideoFiles {
    private static final Set<String> EXTENSIONS = new HashSet<>(Arrays.asList(
            "mp4", "m4v", "mov", "mkv", "webm", "avi", "3gp", "ts", "mts", "m2ts"
    ));

    private VideoFiles() {
    }

    public static boolean isVideo(String mimeType, String name) {
        if (mimeType != null && mimeType.toLowerCase(Locale.ROOT).startsWith("video/")) {
            return true;
        }
        if (name == null) {
            return false;
        }
        int dot = name.lastIndexOf('.');
        return dot >= 0 && dot < name.length() - 1
                && EXTENSIONS.contains(name.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    public static String baseName(String name) {
        if (name == null || name.trim().isEmpty()) {
            return "video";
        }
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    public static String safeBaseName(String name) {
        String value = baseName(name).replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        return value.isEmpty() ? "video" : value;
    }
}
