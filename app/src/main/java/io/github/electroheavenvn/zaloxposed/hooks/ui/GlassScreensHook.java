package io.github.electroheavenvn.zaloxposed.hooks.ui;

import android.app.Activity;
import android.content.res.Configuration;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;

import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;

/**
 * Lightweight frosted-glass styling for chat, search, contacts and the
 * conversation context menu. It complements LiquidGlassTabBarHook without
 * re-parenting Zalo views: only backgrounds are wrapped in a rounded drawable
 * and restored when the toggle is switched off.
 */
public class GlassScreensHook extends BaseHook
{
    private static final String MASTER_KEY = "khoa_du_nhat";
    private static final String KEY_GLASS_SCREENS = "zx_glass_screens";
    private static final String TAG = "zx_glass_screen_done";

    private static final WeakHashMap<View, Drawable> ORIGINAL_BACKGROUND = new WeakHashMap<>();

    @Override
    public void hook() throws Throwable
    {
        try
        {
            if (!enabled())
            {
                Logger.i("GlassScreensHook: disabled, skipped");
                return;
            }

            Config.addOnConfigChangedListener((key, oldValue, newValue) ->
            {
                try
                {
                    if (MASTER_KEY.equals(key) && !enabled())
                        restoreAll();
                }
                catch (Throwable t) { Logger.e(t); }
            });

            Method onStart = Activity.class.getDeclaredMethod("onStart");
            doHook(onStart, chain ->
            {
                Object result = chain.proceed();
                try
                {
                    if (enabled() && chain.getThisObject() instanceof Activity activity)
                    {
                        String screen = activity.getClass().getName().toLowerCase(Locale.ROOT);
                        if (screen.contains("search") || screen.contains("contact")
                            || screen.contains("chat") || screen.contains("message"))
                        {
                            View decor = activity.getWindow() != null
                                ? activity.getWindow().getDecorView() : null;
                            if (decor != null)
                                decor.post(() -> applyGlass(screen, decor));
                        }
                    }
                }
                catch (Throwable t) { Logger.e(t); }
                return result;
            });

            hookContextMenu();
            Logger.i("GlassScreensHook installed");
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
            return Boolean.TRUE.equals(Config.get(KEY_GLASS_SCREENS, false));
        }
        catch (Throwable t) { Logger.e(t); return false; }
    }

    // ---------------------------------------------------------------- screens

    private static void applyGlass(String screen, View root)
    {
        try
        {
            if (!enabled() || root == null)
                return;
            if (screen.contains("search"))
            {
                styleGlass(findByIdName(root, "zds_action_bar"));
                View input = findByIdName(root, "searchEditTxt");
                if (input != null && input.getParent() instanceof View parent)
                    styleGlass(parent);
            }
            else if (screen.contains("contact"))
            {
                View chips = findByIdName(root, "chip_tabs_scroll");
                if (chips != null)
                {
                    styleGlass(chips);
                    styleGlass(findByIdName(chips, "chip_tab_all"));
                    styleGlass(findByIdName(chips, "chip_tab_friend"));
                    styleGlass(findByIdName(chips, "chip_tab_oa"));
                }
                View list = findByIdName(root, "recycler_contacts");
                if (list != null)
                    list.setOverScrollMode(View.OVER_SCROLL_NEVER);
            }
            else
            {
                View actionBar = findByIdName(root, "actionbar");
                if (actionBar == null)
                    actionBar = findActionBar(root, 0);
                if (actionBar != null)
                    styleGlass(actionBar);
            }
        }
        catch (Throwable t) { Logger.e(t); }
    }

    private static View findActionBar(View view, int depth)
    {
        if (view == null || depth > 4)
            return null;
        String name = view.getClass().getName().toLowerCase(Locale.ROOT);
        if ((name.contains("actionbar") || name.contains("toolbar"))
            && view instanceof ViewGroup && view.getHeight() > 0
            && view.getHeight() <= dp(view, 100))
            return view;
        if (view instanceof ViewGroup group)
        {
            for (int i = 0; i < group.getChildCount(); i++)
            {
                View found = findActionBar(group.getChildAt(i), depth + 1);
                if (found != null)
                    return found;
            }
        }
        return null;
    }

    private static void styleGlass(View view)
    {
        if (view == null || TAG.equals(view.getTag()))
            return;
        try
        {
            ORIGINAL_BACKGROUND.put(view, view.getBackground());
            view.setTag(TAG);
            boolean dark = (view.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
            GradientDrawable drawable = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                dark ? new int[] { 0x40FFFFFF, 0x20FFFFFF } : new int[] { 0x99FFFFFF, 0x66F2F6FF });
            drawable.setCornerRadius(dp(view, 14));
            drawable.setStroke(Math.max(1, dp(view, 1)), dark ? 0x40FFFFFF : 0x332568FF);
            view.setBackground(drawable);
        }
        catch (Throwable t) { Logger.e(t); }
    }

    // ----------------------------------------------------------- context menu

    private void hookContextMenu()
    {
        try
        {
            Class<?> menuClass = Class.forName(
                "com.zing.zalo.ui.chat.contextmenu.ConversationContextMenuView", false, classLoader);
            List<MethodData> data = bridge.findMethod(FindMethod.create()
                .matcher(MethodMatcher.create()
                    .declaredClass(menuClass)
                    .returnType("com.zing.zalo.zdesign.component.popover.PopoverView")
                    .paramCount(1)));
            for (MethodData methodData : data)
            {
                final Method method;
                try { method = methodData.getMethodInstance(classLoader); }
                catch (Throwable t) { Logger.e(t); continue; }
                doHook(method, chain ->
                {
                    Object result = chain.proceed();
                    try
                    {
                        if (result instanceof View popover)
                        {
                            styleGlass(popover);
                            Method getter = findNoArgMethod(popover.getClass(), "getMainPopupView");
                            if (getter != null)
                            {
                                Object content = getter.invoke(popover);
                                if (content instanceof View contentView)
                                    styleGlass(contentView);
                            }
                        }
                    }
                    catch (Throwable t) { Logger.e(t); }
                    return result;
                });
            }
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    // ---------------------------------------------------------------- helpers

    private static Method findNoArgMethod(Class<?> clazz, String name)
    {
        for (Class<?> current = clazz; current != null && current != Object.class;
             current = current.getSuperclass())
        {
            try
            {
                Method method = current.getMethod(name);
                if (method.getParameterCount() == 0)
                    return method;
            }
            catch (Throwable ignored) { }
        }
        return null;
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

    private static int dp(View view, int value)
    {
        return Math.round(value * view.getResources().getDisplayMetrics().density);
    }

    private static void restoreAll()
    {
        try
        {
            synchronized (ORIGINAL_BACKGROUND)
            {
                for (Map.Entry<View, Drawable> entry : ORIGINAL_BACKGROUND.entrySet())
                {
                    try { entry.getKey().setBackground(entry.getValue()); }
                    catch (Throwable ignored) { }
                }
                ORIGINAL_BACKGROUND.clear();
            }
        }
        catch (Throwable t) { Logger.e(t); }
    }
}
