package io.github.electroheavenvn.zaloxposed.hooks.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;
import io.github.electroheavenvn.zaloxposed.utilities.Utils;

/**
 * "Thông Tin" / About screen for the Me tab, ported from the Van Chien {@code AboutInfoUI}
 * smali set at a framework level.
 *
 * <p>Opened from the ZaloXposed settings menu; shows a simple {@link AlertDialog} with
 * contact links and a cached changelog fetched from a JSON API with plain
 * {@link HttpURLConnection}. No new dependency, no Compose, no resource/DEX patching.
 * When any anchor or network step fails the hook does nothing (fail-open).</p>
 */
public class AboutChangelogHook extends BaseHook
{
    private static final String KEY = "enable_about_changelog";
    private static final String URL_KEY = "about_changelog_url";
    private static final String DEFAULT_URL = "https://raw.githubusercontent.com/soctrungkien/ZaloXposed/main/changelog.json";
    private static final String CACHE_TTL_KEY = "about_changelog_ttl_ms";
    private static final long DEFAULT_TTL_MS = 6L * 60L * 60L * 1000L;
    private static final String FACEBOOK_KEY = "about_facebook_url";
    private static final String TELEGRAM_KEY = "about_telegram_url";
    private static final String DEFAULT_FACEBOOK = "https://www.facebook.com/zaloxposed";
    private static final String DEFAULT_TELEGRAM = "https://t.me/zaloxposed";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    @Override
    public void hook() throws Throwable
    {
        // The About screen is opened from the ZaloXposed settings menu, so no
        // floating button or Activity hook is needed. Keeping the entry point
        // here means the settings item works even when the switch is off.
        Logger.i("About changelog available from settings");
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

    /** Public entry point so another hook / the settings menu can open the About screen. */
    public static void showAbout(final Activity activity)
    {
        try
        {
            String version = "ZaloXposed";
            try
            {
                version += " (" + io.github.electroheavenvn.zaloxposed.BuildConfig.MODULE_VERSION_CODE + ")";
            }
            catch (Throwable ignored) { }

            LinearLayout box = new LinearLayout(activity);
            box.setOrientation(LinearLayout.VERTICAL);
            int pad = Math.round(16 * activity.getResources().getDisplayMetrics().density);
            box.setPadding(pad, pad, pad, pad);

            TextView info = new TextView(activity);
            info.setText(version + "\n" + tr("Mã nguồn và hỗ trợ", "Source and support"));
            box.addView(info);

            addLinkButton(activity, box, tr("Trang Facebook", "Facebook page"),
                strConfig(FACEBOOK_KEY, DEFAULT_FACEBOOK));
            addLinkButton(activity, box, tr("Kênh Telegram", "Telegram channel"),
                strConfig(TELEGRAM_KEY, DEFAULT_TELEGRAM));

            new AlertDialog.Builder(activity)
                .setTitle(tr("Thông Tin ZaloXposed", "About ZaloXposed"))
                .setView(box)
                .setPositiveButton(tr("Nhật ký thay đổi", "Changelog"), (d, w) -> showChangelog(activity))
                .setNegativeButton(tr("Đóng", "Close"), null)
                .show();
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    private static void addLinkButton(final Activity activity, LinearLayout box, String label, String url)
    {
        try
        {
            if (TextUtils.isEmpty(url))
                return;
            Button b = new Button(activity);
            b.setText(label);
            b.setOnClickListener(v ->
            {
                try
                {
                    Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                    activity.startActivity(intent);
                }
                catch (Throwable t) { Logger.e(t); }
            });
            box.addView(b);
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    /** Shows cached changelog immediately, then refreshes it in the background. */
    public static void showChangelog(final Activity activity)
    {
        final String cached = readCache();
        showChangelogView(activity, cached);
        new Thread(() ->
        {
            try
            {
                String fresh = fetch();
                if (!TextUtils.isEmpty(fresh))
                {
                    writeCache(fresh);
                    MAIN.post(() -> showChangelogView(activity, fresh));
                }
            }
            catch (Throwable t)
            {
                Logger.e(t);
            }
        }, "ZaloXposedChangelog").start();
    }

    private static void showChangelogView(Activity activity, String json)
    {
        try
        {
            final String html = toHtml(json);
            AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle(tr("Nhật ký thay đổi", "Changelog"))
                .setPositiveButton(tr("Đóng", "Close"), null);
            try
            {
                WebView web = new WebView(activity);
                web.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null);
                builder.setView(web);
            }
            catch (Throwable webFailure)
            {
                ScrollView scroll = new ScrollView(activity);
                TextView text = new TextView(activity);
                text.setText(stripHtml(html));
                scroll.addView(text);
                builder.setView(scroll);
            }
            builder.show();
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    /** Parses the JSON with org.json (already on Android) into a minimal HTML page. */
    static String toHtml(String json)
    {
        StringBuilder html = new StringBuilder("<meta charset='utf-8'><body style='color:#222'>");
        try
        {
            if (TextUtils.isEmpty(json))
            {
                html.append(tr("<p>Chưa có dữ liệu nhật ký.</p>", "<p>No changelog data yet.</p>"));
                return html.append("</body>").toString();
            }
            JSONObject root = new JSONObject(json);
            String version = root.optString("version", "");
            if (!TextUtils.isEmpty(version))
                html.append("<h3>").append(escape(version)).append("</h3>");
            String text = root.optString("changelog_text", root.optString("changelog", ""));
            if (!TextUtils.isEmpty(text))
                html.append("<pre style='white-space:pre-wrap'>").append(escape(text)).append("</pre>");
            JSONArray entries = root.optJSONArray("entries");
            if (entries != null)
            {
                html.append("<ul>");
                for (int i = 0; i < entries.length(); i++)
                {
                    JSONObject entry = entries.optJSONObject(i);
                    if (entry == null)
                        continue;
                    html.append("<li><b>").append(escape(entry.optString("version", "")))
                        .append("</b>: ").append(escape(entry.optString("notes", entry.optString("text", ""))))
                        .append("</li>");
                }
                html.append("</ul>");
            }
        }
        catch (Throwable t)
        {
            Logger.e(t);
            html.append(tr("<p>Dữ liệu nhật ký không hợp lệ.</p>", "<p>Invalid changelog data.</p>"));
        }
        return html.append("</body>").toString();
    }

    private static String escape(String value)
    {
        return value == null ? "" : value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String stripHtml(String html)
    {
        return html.replaceAll("<[^>]+>", "").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&");
    }

    private static String fetch()
    {
        HttpURLConnection connection = null;
        try
        {
            String url = strConfig(URL_KEY, DEFAULT_URL);
            connection = (HttpURLConnection)new URL(url).openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(7000);
            connection.setReadTimeout(7000);
            connection.setUseCaches(false);
            connection.setRequestProperty("User-Agent", "ZaloXposed-Changelog/1.0");
            connection.setRequestProperty("Accept", "application/json");
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK)
                return null;
            StringBuilder sb = new StringBuilder();
            try (InputStream in = connection.getInputStream();
                 BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)))
            {
                String line;
                int count = 0;
                while ((line = reader.readLine()) != null && count++ < 2048)
                    sb.append(line).append('\n');
            }
            String body = sb.toString().trim();
            new JSONObject(body); // validate before caching
            return body;
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return null;
        }
        finally
        {
            if (connection != null)
            {
                try { connection.disconnect(); } catch (Throwable ignored) { }
            }
        }
    }

    private static File cacheFile()
    {
        return new File(Utils.GetZaloXposedDir(), "about/changelog.json");
    }

    private static String readCache()
    {
        try
        {
            File file = cacheFile();
            if (!file.exists() || System.currentTimeMillis() - file.lastModified() > cacheTtl())
                return null;
            try (BufferedReader reader = new BufferedReader(new FileReader(file)))
            {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null)
                    sb.append(line).append('\n');
                return sb.toString().trim();
            }
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return null;
        }
    }

    private static void writeCache(String body)
    {
        try
        {
            File file = cacheFile();
            File parent = file.getParentFile();
            if (parent != null && !parent.exists())
                parent.mkdirs();
            try (FileWriter fw = new FileWriter(file, false))
            {
                fw.write(body);
            }
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    private static long cacheTtl()
    {
        try
        {
            Object value = Config.get(CACHE_TTL_KEY, DEFAULT_TTL_MS);
            return value instanceof Number ? ((Number)value).longValue() : DEFAULT_TTL_MS;
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return DEFAULT_TTL_MS;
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
