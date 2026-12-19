package app.folderslim;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

final class FileNames {
    private FileNames() {}

    static String output(Video video, Options o) {
        // Exclude concurrency and display name. A changed source or encoding plan is a new export.
        String id = video.uri() + "|" + video.bytes() + "|" + video.modified() + "|" + video.ms()
                + "|" + o.mode() + "|" + o.value() + "|" + o.edge() + "|" + o.fps() + "|" + o.hevc();
        StringBuilder token = new StringBuilder();
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(id.getBytes(StandardCharsets.UTF_8));
            for (int i = 0; i < 8; i++) token.append(Integer.toHexString((hash[i] & 255) + 256).substring(1));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
        String name = video.name();
        String base = VideoFiles.safeBaseName(name.substring(name.lastIndexOf('/') + 1));
        if (base.codePointCount(0, base.length()) > 45) base = base.substring(0, base.offsetByCodePoints(0, 45));
        return base + "_slim_" + token + ".mp4";
    }
}
