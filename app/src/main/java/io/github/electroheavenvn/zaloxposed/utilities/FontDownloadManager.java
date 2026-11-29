package io.github.electroheavenvn.zaloxposed.utilities;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import com.ketch.Ketch;

import java.io.File;
import java.lang.reflect.Method;
import java.util.HashMap;

/** Downloads the catalogue's fonts and emoji font with Ketch, then activates them. */
public final class FontDownloadManager
{
    private FontDownloadManager() { }

    private static Ketch ketch;

    private static synchronized Ketch ketch(Context context)
    {
        if (ketch == null)
        {
            Context application = context.getApplicationContext();
            // The module's WorkManagerInitializer provider is not registered in
            // the host process, so initialise WorkManager explicitly first.
            try
            {
                ClassLoader loader = FontDownloadManager.class.getClassLoader();
                Class<?> workManager = Class.forName("androidx.work.WorkManager", true, loader);
                Class<?> builderClass = Class.forName("androidx.work.Configuration$Builder", true, loader);
                Class<?> configuration = Class.forName("androidx.work.Configuration", true, loader);
                Object builder = builderClass.getDeclaredConstructor().newInstance();
                Object config = builderClass.getMethod("build").invoke(builder);
                Method initialize = workManager.getMethod("initialize", Context.class, configuration);
                initialize.invoke(null, application, config);
            }
            catch (Throwable t)
            {
                Throwable cause = t.getCause();
                if (cause instanceof IllegalStateException)
                    Logger.i("WorkManager already initialised");
                else
                    Logger.e("WorkManager init failed: " + t.getMessage());
            }
            ketch = Ketch.Companion.builder().build(application);
        }
        return ketch;
    }

    public static void downloadEmoji(Context context)
    {
        FontCatalog.Entry entry = FontCatalog.emoji(context);
        if (entry == null)
        {
            toast(context, S.tr("fontUnavailable"));
            return;
        }
        start(context, entry, true);
    }

    public static void downloadFont(Context context, FontCatalog.Entry entry)
    {
        if (entry == null)
        {
            toast(context, S.tr("fontUnavailable"));
            return;
        }
        start(context, entry, false);
    }

    private static void start(Context context, FontCatalog.Entry entry, boolean emoji)
    {
        try
        {
            File directory = CustomFont.getFontDir(context);
            int id = ketch(context).download(entry.url(context), directory.getAbsolutePath(),
                entry.fileName, "zx_font", "", new HashMap<>(), true);
            Logger.i("Font download queued: id=" + id + " url=" + entry.url(context));
            toast(context, S.tr(emoji ? "emojiDownloadStarted" : "fontDownloadStarted"));
            watch(context, new File(directory, entry.fileName), entry, emoji);
        }
        catch (Throwable t)
        {
            Logger.e("Font download failed: " + t.getMessage());
            toast(context, S.tr("fontDownloadFailed"));
        }
    }

    /**
     * Ketch's Flow API needs a coroutine scope, which the module does not own
     * inside Zalo's process. Watch the target file instead and activate it once
     * its size stops changing.
     */
    private static void watch(Context context, File file, FontCatalog.Entry entry, boolean emoji)
    {
        new Thread(() ->
        {
            long lastSize = -1L;
            int stable = 0;
            for (int i = 0; i < 900; i++)
            {
                try
                {
                    Thread.sleep(1000L);
                }
                catch (InterruptedException e)
                {
                    return;
                }
                if (!file.isFile())
                    continue;
                long size = file.length();
                if (size > 0L && size == lastSize)
                {
                    if (++stable >= 2)
                    {
                        activate(context, file, entry, emoji);
                        return;
                    }
                }
                else
                {
                    stable = 0;
                    lastSize = size;
                }
            }
            Logger.e("Font download timed out: " + file.getAbsolutePath());
            toast(context, S.tr("fontDownloadFailed"));
        }, "zx-font-download").start();
    }

    private static void activate(Context context, File file, FontCatalog.Entry entry, boolean emoji)
    {
        try
        {
            if (emoji)
            {
                Config.setEmojiFontPath(file.getAbsolutePath());
                Config.setEnableIosEmoji(true);
            }
            else
            {
                Config.setCustomFontPath(file.getAbsolutePath());
                Config.setCustomFontName(entry.name);
                Config.setCustomFontEnabled(true);
            }
            CustomFont.invalidate();
            toast(context, S.tr(emoji ? "emojiDownloadDone" : "fontDownloadDone"));
        }
        catch (Throwable t)
        {
            Logger.e(t);
            toast(context, S.tr("fontDownloadFailed"));
        }
    }

    private static void toast(Context context, String message)
    {
        new Handler(Looper.getMainLooper()).post(() ->
        {
            try
            {
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
            }
            catch (Throwable ignored) { }
        });
    }
}
