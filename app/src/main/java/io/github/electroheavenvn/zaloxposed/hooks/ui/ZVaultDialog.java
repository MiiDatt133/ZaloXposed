package io.github.electroheavenvn.zaloxposed.hooks.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

import io.github.electroheavenvn.zaloxposed.utilities.Logger;
import io.github.electroheavenvn.zaloxposed.utilities.Utils;
import io.github.electroheavenvn.zaloxposed.utilities.ZVaultLite;

/**
 * Small settings-hosted UI for {@link ZVaultLite}: add, view and delete local
 * encrypted notes. The dialog is only reachable from the ZaloXposed settings
 * menu, so no floating panel is introduced.
 */
public final class ZVaultDialog
{
    private ZVaultDialog() { }

    private static String tr(String vi, String en) { return Utils.IsEnglish() ? en : vi; }

    public static void show(Context context)
    {
        try
        {
            if (!ZVaultLite.enabled())
            {
                Toast.makeText(context, tr("Bật ZVault trước", "Enable ZVault first"),
                    Toast.LENGTH_SHORT).show();
                return;
            }
            List<String> keys = ZVaultLite.list();

            LinearLayout box = new LinearLayout(context);
            box.setOrientation(LinearLayout.VERTICAL);
            int pad = Math.round(16 * context.getResources().getDisplayMetrics().density);
            box.setPadding(pad, pad, pad, pad);

            TextView empty = new TextView(context);
            empty.setText(tr("Chưa có ghi chú nào.", "No notes yet."));
            if (keys.isEmpty())
                box.addView(empty);

            for (String key : keys)
            {
                Button row = new Button(context);
                row.setAllCaps(false);
                row.setText(key);
                row.setOnClickListener(v -> viewEntry(context, key));
                row.setOnLongClickListener(v ->
                {
                    ZVaultLite.remove(key);
                    Toast.makeText(context, tr("Đã xoá", "Deleted"), Toast.LENGTH_SHORT).show();
                    show(context);
                    return true;
                });
                box.addView(row);
            }

            ScrollView scroll = new ScrollView(context);
            scroll.addView(box);

            new AlertDialog.Builder(context)
                .setTitle(tr("Kho mã hoá cục bộ", "Local encrypted vault"))
                .setView(scroll)
                .setPositiveButton(tr("Thêm", "Add"), (d, w) -> addEntry(context))
                .setNeutralButton(tr("Xoá hết", "Clear all"), (d, w) ->
                {
                    ZVaultLite.clear();
                    show(context);
                })
                .setNegativeButton(tr("Đóng", "Close"), null)
                .show();
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    private static void addEntry(Context context)
    {
        try
        {
            LinearLayout box = new LinearLayout(context);
            box.setOrientation(LinearLayout.VERTICAL);
            int pad = Math.round(16 * context.getResources().getDisplayMetrics().density);
            box.setPadding(pad, pad, pad, pad);

            EditText name = new EditText(context);
            name.setHint(tr("Tên", "Name"));
            box.addView(name);

            EditText value = new EditText(context);
            value.setHint(tr("Nội dung", "Value"));
            value.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            box.addView(value);

            new AlertDialog.Builder(context)
                .setTitle(tr("Thêm ghi chú", "Add note"))
                .setView(box)
                .setPositiveButton(tr("Lưu", "Save"), (d, w) ->
                {
                    String key = name.getText().toString().trim();
                    String text = value.getText().toString();
                    if (key.isEmpty())
                        return;
                    ZVaultLite.put(key, text);
                    show(context);
                })
                .setNegativeButton(tr("Hủy", "Cancel"), null)
                .show();
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    private static void viewEntry(Context context, String key)
    {
        try
        {
            String value = ZVaultLite.get(key);
            new AlertDialog.Builder(context)
                .setTitle(key)
                .setMessage(value == null ? "" : value)
                .setPositiveButton(tr("Đóng", "Close"), null)
                .show();
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }
}
