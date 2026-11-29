package io.github.electroheavenvn.zaloxposed.utilities;

import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.ketch.Ketch;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.Locale;

/** Downloads the catalogue's fonts and emoji font, then activates them. */
public final class FontDownloadManager
{
    private FontDownloadManager() { }

    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static Ketch ketch;
    private static AlertDialog progressDialog;
    private static ProgressBar progressBar;
    private static TextView progressText;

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
                    Logger.e("WorkManager init failed: " + t);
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
        showProgress(context);
        try
        {
            File directory = CustomFont.getFontDir(context);
            int id = ketch(context).download(entry.url(context), directory.getAbsolutePath(),
                entry.fileName, "zx_font", "", new HashMap<>(), true);
            Logger.i("Font download queued: id=" + id + " url=" + entry.url(context));
            watch(context, new File(directory, entry.fileName), entry, emoji);
        }
        catch (Throwable t)
        {
            Logger.e("Ketch download unavailable, using direct download: " + t);
            downloadDirect(context, entry, emoji);
        }
    }

    /** Fallback for hosts where WorkManager/Ketch cannot initialise. */
    private static void downloadDirect(Context context, FontCatalog.Entry entry, boolean emoji)
    {
        new Thread(() ->
        {
            try
            {
                HttpURLConnection connection = (HttpURLConnection)new URL(entry.url(context)).openConnection();
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(30000);
                connection.setRequestProperty("User-Agent", "ZaloXposed");
                int response = connection.getResponseCode();
                if (response != HttpURLConnection.HTTP_OK)
                    throw new IOException("HTTP " + response);
                int total = connection.getContentLength();
                File directory = CustomFont.getFontDir(context);
                File temporary = new File(directory, entry.fileName + ".tmp");
                long downloaded = 0L;
                try (InputStream input = connection.getInputStream();
                     FileOutputStream output = new FileOutputStream(temporary, false))
                {
                    byte[] buffer = new byte[16384];
                    int count;
                    while ((count = input.read(buffer)) != -1)
                    {
                        output.write(buffer, 0, count);
                        downloaded += count;
                        if (total > 0)
                            updateProgress((int)(downloaded * 100 / total),
                                String.format(Locale.getDefault(), "%d%%", downloaded * 100 / total));
                        else
                            updateProgress(-1, String.valueOf(downloaded));
                    }
                }
                connection.disconnect();
                File target = new File(directory, entry.fileName);
                if (target.exists() && !target.delete())
                    throw new IOException("Cannot replace " + target.getName());
                if (!temporary.renameTo(target))
                    throw new IOException("Cannot rename " + temporary.getName());
                activate(context, target, entry, emoji);
            }
            catch (Throwable t)
            {
                Logger.e("Direct font download failed: " + t);
                dismissProgress();
                toast(context, S.tr("fontDownloadFailed"));
            }
        }, "zx-font-direct").start();
    }

    /** Watches the Ketch target file and reports progress from its size. */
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
                updateProgress(-1, String.valueOf(size));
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
            Logger.e("Ketch download timed out, using direct download: " + file.getAbsolutePath());
            downloadDirect(context, entry, emoji);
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
            dismissProgress();
            toast(context, S.tr(emoji ? "emojiDownloadDone" : "fontDownloadDone"));
        }
        catch (Throwable t)
        {
            Logger.e(t);
            dismissProgress();
            toast(context, S.tr("fontDownloadFailed"));
        }
    }

    private static void showProgress(Context context)
    {
        UI.post(() ->
        {
            try
            {
                if (progressDialog != null && progressDialog.isShowing())
                    progressDialog.dismiss();
                progressDialog = null;
                progressBar = null;
                progressText = null;
                int padding = Math.round(context.getResources().getDisplayMetrics().density * 20);
                LinearLayout layout = new LinearLayout(context);
                layout.setOrientation(LinearLayout.VERTICAL);
                layout.setPadding(padding, padding, padding, padding);
                progressBar = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
                progressBar.setIndeterminate(true);
                progressBar.setMax(100);
                progressBar.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                progressText = new TextView(context);
                progressText.setText("");
                layout.addView(progressBar);
                layout.addView(progressText);
                progressDialog = new AlertDialog.Builder(context)
                    .setTitle(S.tr("fontDownloadingTitle"))
                    .setView(layout)
                    .setCancelable(false)
                    .show();
            }
            catch (Throwable t)
            {
                Logger.e("Cannot show font progress dialog: " + t);
            }
        });
    }

    private static void updateProgress(int percent, String detail)
    {
        UI.post(() ->
        {
            try
            {
                if (progressBar == null)
                    return;
                if (percent >= 0)
                {
                    progressBar.setIndeterminate(false);
                    progressBar.setProgress(percent);
                }
                if (progressText != null)
                    progressText.setText(detail);
            }
            catch (Throwable ignored) { }
        });
    }

    private static void dismissProgress()
    {
        UI.post(() ->
        {
            try
            {
                if (progressDialog != null && progressDialog.isShowing())
                    progressDialog.dismiss();
            }
            catch (Throwable ignored) { }
            progressDialog = null;
            progressBar = null;
            progressText = null;
        });
    }

    private static void toast(Context context, String message)
    {
        UI.post(() ->
        {
            try
            {
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
            }
            catch (Throwable ignored) { }
        });
    }
}
