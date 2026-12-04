package io.github.electroheavenvn.zaloxposed.hooks.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;

import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;
import io.github.electroheavenvn.zaloxposed.utilities.Utils;

/**
 * Settings-hosted MOD tools panel.
 *
 * <p>The original design floated a draggable button over Zalo. Here the same
 * tools are exposed as a dialog opened from the ZaloXposed settings screen, so
 * nothing is attached to Zalo's windows. The Spam tab is intentionally not
 * included.</p>
 */
public final class ModToolsHook
{
    private ModToolsHook() { }

    private static final String MASTER_KEY = "khoa_du_nhat";
    private static final String KEY = "enable_mod_tools";

    private static String tr(String vi, String en) { return Utils.IsEnglish() ? en : vi; }

    public static boolean isEnabled()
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

    /** Opens the tools list from ZaloXposed settings. */
    public static void show(Context context)
    {
        try
        {
            String[] labels =
            {
                tr("Phông chữ", "Font"),
                tr("Vai trò giả", "Fake role"),
                tr("Thời gian tự xoá", "Message TTL"),
                tr("Ẩn đã xem / đang nhập", "Seen / typing"),
                tr("Bot", "Bot"),
                tr("Khởi động lại Zalo", "Restart Zalo")
            };
            new AlertDialog.Builder(context)
                .setTitle(tr("Công cụ MOD", "MOD tools"))
                .setItems(labels, (dialog, which) ->
                {
                    try
                    {
                        switch (which)
                        {
                            case 0 -> openPicker(context, ".ttf", ".otf");
                            case 1 -> Config.set(Config.KEY_ENABLE_FAKE_GROUP_ROLE,
                                !Boolean.TRUE.equals(Config.get(Config.KEY_ENABLE_FAKE_GROUP_ROLE, false)));
                            case 2 -> Config.set(Config.KEY_ENABLE_TTL_OVERRIDE,
                                !Boolean.TRUE.equals(Config.get(Config.KEY_ENABLE_TTL_OVERRIDE, false)));
                            case 3 ->
                            {
                                boolean seen = Boolean.TRUE.equals(Config.get(Config.KEY_BLOCK_SEND_SEEN, false));
                                Config.set(Config.KEY_BLOCK_SEND_SEEN, !seen);
                                Config.set(Config.KEY_ENABLE_SILENT_TYPING, !seen);
                            }
                            case 4 -> Config.set(Config.KEY_ENABLE_BOT_ENGINE,
                                !Boolean.TRUE.equals(Config.get(Config.KEY_ENABLE_BOT_ENGINE, false)));
                            case 5 -> Utils.RestartApp(context);
                        }
                    }
                    catch (Throwable t)
                    {
                        Logger.e(t);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
        }
        catch (Throwable t)
        {
            Logger.e("Cannot open MOD tools: " + t);
        }
    }

    private static void openPicker(Context context, String... mimeTypes)
    {
        try
        {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (context instanceof android.app.Activity activity)
                activity.startActivityForResult(intent, 3737);
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }
}
