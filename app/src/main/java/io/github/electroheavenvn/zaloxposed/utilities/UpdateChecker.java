package io.github.electroheavenvn.zaloxposed.utilities;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import io.github.electroheavenvn.zaloxposed.BuildConfig;

/** Checks the project's GitHub releases for both the stable and nightly channel. */
public final class UpdateChecker
{
    private UpdateChecker() { }

    private static final String RELEASES =
        "https://api.github.com/repos/soctrungkien/ZaloXposed/releases";

    private static final class Release
    {
        final String tag;
        final String name;
        final String url;

        Release(String tag, String name, String url)
        {
            this.tag = tag;
            this.name = name;
            this.url = url;
        }
    }

    public static void check(Context context)
    {
        new Thread(() ->
        {
            Release latest = fetch(RELEASES + "/latest");
            Release nightly = fetch(RELEASES + "/tags/nightly");
            new Handler(Looper.getMainLooper()).post(() -> show(context, latest, nightly));
        }, "zx-update-check").start();
    }

    private static Release fetch(String endpoint)
    {
        HttpURLConnection connection = null;
        try
        {
            connection = (HttpURLConnection)new URL(endpoint).openConnection();
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(15000);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("User-Agent", "ZaloXposed");
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK)
                return null;
            InputStream input = connection.getInputStream();
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) != -1)
                output.write(buffer, 0, count);
            input.close();
            JSONObject json = new JSONObject(new String(output.toByteArray(), StandardCharsets.UTF_8));
            String tag = json.optString("tag_name", "");
            if (tag.isEmpty())
                return null;
            return new Release(tag, json.optString("name", tag), json.optString("html_url", ""));
        }
        catch (Throwable t)
        {
            Logger.e("Update check failed for " + endpoint + ": " + t.getMessage());
            return null;
        }
        finally
        {
            if (connection != null)
                connection.disconnect();
        }
    }

    private static void show(Context context, Release latest, Release nightly)
    {
        try
        {
            if (latest == null && nightly == null)
            {
                Toast.makeText(context, S.tr("updateCheckFailed"), Toast.LENGTH_SHORT).show();
                return;
            }
            StringBuilder message = new StringBuilder();
            message.append(S.tr("updateCurrent")).append(": ").append(BuildConfig.VERSION_NAME).append('\n');
            message.append(S.tr("updateRelease")).append(": ")
                .append(latest == null ? S.tr("optionUnavailable") : latest.tag).append('\n');
            message.append(S.tr("updateNightly")).append(": ")
                .append(nightly == null ? S.tr("optionUnavailable") : nightly.tag);

            AlertDialog.Builder builder = new AlertDialog.Builder(context)
                .setTitle(S.tr("updateCheckTitle"))
                .setMessage(message.toString());
            if (latest != null && !latest.url.isEmpty())
                builder.setNeutralButton(S.tr("updateRelease"), (dialog, which) -> open(context, latest.url));
            if (nightly != null && !nightly.url.isEmpty())
                builder.setPositiveButton(S.tr("updateNightly"), (dialog, which) -> open(context, nightly.url));
            builder.setNegativeButton(android.R.string.cancel, null).show();
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    private static void open(Context context, String url)
    {
        try
        {
            context.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }
}
