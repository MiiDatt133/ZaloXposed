package io.github.electroheavenvn.zaloxposed.hooks.functional;

import android.app.Application;
import android.content.Context;
import android.os.Bundle;
import android.widget.Toast;

import java.io.File;
import java.lang.reflect.Method;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.BugLogStore;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;
import io.github.electroheavenvn.zaloxposed.utilities.S;
import io.github.electroheavenvn.zaloxposed.utilities.Utils;

/**
 * Runtime port of the Nezumi "Bug log" patch (the build-time registry itself is not portable).
 *
 * <p>Installs a {@link Thread.UncaughtExceptionHandler} that records crashes into
 * {@link BugLogStore}, starts a small ANR watchdog and can export everything to
 * {@code ZaloXposed/buglog/}. The previous handler is always called, so Zalo's own crash
 * behaviour is preserved. Everything is local, default OFF and fail-open.</p>
 */
public class BugLogHook extends BaseHook
{
    private static final String KEY = "enable_bug_log";

    private static final Object INSTALL_LOCK = new Object();
    private static volatile boolean installed;

    @Override
    public void hook() throws Throwable
    {
        if (!enabled())
        {
            Logger.i("Bug log disabled");
            return;
        }
        try
        {
            install();
            Method onCreate = Application.class.getDeclaredMethod("onCreate");
            doHook(onCreate, chain ->
            {
                Object result = chain.proceed();
                try { install(); } catch (Throwable t) { Logger.e(t); }
                return result;
            });
            Logger.i("Bug log hook enabled (export via BugLogHook.export())");
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    /** Both the master port switch and this feature's own switch must be on. */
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

    /** Idempotent; safe to call from several processes or after Zalo replaces its handler. */
    public static void install()
    {
        try
        {
            if (!enabled())
                return;
            synchronized (INSTALL_LOCK)
            {
                if (!installed)
                {
                    final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
                    Thread.setDefaultUncaughtExceptionHandler((thread, throwable) ->
                    {
                        try { BugLogStore.recordCrash(throwable, thread); }
                        catch (Throwable t) { Logger.e(t); }
                        if (previous != null)
                        {
                            try { previous.uncaughtException(thread, throwable); }
                            catch (Throwable t) { Logger.e(t); }
                        }
                    });
                    installed = true;
                }
                BugLogStore.startAnrWatchdog();
                BugLogStore.add("BugLogHook", "installed; lang=" + (Utils.IsEnglish() ? "EN" : "VI"));
            }
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    /** Let other hooks add a redacted breadcrumb without depending on the store directly. */
    public static void record(String tag, String message)
    {
        try
        {
            if (enabled())
                BugLogStore.add(tag, message);
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    /** Exports the log file; returns null when nothing could be written. */
    public static java.io.File export()
    {
        try
        {
            return BugLogStore.export();
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return null;
        }
    }

    /** Settings entry point: export and report the result to the user. */
    public static void showExport(Context context)
    {
        try
        {
            File file = export();
            String message = file == null
                ? S.tr("bugLogExportEmpty")
                : S.tr("bugLogExported", file.getAbsolutePath());
            Toast.makeText(context, message, Toast.LENGTH_LONG).show();
        }
        catch (Throwable t)
        {
            Logger.e(t);
            Toast.makeText(context, S.tr("bugLogExportEmpty"), Toast.LENGTH_SHORT).show();
        }
    }
}
