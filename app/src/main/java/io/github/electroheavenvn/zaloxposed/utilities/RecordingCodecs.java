package io.github.electroheavenvn.zaloxposed.utilities;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.os.Build;

import java.util.Locale;

/**
 * Codec / bitrate / quality helpers for the advanced call-recording port.
 *
 * <p>All persisted values live in the ordinary {@link Config} store; this class
 * never adds a key to Config.java itself. The master switch of the whole port
 * is {@code call_recording_plus_auto} (the "Advanced call recording" setting),
 * which defaults to OFF.</p>
 */
public final class RecordingCodecs
{
    private RecordingCodecs() { }

    // ---- config keys (declared here only; Config.java is untouched) ----

    /** Master gate of every advanced call-recording feature. */
    public static final String KEY_MASTER = "call_recording_plus_auto";

    public static final String KEY_AUDIO_CODEC = "call_codec_audio";          // aac | opus
    public static final String KEY_AAC_KBPS = "call_codec_aac_kbps";         // 32..128
    public static final String KEY_OPUS_KBPS = "call_codec_opus_kbps";       // 12..48
    public static final String KEY_VIDEO_CODEC = "call_codec_video";         // avc | hevc
    public static final String KEY_VIDEO_QUALITY = "call_codec_video_quality"; // 0..2
    /** Optional video bitrate override in kbps; &lt;= 0 uses the quality preset. */
    public static final String KEY_VIDEO_KBPS = "call_codec_video_kbps";

    // ---- audio ----

    /** AAC in an m4a (default, plays everywhere). */
    public static final String AAC = "aac";
    /** Opus in an ogg (voice calls only, API 29+). */
    public static final String OPUS = "opus";

    public static final int[] AAC_KBPS = { 32, 48, 64, 96, 128 };
    public static final int[] OPUS_KBPS = { 12, 16, 24, 32, 48 };
    public static final int AAC_DEFAULT_KBPS = 64;
    public static final int OPUS_DEFAULT_KBPS = 16;

    private static final int[] OPUS_RATES = { 8000, 12000, 16000, 24000, 48000 };

    /** Normalises a stored value to {@link #AAC} or {@link #OPUS}; unknown values become AAC. */
    public static String audioCodec(String stored)
    {
        return OPUS.equalsIgnoreCase(stored == null ? null : stored.trim()) ? OPUS : AAC;
    }

    public static int[] audioPresets(String codec)
    {
        return (OPUS.equals(audioCodec(codec)) ? OPUS_KBPS : AAC_KBPS).clone();
    }

    public static int defaultAudioKbps(String codec)
    {
        return OPUS.equals(audioCodec(codec)) ? OPUS_DEFAULT_KBPS : AAC_DEFAULT_KBPS;
    }

    /** Snaps a kbps value to the nearest preset of {@code codec}; non-positive gives the default. */
    public static int snapAudioKbps(String codec, int kbps)
    {
        if (kbps <= 0)
            return defaultAudioKbps(codec);
        int[] presets = OPUS.equals(audioCodec(codec)) ? OPUS_KBPS : AAC_KBPS;
        int best = presets[0];
        for (int preset : presets)
        {
            if (Math.abs(preset - kbps) < Math.abs(best - kbps))
                best = preset;
        }
        return best;
    }

    /** AAC encoder bitrate in bit/s; 64 kbps stereo keeps the earlier 96 kbps behaviour. */
    public static int aacBitRate(int kbps, int channels)
    {
        if (kbps == AAC_DEFAULT_KBPS && channels >= 2)
            return 96_000;
        return kbps * 1000;
    }

    public static boolean opusAcceptsRate(int sampleRate)
    {
        for (int rate : OPUS_RATES)
        {
            if (rate == sampleRate)
                return true;
        }
        return false;
    }

    /** Sample rate for the Opus encoder: the WAV rate when accepted, else 16/48 kHz. */
    public static int opusSampleRate(int wavRate, int kbps)
    {
        if (opusAcceptsRate(wavRate))
            return wavRate;
        return kbps <= 16 ? 16000 : 48000;
    }

    public static String audioExtension(String codec)
    {
        return OPUS.equals(audioCodec(codec)) ? "ogg" : "m4a";
    }

    public static String audioLabel(String codec)
    {
        return OPUS.equals(audioCodec(codec)) ? "Opus" : "AAC";
    }

    /** Estimated size per minute, e.g. {@code ~0,12 MB/phút} or {@code ~0.12 MB/min}. */
    public static String mbPerMinute(int kbps, boolean vietnamese)
    {
        String value = String.format(Locale.ROOT, "%.2f", kbps * 60 / 8.0 / 1000.0);
        return vietnamese ? "~" + value.replace('.', ',') + " MB/phút" : "~" + value + " MB/min";
    }

    // ---- video ----

    /** H.264 (default, plays everywhere). */
    public static final String AVC = "avc";
    /** H.265 (smaller files at the same resolution and fps). */
    public static final String HEVC = "hevc";

    /** Width / height / fps of Low / Standard / High. */
    public static final int[][] VIDEO_QUALITIES = {
        { 480, 854, 15 },
        { 720, 1280, 20 },
        { 720, 1280, 30 },
    };
    public static final int DEFAULT_VIDEO_LEVEL = 1;

    public static final int[] AVC_BIT_RATES = { 1_500_000, 3_000_000, 5_000_000 };
    public static final int[] HEVC_BIT_RATES = { 900_000, 1_800_000, 3_000_000 };

    public static String videoCodec(String stored)
    {
        return HEVC.equalsIgnoreCase(stored == null ? null : stored.trim()) ? HEVC : AVC;
    }

    public static int normalizeQuality(int level)
    {
        return level >= 0 && level < VIDEO_QUALITIES.length ? level : DEFAULT_VIDEO_LEVEL;
    }

    /** Video bitrate in bit/s of a level (out of range: Standard) in {@code codec}. */
    public static int videoBitRate(int level, String codec)
    {
        int index = normalizeQuality(level);
        return (HEVC.equals(videoCodec(codec)) ? HEVC_BIT_RATES : AVC_BIT_RATES)[index];
    }

    public static String videoLabel(String codec)
    {
        return HEVC.equals(videoCodec(codec)) ? "H.265" : "H.264";
    }

    /** A bitrate in Mbps for labels: "3", "1.5", "0.9". */
    public static String mbps(int bitRate)
    {
        int tenths = Math.round(bitRate / 100_000f);
        return tenths % 10 == 0 ? String.valueOf(tenths / 10) : (tenths / 10) + "." + (tenths % 10);
    }

    public static String videoMime(String codec)
    {
        return HEVC.equals(videoCodec(codec)) ? MediaFormat.MIMETYPE_VIDEO_HEVC : MediaFormat.MIMETYPE_VIDEO_AVC;
    }

    public static String audioMime(String codec)
    {
        return OPUS.equals(audioCodec(codec)) ? MediaFormat.MIMETYPE_AUDIO_OPUS : MediaFormat.MIMETYPE_AUDIO_AAC;
    }

    // ---- device support (fail-closed; any failure means "no") ----

    private static volatile Boolean opusSupported;
    private static volatile Boolean hevcSupported;

    public static boolean canEncodeOpus()
    {
        Boolean known = opusSupported;
        if (known == null)
        {
            known = Build.VERSION.SDK_INT >= 29 && hasEncoder(MediaFormat.MIMETYPE_AUDIO_OPUS);
            opusSupported = known;
        }
        return known;
    }

    public static boolean canEncodeHevc()
    {
        Boolean known = hevcSupported;
        if (known == null)
        {
            known = hasEncoder(MediaFormat.MIMETYPE_VIDEO_HEVC);
            hevcSupported = known;
        }
        return known;
    }

    private static boolean hasEncoder(String mime)
    {
        try
        {
            for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos())
            {
                if (!info.isEncoder())
                    continue;
                for (String type : info.getSupportedTypes())
                {
                    if (type.equalsIgnoreCase(mime))
                        return true;
                }
            }
        }
        catch (Throwable ignored) { }
        return false;
    }

    // ---- Config-backed accessors ----

    /** Master switch exposed as "Advanced call recording" in settings. */
    public static boolean isMasterEnabled()
    {
        return Boolean.TRUE.equals(Config.get(KEY_MASTER, false));
    }

    private static int intConfig(String key, int fallback)
    {
        try
        {
            Object value = Config.get(key, fallback);
            if (value instanceof Number)
                return ((Number)value).intValue();
        }
        catch (Throwable ignored) { }
        return fallback;
    }

    private static String stringConfig(String key, String fallback)
    {
        try
        {
            Object value = Config.get(key, fallback);
            if (value instanceof String)
                return (String)value;
        }
        catch (Throwable ignored) { }
        return fallback;
    }

    /** Stored audio codec (regardless of device support). */
    public static String storedAudioCodec()
    {
        return audioCodec(stringConfig(KEY_AUDIO_CODEC, AAC));
    }

    public static void setStoredAudioCodec(String codec)
    {
        Config.set(KEY_AUDIO_CODEC, audioCodec(codec));
    }

    /** Codec actually usable for a voice recording: Opus falls back to AAC when unavailable. */
    public static String effectiveAudioCodec()
    {
        String codec = storedAudioCodec();
        return OPUS.equals(codec) && !canEncodeOpus() ? AAC : codec;
    }

    /** Bitrate in kbps of {@code codec}, snapped to its presets. */
    public static int audioKbps(String codec)
    {
        String normal = audioCodec(codec);
        String key = OPUS.equals(normal) ? KEY_OPUS_KBPS : KEY_AAC_KBPS;
        return snapAudioKbps(normal, intConfig(key, defaultAudioKbps(normal)));
    }

    public static void setAudioKbps(String codec, int kbps)
    {
        String normal = audioCodec(codec);
        Config.set(OPUS.equals(normal) ? KEY_OPUS_KBPS : KEY_AAC_KBPS,
            snapAudioKbps(normal, kbps));
    }

    /** Stored video codec (regardless of device support). */
    public static String storedVideoCodec()
    {
        return videoCodec(stringConfig(KEY_VIDEO_CODEC, AVC));
    }

    public static void setStoredVideoCodec(String codec)
    {
        Config.set(KEY_VIDEO_CODEC, videoCodec(codec));
    }

    /** Codec a video recording starts with: H.265 falls back to H.264 without an encoder. */
    public static String effectiveVideoCodec()
    {
        String codec = storedVideoCodec();
        return HEVC.equals(codec) && !canEncodeHevc() ? AVC : codec;
    }

    public static int videoQuality()
    {
        return normalizeQuality(intConfig(KEY_VIDEO_QUALITY, DEFAULT_VIDEO_LEVEL));
    }

    public static void setVideoQuality(int level)
    {
        Config.set(KEY_VIDEO_QUALITY, normalizeQuality(level));
    }

    /** Effective video bitrate in bit/s, honouring the optional kbps override. */
    public static int effectiveVideoBitRate(String codec, int level)
    {
        int override = intConfig(KEY_VIDEO_KBPS, 0);
        return override > 0 ? override * 1000 : videoBitRate(level, codec);
    }

    public static void setVideoKbps(int kbps)
    {
        Config.set(KEY_VIDEO_KBPS, Math.max(0, kbps));
    }

    /**
     * Streaming linear resampler for interleaved 16-bit little-endian PCM.
     * Feeding in chunks produces the same output as feeding everything at once.
     */
    public static final class Resampler
    {
        private final int channels;
        private final long from;
        private final long to;
        private final int[] previous;
        private boolean havePrevious;
        private long inputFrames;
        private long outputFrames;

        public Resampler(int channels, int fromRate, int toRate)
        {
            if (channels < 1 || fromRate <= 0 || toRate <= 0)
                throw new IllegalArgumentException("bad layout");
            this.channels = channels;
            this.from = fromRate;
            this.to = toRate;
            this.previous = new int[channels];
        }

        /** Resamples {@code length} bytes of {@code pcm} (whole frames) and returns the new bytes. */
        public byte[] process(byte[] pcm, int offset, int length)
        {
            int frameBytes = channels * 2;
            int frames = length / frameBytes;
            if (frames <= 0)
                return new byte[0];
            long first = inputFrames;
            long last = first + frames - 1;
            long lastNeeded = last - 1;
            long count = 0;
            if (lastNeeded >= first - (havePrevious ? 1 : 0))
            {
                long maxK = ((lastNeeded + 1) * to - 1) / from;
                count = Math.max(0, maxK - outputFrames + 1);
            }
            byte[] out = new byte[(int)(count * frameBytes)];
            int position = 0;
            for (long k = outputFrames; k < outputFrames + count; k++)
            {
                long numerator = k * from;
                long index = numerator / to;
                long remainder = numerator % to;
                for (int channel = 0; channel < channels; channel++)
                {
                    int left = sample(pcm, offset, frameBytes, first, index, channel);
                    int right = sample(pcm, offset, frameBytes, first, index + 1, channel);
                    long value = left + (right - left) * remainder / to;
                    out[position++] = (byte)value;
                    out[position++] = (byte)(value >> 8);
                }
            }
            outputFrames += count;
            int tail = offset + (frames - 1) * frameBytes;
            for (int channel = 0; channel < channels; channel++)
            {
                previous[channel] = (short)((pcm[tail + channel * 2] & 0xFF)
                    | (pcm[tail + channel * 2 + 1] << 8));
            }
            havePrevious = true;
            inputFrames += frames;
            return out;
        }

        private int sample(byte[] pcm, int offset, int frameBytes, long first, long index, int channel)
        {
            if (index < first)
                return previous[channel];
            int at = offset + (int)(index - first) * frameBytes + channel * 2;
            return (short)((pcm[at] & 0xFF) | ((pcm[at + 1] & 0xFF) << 8));
        }
    }
}
