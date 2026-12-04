package io.github.electroheavenvn.zaloxposed.hooks.functional;

import android.content.Context;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.enums.StringMatchType;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.HookUtils;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;

/**
 * Runtime port of Nezumi's "Fix video call volume" patch.
 *
 * <p>On some devices the far-end voice stays very quiet until the in-call speaker item is
 * picked again. This hook watches {@code PeerJNI.zrtc_peer_set_call_state}, and shortly after
 * a 1-1 call is established it re-requests the SPEAKER route through Zalo's own call-audio
 * helper (the same helper the menu item uses). Bluetooth / wired headsets are left alone.</p>
 *
 * <p>The Zalo side is obfuscated: all lookups are best-effort and every failure is swallowed.
 * If no anchor matches on this build the hook simply installs nothing (fail-open).</p>
 */
public class VideoCallVolumeHook extends BaseHook
{
    private static final String MASTER_KEY = "khoa_du_nhat";
    private static final String KEY = "enable_video_call_volume";
    private static final String PEER_JNI = "com.vng.zing.vn.zrtc.PeerJNI";
    private static final long FIRST_DELAY_MS = 800L;
    private static final long SECOND_DELAY_MS = 2500L;
    private static final int STATE_ESTABLISHED = 5;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Object TOKEN = new Object();

    private static volatile org.luckypray.dexkit.DexKitBridge sBridge;
    private static volatile ClassLoader sClassLoader;
    private static volatile long activeHandle;
    private static volatile Method isVideoCall;
    private static volatile Method callAudioHelper;
    private static volatile Method routeTo;
    private static volatile Class<?> routeEnum;

    @Override
    public void hook() throws Throwable
    {
        if (!enabled())
        {
            Logger.i("Video call volume fix disabled");
            return;
        }
        try
        {
            sClassLoader = classLoader;
            sBridge = bridge;
            Class<?> peer = Class.forName(PEER_JNI, false, classLoader);
            for (Method m : peer.getDeclaredMethods())
            {
                try
                {
                    if ("zrtc_peer_is_in_video_call".equals(m.getName()))
                    {
                        m.setAccessible(true);
                        isVideoCall = m;
                    }
                    else if ("zrtc_peer_set_call_state".equals(m.getName())
                        && m.getParameterTypes().length >= 2 && m.getParameterTypes()[0] == long.class)
                    {
                        m.setAccessible(true);
                        doHook(m, chain ->
                        {
                            Object result = chain.proceed();
                            try
                            {
                                Object h = chain.getArg(0);
                                Object state = chain.getArg(1);
                                if (h instanceof Long)
                                    activeHandle = (Long)h;
                                if (state instanceof Number && ((Number)state).intValue() == STATE_ESTABLISHED)
                                    schedule("call connected");
                            }
                            catch (Throwable t) { Logger.e(t); }
                            return result;
                        });
                    }
                    else if (("zrtc_peer_end_call".equals(m.getName())
                        || "zrtc_peer_force_stop".equals(m.getName())
                        || "zrtc_peer_delete".equals(m.getName()))
                        && m.getParameterTypes().length > 0 && m.getParameterTypes()[0] == long.class)
                    {
                        m.setAccessible(true);
                        doHook(m, chain ->
                        {
                            Object result = chain.proceed();
                            try { onCallEnded(); } catch (Throwable t) { Logger.e(t); }
                            return result;
                        });
                    }
                }
                catch (Throwable t) { Logger.e(t); }
            }
            resolveAudioHelper();
            Logger.i("Video call volume hook installed");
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

    private static void schedule(String trigger)
    {
        try
        {
            MAIN.removeCallbacksAndMessages(TOKEN);
            MAIN.postAtTime(() -> reapply(trigger, 1), TOKEN, SystemClock.uptimeMillis() + FIRST_DELAY_MS);
            MAIN.postAtTime(() -> reapply(trigger, 2), TOKEN, SystemClock.uptimeMillis() + SECOND_DELAY_MS);
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    private static void onCallEnded()
    {
        try
        {
            MAIN.removeCallbacksAndMessages(TOKEN);
            activeHandle = 0L;
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    private static void reapply(String trigger, int attempt)
    {
        try
        {
            if (!enabled())
                return;
            if (activeHandle == 0L || !isVideoCall())
            {
                Logger.d("VideoCallVolume: skip, not in a video call (" + trigger + " #" + attempt + ")");
                return;
            }
            if (headsetInUse())
            {
                Logger.d("VideoCallVolume: skip, bluetooth/wired headset in use");
                return;
            }
            if (routeTo == null || routeEnum == null || callAudioHelper == null)
            {
                // Best-effort, no anchor on this build: leave Zalo's routing alone.
                Logger.d("VideoCallVolume: no call-audio helper anchor, leaving route unchanged");
                return;
            }
            Object helper = callAudioHelper.invoke(null);
            Method valueOf = routeEnum.getMethod("valueOf", String.class);
            Object speaker = valueOf.invoke(null, "SPEAKER");
            routeTo.invoke(helper, speaker);
            nativeChangedStateApplication(speaker);
            Logger.i("VideoCallVolume: re-applied speaker route (" + trigger + " #" + attempt + ")");
            BugLogHook.record("VideoCallVolume", "re-applied speaker route");
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    private static boolean isVideoCall()
    {
        try
        {
            Method m = isVideoCall;
            if (m == null)
            {
                Class<?> peer = Class.forName(PEER_JNI, false, sClassLoader);
                for (Method candidate : peer.getDeclaredMethods())
                {
                    if ("zrtc_peer_is_in_video_call".equals(candidate.getName()))
                    {
                        candidate.setAccessible(true);
                        m = candidate;
                        isVideoCall = m;
                        break;
                    }
                }
            }
            return m != null && Boolean.TRUE.equals(m.invoke(null, activeHandle));
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return false;
        }
    }

    private static boolean headsetInUse()
    {
        try
        {
            Context context = HookUtils.currentApplication();
            if (context == null)
                return false;
            AudioManager am = (AudioManager)context.getSystemService(Context.AUDIO_SERVICE);
            if (am == null)
                return false;
            return am.isBluetoothScoOn() || am.isWiredHeadsetOn();
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return false;
        }
    }

    /** Resolves Zalo's call-audio helper, its route enum and the "route to" method. */
    private void resolveAudioHelper()
    {
        try
        {
            List<MethodData> found = bridge.findMethod(FindMethod.create().matcher(MethodMatcher.create()
                .addUsingString("CallAudioManagerRouter", StringMatchType.Contains)
                .addUsingString("requestAudioFocus result ", StringMatchType.Contains)));
            if (found == null || found.isEmpty())
                return;
            Method marker = found.get(0).getMethodInstance(classLoader);
            Class<?> helperClass = marker.getDeclaringClass();
            for (Method m : helperClass.getDeclaredMethods())
            {
                Class<?>[] p = m.getParameterTypes();
                if (m.getReturnType() == void.class && p.length == 1
                    && !p[0].isPrimitive() && Enum.class.isAssignableFrom(p[0]))
                {
                    m.setAccessible(true);
                    routeTo = m;
                    routeEnum = p[0];
                    break;
                }
            }
            if (routeEnum == null)
                return;
            Field companion = helperClass.getDeclaredField("Companion");
            companion.setAccessible(true);
            Object companionObj = companion.get(null);
            if (companionObj == null)
                return;
            for (Method m : companionObj.getClass().getDeclaredMethods())
            {
                if (m.getParameterTypes().length == 0 && m.getReturnType() == helperClass)
                {
                    m.setAccessible(true);
                    callAudioHelper = m;
                    break;
                }
            }
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    /** Some builds expose a native state-changed hook on the call-audio side. */
    private static void nativeChangedStateApplication(Object speaker)
    {
        try
        {
            if (sBridge == null)
                return;
            List<MethodData> found = sBridge.findMethod(FindMethod.create().matcher(
                MethodMatcher.create().name("nativeChangedStateApplication")));
            if (found == null)
                return;
            for (MethodData data : found)
            {
                try
                {
                    Method m = data.getMethodInstance(sClassLoader);
                    m.setAccessible(true);
                    int params = m.getParameterTypes().length;
                    if (Modifier.isStatic(m.getModifiers()) && params == 0)
                        m.invoke(null);
                    else if (Modifier.isStatic(m.getModifiers()) && params == 1)
                        m.invoke(null, speaker);
                    return;
                }
                catch (Throwable ignored) { }
            }
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }
}
