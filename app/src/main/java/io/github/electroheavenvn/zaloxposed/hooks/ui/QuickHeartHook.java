package io.github.electroheavenvn.zaloxposed.hooks.ui;

import android.view.View;

import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.DexKitCache;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;

/**
 * Optional hide of Zalo's "quick heart" reaction-bar button on chat rows.
 *
 * All configuration is read through {@link Config#get(String, Object)} with no
 * new keys declared in Config.java. The feature is off by default and every
 * reflective step fails open with a logged error.
 */
public class QuickHeartHook extends BaseHook
{
    private static final String MASTER_KEY = "khoa_du_nhat";
    private static final String KEY_HIDE_QUICK_HEART = "zx_hide_quick_heart";
    private static final String KEEP_TAG = "zx_quick_heart_keep";

    private final Set<Method> hookedMethods = new HashSet<>();

    @Override
    public void hook() throws Throwable
    {
        try
        {
            if (!enabled())
            {
                Logger.i("QuickHeartHook: disabled, skipped");
                return;
            }

            Class<?> chatRow;
            try { chatRow = Class.forName("com.zing.zalo.ui.chat.chatrow.ChatRow", false, classLoader); }
            catch (Throwable t) { Logger.e(t); return; }

            List<Method> methods = DexKitCache.GetMethods("QuickHeart_ChatRow_I", () ->
                bridge.findMethod(FindMethod.create().matcher(MethodMatcher.create()
                    .declaredClass(chatRow)
                    .name("I")
                    .returnType("boolean")
                    .paramCount(2))), classLoader);

            if (methods.isEmpty())
            {
                Logger.e("QuickHeartHook: ChatRow.I not found, leaving quick heart untouched");
                return;
            }

            for (Method method : methods)
            {
                if (method == null || !hookedMethods.add(method))
                    continue;
                doHook(method, chain ->
                {
                    try
                    {
                        Object self = chain.getThisObject();
                        View view = self instanceof View v ? v : null;
                        if (enabled() && shouldHideQuickHeart(view))
                            return Boolean.FALSE;
                    }
                    catch (Throwable t) { Logger.e(t); }
                    return chain.proceed();
                });
            }
            Logger.i("QuickHeartHook installed (" + methods.size() + " method(s))");
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    private static boolean enabled()
    {
        try
        {
            return Boolean.TRUE.equals(Config.get(KEY_HIDE_QUICK_HEART, false));
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return false;
        }
    }

    /** Mirrors the upstream shouldHideQuickHeart(View) hook entry point. */
    private static boolean shouldHideQuickHeart(View view)
    {
        if (!enabled())
            return false;
        return view == null || !KEEP_TAG.equals(view.getTag());
    }
}
