package app.folderslim;

import android.content.Context;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.net.Uri;
import android.os.Build;

import androidx.annotation.OptIn;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.effect.Presentation;
import androidx.media3.transformer.AudioEncoderSettings;
import androidx.media3.transformer.Composition;
import androidx.media3.transformer.DefaultEncoderFactory;
import androidx.media3.transformer.EditedMediaItem;
import androidx.media3.transformer.Effects;
import androidx.media3.transformer.EncoderSelector;
import androidx.media3.transformer.ExportException;
import androidx.media3.transformer.ExportResult;
import androidx.media3.transformer.ProgressHolder;
import androidx.media3.transformer.Transformer;
import androidx.media3.transformer.VideoEncoderSettings;

import java.io.File;
import java.util.Collections;
import java.util.Locale;

@OptIn(markerClass = UnstableApi.class)
final class Transcoder {
    record Result(String encoder, String codec, int frames, boolean valid) {}
    interface Listener {
        void completed(Result result);
        void failed(String message, boolean codecFailure);
    }

    private final Transformer engine;
    private final ProgressHolder progress = new ProgressHolder();

    // Codec capabilities are upper bounds. On a runtime allocation failure the queue retries serially.
    static int capacity(Options options) {
        if (options.parallelism() == 1 || Build.VERSION.SDK_INT < 29) return 1;
        try {
            for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                if (!info.isEncoder() || !info.isHardwareAccelerated()) continue;
                for (String mime : info.getSupportedTypes()) {
                    if (mime.equalsIgnoreCase(options.mime())) {
                        int max = info.getCapabilitiesForType(mime).getMaxSupportedInstances();
                        return Math.max(1, Math.min(max, options.parallelism()));
                    }
                }
            }
        } catch (RuntimeException ignored) { /* Some vendors do not report valid capabilities. */ }
        return 1;
    }

    Transcoder(Context context, Options opts, Plan plan, Listener listener) {
        DefaultEncoderFactory.Builder codecs = new DefaultEncoderFactory.Builder(context)
                .setVideoEncoderSelector(EncoderSelector.DEFAULT)
                .setRequestedVideoEncoderSettings(new VideoEncoderSettings.Builder()
                        .setBitrate(plan.videoRate()).build());
        if (plan.audioRate() > 0) {
            codecs.setRequestedAudioEncoderSettings(new AudioEncoderSettings.Builder()
                    .setBitrate(plan.audioRate()).build());
        }
        engine = new Transformer.Builder(context)
                .setEncoderFactory(codecs.build())
                .setVideoMimeType(opts.mime())
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(new Transformer.Listener() {
                    @Override public void onCompleted(Composition composition, ExportResult r) {
                        String name = r.videoEncoderName == null ? "未知编码器" : r.videoEncoderName;
                        String mime = MimeTypes.VIDEO_H265.equals(r.videoMimeType) ? "H.265"
                                : MimeTypes.VIDEO_H264.equals(r.videoMimeType) ? "H.264" : "视频";
                        listener.completed(new Result(name, mime, r.videoFrameCount,
                                r.videoFrameCount > 0 && r.width > 0 && r.height > 0
                                        && (plan.audioRate() <= 0 || r.audioMimeType != null)));
                    }

                    @Override public void onError(Composition composition, ExportResult r, ExportException e) {
                        int code = e.errorCode;
                        boolean codec = code >= 3000 && code < 6000;
                        String hint = codec ? "编解码失败，可尝试 H.264 或降低分辨率"
                                : code >= 7000 ? "封装失败，请检查空间或原视频" : "无法转码，请检查视频与授权";
                        listener.failed(hint + " (" + code + ")", codec);
                    }
                }).build();
    }

    void start(Video v, Options o, Plan plan, File dest) {
        EditedMediaItem.Builder item = new EditedMediaItem.Builder(MediaItem.fromUri(Uri.parse(v.uri())));
        if (o.fps() > 0) item.setFrameRate(o.fps());
        if (plan.outputHeight() > 0) {
            item.setEffects(new Effects(Collections.emptyList(),
                    Collections.singletonList(Presentation.createForHeight(plan.outputHeight()))));
        }
        engine.start(item.build(), dest.getAbsolutePath());
    }

    int progress() {
        return engine.getProgress(progress) == Transformer.PROGRESS_STATE_AVAILABLE ? progress.progress : 0;
    }

    void cancel() {
        try { engine.cancel(); } catch (RuntimeException ignored) {}
    }

    static String speed(long duration, long elapsed) {
        return String.format(Locale.ROOT, "%.1f×", duration / (double) Math.max(1, elapsed));
    }
}
