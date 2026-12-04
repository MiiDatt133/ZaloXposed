package io.github.electroheavenvn.zaloxposed.hooks.functional;

import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.enums.StringMatchType;
import org.luckypray.dexkit.query.matchers.FieldMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.DexKitCache;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;
import io.github.electroheavenvn.zaloxposed.utilities.Utils;

/**
 * Deep Zalo Video ad blocker ported from {@code HideZaloVideoAdsPatch.kt} and
 * {@code VideoAds.java}: in-feed v2/boost, native overlay, comment panel,
 * outstream, sponsored deeplink payload and the Zinstant template endpoint.
 *
 * <p>Default OFF and fail-open: every vector is optional; a missing anchor is
 * logged and that vector simply stays at Zalo's original behaviour.</p>
 */
public class VideoAdBlockHook extends BaseHook
{
    /** Unique config key; declared here so Config.java stays untouched. */
    private static final String KEY = "video_ad_block";

    private static final String ADS_CLASS =
        "com.zing.zalo.shortvideo.domain.entity.ads.ComplexAds";
    private static final String COMMENT_SOURCE_CLASS =
        "com.zing.zalo.shortvideo.utils.other.CommentSource";
    private static final String EMPTY_ADS_RESPONSE =
        "{\"err\":0,\"data\":{\"items\":[],\"hasMore\":false,\"total\":0,\"lastId\":0,\"lastIndex\":0}}";

    @Override
    public void hook() throws Throwable
    {
        try
        {
            if (!enabled())
            {
                Logger.i("Zalo Video ad block disabled");
                return;
            }
            try { hookInFeed(); } catch (Throwable t) { Logger.e(t); }
            try { hookNativeOverlay(); } catch (Throwable t) { Logger.e(t); }
            try { hookCommentAds(); } catch (Throwable t) { Logger.e(t); }
            try { hookOutstream(); } catch (Throwable t) { Logger.e(t); }
            try { hookDeeplink(); } catch (Throwable t) { Logger.e(t); }
            try { hookZinstant(); } catch (Throwable t) { Logger.e(t); }
        }
        catch (Throwable t) { Logger.e(t); }
    }

    /** 1. In-feed NORMAL/BOOST ads (adsv2 / ads_boost fetch coroutine). */
    private void hookInFeed()
    {
        List<Method> methods = find("VideoAdBlockHook_InFeed",
            MethodMatcher.create().name("checkIfAdsIsReady").paramCount(2),
            MethodMatcher.create()
                .modifiers(Modifier.PUBLIC | Modifier.FINAL)
                .returnType("void")
                .paramCount(0)
                .addInvoke(MethodMatcher.create().declaredClass("kotlinx.coroutines.BuildersKt")));
        for (Method method : methods)
        {
            try
            {
                doHook(method, chain -> enabled() ? null : chain.proceed());
                Logger.i("Hooked Zalo Video in-feed ad fetch: " + method);
            }
            catch (Throwable t) { Logger.e(t); }
        }
    }

    /** 2. Native overlay (box/banner) ads around organic videos. */
    private void hookNativeOverlay()
    {
        List<Method> methods = find("VideoAdBlockHook_NativeOverlay",
            MethodMatcher.create()
                .modifiers(Modifier.PUBLIC | Modifier.FINAL)
                .returnType("void")
                .paramTypes("int")
                .addInvoke(MethodMatcher.create().declaredClass("kotlinx.coroutines.BuildersKt")),
            MethodMatcher.create()
                .modifiers(Modifier.PUBLIC | Modifier.FINAL)
                .returnType("void")
                .paramTypes("int")
                .addUsingField(FieldMatcher.create().declaredClass(
                    "com.zing.zalo.shortvideo.domain.entity.ads.AdsNativeData$Config")));
        for (Method method : methods)
        {
            try
            {
                doHook(method, chain -> enabled() ? null : chain.proceed());
                Logger.i("Hooked Zalo Video native overlay ad fetch: " + method);
            }
            catch (Throwable t) { Logger.e(t); }
        }
    }

    /** 3. Comment-panel native ads: empty the context so Zalo takes its no-ad branch. */
    private void hookCommentAds()
    {
        List<Method> methods = find("VideoAdBlockHook_Comment",
            MethodMatcher.create()
                .modifiers(Modifier.PUBLIC | Modifier.FINAL)
                .returnType("void")
                .paramCount(0)
                .addUsingField(FieldMatcher.create().declaredClass(COMMENT_SOURCE_CLASS)));
        for (Method method : methods)
        {
            try
            {
                doHook(method, chain ->
                {
                    if (!enabled())
                        return chain.proceed();
                    Object[] args = chain.getArgs().toArray();
                    for (int i = 0; i < args.length; i++)
                    {
                        if (args[i] instanceof String)
                        {
                            args[i] = "";
                            return chain.proceedWith(args);
                        }
                    }
                    return chain.proceed();
                });
                Logger.i("Hooked Zalo Video comment ad trigger: " + method);
            }
            catch (Throwable t) { Logger.e(t); }
        }
    }

    /** 4. Outstream ads: report mode 0 and zero loaded ads. */
    private void hookOutstream()
    {
        List<Method> modes = find("VideoAdBlockHook_OutstreamMode",
            MethodMatcher.create()
                .modifiers(Modifier.PUBLIC | Modifier.STATIC)
                .returnType("int")
                .paramCount(0)
                .addUsingString("outstream_ads_mode", StringMatchType.Equals));
        for (Method method : modes)
        {
            try
            {
                doHook(method, chain -> enabled() ? 0 : chain.proceed());
                Logger.i("Hooked outstream ad mode: " + method);
            }
            catch (Throwable t) { Logger.e(t); }
        }

        List<Method> loads = find("VideoAdBlockHook_OutstreamLoad",
            MethodMatcher.create()
                .modifiers(Modifier.PUBLIC)
                .returnType("java.lang.Object")
                .paramCount(3)
                .addUsingString("OutAdsLoad", StringMatchType.Equals));
        for (Method method : loads)
        {
            try
            {
                doHook(method, chain -> enabled() ? Integer.valueOf(0) : chain.proceed());
                Logger.i("Hooked outstream ad loader: " + method);
            }
            catch (Throwable t) { Logger.e(t); }
        }
    }

    /** 5. Sponsored deeplink payload: drop the parsed ComplexAds item. */
    private void hookDeeplink()
    {
        Class<?> adsClass;
        try { adsClass = Class.forName(ADS_CLASS, false, classLoader); }
        catch (Throwable t)
        {
            Logger.e("Zalo Video ad payload class unavailable: " + t);
            return;
        }
        List<Method> methods = find("VideoAdBlockHook_Deeplink",
            MethodMatcher.create()
                .modifiers(Modifier.PUBLIC | Modifier.FINAL)
                .returnType("java.lang.Object")
                .paramTypes("java.lang.Object")
                .addUsingString("data", StringMatchType.Equals));
        for (Method method : methods)
        {
            try
            {
                doHook(method, chain ->
                {
                    Object result = chain.proceed();
                    if (!enabled())
                        return result;
                    if (adsClass.isInstance(chain.getArg(0)) || adsClass.isInstance(result))
                        return null;
                    return result;
                });
                Logger.i("Hooked Zalo Video ad deeplink parser: " + method);
            }
            catch (Throwable t) { Logger.e(t); }
        }
    }

    /** 6. Zinstant template: answer ad-endpoint requests with an empty ad list. */
    private void hookZinstant()
    {
        List<Method> methods = find("VideoAdBlockHook_Zinstant",
            MethodMatcher.create()
                .modifiers(Modifier.PUBLIC | Modifier.FINAL)
                .returnType("void")
                .paramCount(2)
                .addUsingString("_useNativeZVideoAPI", StringMatchType.Equals));
        for (Method method : methods)
        {
            try
            {
                doHook(method, chain ->
                {
                    if (!enabled())
                        return chain.proceed();
                    String url = requestUrl(chain.getArg(0));
                    if (url == null || !url.contains("/vsocial/ads/"))
                        return chain.proceed();
                    answerWithEmptyAds(chain.getArg(1));
                    return null;
                });
                Logger.i("Hooked Zinstant Zalo Video request: " + method);
            }
            catch (Throwable t) { Logger.e(t); }
        }
    }

    private static String requestUrl(Object request)
    {
        if (request == null)
            return null;
        for (Field field : Utils.GetAllFields(request.getClass()))
        {
            if (field.getType() != String.class || Modifier.isStatic(field.getModifiers()))
                continue;
            try
            {
                field.setAccessible(true);
                Object value = field.get(request);
                if (value instanceof String && ((String)value).contains("http"))
                    return (String)value;
            }
            catch (Throwable ignored) { }
        }
        return null;
    }

    private static void answerWithEmptyAds(Object callback)
    {
        if (callback == null)
            return;
        for (Method method : callback.getClass().getMethods())
        {
            if (!"onSuccess".equals(method.getName()) || method.getParameterCount() != 1
                || method.getParameterTypes()[0] != String.class)
                continue;
            try
            {
                method.invoke(callback, EMPTY_ADS_RESPONSE);
                Logger.i("Blocked Zinstant Zalo Video ad request");
            }
            catch (Throwable t) { Logger.e(t); }
            return;
        }
    }

    /** Tries the supplied matchers in order; first non-empty result wins. */
    private List<Method> find(String key, MethodMatcher... matchers)
    {
        for (int i = 0; i < matchers.length; i++)
        {
            MethodMatcher matcher = matchers[i];
            try
            {
                List<Method> found = DexKitCache.GetMethods(key + "_" + i,
                    () -> bridge.findMethod(FindMethod.create().matcher(matcher)), classLoader);
                if (!found.isEmpty())
                    return found;
            }
            catch (Throwable t) { Logger.e(t); }
        }
        Logger.e("Anchor not found for " + key + "; skipping this ad vector");
        return new ArrayList<>();
    }

    private static boolean enabled()
    {
        return Boolean.TRUE.equals(Config.get(KEY, false));
    }
}
