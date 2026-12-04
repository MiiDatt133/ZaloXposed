package io.github.electroheavenvn.zaloxposed.hooks.functional;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.enums.StringMatchType;
import org.luckypray.dexkit.query.matchers.MethodMatcher;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.CallRecordingStore;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.CustomFont;
import io.github.electroheavenvn.zaloxposed.utilities.DexKitCache;
import io.github.electroheavenvn.zaloxposed.utilities.HookUtils;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;
import io.github.electroheavenvn.zaloxposed.utilities.RecordingCodecs;
import io.github.electroheavenvn.zaloxposed.utilities.Utils;

/**
 * Advanced 1-1 call recording, as a non-invasive addition to {@link CallRecordingHook}.
 *
 * <p>Everything is gated by {@code Config.get("khoa_du_nhat", false)} and is OFF by default.
 * Anchors (Zalo 26.11.01: PeerJNI, the ZaloVoipCallback lifecycle methods, ZmInCallActivity and
 * org.webrtc.TextureViewRenderer.renderFrame) are resolved through reflection / DexKitCache;
 * a missing anchor only disables the corresponding sub-feature and never crashes Zalo.</p>
 *
 * <p>Audio comes from Zalo's own native WAV recorder. Video frames are picked up from the WebRTC
 * renderer, encoded to H.264/H.265 and finally muxed with AAC audio into an MP4. Audio-only
 * recordings are encoded to AAC (m4a) or Opus (ogg) per {@link RecordingCodecs}. Finished files
 * are stored in the app-private ZaloXposed/CallRecordings folder.</p>
 */
public class CallRecordingPlusHook extends BaseHook
{
    private static final String TAG = "CallRecordingPlus";

    // Toggles (string keys only; Config.java is not modified).
    private static final String KEY_AUTO = "call_recording_plus_auto";
    private static final String KEY_AUTO_VOICE = "call_recording_plus_auto_voice";
    private static final String KEY_AUTO_VIDEO = "call_recording_plus_auto_video";
    private static final String KEY_AUTO_INCOMING = "call_recording_plus_auto_incoming";
    private static final String KEY_AUTO_OUTGOING = "call_recording_plus_auto_outgoing";
    private static final String KEY_VIDEO = "call_recording_plus_video";
    private static final String KEY_BUTTON = "call_recording_plus_button";
    private static final String KEY_AUTOSEND = "call_recording_plus_autosend";
    private static final String KEY_DELETE_AFTER_SEND = "call_recording_plus_delete_after_send";
    private static final String KEY_PROGRESS = "call_recording_plus_progress";

    private static final String TAG_BUTTON = "zx-call-rec-plus-button";
    private static final String TAG_LABEL = "zx-call-rec-plus-label";
    private static final String TAG_PROGRESS = "zx-call-rec-plus-progress";

    private static final String PEER_JNI = "com.vng.zing.vn.zrtc.PeerJNI";
    private static final String PEER_HOLDER = "dx2";
    private static final String PEER_FIELD = "a";
    private static final String PEER_PTR_FIELD = "e";
    private static final String CALL_CALLBACK = "vsv";
    private static final String IN_CALL_ACTIVITY = "zm.voip.ui.incall.ZmInCallActivity";
    private static final String RENDERER = "org.webrtc.TextureViewRenderer";

    // Auto-send chain (Zalo 26.11.01), all resolved reflectively at send time.
    private static final String SEND_KCLASS_OF = "u0l";
    private static final String SEND_KCLASS = "nu4";
    private static final String SEND_DI = "a";
    private static final String SEND_USE_CASE = "o2n";
    private static final String SEND_FACTORY_FIELD = "n";
    private static final String SEND_QUEUE_FIELD = "o";
    private static final String SEND_FILE_INFO = "u2a";
    private static final String SEND_FACTORY_PARAMS = "mg6";
    private static final String SEND_FACTORY_BUILD = "u";
    private static final String SEND_MESSAGE = "vv3";
    private static final String SEND_MESSAGE_ID = "b";
    private static final String SEND_CLIENT_ID = "a";
    private static final String SEND_QUEUE_PARAMS = "y3n";
    private static final String SEND_QUEUE_METHOD = "c";
    private static final String SEND_CALLBACK = "hz2";
    private static final int FILE_SOURCE_CHAT_ATTACH = 2;
    private static final long MAX_SEND_BYTES = 1024L * 1024L * 1024L;

    private static final long AUTO_DELAY_MS = 300L;
    private static final long WAV_TIMEOUT_MS = 5000L;
    private static final long WAV_POLL_MS = 120L;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable ->
    {
        Thread thread = new Thread(runnable, "ZaloXposedCallRecPlus");
        thread.setDaemon(true);
        return thread;
    });
    private static final Object LOCK = new Object();

    private static volatile Method recordAudio;
    private static volatile Method peerHolderGet;
    private static volatile Method callStateHook;
    private static volatile Method messageStateHook;

    private static volatile WeakReference<Activity> resumed = new WeakReference<>(null);
    private static volatile boolean lifecycleRegistered;

    private static volatile boolean recording;
    private static volatile long startedAt;
    private static volatile File wavFile;
    private static volatile String peerName = "";
    private static volatile long peerUid;
    private static volatile boolean outgoing;
    private static volatile boolean nextOutgoing;
    private static volatile boolean autoHandled;
    private static volatile VideoCapture video;

    private static final Map<String, PendingSend> PENDING = new HashMap<>();
    private static volatile Runnable autoStartTask;

    private static final class PendingSend
    {
        final File copy;
        final File saved;
        final boolean deleteAfter;

        PendingSend(File copy, File saved, boolean deleteAfter)
        {
            this.copy = copy;
            this.saved = saved;
            this.deleteAfter = deleteAfter;
        }
    }

    @Override
    public void hook() throws Throwable
    {
        if (!RecordingCodecs.isMasterEnabled())
        {
            Logger.i("CallRecordingPlus disabled (khoa_du_nhat off)");
            return;
        }
        try
        {
            registerLifecycle(HookUtils.currentApplication());
            resolveNativeRecorder();
            hookLifecycle();
            hookInCallScreen();
            hookRenderer();
            hookMessageState();
            Logger.i("Hooking: CallRecordingPlusHook enabled");
        }
        catch (Throwable t)
        {
            // Fail open: a broken anchor must never take Zalo down.
            Logger.e(t);
        }
    }

    private static boolean enabled()
    {
        return RecordingCodecs.isMasterEnabled();
    }

    private static boolean bool(String key, boolean fallback)
    {
        try
        {
            Object value = Config.get(key, fallback);
            return value instanceof Boolean ? (Boolean)value : fallback;
        }
        catch (Throwable t)
        {
            return fallback;
        }
    }

    private static String text(String vietnamese, String english)
    {
        return Utils.IsEnglish() ? english : vietnamese;
    }

    // ------------------------------------------------------------------
    // Anchors
    // ------------------------------------------------------------------

    private void registerLifecycle(Context context)
    {
        if (context == null || lifecycleRegistered)
            return;
        try
        {
            Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
            if (!(app instanceof Application))
                return;
            ((Application)app).registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks()
            {
                @Override
                public void onActivityCreated(Activity activity, Bundle state) { }

                @Override
                public void onActivityStarted(Activity activity) { }

                @Override
                public void onActivityResumed(Activity activity)
                {
                    resumed = new WeakReference<>(activity);
                }

                @Override
                public void onActivityPaused(Activity activity)
                {
                    if (resumed.get() == activity)
                        resumed = new WeakReference<>(null);
                }

                @Override
                public void onActivityStopped(Activity activity) { }

                @Override
                public void onActivitySaveInstanceState(Activity activity, Bundle state) { }

                @Override
                public void onActivityDestroyed(Activity activity)
                {
                    if (resumed.get() == activity)
                        resumed = new WeakReference<>(null);
                }
            });
            lifecycleRegistered = true;
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    private void resolveNativeRecorder()
    {
        try
        {
            Class<?> peerClass = Class.forName(PEER_JNI, false, classLoader);
            for (Method method : peerClass.getDeclaredMethods())
            {
                Class<?>[] params = method.getParameterTypes();
                if (!"zrtc_peer_start_record_audio".equals(method.getName()) || params.length != 3
                    || params[0] != long.class || params[1] != boolean.class || params[2] != String.class)
                    continue;
                method.setAccessible(true);
                recordAudio = method;
                break;
            }
            Class<?> holder = Class.forName(PEER_HOLDER, false, classLoader);
            for (Method method : holder.getDeclaredMethods())
            {
                if ("a".equals(method.getName()) && method.getParameterTypes().length == 0
                    && !method.getReturnType().isPrimitive())
                {
                    method.setAccessible(true);
                    peerHolderGet = method;
                    break;
                }
            }
            if (recordAudio == null || peerHolderGet == null)
                Logger.w("CallRecordingPlus native recorder anchors unavailable, audio recording stays off");
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    private static Object peerHandle()
    {
        try
        {
            if (peerHolderGet == null)
                return null;
            Object holder = peerHolderGet.invoke(null);
            if (holder == null)
                return null;
            Field field = holder.getClass().getField(PEER_FIELD);
            return field.get(holder);
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return null;
        }
    }

    private static void nativeRecord(Object peer, boolean start, String path) throws Exception
    {
        if (peer == null || recordAudio == null)
            throw new IllegalStateException("native recorder unavailable");
        Field pointer = peer.getClass().getField(PEER_PTR_FIELD);
        long handle = pointer.getLong(peer);
        recordAudio.invoke(null, handle, start, path);
    }

    private static Object callModel()
    {
        try
        {
            Object callback = Class.forName(CALL_CALLBACK, false, Utils.GetClassLoader()).getMethod("d").invoke(null);
            return callback == null ? null : callback.getClass().getMethod("c").invoke(callback);
        }
        catch (Throwable ignored)
        {
            return null;
        }
    }

    private static boolean connectedStrict()
    {
        try
        {
            Object model = callModel();
            if (model == null)
                return false;
            return Boolean.TRUE.equals(model.getClass().getMethod("n").invoke(model));
        }
        catch (Throwable ignored)
        {
            return false;
        }
    }

    private static boolean connectedLenient()
    {
        try
        {
            Object model = callModel();
            if (model == null)
                return true;
            return Boolean.TRUE.equals(model.getClass().getMethod("n").invoke(model));
        }
        catch (Throwable ignored)
        {
            return true;
        }
    }

    private static Boolean isVideoCall()
    {
        try
        {
            Object model = callModel();
            if (model == null)
                return null;
            Object value = model.getClass().getMethod("v").invoke(model);
            return value instanceof Boolean ? (Boolean)value : null;
        }
        catch (Throwable ignored)
        {
            return null;
        }
    }

    private static long callPeerUid()
    {
        try
        {
            Object model = callModel();
            if (model == null)
                return 0L;
            long uid = model.getClass().getField("n").getLong(model);
            return uid > 0 ? uid : 0L;
        }
        catch (Throwable ignored)
        {
            return 0L;
        }
    }

    private static String callerName(Context context)
    {
        try
        {
            Object model = callModel();
            if (model == null)
                return "";
            try
            {
                Object name = model.getClass().getMethod("b", Context.class).invoke(model, context);
                if (name instanceof CharSequence)
                    return name.toString();
            }
            catch (Throwable ignored) { }
            Object name = model.getClass().getMethod("d").invoke(model);
            return name instanceof CharSequence ? name.toString() : "";
        }
        catch (Throwable ignored)
        {
            return "";
        }
    }

    private void hookLifecycle()
    {
        if (bridge == null)
            return;
        try
        {
            Method callState = DexKitCache.GetMethod("CallRecordingPlus_CallState", () -> bridge.findMethod(
                FindMethod.create().matcher(MethodMatcher.create()
                    .name("onCallState")
                    .paramCount(1)
                    .returnType("void")
                    .addUsingString("onCallState: ", StringMatchType.Contains))), classLoader);
            if (callState != null)
            {
                callStateHook = callState;
                doHook(callState, chain ->
                {
                    try
                    {
                        Object arg = chain.getArg(0);
                        if (enabled() && arg instanceof Integer)
                            onCallState((Integer)arg);
                    }
                    catch (Throwable t)
                    {
                        Logger.e(t);
                    }
                    return chain.proceed();
                });
            }

            Method makeCall = DexKitCache.GetMethod("CallRecordingPlus_MakeCall", () -> bridge.findMethod(
                FindMethod.create().matcher(MethodMatcher.create()
                    .name("onMakeCall")
                    .paramCount(0)
                    .returnType("void")
                    .addUsingString("onMakeCall", StringMatchType.Contains))), classLoader);
            if (makeCall != null)
            {
                doHook(makeCall, chain ->
                {
                    try
                    {
                        if (enabled())
                            nextOutgoing = true;
                    }
                    catch (Throwable t) { Logger.e(t); }
                    return chain.proceed();
                });
            }

            Method incoming = DexKitCache.GetMethod("CallRecordingPlus_IncomingCall", () -> bridge.findMethod(
                FindMethod.create().matcher(MethodMatcher.create()
                    .name("onIncomingCall")
                    .paramCount(0)
                    .returnType("void")
                    .addUsingString("onIncomingCall", StringMatchType.Contains))), classLoader);
            if (incoming != null)
            {
                doHook(incoming, chain ->
                {
                    try
                    {
                        if (enabled())
                            nextOutgoing = false;
                    }
                    catch (Throwable t) { Logger.e(t); }
                    return chain.proceed();
                });
            }
            if (callState == null && makeCall == null && incoming == null)
                Logger.w("CallRecordingPlus call lifecycle anchors unavailable, auto-record stays off");
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    private void hookInCallScreen()
    {
        try
        {
            Class<?> activity = Class.forName(IN_CALL_ACTIVITY, false, classLoader);
            Method onCreate = activity.getDeclaredMethod("onCreate", Bundle.class);
            doHook(onCreate, chain ->
            {
                Object result = chain.proceed();
                try
                {
                    Object owner = chain.getThisObject();
                    if (enabled() && bool(KEY_BUTTON, true) && owner instanceof Activity)
                    {
                        final Activity host = (Activity)owner;
                        MAIN.postDelayed(() -> installButton(host), 300L);
                    }
                }
                catch (Throwable t)
                {
                    Logger.e(t);
                }
                return result;
            });
        }
        catch (Throwable t)
        {
            // The button is optional; audio/video recording still works via the lifecycle hook.
            Logger.e(t);
        }
    }

    private void hookRenderer()
    {
        try
        {
            Class<?> renderer = Class.forName(RENDERER, false, classLoader);
            Field name = null;
            try
            {
                name = renderer.getDeclaredField("resourceName");
                name.setAccessible(true);
            }
            catch (Throwable ignored) { }
            final Field resourceName = name;
            for (Method method : renderer.getDeclaredMethods())
            {
                if (!"renderFrame".equals(method.getName()) || method.getParameterTypes().length != 2
                    || method.getParameterTypes()[1] != boolean.class)
                    continue;
                final Method target = method;
                doHook(target, chain ->
                {
                    try
                    {
                        if (enabled() && VideoCapture.listening && resourceName != null)
                        {
                            Object owner = chain.getThisObject();
                            if (owner instanceof TextureView)
                            {
                                Object value = resourceName.get(owner);
                                VideoCapture.onRender((TextureView)owner,
                                    value instanceof CharSequence ? value.toString() : null);
                            }
                        }
                    }
                    catch (Throwable t)
                    {
                        Logger.e(t);
                    }
                    return chain.proceed();
                });
                Logger.i("Hooked call video renderer: " + target);
                break;
            }
        }
        catch (Throwable t)
        {
            // No renderer: video capture is skipped, audio recording remains usable.
            Logger.e(t);
        }
    }

    private void hookMessageState()
    {
        try
        {
            Method state = Class.forName(SEND_MESSAGE, false, classLoader).getDeclaredMethod("a7", int.class);
            messageStateHook = state;
            doHook(state, chain ->
            {
                try
                {
                    Object arg = chain.getArg(0);
                    if (enabled() && arg instanceof Integer)
                        onMessageState(chain.getThisObject(), (Integer)arg);
                }
                catch (Throwable t)
                {
                    Logger.e(t);
                }
                return chain.proceed();
            });
        }
        catch (Throwable t)
        {
            // Unknownobfuscation: auto-send still queues; the copy is simply kept.
            messageStateHook = null;
            Logger.e(t);
        }
    }

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    private static void onCallState(int state)
    {
        if (!enabled())
            return;
        if (state == 6)
        {
            stop();
            synchronized (CallRecordingPlusHook.class)
            {
                autoHandled = false;
                if (autoStartTask != null)
                    MAIN.removeCallbacks(autoStartTask);
            }
            return;
        }
        if (state == 5)
        {
            synchronized (CallRecordingPlusHook.class)
            {
                if (autoStartTask == null)
                    autoStartTask = CallRecordingPlusHook::maybeAutoStart;
                MAIN.removeCallbacks(autoStartTask);
                MAIN.postDelayed(autoStartTask, AUTO_DELAY_MS);
            }
        }
    }

    private static void maybeAutoStart()
    {
        try
        {
            if (!enabled() || !bool(KEY_AUTO, false))
                return;
            synchronized (CallRecordingPlusHook.class)
            {
                if (autoHandled || recording)
                    return;
            }
            if (!connectedStrict() || peerHandle() == null)
                return;
            if (!autoRecordsThisCall())
                return;
            synchronized (CallRecordingPlusHook.class)
            {
                if (autoHandled || recording)
                    return;
                autoHandled = true;
            }
            Context context = HookUtils.currentApplication();
            if (context != null)
                start(context);
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    private static boolean autoRecordsThisCall()
    {
        boolean voice = bool(KEY_AUTO_VOICE, true);
        boolean video = bool(KEY_AUTO_VIDEO, true);
        if (voice && video)
            return true;
        if (!voice && !video)
            return false;
        if (!bool(outgoing ? KEY_AUTO_OUTGOING : KEY_AUTO_INCOMING, true))
            return false;
        Boolean isVideo = isVideoCall();
        return isVideo != null && (isVideo ? video : voice);
    }

    public static boolean isRecording()
    {
        return enabled() && recording;
    }

    private static long elapsedMs()
    {
        return recording ? System.currentTimeMillis() - startedAt : 0L;
    }

    public static void toggle(Context context)
    {
        try
        {
            if (!enabled())
                return;
            if (recording)
                stop();
            else if (context != null)
                start(context);
        }
        catch (Throwable t)
        {
            Logger.e(t);
            toast("Không thể điều khiển ghi âm", "Cannot control the recording");
        }
    }

    private static void start(Context context)
    {
        if (!enabled() || recordAudio == null)
            return;
        synchronized (LOCK)
        {
            if (recording)
                return;
            Object peer = peerHandle();
            if (peer == null || !connectedLenient())
            {
                toast("Cuộc gọi chưa kết nối", "Call is not connected yet");
                return;
            }
            Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
            try
            {
                File cache = new File(app.getCacheDir(), "zalo_xposed_call_plus");
                if (!cache.isDirectory() && !cache.mkdirs())
                    throw new IOException("cannot create cache dir");
                String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
                File wav = new File(cache, "audio_" + stamp + ".wav");
                nativeRecord(peer, true, wav.getAbsolutePath());

                peerName = callerName(app);
                peerUid = callPeerUid();
                outgoing = nextOutgoing;
                wavFile = wav;
                startedAt = System.currentTimeMillis();
                video = null;
                autoHandled = true;
                recording = true;

                Boolean isVideo = isVideoCall();
                if (bool(KEY_VIDEO, true) && Boolean.TRUE.equals(isVideo))
                {
                    VideoCapture capture = VideoCapture.start(app, RecordingCodecs.videoQuality(),
                        RecordingCodecs.effectiveVideoCodec(), peerName);
                    video = capture;
                }
                Logger.i("CallRecordingPlus started: " + wav.getName()
                    + (video != null ? " (+video " + RecordingCodecs.videoLabel(RecordingCodecs.effectiveVideoCodec()) + ")" : ""));
            }
            catch (Throwable t)
            {
                Logger.e(t);
                if (wavFile != null)
                    wavFile.delete();
                wavFile = null;
                recording = false;
                toast("Không thể bắt đầu ghi âm", "Cannot start the recording");
            }
        }
    }

    private static void stop()
    {
        File wav;
        String name;
        long uid;
        boolean out;
        long duration;
        VideoCapture capture;
        synchronized (LOCK)
        {
            if (!recording)
                return;
            recording = false;
            wav = wavFile;
            name = peerName;
            uid = peerUid;
            out = outgoing;
            duration = System.currentTimeMillis() - startedAt;
            capture = video;
            wavFile = null;
            video = null;
        }
        if (capture != null)
            capture.halt();
        try
        {
            Object peer = peerHandle();
            if (peer != null)
                nativeRecord(peer, false, wav == null ? "" : wav.getAbsolutePath());
            else
                Logger.w("Peer already gone at stop; WAV header may need repair");
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
        Logger.i("CallRecordingPlus stopped after " + duration + " ms");
        final File source = wav;
        final VideoCapture finishedVideo = capture;
        final String finalName = name;
        final long finalUid = uid;
        final boolean finalOut = out;
        WORKER.execute(() -> finalizeRecording(source, finishedVideo, finalName, finalUid, finalOut));
    }

    // ------------------------------------------------------------------
    // Processing
    // ------------------------------------------------------------------

    private static void finalizeRecording(File wav, VideoCapture capture, String name, long uid, boolean out)
    {
        File videoFile = null;
        try
        {
            if (capture != null)
            {
                VideoCapture.Result result = capture.finish();
                videoFile = result != null ? result.file : null;
            }
            if (wav != null)
            {
                awaitWav(wav);
                repairWavHeader(wav);
            }
            if ((wav == null || !wav.isFile()) && videoFile == null)
            {
                toast("Không có dữ liệu ghi âm", "No recording data");
                return;
            }

            Context context = HookUtils.currentApplication();
            if (context == null)
                return;
            String base = fileBase(name, out, System.currentTimeMillis());
            File destinationDir = destination(context);
            File source;
            String extension;
            File audioTemp = null;
            if (videoFile != null)
            {
                // Audio inside an MP4 is always AAC.
                audioTemp = encodeAudio(wav, RecordingCodecs.AAC,
                    RecordingCodecs.audioKbps(RecordingCodecs.AAC));
                if (audioTemp != null)
                {
                    File muxed = tempFile(context, "muxed_", ".mp4");
                    remux(videoFile, audioTemp, muxed);
                    source = muxed;
                }
                else
                {
                    source = videoFile;
                }
                extension = "mp4";
            }
            else
            {
                String codec = RecordingCodecs.effectiveAudioCodec();
                audioTemp = encodeAudio(wav, codec, RecordingCodecs.audioKbps(codec));
                if (audioTemp != null)
                {
                    source = audioTemp;
                    extension = RecordingCodecs.audioExtension(codec);
                }
                else
                {
                    source = wav;
                    extension = "wav";
                }
            }
            if (source == null || !source.isFile())
            {
                toast("Lưu bản ghi thất bại", "Could not save the recording");
                return;
            }

            File saved = new File(destinationDir, base + "." + extension);
            copyFile(source, saved);
            Logger.i("CallRecordingPlus saved: " + saved.getAbsolutePath());
            showProgress("Đã lưu: " + saved.getName(), "Saved: " + saved.getName(), 100, true);

            boolean autoSend = bool(KEY_AUTOSEND, false);
            if (autoSend)
                sendRecording(context, saved, base, extension, uid);
            cleanup(wav, videoFile, audioTemp, source);
        }
        catch (Throwable t)
        {
            Logger.e(t);
            toast("Lưu bản ghi thất bại", "Could not save the recording");
        }
    }

    private static File destination(Context context)
    {
        try
        {
            File directory = CallRecordingStore.directory(context);
            if (directory != null)
                return directory;
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
        File parent = CustomFont.getFontDir(context).getParentFile();
        File directory = new File(parent, "ZaloXposed/CallRecordings");
        if (!directory.isDirectory())
            directory.mkdirs();
        return directory;
    }

    private static File tempFile(Context context, String prefix, String suffix) throws IOException
    {
        File cache = new File(context.getCacheDir(), "zalo_xposed_call_plus");
        if (!cache.isDirectory() && !cache.mkdirs())
            throw new IOException("cannot create cache dir");
        File file = File.createTempFile(prefix, suffix, cache);
        return file;
    }

    private static String fileBase(String peerName, boolean out, long when)
    {
        String name = peerName == null ? "" : peerName
            .replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ")
            .replaceAll("\\s+", "_")
            .replaceAll("^[._]+|[._]+$", "");
        if (name.length() > 40)
            name = name.substring(0, 40);
        if (name.isEmpty())
            name = "call";
        return name + "_" + (out ? "out" : "in") + "_"
            + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date(when));
    }

    private static void awaitWav(File file)
    {
        long deadline = System.currentTimeMillis() + WAV_TIMEOUT_MS;
        long previous = -1L;
        int stable = 0;
        while (System.currentTimeMillis() <= deadline)
        {
            long length = file.isFile() ? file.length() : -1L;
            if (length > 44L)
            {
                if (length == previous)
                {
                    if (++stable >= 2)
                        break;
                }
                else
                {
                    stable = 0;
                }
            }
            previous = length;
            try
            {
                Thread.sleep(WAV_POLL_MS);
            }
            catch (InterruptedException interrupted)
            {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private static void repairWavHeader(File file)
    {
        try (RandomAccessFile raf = new RandomAccessFile(file, "rw"))
        {
            if (raf.length() < 44L)
                return;
            byte[] header = new byte[44];
            raf.readFully(header);
            if (header[0] != 'R' || header[1] != 'I' || header[2] != 'F' || header[3] != 'F'
                || header[8] != 'W' || header[9] != 'A' || header[10] != 'V' || header[11] != 'E')
                return;
            writeLe(header, 4, (int)(raf.length() - 8L));
            writeLe(header, 40, (int)(raf.length() - 44L));
            raf.seek(0);
            raf.write(header);
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    private static void writeLe(byte[] target, int offset, int value)
    {
        target[offset] = (byte)value;
        target[offset + 1] = (byte)(value >> 8);
        target[offset + 2] = (byte)(value >> 16);
        target[offset + 3] = (byte)(value >> 24);
    }

    private static int le16(byte[] data, int offset)
    {
        return (data[offset] & 0xFF) | ((data[offset + 1] & 0xFF) << 8);
    }

    private static int le32(byte[] data, int offset)
    {
        return le16(data, offset) | (le16(data, offset + 2) << 16);
    }

    private static final class WavInfo
    {
        int channels;
        int sampleRate;
        long dataOffset;
        long dataLength;
    }

    private static WavInfo parseWav(File file) throws IOException
    {
        try (RandomAccessFile in = new RandomAccessFile(file, "r"))
        {
            long length = in.length();
            byte[] head = new byte[12];
            in.readFully(head);
            if (!"RIFF".equals(new String(head, 0, 4, "US-ASCII"))
                || !"WAVE".equals(new String(head, 8, 4, "US-ASCII")))
                throw new IOException("not a RIFF/WAVE file");
            WavInfo wav = new WavInfo();
            int format = 0;
            int bits = 0;
            long position = 12;
            while (position + 8 <= length)
            {
                in.seek(position);
                byte[] chunk = new byte[8];
                in.readFully(chunk);
                String id = new String(chunk, 0, 4, "US-ASCII");
                long size = le32(chunk, 4) & 0xFFFFFFFFL;
                if ("fmt ".equals(id))
                {
                    byte[] fmt = new byte[16];
                    in.readFully(fmt);
                    format = le16(fmt, 0);
                    wav.channels = le16(fmt, 2);
                    wav.sampleRate = le32(fmt, 4);
                    bits = le16(fmt, 14);
                }
                else if ("data".equals(id))
                {
                    wav.dataOffset = position + 8L;
                    long available = length - wav.dataOffset;
                    wav.dataLength = (size == 0 || size > available) ? available : size;
                    break;
                }
                position += 8L + size + (size & 1);
            }
            if (wav.dataOffset == 0)
                throw new IOException("no data chunk");
            if (format != 1 && format != 0xFFFE)
                throw new IOException("unsupported format " + format);
            if (bits != 16 || wav.channels < 1 || wav.channels > 2 || wav.sampleRate < 8000)
                throw new IOException("unsupported layout");
            wav.dataLength -= wav.dataLength % (2L * wav.channels);
            return wav;
        }
    }

    /** Encodes the WAV to a temporary m4a (AAC) or ogg (Opus); null on any failure. */
    private static File encodeAudio(File wav, String codec, int kbps)
    {
        if (wav == null || !wav.isFile())
            return null;
        MediaCodec encoder = null;
        MediaMuxer muxer = null;
        boolean encoderStarted = false;
        boolean muxerStarted = false;
        try
        {
            Context context = HookUtils.currentApplication();
            if (context == null)
                return null;
            String normal = RecordingCodecs.audioCodec(codec);
            boolean opus = RecordingCodecs.OPUS.equals(normal);
            if (opus && !RecordingCodecs.canEncodeOpus())
                normal = RecordingCodecs.AAC;
            opus = RecordingCodecs.OPUS.equals(normal);
            String mime = RecordingCodecs.audioMime(normal);
            WavInfo info = parseWav(wav);
            int outRate = opus ? RecordingCodecs.opusSampleRate(info.sampleRate, kbps) : info.sampleRate;
            int bitRate = opus ? kbps * 1000 : RecordingCodecs.aacBitRate(kbps, info.channels);

            MediaFormat format = MediaFormat.createAudioFormat(mime, outRate, info.channels);
            if (!opus)
                // AAC-LC object type (2); the CodecCapabilities constant is not
                // exposed consistently across supported API levels.
                format.setInteger(MediaFormat.KEY_AAC_PROFILE, 2);
            format.setInteger(MediaFormat.KEY_BIT_RATE, bitRate);
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);

            File output = tempFile(context, "audio_", "." + RecordingCodecs.audioExtension(normal));
            encoder = MediaCodec.createEncoderByType(mime);
            muxer = new MediaMuxer(output.getAbsolutePath(), opus
                ? MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG
                : MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            encoder.start();
            encoderStarted = true;

            RecordingCodecs.Resampler resampler = outRate == info.sampleRate ? null
                : new RecordingCodecs.Resampler(info.channels, info.sampleRate, outRate);
            int frameBytes = info.channels * 2;
            long bytesPerSecond = (long)outRate * frameBytes;
            long fed = 0L;
            MediaCodec.BufferInfo bufferInfo = new MediaCodec.BufferInfo();
            int track = -1;
            boolean inputDone = false;
            boolean outputDone = false;
            try (RandomAccessFile in = new RandomAccessFile(wav, "r"))
            {
                in.seek(info.dataOffset);
                long remaining = info.dataLength;
                byte[] chunk = new byte[8192];
                byte[] pending = chunk;
                int pendingAt = 0;
                int pendingEnd = 0;
                while (!outputDone)
                {
                    if (!inputDone)
                    {
                        int index = encoder.dequeueInputBuffer(10_000L);
                        if (index >= 0)
                        {
                            ByteBuffer buffer = encoder.getInputBuffer(index);
                            buffer.clear();
                            if (pendingAt >= pendingEnd)
                            {
                                int want = (int)Math.min(chunk.length, Math.max(0L, remaining));
                                int got = 0;
                                while (got < want)
                                {
                                    int read = in.read(chunk, got, want - got);
                                    if (read <= 0)
                                        break;
                                    got += read;
                                }
                                got -= got % frameBytes;
                                if (got > 0)
                                {
                                    remaining -= got;
                                    pending = resampler == null ? chunk : resampler.process(chunk, 0, got);
                                    pendingAt = 0;
                                    pendingEnd = resampler == null ? got : pending.length;
                                }
                                else
                                {
                                    encoder.queueInputBuffer(index, 0, 0,
                                        fed * 1_000_000L / bytesPerSecond,
                                        MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                    inputDone = true;
                                }
                            }
                            if (!inputDone)
                            {
                                int size = Math.min(pendingEnd - pendingAt, buffer.capacity());
                                size -= size % frameBytes;
                                if (size > 0)
                                {
                                    buffer.put(pending, pendingAt, size);
                                    encoder.queueInputBuffer(index, 0, size,
                                        fed * 1_000_000L / bytesPerSecond, 0);
                                    pendingAt += size;
                                    fed += size;
                                }
                            }
                        }
                    }
                    int out = encoder.dequeueOutputBuffer(bufferInfo, 10_000L);
                    if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED)
                    {
                        if (muxerStarted)
                            throw new IllegalStateException("audio format changed twice");
                        track = muxer.addTrack(encoder.getOutputFormat());
                        muxer.start();
                        muxerStarted = true;
                    }
                    else if (out >= 0)
                    {
                        ByteBuffer encoded = encoder.getOutputBuffer(out);
                        if ((bufferInfo.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0)
                            bufferInfo.size = 0;
                        if (bufferInfo.size > 0 && muxerStarted && encoded != null)
                        {
                            encoded.position(bufferInfo.offset);
                            encoded.limit(bufferInfo.offset + bufferInfo.size);
                            muxer.writeSampleData(track, encoded, bufferInfo);
                        }
                        encoder.releaseOutputBuffer(out, false);
                        if ((bufferInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0)
                            outputDone = true;
                    }
                }
            }
            if (!muxerStarted)
                throw new IOException("audio muxer never started");
            Logger.i("CallRecordingPlus encoded " + RecordingCodecs.audioLabel(normal) + " "
                + kbps + " kbps");
            return output;
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return null;
        }
        finally
        {
            if (encoder != null)
            {
                try
                {
                    if (encoderStarted)
                        encoder.stop();
                }
                catch (Throwable ignored) { }
                try
                {
                    encoder.release();
                }
                catch (Throwable ignored) { }
            }
            if (muxer != null)
            {
                try
                {
                    if (muxerStarted)
                        muxer.stop();
                }
                catch (Throwable ignored) { }
                try
                {
                    muxer.release();
                }
                catch (Throwable ignored) { }
            }
        }
    }

    /** Copies the video track of {@code video} and the audio track of {@code audio} into {@code out}. */
    private static void remux(File video, File audio, File out) throws IOException
    {
        MediaExtractor videoIn = new MediaExtractor();
        MediaExtractor audioIn = new MediaExtractor();
        MediaMuxer muxer = null;
        boolean started = false;
        try
        {
            videoIn.setDataSource(video.getAbsolutePath());
            audioIn.setDataSource(audio.getAbsolutePath());
            int videoTrack = selectTrack(videoIn, "video/");
            int audioTrack = selectTrack(audioIn, "audio/");
            muxer = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int videoOut = muxer.addTrack(videoIn.getTrackFormat(videoTrack));
            int audioOut = muxer.addTrack(audioIn.getTrackFormat(audioTrack));
            muxer.start();
            started = true;
            ByteBuffer buffer = ByteBuffer.allocateDirect(1024 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean videoDone = false;
            boolean audioDone = false;
            while (!videoDone || !audioDone)
            {
                long videoTime = videoDone ? Long.MAX_VALUE : videoIn.getSampleTime();
                long audioTime = audioDone ? Long.MAX_VALUE : audioIn.getSampleTime();
                if (videoTime < 0)
                {
                    videoDone = true;
                    continue;
                }
                if (audioTime < 0)
                {
                    audioDone = true;
                    continue;
                }
                boolean takeVideo = videoTime <= audioTime;
                MediaExtractor in = takeVideo ? videoIn : audioIn;
                buffer.clear();
                int size = in.readSampleData(buffer, 0);
                if (size < 0)
                {
                    if (takeVideo)
                        videoDone = true;
                    else
                        audioDone = true;
                    continue;
                }
                int flags = (in.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                    ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                info.set(0, size, in.getSampleTime(), flags);
                muxer.writeSampleData(takeVideo ? videoOut : audioOut, buffer, info);
                in.advance();
            }
        }
        finally
        {
            videoIn.release();
            audioIn.release();
            if (muxer != null)
            {
                try
                {
                    if (started)
                        muxer.stop();
                }
                finally
                {
                    muxer.release();
                }
            }
        }
    }

    private static int selectTrack(MediaExtractor extractor, String prefix) throws IOException
    {
        for (int index = 0; index < extractor.getTrackCount(); index++)
        {
            String mime = extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith(prefix))
            {
                extractor.selectTrack(index);
                return index;
            }
        }
        throw new IOException("no " + prefix + " track");
    }

    private static void copyFile(File source, File target) throws IOException
    {
        try (InputStream in = new FileInputStream(source); OutputStream out = new FileOutputStream(target))
        {
            byte[] buffer = new byte[64 * 1024];
            for (int read; (read = in.read(buffer)) > 0; )
                out.write(buffer, 0, read);
        }
    }

    private static void cleanup(File... files)
    {
        for (File file : files)
        {
            if (file != null && file.exists())
                file.delete();
        }
    }

    // ------------------------------------------------------------------
    // Auto-send
    // ------------------------------------------------------------------

    private static void sendRecording(Context context, File saved, String name, String extension, long uid)
    {
        if (uid <= 0 || saved.length() > MAX_SEND_BYTES)
        {
            toast("Không gửi được bản ghi, file vẫn ở trên máy",
                "Recording not sent, it is kept on this device");
            return;
        }
        File copy = null;
        String clientId = null;
        try
        {
            Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
            File sendDir = new File(app.getCacheDir(), "zalo_xposed_call_send");
            if (!sendDir.isDirectory() && !sendDir.mkdirs())
                throw new IOException("cannot create send dir");
            copy = new File(sendDir, name + "." + extension);
            copyFile(saved, copy);

            Object useCase = sendFileUseCase(app);
            Object factory = useCase.getClass().getField(SEND_FACTORY_FIELD).get(useCase);
            Class<?> infoClass = Class.forName(SEND_FILE_INFO);
            Object info = infoClass.getConstructor(String.class, String.class, String.class,
                long.class, long.class, long.class, String.class).newInstance(
                    copy.getAbsolutePath(), name, extension, copy.length(), 0L,
                    copy.lastModified(), "");
            Object params = Class.forName(SEND_FACTORY_PARAMS)
                .getConstructor(String.class, infoClass, int.class)
                .newInstance(String.valueOf(uid), info, FILE_SOURCE_CHAT_ATTACH);
            Object message = factory.getClass()
                .getMethod(SEND_FACTORY_BUILD, Object.class, Class.forName("kotlin.coroutines.Continuation"))
                .invoke(factory, params, null);
            if (message == null || !SEND_MESSAGE.equals(message.getClass().getName()))
                throw new IllegalStateException("unexpected message " + message);
            Object messageId = message.getClass().getField(SEND_MESSAGE_ID).get(message);
            clientId = (String)messageId.getClass().getField(SEND_CLIENT_ID).get(messageId);
            if (clientId == null || clientId.isEmpty())
                throw new IllegalStateException("no client message id");

            boolean deleteAfter = bool(KEY_DELETE_AFTER_SEND, false);
            synchronized (PENDING)
            {
                PENDING.put(clientId, new PendingSend(copy, saved, deleteAfter));
            }
            Object queue = useCase.getClass().getField(SEND_QUEUE_FIELD).get(useCase);
            Object queueParams = Class.forName(SEND_QUEUE_PARAMS)
                .getConstructor(message.getClass(), String.class)
                .newInstance(message, String.valueOf(uid));
            queue.getClass().getMethod(SEND_QUEUE_METHOD, Object.class, Class.forName(SEND_CALLBACK))
                .invoke(queue, queueParams, null);
            Logger.i("CallRecordingPlus queued recording as " + clientId);
        }
        catch (Throwable t)
        {
            Logger.e(t);
            if (clientId != null)
            {
                synchronized (PENDING)
                {
                    PENDING.remove(clientId);
                }
            }
            if (copy != null && copy.exists())
                copy.delete();
            toast("Không gửi được bản ghi, file vẫn ở trên máy",
                "Recording not sent, it is kept on this device");
        }
    }

    private static Object sendFileUseCase(Context context) throws Exception
    {
        Class<?> kclass = Class.forName(SEND_KCLASS);
        Object key = Class.forName(SEND_KCLASS_OF).getMethod("a", Class.class)
            .invoke(null, Class.forName(SEND_USE_CASE));
        Object useCase = context.getClass().getMethod(SEND_DI, kclass).invoke(context, key);
        if (useCase == null)
            throw new IllegalStateException("send-file use case unavailable");
        return useCase;
    }

    private static void onMessageState(Object message, int state)
    {
        try
        {
            if (PENDING.isEmpty() || message == null)
                return;
            Object messageId = message.getClass().getField(SEND_MESSAGE_ID).get(message);
            if (messageId == null)
                return;
            String clientId = (String)messageId.getClass().getField(SEND_CLIENT_ID).get(messageId);
            PendingSend pending;
            boolean sent = state >= 2 && state <= 4;
            synchronized (PENDING)
            {
                pending = PENDING.get(clientId);
                if (pending == null)
                    return;
                if (sent)
                    PENDING.remove(clientId);
                else if (state != 0)
                    return;
            }
            if (!sent)
            {
                toast("Gửi bản ghi thất bại, file vẫn ở trên máy",
                    "Sending the recording failed, it is kept on this device");
                return;
            }
            if (pending.copy != null)
                pending.copy.delete();
            if (pending.deleteAfter && pending.saved != null && pending.saved.exists())
                pending.saved.delete();
            showProgress("Đã gửi bản ghi", "Recording sent", 100, true);
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    // ------------------------------------------------------------------
    // In-call UI
    // ------------------------------------------------------------------

    private static void installButton(Activity activity)
    {
        if (!enabled() || activity == null || activity.isFinishing())
            return;
        try
        {
            View decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
            if (!(decor instanceof ViewGroup))
                return;
            ViewGroup root = (ViewGroup)decor;
            if (root.findViewWithTag(TAG_BUTTON) != null)
                return;
            int size = dp(activity, 40);
            GradientDrawable background = new GradientDrawable();
            background.setShape(GradientDrawable.OVAL);
            background.setColor(0x33000000);
            background.setStroke(Math.max(1, dp(activity, 1)), 0x66FFFFFF);

            ImageView button = new ImageView(activity);
            button.setTag(TAG_BUTTON);
            button.setImageDrawable(background);
            button.setContentDescription(text("Ghi âm cuộc gọi", "Record call"));
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(size, size,
                Gravity.TOP | Gravity.END);
            params.topMargin = dp(activity, 48);
            params.rightMargin = dp(activity, 12);
            params.setMarginEnd(dp(activity, 12));
            root.addView(button, params);

            TextView label = new TextView(activity);
            label.setTag(TAG_LABEL);
            label.setTextColor(0xFFFF3B30);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            label.setGravity(Gravity.CENTER);
            label.setSingleLine(true);
            label.setVisibility(View.GONE);
            FrameLayout.LayoutParams labelParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
            labelParams.topMargin = dp(activity, 48);
            labelParams.rightMargin = dp(activity, 12 + 44);
            labelParams.setMarginEnd(dp(activity, 12 + 44));
            root.addView(label, labelParams);

            Runnable[] tick = new Runnable[1];
            tick[0] = () ->
            {
                try
                {
                    boolean active = isRecording();
                    label.setVisibility(active ? View.VISIBLE : View.GONE);
                    if (active)
                    {
                        long seconds = elapsedMs() / 1000L;
                        label.setText(String.format(Locale.US, "● REC %02d:%02d",
                            seconds / 60L, seconds % 60L));
                    }
                }
                catch (Throwable t)
                {
                    Logger.e(t);
                }
                if (button.isAttachedToWindow())
                    button.postDelayed(tick[0], 500L);
            };
            button.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener()
            {
                @Override
                public void onViewAttachedToWindow(View view)
                {
                    view.removeCallbacks(tick[0]);
                    view.post(tick[0]);
                }

                @Override
                public void onViewDetachedFromWindow(View view)
                {
                    view.removeCallbacks(tick[0]);
                    View child = root.findViewWithTag(TAG_LABEL);
                    if (child != null)
                        root.removeView(child);
                }
            });
            button.setOnClickListener(view -> toggle(activity));
            tick[0].run();
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    private static int dp(Context context, int value)
    {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    /** Small processing card on the main thread; Toast when no activity is available. */
    private static void showProgress(String vietnamese, String english, int percent, boolean done)
    {
        if (!enabled() || !bool(KEY_PROGRESS, true))
            return;
        MAIN.post(() ->
        {
            try
            {
                Activity activity = resumed.get();
                if (activity == null || activity.isFinishing())
                {
                    Toast.makeText(HookUtils.currentApplication(), text(vietnamese, english),
                        Toast.LENGTH_SHORT).show();
                    return;
                }
                View decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
                if (!(decor instanceof ViewGroup))
                    return;
                ViewGroup root = (ViewGroup)decor;
                View existing = root.findViewWithTag(TAG_PROGRESS);
                ViewGroup container;
                TextView message;
                ProgressBar bar;
                if (existing instanceof ViewGroup)
                {
                    container = (ViewGroup)existing;
                    View foundText = container.findViewWithTag(TAG_PROGRESS + "-text");
                    View foundBar = container.findViewWithTag(TAG_PROGRESS + "-bar");
                    message = foundText instanceof TextView ? (TextView)foundText : null;
                    bar = foundBar instanceof ProgressBar ? (ProgressBar)foundBar : null;
                }
                else
                {
                    container = new FrameLayout(activity);
                    container.setTag(TAG_PROGRESS);
                    message = new TextView(activity);
                    message.setTag(TAG_PROGRESS + "-text");
                    message.setTextColor(Color.WHITE);
                    message.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                    bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
                    bar.setTag(TAG_PROGRESS + "-bar");
                    bar.setMax(100);
                    container.addView(message, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.CENTER));
                    FrameLayout.LayoutParams barParams = new FrameLayout.LayoutParams(
                        dp(activity, 200), dp(activity, 6), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
                    barParams.bottomMargin = dp(activity, 8);
                    container.addView(bar, barParams);
                    GradientDrawable card = new GradientDrawable();
                    card.setColor(0xE6222222);
                    card.setCornerRadius(dp(activity, 10));
                    container.setBackground(card);
                    FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                        dp(activity, 240), dp(activity, 72),
                        Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
                    params.bottomMargin = dp(activity, 80);
                    root.addView(container, params);
                }
                if (message != null)
                    message.setText(text(vietnamese, english));
                if (bar != null)
                    bar.setProgress(Math.max(0, Math.min(100, percent)));
                container.setVisibility(View.VISIBLE);
                if (done)
                {
                    container.postDelayed(() ->
                    {
                        try
                        {
                            if (container.getParent() instanceof ViewGroup)
                                ((ViewGroup)container.getParent()).removeView(container);
                        }
                        catch (Throwable ignored) { }
                    }, 5000L);
                }
            }
            catch (Throwable t)
            {
                Logger.e(t);
            }
        });
    }

    private static void toast(String vietnamese, String english)
    {
        MAIN.post(() ->
        {
            try
            {
                Context context = HookUtils.currentApplication();
                if (context != null)
                    Toast.makeText(context, text(vietnamese, english), Toast.LENGTH_SHORT).show();
            }
            catch (Throwable t)
            {
                Logger.e(t);
            }
        });
    }

    // ------------------------------------------------------------------
    // Video capture (H.264/H.265 surface encoder, WebRTC TextureView frames)
    // ------------------------------------------------------------------

    private static final class VideoCapture
    {
        private static final String[] NAMES = {
            "partnerView", "render_mini_view", "selfView", "capture_mini_view"
        };
        private static final int REMOTE_FULL = 0;
        private static final int REMOTE_MINI = 1;
        private static final int LOCAL_FULL = 2;
        private static final int LOCAL_MINI = 3;

        @SuppressWarnings("unchecked")
        private static final java.lang.ref.WeakReference<TextureView>[] VIEWS =
            new java.lang.ref.WeakReference[NAMES.length];
        private static final long[] LAST_FRAME = new long[NAMES.length];
        static volatile boolean listening;

        static
        {
            for (int index = 0; index < NAMES.length; index++)
                VIEWS[index] = new java.lang.ref.WeakReference<>(null);
        }

        static void onRender(TextureView view, String name)
        {
            if (!listening || view == null || name == null)
                return;
            try
            {
                int slot = -1;
                for (int index = 0; index < NAMES.length; index++)
                {
                    if (NAMES[index].equals(name))
                    {
                        slot = index;
                        break;
                    }
                }
                if (slot < 0)
                    return;
                if (VIEWS[slot].get() != view)
                    VIEWS[slot] = new java.lang.ref.WeakReference<>(view);
                LAST_FRAME[slot] = System.nanoTime();
            }
            catch (Throwable t)
            {
                Logger.e(t);
            }
        }

        private static TextureView live(int full, int mini, long now)
        {
            for (int slot : new int[] { full, mini })
            {
                TextureView view = VIEWS[slot].get();
                if (view != null && now - LAST_FRAME[slot] < 1_000_000_000L
                    && view.isAttachedToWindow() && view.isAvailable()
                    && view.getWidth() > 0 && view.getHeight() > 0)
                    return view;
            }
            return null;
        }

        static final class Result
        {
            final File file;

            Result(File file)
            {
                this.file = file;
            }
        }

        private final int width;
        private final int height;
        private final long periodMs;
        private final String peerName;
        private final File file;
        private final MediaCodec codec;
        private final Surface surface;
        private final MediaMuxer muxer;
        private HandlerThread renderThread;
        private Handler render;
        private Thread drainThread;
        private final long startNs;

        private volatile boolean running = true;
        private volatile boolean failed;
        private volatile boolean busy;
        private volatile boolean eos;
        private volatile boolean muxerStarted;
        private volatile long firstPostNs;
        private volatile boolean paused;
        private volatile long pausedNs;

        private long lastPtsUs = -1L;
        private long nextTickAt;
        private Bitmap remoteBitmap;
        private Bitmap localBitmap;
        private boolean drawRemote;
        private boolean drawLocal;
        private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Rect source = new Rect();
        private final RectF target = new RectF();
        private final RectF pip = new RectF();
        private final Runnable tick = this::tick;
        private long pauseStartedNs = -1L;

        private VideoCapture(MediaCodec codec, Surface surface, MediaMuxer muxer, File file,
                int width, int height, int fps, String peerName, long startNs)
        {
            this.codec = codec;
            this.surface = surface;
            this.muxer = muxer;
            this.file = file;
            this.width = width;
            this.height = height;
            this.periodMs = Math.max(1L, 1000L / fps);
            this.peerName = peerName == null ? "" : peerName;
            this.startNs = startNs;
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(Math.max(1f, width / 360f));
            borderPaint.setColor(0x66FFFFFF);
        }

        static VideoCapture start(Context context, int quality, String codecName, String peerName)
        {
            MediaCodec codec = null;
            Surface surface = null;
            MediaMuxer muxer = null;
            File file = null;
            HandlerThread renderThread = null;
            try
            {
                int level = RecordingCodecs.normalizeQuality(quality);
                int[] size = RecordingCodecs.VIDEO_QUALITIES[level];
                String stored = RecordingCodecs.videoCodec(codecName);
                boolean hevc = RecordingCodecs.HEVC.equals(stored) && RecordingCodecs.canEncodeHevc();
                String mime = hevc ? MediaFormat.MIMETYPE_VIDEO_HEVC : MediaFormat.MIMETYPE_VIDEO_AVC;
                int bitRate = RecordingCodecs.effectiveVideoBitRate(
                    hevc ? RecordingCodecs.HEVC : RecordingCodecs.AVC, level);

                file = tempFile(context, "video_", ".mp4");
                codec = MediaCodec.createEncoderByType(mime);
                MediaFormat format = MediaFormat.createVideoFormat(mime, size[0], size[1]);
                format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
                format.setInteger(MediaFormat.KEY_BIT_RATE, bitRate);
                format.setInteger(MediaFormat.KEY_FRAME_RATE, size[2]);
                format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                surface = codec.createInputSurface();
                codec.start();
                muxer = new MediaMuxer(file.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

                renderThread = new HandlerThread("ZaloXposedCallVideoRender");
                renderThread.start();
                Handler render = new Handler(renderThread.getLooper());

                VideoCapture capture = new VideoCapture(codec, surface, muxer, file,
                    size[0], size[1], size[2], peerName, System.nanoTime());
                capture.renderThread = renderThread;
                capture.render = render;
                Thread drain = new Thread(capture.new Drain(codec, muxer), "ZaloXposedCallVideoDrain");
                drain.setDaemon(true);
                capture.drainThread = drain;
                drain.start();
                listening = true;
                MAIN.post(() ->
                {
                    capture.nextTickAt = SystemClock.uptimeMillis();
                    capture.tick();
                });
                Logger.i("CallRecordingPlus video start " + RecordingCodecs.videoLabel(
                    hevc ? RecordingCodecs.HEVC : RecordingCodecs.AVC) + " " + size[0] + "x" + size[1]
                    + " @" + size[2] + "fps");
                return capture;
            }
            catch (Throwable t)
            {
                Logger.e(t);
                if (file != null)
                    file.delete();
                try
                {
                    if (surface != null)
                        surface.release();
                }
                catch (Throwable ignored) { }
                try
                {
                    if (codec != null)
                        codec.release();
                }
                catch (Throwable ignored) { }
                try
                {
                    if (muxer != null)
                        muxer.release();
                }
                catch (Throwable ignored) { }
                if (renderThread != null)
                    renderThread.quitSafely();
                return null;
            }
        }

        private void tick()
        {
            if (!running)
                return;
            long nowUptime = SystemClock.uptimeMillis();
            nextTickAt += periodMs;
            if (nextTickAt <= nowUptime)
                nextTickAt = nowUptime + periodMs;
            MAIN.postAtTime(tick, nextTickAt);
            try
            {
                boolean foreground = isCallScreenForeground();
                if (foreground && pauseStartedNs >= 0)
                {
                    pausedNs += System.nanoTime() - pauseStartedNs;
                    pauseStartedNs = -1L;
                    paused = false;
                }
                else if (!foreground && pauseStartedNs < 0)
                {
                    pauseStartedNs = System.nanoTime();
                    paused = true;
                }
                if (!foreground || failed || busy)
                    return;
                long now = System.nanoTime();
                drawRemote = grab(live(REMOTE_FULL, REMOTE_MINI, now), true);
                drawLocal = grab(live(LOCAL_FULL, LOCAL_MINI, now), false);
                busy = true;
                render.post(this::drawFrame);
            }
            catch (Throwable t)
            {
                Logger.e(t);
            }
        }

        private static boolean isCallScreenForeground()
        {
            Activity activity = resumed.get();
            if (activity == null || activity.isFinishing())
                return false;
            try
            {
                return !activity.isInPictureInPictureMode();
            }
            catch (Throwable t)
            {
                return true;
            }
        }

        private boolean grab(TextureView view, boolean remote)
        {
            if (view == null)
                return false;
            int viewWidth = view.getWidth();
            int viewHeight = view.getHeight();
            int bitmapWidth;
            int bitmapHeight;
            if (remote)
            {
                float scale = Math.max(width / (float)viewWidth, height / (float)viewHeight);
                bitmapWidth = Math.max(1, Math.round(viewWidth * scale));
                bitmapHeight = Math.max(1, Math.round(viewHeight * scale));
            }
            else
            {
                bitmapWidth = Math.max(1, Math.round(width * 0.28f));
                bitmapHeight = Math.max(1, Math.min(
                    Math.round(bitmapWidth * viewHeight / (float)viewWidth),
                    Math.round(height * 0.4f)));
            }
            Bitmap bitmap = remote ? remoteBitmap : localBitmap;
            if (bitmap == null || bitmap.getWidth() != bitmapWidth || bitmap.getHeight() != bitmapHeight)
            {
                bitmap = Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888);
                if (remote)
                    remoteBitmap = bitmap;
                else
                    localBitmap = bitmap;
            }
            try
            {
                return view.getBitmap(bitmap) != null;
            }
            catch (Throwable t)
            {
                Logger.e(t);
                return false;
            }
        }

        private void drawFrame()
        {
            try
            {
                if (!running || failed)
                    return;
                Canvas canvas = surface.lockHardwareCanvas();
                try
                {
                    canvas.drawColor(Color.BLACK);
                    if (drawRemote)
                    {
                        Bitmap bitmap = remoteBitmap;
                        float scale = Math.max(width / (float)bitmap.getWidth(),
                            height / (float)bitmap.getHeight());
                        int cropWidth = Math.min(bitmap.getWidth(), Math.round(width / scale));
                        int cropHeight = Math.min(bitmap.getHeight(), Math.round(height / scale));
                        int left = (bitmap.getWidth() - cropWidth) / 2;
                        int top = (bitmap.getHeight() - cropHeight) / 2;
                        source.set(left, top, left + cropWidth, top + cropHeight);
                        target.set(0, 0, width, height);
                        canvas.drawBitmap(bitmap, source, target, bitmapPaint);
                    }
                    if (drawLocal && localBitmap != null)
                    {
                        Bitmap bitmap = localBitmap;
                        float margin = width * 0.04f;
                        pip.set(width - margin - bitmap.getWidth(), margin,
                            width - margin, margin + bitmap.getHeight());
                        canvas.drawBitmap(bitmap, pip.left, pip.top, bitmapPaint);
                        canvas.drawRoundRect(pip, width * 0.03f, width * 0.03f, borderPaint);
                    }
                }
                finally
                {
                    surface.unlockCanvasAndPost(canvas);
                }
                if (firstPostNs == 0L)
                    firstPostNs = System.nanoTime();
            }
            catch (Throwable t)
            {
                Logger.e(t);
                failed = true;
            }
            finally
            {
                busy = false;
            }
        }

        void halt()
        {
            running = false;
            MAIN.removeCallbacks(tick);
            MAIN.post(() -> listening = false);
        }

        Result finish()
        {
            halt();
            CountDownLatch flushed = new CountDownLatch(1);
            render.post(() ->
            {
                try
                {
                    if (!failed)
                        codec.signalEndOfInputStream();
                }
                catch (Throwable t)
                {
                    Logger.e(t);
                    failed = true;
                }
                finally
                {
                    eos = true;
                    flushed.countDown();
                }
            });
            try
            {
                if (!flushed.await(3L, TimeUnit.SECONDS))
                {
                    eos = true;
                    failed = true;
                }
                drainThread.join(6000L);
            }
            catch (InterruptedException interrupted)
            {
                Thread.currentThread().interrupt();
                failed = true;
            }
            renderThread.quitSafely();
            try
            {
                codec.stop();
            }
            catch (Throwable ignored) { }
            try
            {
                codec.release();
            }
            catch (Throwable ignored) { }
            try
            {
                surface.release();
            }
            catch (Throwable ignored) { }
            boolean closed = false;
            try
            {
                if (muxerStarted)
                {
                    muxer.stop();
                    closed = true;
                }
            }
            catch (Throwable t)
            {
                Logger.e(t);
            }
            try
            {
                muxer.release();
            }
            catch (Throwable ignored) { }
            if (!closed)
            {
                file.delete();
                return new Result(null);
            }
            return new Result(file);
        }

        /** Drains the encoder into a video-only mp4; timestamps exclude paused time. */
        private final class Drain implements Runnable
        {
            private final MediaCodec encoder;
            private final MediaMuxer muxer;
            volatile boolean muxerStarted;
            private int track = -1;
            private long idleSinceEos;
            private int frames;

            Drain(MediaCodec encoder, MediaMuxer muxer)
            {
                this.encoder = encoder;
                this.muxer = muxer;
            }

            @Override
            public void run()
            {
                MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                try
                {
                    while (true)
                    {
                        int index = encoder.dequeueOutputBuffer(info, 10_000L);
                        if (index == MediaCodec.INFO_TRY_AGAIN_LATER)
                        {
                            if (eos)
                            {
                                if (idleSinceEos == 0)
                                    idleSinceEos = SystemClock.uptimeMillis();
                                else if (SystemClock.uptimeMillis() - idleSinceEos > 2000L)
                                    break;
                            }
                            else if (!running && failed)
                            {
                                break;
                            }
                            continue;
                        }
                        idleSinceEos = 0L;
                        if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED)
                        {
                            if (muxerStarted)
                                throw new IllegalStateException("video format changed twice");
                            track = muxer.addTrack(encoder.getOutputFormat());
                            muxer.start();
                            muxerStarted = true;
                            continue;
                        }
                        if (index < 0)
                            continue;
                        ByteBuffer encoded = encoder.getOutputBuffer(index);
                        if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0)
                            info.size = 0;
                        if (info.size > 0 && muxerStarted && encoded != null)
                        {
                            info.presentationTimeUs = videoTimeUs(info.presentationTimeUs);
                            encoded.position(info.offset);
                            encoded.limit(info.offset + info.size);
                            muxer.writeSampleData(track, encoded, info);
                            frames++;
                        }
                        encoder.releaseOutputBuffer(index, false);
                        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0)
                            break;
                    }
                }
                catch (Throwable t)
                {
                    Logger.e(t);
                    failed = true;
                }
            }

            private long videoTimeUs(long encoderUs)
            {
                long postNs = encoderUs * 1000L;
                if (firstPostNs != 0L && Math.abs(postNs - firstPostNs) > 5_000_000_000L)
                    postNs = firstPostNs;
                long relative = postNs - startNs - pausedNs;
                long out = Math.max(0L, relative / 1000L);
                if (out <= lastPtsUs)
                    out = lastPtsUs + 1L;
                lastPtsUs = out;
                return out;
            }
        }
    }
}
