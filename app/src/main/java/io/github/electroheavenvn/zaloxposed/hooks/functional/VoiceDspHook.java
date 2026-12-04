package io.github.electroheavenvn.zaloxposed.hooks.functional;

import android.media.AudioTrack;

import java.lang.reflect.Method;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;

/**
 * Basic voice DSP (gain / tilt EQ / pitch), ported from the Van Chien {@code VoiceDspEngine}
 * smali at a framework level.
 *
 * <p>When a ZRTC audio stream is registered the hook marks the process "in call" and, while
 * that is true, processes the PCM handed to {@link AudioTrack#write(short[], int, int)} in
 * place. If the stream cannot be resolved (native-only peers on most builds) the hook simply
 * never changes anything - fail-open. All DSP parameters live in Config, default neutral, so
 * enabling the hook alone does not alter audio.</p>
 */
public class VoiceDspHook extends BaseHook
{
    private static final String MASTER_KEY = "khoa_du_nhat";
    private static final String KEY = "enable_voice_dsp";
    private static final String PEER_JNI = "com.vng.zing.vn.zrtc.PeerJNI";

    private static volatile boolean inCall;

    @Override
    public void hook() throws Throwable
    {
        if (!enabled())
        {
            Logger.i("Voice DSP disabled");
            return;
        }
        try
        {
            try
            {
                Class<?> peer = Class.forName(PEER_JNI, false, classLoader);
                for (Method m : peer.getDeclaredMethods())
                {
                    String name = m.getName();
                    if (!("zrtc_peer_register_in_audio_stream".equals(name)
                        || "zrtc_peer_register_out_audio_stream".equals(name)
                        || "zrtc_peer_end_call".equals(name)
                        || "zrtc_peer_force_stop".equals(name)
                        || "zrtc_peer_delete".equals(name)))
                        continue;
                    try
                    {
                        m.setAccessible(true);
                        boolean start = name.contains("register");
                        doHook(m, chain ->
                        {
                            Object result = chain.proceed();
                            setInCall(start);
                            return result;
                        });
                    }
                    catch (Throwable t) { Logger.e(t); }
                }
            }
            catch (Throwable t)
            {
                Logger.e(t);
            }

            for (Method m : AudioTrack.class.getDeclaredMethods())
            {
                if (!"write".equals(m.getName()))
                    continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length != 3 || p[0] != short[].class || p[1] != int.class || p[2] != int.class)
                    continue;
                try
                {
                    doHook(m, chain ->
                    {
                        try
                        {
                            if (inCall && enabled())
                            {
                                Object arg = chain.getArg(0);
                                Object off = chain.getArg(1);
                                Object len = chain.getArg(2);
                                if (arg instanceof short[] && off instanceof Integer && len instanceof Integer)
                                    processPcm((short[])arg, (Integer)off, (Integer)len);
                            }
                        }
                        catch (Throwable t) { Logger.e(t); }
                        return chain.proceed();
                    });
                }
                catch (Throwable t) { Logger.e(t); }
            }
            Logger.i("Voice DSP hook installed (neutral parameters)");
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    public static boolean enabled()
    {
        try
        {
            return Boolean.TRUE.equals(Config.get(KEY, false));
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return false;
        }
    }

    public static void setInCall(boolean value) { inCall = value; }

    /** Applies gain, a simple tilt EQ and (optionally) linear-interpolation pitch shifting. */
    public static void processPcm(short[] pcm, int offset, int length)
    {
        try
        {
            if (pcm == null || length <= 0)
                return;
            offset = Math.max(0, Math.min(offset, pcm.length - 1));
            length = Math.min(length, pcm.length - offset);

            double gain = doubleConfig("voice_dsp_gain", 1.0);
            double tilt = doubleConfig("voice_dsp_eq", 0.0);
            double pitch = doubleConfig("voice_dsp_pitch", 1.0);

            if (pitch > 0.5 && pitch < 2.0 && Math.abs(pitch - 1.0) > 0.001)
            {
                short[] shifted = new short[length];
                for (int i = 0; i < length; i++)
                {
                    double src = i * pitch;
                    int i0 = (int)src;
                    int i1 = Math.min(i0 + 1, length - 1);
                    double frac = src - i0;
                    double value = pcm[offset + i0] * (1.0 - frac) + pcm[offset + i1] * frac;
                    shifted[i] = (short)clip(value);
                }
                System.arraycopy(shifted, 0, pcm, offset, length);
            }

            double previous = 0.0;
            for (int i = 0; i < length; i++)
            {
                double value = pcm[offset + i];
                double filtered = value + tilt * (value - previous);
                previous = value;
                pcm[offset + i] = (short)clip(filtered * gain);
            }
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    private static double clip(double value)
    {
        if (value > 32767.0)
            return 32767.0;
        if (value < -32768.0)
            return -32768.0;
        return value;
    }

    private static double doubleConfig(String key, double fallback)
    {
        try
        {
            Object value = Config.get(key, fallback);
            return value instanceof Number ? ((Number)value).doubleValue() : fallback;
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return fallback;
        }
    }
}
