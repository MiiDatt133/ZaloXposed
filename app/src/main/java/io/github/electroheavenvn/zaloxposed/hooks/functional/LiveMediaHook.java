package io.github.electroheavenvn.zaloxposed.hooks.functional;

import android.app.AlertDialog;
import android.content.Context;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import org.json.JSONObject;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.enums.StringMatchType;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;
import io.github.electroheavenvn.zaloxposed.utilities.Utils;

/**
 * Best-effort runtime port of the Van Chien {@code LiveMediaHelper} live-card sender.
 *
 * <p>Builds the same logical {@code chat.video.live.msg} payload (title / thumb / href /
 * description / action / params) and hands it to Zalo's own sender when one can be resolved by
 * DexKit or by the known obfuscated {@code o00.c0(JSONObject)} entry point. If neither exists
 * on this build the message is not sent - <b>best-effort, no anchor on this build</b> - and
 * Zalo is left untouched. Default OFF and fail-open.</p>
 */
public class LiveMediaHook extends BaseHook
{
    private static final String KEY = "enable_live_media";
    private static final String ACTION = "chat.video.live.msg";
    private static final String TARGET_KEY = "live_media_target_url";
    private static final String DESC_KEY = "live_media_description";
    private static final String DEFAULT_TARGET = "https://zalo.me/live";

    private static volatile LiveMediaHook INSTANCE;

    @Override
    public void hook() throws Throwable
    {
        if (!enabled())
        {
            Logger.i("Live media disabled");
            return;
        }
        try
        {
            INSTANCE = this;
            List<MethodData> found = bridge.findMethod(FindMethod.create().matcher(MethodMatcher.create()
                .addUsingString(ACTION, StringMatchType.Equals)));
            if (found != null)
            {
                for (MethodData data : found)
                {
                    try
                    {
                        Method m = data.getMethodInstance(classLoader);
                        m.setAccessible(true);
                        doHook(m, chain ->
                        {
                            // Observational only: never rewrite a live card we do not understand.
                            return chain.proceed();
                        });
                    }
                    catch (Throwable t) { Logger.e(t); }
                }
            }
            Logger.i("Live media hook installed (best-effort)");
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

    private static String tr(String vi, String en) { return Utils.IsEnglish() ? en : vi; }

    /** Settings entry point: asks for a target URL and sends one live card. */
    public static void showSendDialog(Context context)
    {
        try
        {
            if (!enabled())
            {
                Toast.makeText(context, tr("Bật tính năng trước", "Enable the feature first"),
                    Toast.LENGTH_SHORT).show();
                return;
            }
            LinearLayout box = new LinearLayout(context);
            box.setOrientation(LinearLayout.VERTICAL);
            int pad = Math.round(16 * context.getResources().getDisplayMetrics().density);
            box.setPadding(pad, pad, pad, pad);

            EditText url = new EditText(context);
            url.setHint("https://zalo.me/live");
            url.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
            url.setText(strConfig(TARGET_KEY, DEFAULT_TARGET));
            box.addView(url);

            EditText desc = new EditText(context);
            desc.setHint(tr("Mô tả", "Description"));
            desc.setText(strConfig(DESC_KEY, tr("Video trực tiếp", "Live video")));
            box.addView(desc);

            new AlertDialog.Builder(context)
                .setTitle(tr("Gửi thẻ video trực tiếp", "Send live card"))
                .setView(box)
                .setPositiveButton(tr("Gửi", "Send"), (d, w) ->
                {
                    boolean ok = sendLiveMessage(url.getText().toString().trim(),
                        desc.getText().toString().trim());
                    Toast.makeText(context, ok ? tr("Đã chuyển thẻ video cho Zalo", "Live card handed to Zalo")
                        : tr("Bản Zalo này không có hàm gửi thẻ video", "No live-card sender found on this build"),
                        Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(tr("Hủy", "Cancel"), null)
                .show();
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    /** Sends one live card with the configured target URL. */
    public static boolean sendLiveMessage(String url, String description)
    {
        try
        {
            if (!enabled())
                return false;
            String target = url == null || url.isEmpty()
                ? strConfig(TARGET_KEY, DEFAULT_TARGET) : url;
            String desc = description == null || description.isEmpty()
                ? strConfig(DESC_KEY, tr("Video trực tiếp", "Live video")) : description;

            JSONObject params = new JSONObject()
                .put("href", target)
                .put("isLiveEnded", 0);
            JSONObject card = new JSONObject()
                .put("title", tr("Video trực tiếp", "Live video"))
                .put("thumb", "")
                .put("href", target)
                .put("description", desc)
                .put("action", ACTION)
                .put("params", params.toString());

            LiveMediaHook hook = INSTANCE;
            if (hook != null && hook.bridge != null)
            {
                List<MethodData> found = hook.bridge.findMethod(FindMethod.create().matcher(
                    MethodMatcher.create().addUsingString("Send chat.video.live.msg Live card to server",
                        StringMatchType.Contains)));
                if (found == null || found.isEmpty())
                {
                    found = hook.bridge.findMethod(FindMethod.create().matcher(
                        MethodMatcher.create().addUsingString(ACTION, StringMatchType.Equals)));
                }
                if (found != null)
                {
                    for (MethodData data : found)
                    {
                        try
                        {
                            Method m = data.getMethodInstance(hook.classLoader);
                            m.setAccessible(true);
                            for (Class<?> p : m.getParameterTypes())
                            {
                                if (p != JSONObject.class)
                                    continue;
                                Object receiver = Modifier.isStatic(m.getModifiers()) ? null : newInstance(m.getDeclaringClass());
                                if (receiver == null)
                                    continue;
                                Object result = m.invoke(receiver, card);
                                Logger.i("LiveMedia: sent " + ACTION + " via " + m);
                                return !Boolean.FALSE.equals(result);
                            }
                        }
                        catch (Throwable ignored) { }
                    }
                }
            }
            try
            {
                Class<?> clazz = Class.forName("o00.c0", false,
                    hook == null ? LiveMediaHook.class.getClassLoader() : hook.classLoader);
                Constructor<?> ctor = clazz.getDeclaredConstructor(JSONObject.class);
                ctor.setAccessible(true);
                ctor.newInstance(card);
                Logger.i("LiveMedia: handed card to o00.c0");
                return true;
            }
            catch (Throwable ignored) { }

            // best-effort, no anchor on this build
            Logger.d("LiveMedia: best-effort, no anchor on this build (" + ACTION + ")");
            return false;
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return false;
        }
    }

    private static Object newInstance(Class<?> clazz)
    {
        try
        {
            Constructor<?> c = clazz.getDeclaredConstructor();
            c.setAccessible(true);
            return c.newInstance();
        }
        catch (Throwable t)
        {
            return null;
        }
    }

    private static String strConfig(String key, String fallback)
    {
        try
        {
            Object value = Config.get(key, fallback);
            return value instanceof String ? (String)value : fallback;
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return fallback;
        }
    }
}
