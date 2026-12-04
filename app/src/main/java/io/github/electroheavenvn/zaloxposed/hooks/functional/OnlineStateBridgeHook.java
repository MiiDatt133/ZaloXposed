package io.github.electroheavenvn.zaloxposed.hooks.functional;

import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.enums.StringMatchType;
import org.luckypray.dexkit.query.matchers.MethodMatcher;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.WeakHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.CoreUtilityHelper;
import io.github.electroheavenvn.zaloxposed.utilities.DexKitCache;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;
import io.github.electroheavenvn.zaloxposed.utilities.Utils;

/**
 * Runtime bridge for the readonly {@code ViewOnlineStatusPrivatelyPatch.kt} /
 * {@code OnlineStatus.java}: maps the socket state (103 -> 102) and shows a
 * "current-online" subtitle in the chat header when the peer is actually
 * online. It does not touch the user's own presence outside those anchors.
 *
 * <p>Default OFF and fail-open: each anchor is optional.</p>
 */
public class OnlineStateBridgeHook extends BaseHook
{
    /** Unique config key; declared here so Config.java stays untouched. */
    private static final String KEY = "online_state_bridge";

    private static final String CHAT_UID_EXTRA = "extra_chat_profile_uid";
    private static final long ONLINE_TTL_MS = 90000L;

    private static final WeakHashMap<Object, String> CHAT_TARGETS = new WeakHashMap<>();
    private static final WeakHashMap<Object, TextView> SUBTITLES = new WeakHashMap<>();
    private static final Set<String> ONLINE_USERS = new HashSet<>();

    private static volatile long onlineObservedAt;
    private static volatile String onlineAccount;

    @Override
    public void hook() throws Throwable
    {
        try
        {
            if (!enabled())
            {
                Logger.i("Online state bridge disabled");
                return;
            }
            try { hookStateBridge(); } catch (Throwable t) { Logger.e(t); }
            try { hookOnlineResponse(); } catch (Throwable t) { Logger.e(t); }
            try { hookChatUid(); } catch (Throwable t) { Logger.e(t); }
            try { hookSubtitleGetter(); } catch (Throwable t) { Logger.e(t); }
            try { hookSubtitleSetter(); } catch (Throwable t) { Logger.e(t); }
        }
        catch (Throwable t) { Logger.e(t); }
    }

    /** Maps the two native socket entry points the readonly patch intercepts. */
    private void hookStateBridge()
    {
        List<Method> changed = DexKitCache.GetMethods("OnlineStateBridgeHook_ChangedState", () -> bridge.findMethod(FindMethod.create()
            .matcher(MethodMatcher.create()
                .name("nativeChangedStateApplication")
                .modifiers(Modifier.NATIVE)
                .returnType("void")
                .paramTypes("int")
            )), classLoader);
        for (Method method : changed)
        {
            try
            {
                doHook(method, chain ->
                {
                    if (!enabled())
                        return chain.proceed();
                    Object arg = chain.getArg(0);
                    if (arg instanceof Integer && (Integer)arg == 103)
                        return chain.proceed(new Object[] { 102 });
                    return chain.proceed();
                });
                Logger.i("Hooked online state bridge: " + method);
            }
            catch (Throwable t) { Logger.e(t); }
        }
        if (changed.isEmpty())
            Logger.e("nativeChangedStateApplication anchor not found");

        List<Method> init = DexKitCache.GetMethods("OnlineStateBridgeHook_InitSocket", () -> bridge.findMethod(FindMethod.create()
            .matcher(MethodMatcher.create()
                .name("nativeInitSocket")
                .modifiers(Modifier.NATIVE)
                .returnType("void")
                .paramTypes("int", "int", "int")
            )), classLoader);
        for (Method method : init)
        {
            try
            {
                doHook(method, chain ->
                {
                    if (!enabled())
                        return chain.proceed();
                    Object arg = chain.getArg(2);
                    if (arg instanceof Integer && (Integer)arg == 103)
                    {
                        Object[] args = chain.getArgs().toArray();
                        args[2] = 102;
                        return chain.proceed(args);
                    }
                    return chain.proceed();
                });
                Logger.i("Hooked native socket init state: " + method);
            }
            catch (Throwable t) { Logger.e(t); }
        }
    }

    /** Learns which peers are online from the friend-list/online-list response. */
    private void hookOnlineResponse()
    {
        List<Method> methods = DexKitCache.GetMethods("OnlineStateBridgeHook_OnlineList", () -> bridge.findMethod(FindMethod.create()
            .matcher(MethodMatcher.create()
                .returnType("void")
                .paramCount(1)
                .addUsingString("onlines", StringMatchType.Equals)
                .addUsingString("userId", StringMatchType.Equals)
            )), classLoader);
        if (methods.isEmpty())
        {
            Logger.e("Online list response anchor not found; skipping");
            return;
        }
        for (Method method : methods)
        {
            try
            {
                doHook(method, chain ->
                {
                    Object result = chain.proceed();
                    if (enabled())
                        observe(chain.getArgs(), result);
                    return result;
                });
                Logger.i("Hooked online list response: " + method);
            }
            catch (Throwable t) { Logger.e(t); }
        }
    }

    private static void observe(List<Object> args, Object result)
    {
        try
        {
            JSONObject payload = null;
            if (result instanceof JSONObject)
                payload = (JSONObject)result;
            if (payload == null && args != null)
            {
                for (Object arg : args)
                {
                    if (arg instanceof JSONObject)
                    {
                        payload = (JSONObject)arg;
                        break;
                    }
                }
            }
            if (payload == null)
                return;
            JSONArray onlines = payload.optJSONArray("onlines");
            if (onlines == null)
                return;
            Set<String> users = new HashSet<>();
            for (int i = 0; i < onlines.length(); i++)
            {
                JSONObject entry = onlines.optJSONObject(i);
                String uid = entry == null ? null : entry.optString("userId");
                if (uid != null && !uid.isEmpty())
                    users.add(uid);
            }
            if (users.isEmpty())
                return;
            synchronized (ONLINE_USERS)
            {
                ONLINE_USERS.clear();
                ONLINE_USERS.addAll(users);
                onlineObservedAt = SystemClock.elapsedRealtime();
                onlineAccount = CoreUtilityHelper.GetCurrentUserID();
            }
        }
        catch (Throwable t) { Logger.e(t); }
    }

    /** Remembers the UID of the conversation currently shown in ChatView. */
    private void hookChatUid()
    {
        List<Method> methods = DexKitCache.GetMethods("OnlineStateBridgeHook_ChatArguments", () -> bridge.findMethod(FindMethod.create()
            .matcher(MethodMatcher.create()
                .paramTypes("android.os.Bundle")
                .addUsingString(
                    "Wrong chat argument: UID is null or empty. Current uid empty? ",
                    StringMatchType.Equals)
            )), classLoader);
        if (methods.isEmpty())
        {
            Logger.e("Chat arguments anchor not found; skipping");
            return;
        }
        for (Method method : methods)
        {
            try
            {
                doHook(method, chain ->
                {
                    Object result = chain.proceed();
                    if (!enabled())
                        return result;
                    Object host = chain.getThisObject();
                    Object arg = chain.getArg(0);
                    String uid = arg instanceof Bundle
                        ? ((Bundle)arg).getString(CHAT_UID_EXTRA) : null;
                    if (host != null)
                    {
                        synchronized (ONLINE_USERS)
                        {
                            if (uid == null || uid.isEmpty())
                                CHAT_TARGETS.remove(host);
                            else
                                CHAT_TARGETS.put(host, uid);
                        }
                    }
                    return result;
                });
                Logger.i("Hooked chat presence target: " + method);
            }
            catch (Throwable t) { Logger.e(t); }
        }
    }

    /** Binds the header subtitle TextView returned by ChatView. */
    private void hookSubtitleGetter()
    {
        List<Method> methods = DexKitCache.GetMethods("OnlineStateBridgeHook_SubtitleGetter", () -> bridge.findMethod(FindMethod.create()
            .matcher(MethodMatcher.create()
                .returnType("com.zing.zalo.ui.widget.RobotoTextView")
                .paramCount(0)
                .addInvoke(MethodMatcher.create().name("getMiddleSubTitleItem"))
            )), classLoader);
        if (methods.isEmpty())
        {
            Logger.e("Chat subtitle getter anchor not found; skipping");
            return;
        }
        for (Method method : methods)
        {
            try
            {
                doHook(method, chain ->
                {
                    Object result = chain.proceed();
                    Object host = chain.getThisObject();
                    if (enabled() && host != null && result instanceof TextView)
                    {
                        synchronized (ONLINE_USERS) { SUBTITLES.put(host, (TextView)result); }
                    }
                    return result;
                });
                Logger.i("Hooked chat subtitle getter: " + method);
            }
            catch (Throwable t) { Logger.e(t); }
        }
    }

    /** Restores the "current-online" label after Zalo clears the header subtitle. */
    private void hookSubtitleSetter()
    {
        List<Method> methods = DexKitCache.GetMethods("OnlineStateBridgeHook_SubtitleSetter", () -> bridge.findMethod(FindMethod.create()
            .matcher(MethodMatcher.create()
                .returnType("void")
                .paramCount(2)
                .addUsingString("tip.csc.headername", StringMatchType.Equals)
            )), classLoader);
        if (methods.isEmpty())
        {
            Logger.e("Chat subtitle setter anchor not found; skipping");
            return;
        }
        for (Method method : methods)
        {
            try
            {
                doHook(method, chain ->
                {
                    Object result = chain.proceed();
                    if (!enabled())
                        return result;
                    Object host = chain.getThisObject();
                    if (host == null || !isPeerOnline(host))
                        return result;
                    TextView subtitle;
                    synchronized (ONLINE_USERS) { subtitle = SUBTITLES.get(host); }
                    if (subtitle != null)
                    {
                        subtitle.setText(Utils.IsEnglish() ? "Online" : "Đang hoạt động");
                        subtitle.setVisibility(View.VISIBLE);
                    }
                    return result;
                });
                Logger.i("Hooked chat subtitle setter: " + method);
            }
            catch (Throwable t) { Logger.e(t); }
        }
    }

    private static boolean isPeerOnline(Object chatView)
    {
        synchronized (ONLINE_USERS)
        {
            String uid = CHAT_TARGETS.get(chatView);
            return uid != null && ONLINE_USERS.contains(uid) && onlineObservedAt > 0
                && SystemClock.elapsedRealtime() - onlineObservedAt < ONLINE_TTL_MS
                && onlineAccount != null
                && onlineAccount.equals(CoreUtilityHelper.GetCurrentUserID());
        }
    }

    private static boolean enabled()
    {
        return Boolean.TRUE.equals(Config.get(KEY, false));
    }
}
