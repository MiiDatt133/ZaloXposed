package io.github.electroheavenvn.zaloxposed.hooks.ui;

import android.app.Activity;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Drawable;
import android.graphics.ImageDecoder;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;

import java.io.File;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.WeakHashMap;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;

/**
 * Optional custom avatar (static image or GIF) on the messages header, in chat
 * rows and in the conversation list. The avatar file path is read from Config;
 * when unset a bundled-style default under noBackupFilesDir is used. Anchors
 * are found by class name / resource id, and every step fails open.
 */
public class CustomAvatarHook extends BaseHook
{
    private static final String MASTER_KEY = "khoa_du_nhat";
    private static final String KEY_CUSTOM_AVATAR = "zx_custom_avatar";
    private static final String KEY_CUSTOM_AVATAR_PATH = "zx_custom_avatar_path";
    private static final String TAG = "zx_custom_avatar_done";
    private static final String DEFAULT_FILE = "zx-avatar.gif";
    private static final int MAX_OVERLAYS = 40;

    private static final WeakHashMap<View, Object> ORIGINALS = new WeakHashMap<>();

    @Override
    public void hook() throws Throwable
    {
        try
        {
            if (!enabled())
            {
                Logger.i("CustomAvatarHook: disabled, skipped");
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
                        View decor = activity.getWindow() != null
                            ? activity.getWindow().getDecorView() : null;
                        if (decor != null)
                        {
                            final int[] applied = { 0 };
                            decor.post(() -> scan(decor, applied, 0));
                        }
                    }
                }
                catch (Throwable t) { Logger.e(t); }
                return result;
            });
            Logger.i("CustomAvatarHook installed");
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
            return Boolean.TRUE.equals(Config.get(KEY_CUSTOM_AVATAR, false));
        }
        catch (Throwable t) { Logger.e(t); return false; }
    }

    // ----------------------------------------------------------------- scan

    private static void scan(View view, int[] applied, int depth)
    {
        if (view == null || depth > 8 || applied[0] >= MAX_OVERLAYS)
            return;
        try
        {
            if (isAvatarView(view) && !TAG.equals(view.getTag()))
            {
                if (applyAvatar(view))
                    applied[0]++;
            }
        }
        catch (Throwable t) { Logger.e(t); }
        if (view instanceof ViewGroup group)
        {
            for (int i = 0; i < group.getChildCount(); i++)
                scan(group.getChildAt(i), applied, depth + 1);
        }
    }

    private static boolean isAvatarView(View view)
    {
        String className = view.getClass().getName().toLowerCase(java.util.Locale.ROOT);
        if (className.contains("avatar"))
            return true;
        if (!(view instanceof ImageView))
            return false;
        try
        {
            int id = view.getId();
            if (id == View.NO_ID)
                return false;
            String name = view.getResources().getResourceEntryName(id).toLowerCase(java.util.Locale.ROOT);
            return name.contains("avatar") || name.contains("avt");
        }
        catch (Throwable ignored) { return false; }
    }

    private static boolean applyAvatar(View anchor)
    {
        Drawable drawable = loadAvatar(anchor.getContext());
        if (drawable == null)
            return false;

        if (anchor instanceof ImageView image)
        {
            ORIGINALS.put(anchor, image.getDrawable());
            image.setImageDrawable(drawable);
            anchor.setTag(TAG);
            return true;
        }

        // Only overlay inside layout types where a sibling keeps the same bounds.
        if (!(anchor.getParent() instanceof ViewGroup parent)
            || parent instanceof LinearLayout
            || anchor.getWidth() <= 0 || anchor.getHeight() <= 0)
            return false;

        ImageView overlay = new ImageView(anchor.getContext());
        overlay.setTag(TAG + "_overlay");
        overlay.setClickable(false);
        overlay.setScaleType(ImageView.ScaleType.CENTER_CROP);
        overlay.setImageDrawable(drawable);
        ViewGroup.LayoutParams source = anchor.getLayoutParams();
        ViewGroup.LayoutParams params = source != null
            ? new ViewGroup.LayoutParams(source.width, source.height)
            : new ViewGroup.LayoutParams(anchor.getWidth(), anchor.getHeight());
        int index = parent.indexOfChild(anchor);
        parent.addView(overlay, Math.min(index + 1, parent.getChildCount()), params);
        ORIGINALS.put(anchor, overlay);
        anchor.setTag(TAG);
        return true;
    }

    // ----------------------------------------------------------------- avatar

    private static Drawable loadAvatar(android.content.Context context)
    {
        String path = "";
        try
        {
            Object value = Config.get(KEY_CUSTOM_AVATAR_PATH, "");
            if (value instanceof String text)
                path = text;
        }
        catch (Throwable t) { Logger.e(t); }

        try
        {
            File file = path != null && !path.isEmpty()
                ? new File(path)
                : new File(context.getNoBackupFilesDir(), DEFAULT_FILE);
            if (!file.exists())
            {
                File fallback = new File(context.getNoBackupFilesDir(), "zx-avatar.png");
                if (fallback.exists())
                    file = fallback;
            }
            if (!file.exists())
                return null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
            {
                Drawable drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(file));
                if (drawable instanceof Animatable animatable)
                    animatable.start();
                return drawable;
            }
            return Drawable.createFromPath(file.getAbsolutePath());
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return null;
        }
    }

    private static void restoreAll()
    {
        try
        {
            synchronized (ORIGINALS)
            {
                for (Map.Entry<View, Object> entry : ORIGINALS.entrySet())
                {
                    try
                    {
                        if (entry.getValue() instanceof Drawable drawable
                            && entry.getKey() instanceof ImageView image)
                            image.setImageDrawable(drawable);
                        else if (entry.getValue() instanceof View overlay
                            && overlay.getParent() instanceof ViewGroup parent)
                            parent.removeView(overlay);
                    }
                    catch (Throwable ignored) { }
                }
                ORIGINALS.clear();
            }
        }
        catch (Throwable t) { Logger.e(t); }
    }
}
