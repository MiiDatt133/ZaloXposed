package io.github.electroheavenvn.zaloxposed.hooks.ui;

import android.app.Activity;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.WeakHashMap;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;

/**
 * Optional true-black background for Zalo's 1:1 and group call screens.
 *
 * Hooks the two call activities' onCreate(Bundle) and darkens the decor/content
 * root, hiding the decorative background image while the toggle is on. The
 * original backgrounds are cached and restored when the toggle is switched off.
 */
public class TrueBlackCallHook extends BaseHook
{
    private static final String MASTER_KEY = "khoa_du_nhat";
    private static final String KEY_TRUE_BLACK_CALL = "zx_true_black_call";
    private static final int TRUE_BLACK = 0xFF000000;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final WeakHashMap<Activity, Saved> SAVED = new WeakHashMap<>();

    private static final class Saved
    {
        Drawable decorBackground;
        Drawable contentBackground;
        WeakReference<View> backgroundView = new WeakReference<>(null);
        int backgroundVisibility = View.VISIBLE;
    }

    @Override
    public void hook() throws Throwable
    {
        try
        {
            if (!enabled())
            {
                Logger.i("TrueBlackCallHook: disabled, skipped");
                return;
            }

            Config.addOnConfigChangedListener((key, oldValue, newValue) ->
            {
                try
                {
                    if (!MASTER_KEY.equals(key) && !KEY_TRUE_BLACK_CALL.equals(key))
                        return;
                    boolean on = enabled();
                    synchronized (SAVED)
                    {
                        for (Activity activity : SAVED.keySet())
                        {
                            if (activity == null || activity.isFinishing() || activity.isDestroyed())
                                continue;
                            if (on)
                                MAIN.post(() -> apply(activity));
                            else
                                MAIN.post(() -> restore(activity));
                        }
                    }
                }
                catch (Throwable t) { Logger.e(t); }
            });

            hookCallActivity("zm.voip.ui.incall.ZmInCallActivity", "call_backgroundTheme");
            hookCallActivity("zm.voip.ui.incall.GroupCallActivity", "incall_actvitiy_background");
            Logger.i("TrueBlackCallHook installed");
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
            return Boolean.TRUE.equals(Config.get(KEY_TRUE_BLACK_CALL, false));
        }
        catch (Throwable t) { Logger.e(t); return false; }
    }

    private void hookCallActivity(String className, final String backgroundIdName)
    {
        try
        {
            Class<?> activityClass = Class.forName(className, false, classLoader);
            Method onCreate = activityClass.getDeclaredMethod("onCreate", Bundle.class);
            doHook(onCreate, chain ->
            {
                Object result = chain.proceed();
                try
                {
                    if (chain.getThisObject() instanceof Activity activity)
                    {
                        Saved saved = capture(activity, backgroundIdName);
                        synchronized (SAVED) { SAVED.put(activity, saved); }
                        if (enabled())
                            MAIN.post(() -> apply(activity));
                    }
                }
                catch (Throwable t) { Logger.e(t); }
                return result;
            });
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    private static Saved capture(Activity activity, String backgroundIdName)
    {
        Saved saved = new Saved();
        try
        {
            View decor = activity.getWindow() != null ? activity.getWindow().getDecorView() : null;
            View content = activity.findViewById(android.R.id.content);
            if (decor != null)
                saved.decorBackground = decor.getBackground();
            if (content != null)
                saved.contentBackground = content.getBackground();
            View root = decor != null ? decor : content;
            if (root != null)
            {
                View background = findByIdName(root, backgroundIdName);
                if (background != null)
                {
                    saved.backgroundView = new WeakReference<>(background);
                    saved.backgroundVisibility = background.getVisibility();
                }
            }
        }
        catch (Throwable t) { Logger.e(t); }
        return saved;
    }

    private static void apply(Activity activity)
    {
        try
        {
            Saved saved;
            synchronized (SAVED) { saved = SAVED.get(activity); }
            if (saved == null)
                return;
            if (!enabled())
            {
                restore(activity);
                return;
            }
            View decor = activity.getWindow() != null ? activity.getWindow().getDecorView() : null;
            View content = activity.findViewById(android.R.id.content);
            if (decor != null)
                decor.setBackgroundColor(TRUE_BLACK);
            if (content != null)
                content.setBackgroundColor(TRUE_BLACK);
            View background = saved.backgroundView.get();
            if (background != null && background.getParent() != null)
                background.setVisibility(View.GONE);
        }
        catch (Throwable t) { Logger.e(t); }
    }

    private static void restore(Activity activity)
    {
        try
        {
            Saved saved;
            synchronized (SAVED) { saved = SAVED.get(activity); }
            if (saved == null)
                return;
            View decor = activity.getWindow() != null ? activity.getWindow().getDecorView() : null;
            View content = activity.findViewById(android.R.id.content);
            if (decor != null)
                decor.setBackground(saved.decorBackground);
            if (content != null)
                content.setBackground(saved.contentBackground);
            View background = saved.backgroundView.get();
            if (background != null && background.getParent() != null)
                background.setVisibility(saved.backgroundVisibility);
        }
        catch (Throwable t) { Logger.e(t); }
    }

    private static View findByIdName(View root, String name)
    {
        if (root == null)
            return null;
        try
        {
            int id = root.getResources().getIdentifier(name, "id", root.getContext().getPackageName());
            return id == 0 ? null : root.findViewById(id);
        }
        catch (Throwable ignored) { return null; }
    }
}
