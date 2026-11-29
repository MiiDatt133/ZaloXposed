package io.github.electroheavenvn.zaloxposed.hooks.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import io.github.electroheavenvn.zaloxposed.utilities.BackgroundUtils;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.ThemeColors;
import io.github.electroheavenvn.zaloxposed.utilities.Utils;

/** Polished picker for the module accent color (presets, Monet, custom hex). */
public final class AccentColorDialog
{
    private final Activity activity;
    private final boolean dark;
    private final int textColor;
    private final int secondary;
    private final int accent;
    private final int background;
    private final int card;
    private Dialog dialog;

    private AccentColorDialog(Activity activity)
    {
        this.activity = activity;
        // Neutral palette: system surface/text attrs are tinted by Monet (purple cast),
        // so only use them to detect light/dark and pick our own colors.
        this.dark = isDarkSurface();
        this.textColor = dark ? 0xFFF4F4F6 : 0xFF1B1B1F;
        this.secondary = dark ? 0xFF9C9CA5 : 0xFF6E6E76;
        this.background = dark ? 0xFF1E1E22 : 0xFFFFFFFF;
        this.card = dark ? 0xFF2A2A30 : 0xFFF2F2F5;
        this.accent = ThemeColors.getAccent(activity);
    }

    public static void show(Context context)
    {
        Activity activity = BackgroundUtils.findActivity(context);
        if (activity != null)
            new AccentColorDialog(activity).showDialog();
    }

    private void showDialog()
    {
        boolean english = Utils.IsEnglish();
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(rounded(background, dp(24), withAlpha(textColor, 0x12)));
        root.setClipToOutline(true);

        // Header
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), dp(18), dp(12), dp(8));
        TextView title = new TextView(activity);
        title.setText(english ? "Accent color" : "Màu nhấn");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setTextColor(textColor);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(title);
        TextView close = new TextView(activity);
        close.setText("✕");
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        close.setTextColor(secondary);
        close.setGravity(Gravity.CENTER);
        close.setPadding(dp(8), dp(4), dp(8), dp(4));
        close.setOnClickListener(v -> dismiss());
        header.addView(close, new LinearLayout.LayoutParams(dp(36), dp(36)));
        root.addView(header);

        // Current color preview
        LinearLayout preview = new LinearLayout(activity);
        preview.setOrientation(LinearLayout.HORIZONTAL);
        preview.setGravity(Gravity.CENTER_VERTICAL);
        preview.setPadding(dp(20), dp(8), dp(20), dp(16));
        ImageView circle = new ImageView(activity);
        circle.setImageDrawable(roundColor(accent, dp(56)));
        preview.addView(circle, new LinearLayout.LayoutParams(dp(56), dp(56)));
        LinearLayout info = new LinearLayout(activity);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        infoParams.setMargins(dp(14), 0, 0, 0);
        info.setLayoutParams(infoParams);
        TextView label = new TextView(activity);
        label.setText(ThemeColors.currentLabel(activity));
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        label.setTextColor(textColor);
        info.addView(label);
        TextView hint = new TextView(activity);
        hint.setText(english ? "Tap a color to apply" : "Chạm vào màu để áp dụng");
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        hint.setTextColor(secondary);
        info.addView(hint);
        preview.addView(info);
        root.addView(preview);

        root.addView(divider());

        // Swatch grid
        GridView grid = new GridView(activity);
        grid.setNumColumns(4);
        grid.setVerticalSpacing(dp(10));
        grid.setHorizontalSpacing(dp(8));
        grid.setPadding(dp(14), dp(12), dp(14), dp(8));
        grid.setSelector(android.R.color.transparent);
        grid.setAdapter(new ColorAdapter());
        root.addView(grid, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(300)));

        root.addView(divider());

        // Footer
        LinearLayout footer = new LinearLayout(activity);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setPadding(dp(20), dp(12), dp(16), dp(16));
        TextView note = new TextView(activity);
        note.setText(english ? "Restart Zalo to apply" : "Khởi động lại Zalo để áp dụng");
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        note.setTextColor(secondary);
        note.setLayoutParams(new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        footer.addView(note);
        TextView custom = new TextView(activity);
        custom.setText(english ? "Custom hex…" : "Màu tuỳ chỉnh…");
        custom.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        custom.setTypeface(Typeface.DEFAULT_BOLD);
        custom.setTextColor(accent);
        custom.setPadding(dp(10), dp(8), dp(10), dp(8));
        custom.setOnClickListener(v -> askCustom());
        footer.addView(custom);
        root.addView(footer);

        dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(root);
        dialog.setCanceledOnTouchOutside(true);
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null)
        {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            int width = (int)(activity.getResources().getDisplayMetrics().widthPixels * 0.9f);
            window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private View divider()
    {
        View view = new View(activity);
        view.setBackgroundColor(withAlpha(textColor, 0x12));
        view.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        return view;
    }

    private final class ColorAdapter extends BaseAdapter
    {
        @Override
        public int getCount()
        {
            return ThemeColors.VALUES.length - 1; // custom lives in the footer
        }

        @Override
        public Object getItem(int position)
        {
            return ThemeColors.VALUES[position];
        }

        @Override
        public long getItemId(int position)
        {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent)
        {
            LinearLayout cell = new LinearLayout(activity);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setBackground(rounded(card, dp(14), 0));
            cell.setPadding(dp(4), dp(10), dp(4), dp(10));

            String value = ThemeColors.VALUES[position];
            boolean monet = ThemeColors.MONET.equalsIgnoreCase(value);
            int color = monet ? ThemeColors.getMonetAccent(activity)
                : ThemeColors.parse(value, 0xFF0068FF);
            if (color == 0)
                color = 0xFF0068FF;

            FrameLayout swatch = new FrameLayout(activity);
            ImageView circle = new ImageView(activity);
            circle.setImageDrawable(roundColor(color, dp(40)));
            swatch.addView(circle, new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER));
            if (value.equalsIgnoreCase(Config.getAccentColor()))
            {
                TextView check = new TextView(activity);
                check.setText("✓");
                check.setTextColor(isLight(color) ? 0xFF111111 : Color.WHITE);
                check.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
                check.setGravity(Gravity.CENTER);
                swatch.addView(check, new FrameLayout.LayoutParams(
                    dp(40), dp(40), Gravity.CENTER));
            }
            LinearLayout.LayoutParams swatchParams = new LinearLayout.LayoutParams(
                dp(44), dp(44));
            swatchParams.setMargins(0, 0, 0, dp(6));
            cell.addView(swatch, swatchParams);

            TextView name = new TextView(activity);
            name.setText(ThemeColors.NAMES[position]);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            name.setTextColor(textColor);
            name.setGravity(Gravity.CENTER);
            cell.addView(name);

            cell.setOnClickListener(v ->
            {
                Config.setAccentColor(value);
                Toast.makeText(activity,
                    Utils.IsEnglish() ? "Accent color saved" : "Đã lưu màu nhấn",
                    Toast.LENGTH_SHORT).show();
                dismiss();
            });
            return cell;
        }
    }

    private void askCustom()
    {
        boolean english = Utils.IsEnglish();
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(12));
        box.setBackground(rounded(background, dp(24), withAlpha(textColor, 0x12)));

        TextView title = new TextView(activity);
        title.setText(english ? "Custom hex color" : "Màu hex tuỳ chỉnh");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setTextColor(textColor);
        box.addView(title);

        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.setMargins(0, dp(16), 0, dp(8));
        box.addView(row, rowParams);

        final ImageView swatch = new ImageView(activity);
        row.addView(swatch, new LinearLayout.LayoutParams(dp(40), dp(40)));

        final EditText input = new EditText(activity);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setHint("#6750A4");
        input.setHintTextColor(withAlpha(secondary, 0xAA));
        input.setTextColor(textColor);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        input.setBackground(rounded(card, dp(12), 0));
        input.setPadding(dp(14), dp(10), dp(14), dp(10));
        String current = Config.getAccentColor();
        input.setText(current.startsWith("#") ? current : "");
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        inputParams.setMargins(dp(12), 0, 0, 0);
        row.addView(input, inputParams);

        Runnable updatePreview = () ->
        {
            int parsed = ThemeColors.parse(normalizeHex(input.getText().toString()), 0);
            swatch.setImageDrawable(roundColor(parsed != 0 ? parsed : card, dp(40)));
        };
        updatePreview.run();
        input.addTextChangedListener(new TextWatcher()
        {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) { }
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) { }
            @Override public void afterTextChanged(Editable s) { updatePreview.run(); }
        });

        LinearLayout buttons = new LinearLayout(activity);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        box.addView(buttons, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final Dialog customDialog = new Dialog(activity);

        TextView cancel = new TextView(activity);
        cancel.setText(english ? "Cancel" : "Hủy");
        cancel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        cancel.setTextColor(secondary);
        cancel.setPadding(dp(14), dp(10), dp(14), dp(10));
        cancel.setOnClickListener(v -> customDialog.dismiss());
        buttons.addView(cancel);

        TextView save = new TextView(activity);
        save.setText(english ? "Save" : "Lưu");
        save.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        save.setTypeface(Typeface.DEFAULT_BOLD);
        save.setTextColor(accent);
        save.setPadding(dp(14), dp(10), dp(14), dp(10));
        save.setOnClickListener(v ->
        {
            String value = normalizeHex(input.getText().toString());
            if (ThemeColors.parse(value, 0) == 0 && !"#000000".equalsIgnoreCase(value))
            {
                Toast.makeText(activity,
                    english ? "Invalid color" : "Màu không hợp lệ",
                    Toast.LENGTH_SHORT).show();
                return;
            }
            Config.setAccentColor(value.toUpperCase());
            Toast.makeText(activity,
                english ? "Accent color saved" : "Đã lưu màu nhấn",
                Toast.LENGTH_SHORT).show();
            customDialog.dismiss();
            dismiss();
        });
        buttons.addView(save);

        customDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        customDialog.setContentView(box);
        customDialog.setCanceledOnTouchOutside(true);
        customDialog.show();
        Window window = customDialog.getWindow();
        if (window != null)
        {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            int width = (int)(activity.getResources().getDisplayMetrics().widthPixels * 0.88f);
            window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }

    private static String normalizeHex(String raw)
    {
        String value = raw.trim();
        return value.startsWith("#") ? value : "#" + value;
    }

    private void dismiss()
    {
        if (dialog != null)
        {
            try
            {
                dialog.dismiss();
            }
            catch (Throwable ignored) { }
            dialog = null;
        }
    }

    private int resolve(int attribute, int fallback)
    {
        try
        {
            TypedValue value = new TypedValue();
            if (activity.getTheme().resolveAttribute(attribute, value, true))
            {
                if (value.resourceId != 0)
                    return activity.getResources().getColor(value.resourceId);
                return value.data;
            }
        }
        catch (Throwable ignored) { }
        return fallback;
    }

    private boolean isDarkSurface()
    {
        int bg = resolve(android.R.attr.colorBackgroundFloating, 0);
        if (bg != 0)
            return luma(bg) < 0.5f;
        return (activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
    }

    private static float luma(int color)
    {
        return (0.299f * Color.red(color) + 0.587f * Color.green(color) + 0.114f * Color.blue(color)) / 255f;
    }

    private static boolean isLight(int color)
    {
        return luma(color) > 0.7f;
    }

    private GradientDrawable rounded(int color, int radius, int stroke)
    {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        if (stroke != 0)
            drawable.setStroke(1, stroke);
        return drawable;
    }

    private GradientDrawable roundColor(int color, int size)
    {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.OVAL);
        drawable.setColor(color);
        drawable.setStroke(Math.max(1, dp(1)), withAlpha(textColor, 0x26));
        return drawable;
    }

    private static int withAlpha(int color, int alpha)
    {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    private int dp(int value)
    {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
