package io.github.electroheavenvn.zaloxposed.hooks.ui;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;
import io.github.electroheavenvn.zaloxposed.utilities.Utils;

/**
 * Optional conversation-folder tab strip (at most 8 folders) with per-folder
 * colour, unread count, drag-and-drop reordering and horizontal swipe to change
 * folder. All settings are stored via Config.get/set with dynamic keys; no new
 * keys are declared in Config.java and the feature is off by default.
 */
public class ConversationFoldersHook extends BaseHook
{
    private static final String MASTER_KEY = "khoa_du_nhat";
    private static final String KEY_FOLDERS = "zx_folders_enabled";
    private static final String KEY_ACTIVE = "zx_folder_active";
    private static final String STRIP_TAG = "zx_folder_strip";
    private static final int MAX_FOLDERS = 8;

    private static final int[] PALETTE = {
        0xFF0068FF, 0xFF00B14F, 0xFFFF6B00, 0xFF9C27B0,
        0xFFE91E63, 0xFF009688, 0xFF795548, 0xFF607D8B
    };

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final List<HorizontalScrollView> ATTACHED = new ArrayList<>();

    @Override
    public void hook() throws Throwable
    {
        try
        {
            if (!enabled())
            {
                Logger.i("ConversationFoldersHook: disabled, skipped");
                return;
            }

            Config.addOnConfigChangedListener((key, oldValue, newValue) ->
            {
                try
                {
                    if ((MASTER_KEY.equals(key) || KEY_FOLDERS.equals(key)) && !enabled())
                        detachAll();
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
                        String name = activity.getClass().getName().toLowerCase(Locale.ROOT);
                        if (name.contains("main") || name.contains("home"))
                        {
                            View decor = activity.getWindow() != null
                                ? activity.getWindow().getDecorView() : null;
                            if (decor != null)
                                decor.post(() -> attach(activity, decor));
                        }
                    }
                }
                catch (Throwable t) { Logger.e(t); }
                return result;
            });
            Logger.i("ConversationFoldersHook installed");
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
            return Boolean.TRUE.equals(Config.get(KEY_FOLDERS, false));
        }
        catch (Throwable t) { Logger.e(t); return false; }
    }

    // ---------------------------------------------------------------- anchor

    private static void attach(Activity activity, View root)
    {
        if (!enabled() || root == null)
            return;
        if (root.findViewWithTag(STRIP_TAG) != null)
            return;

        LinearLayout strip = findTopStrip(root);
        if (strip == null || !(strip.getParent() instanceof LinearLayout parent))
        {
            Logger.i("ConversationFoldersHook: no top tab strip anchor, skipping");
            return;
        }

        try
        {
            HorizontalScrollView scroller = new HorizontalScrollView(activity);
            scroller.setTag(STRIP_TAG);
            scroller.setHorizontalScrollBarEnabled(false);
            scroller.setOverScrollMode(View.OVER_SCROLL_NEVER);

            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            scroller.addView(row, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));

            int density = Math.round(activity.getResources().getDisplayMetrics().density);
            for (int i = 0; i < MAX_FOLDERS; i++)
            {
                TextView chip = new TextView(activity);
                chip.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
                chip.setGravity(android.view.Gravity.CENTER);
                chip.setTextColor(Color.WHITE);
                chip.setTextSize(13f);
                chip.setPadding(density * 12, density * 6, density * 12, density * 6);
                chip.setMinWidth(density * 64);
                chip.setClickable(true);
                chip.setTag("zx_folder_chip");
                chip.setOnClickListener(v -> selectFolder(row.indexOfChild(chip)));
                chip.setOnLongClickListener(v ->
                {
                    int index = row.indexOfChild(chip);
                    if (index < 0)
                        return true;
                    int color = readInt(colorKey(index), PALETTE[index % PALETTE.length]);
                    int next = (indexOfColor(color) + 1) % PALETTE.length;
                    Config.set(colorKey(index), PALETTE[next]);
                    refresh(row);
                    return true;
                });
                chip.setOnTouchListener(new ChipDragListener(row));
                row.addView(chip);
            }
            scroller.setOnTouchListener(new SwipeListener(row));

            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, density * 40);
            int index = parent.indexOfChild(strip);
            parent.addView(scroller, Math.max(0, index), params);

            synchronized (ATTACHED) { ATTACHED.add(scroller); }
            refresh(row);
            Logger.i("ConversationFoldersHook: attached " + MAX_FOLDERS + " folder chips");
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    private static LinearLayout findTopStrip(View view)
    {
        if (!(view instanceof ViewGroup group))
            return null;
        int rootWidth = view.getWidth();
        int rootHeight = view.getHeight();
        if (rootWidth <= 0 || rootHeight <= 0)
            return null;
        float density = view.getResources().getDisplayMetrics().density;
        int maxHeight = Math.round(72 * density);
        for (int i = 0; i < group.getChildCount(); i++)
        {
            View child = group.getChildAt(i);
            if (child instanceof LinearLayout candidate
                && likelyStrip(candidate, view, rootWidth, rootHeight, maxHeight))
                return candidate;
            LinearLayout nested = findTopStrip(child);
            if (nested != null)
                return nested;
        }
        return null;
    }

    private static boolean likelyStrip(LinearLayout candidate, View root, int rootWidth,
                                       int rootHeight, int maxHeight)
    {
        if (candidate.getVisibility() != View.VISIBLE || STRIP_TAG.equals(candidate.getTag()))
            return false;
        int width = candidate.getWidth();
        int height = candidate.getHeight();
        if (width < rootWidth * 0.6f || height <= 0 || height > maxHeight)
            return false;
        int[] location = new int[2];
        int[] rootLocation = new int[2];
        candidate.getLocationInWindow(location);
        root.getLocationInWindow(rootLocation);
        return location[1] - rootLocation[1] < rootHeight * 0.3f;
    }

    // ------------------------------------------------------------- behaviour

    private static void refresh(LinearLayout row)
    {
        if (row == null)
            return;
        try
        {
            int active = readInt(KEY_ACTIVE, 0);
            for (int i = 0; i < row.getChildCount(); i++)
            {
                View child = row.getChildAt(i);
                if (!(child instanceof TextView chip))
                    continue;
                String name = readString(nameKey(i), Utils.IsEnglish()
                    ? "Folder " + (i + 1) : "Thư mục " + (i + 1));
                int unread = readInt(unreadKey(i), 0);
                chip.setText(unread > 0 ? name + " (" + unread + ")" : name);
                int color = readInt(colorKey(i), PALETTE[i % PALETTE.length]);
                chip.setBackground(background(color, active == i));
            }
        }
        catch (Throwable t) { Logger.e(t); }
    }

    private static GradientDrawable background(int color, boolean selected)
    {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setCornerRadius(12f * 1f);
        drawable.setColor(selected ? color : blendWithBackground(color));
        drawable.setStroke(2, selected ? Color.WHITE : color);
        return drawable;
    }

    private static int blendWithBackground(int color)
    {
        return Color.argb(64, Color.red(color), Color.green(color), Color.blue(color));
    }

    private static void selectFolder(int index)
    {
        if (index < 0 || index >= MAX_FOLDERS)
            return;
        Config.set(KEY_ACTIVE, index);
        for (HorizontalScrollView scroller : new ArrayList<>(ATTACHED))
        {
            if (scroller.getChildAt(0) instanceof LinearLayout row)
                refresh(row);
        }
    }

    private static int indexOfColor(int color)
    {
        for (int i = 0; i < PALETTE.length; i++)
            if (PALETTE[i] == color)
                return i;
        return 0;
    }

    private static String nameKey(int index) { return "zx_folder_name_" + index; }
    private static String colorKey(int index) { return "zx_folder_color_" + index; }
    private static String unreadKey(int index) { return "zx_folder_unread_" + index; }

    private static String readString(String key, String fallback)
    {
        try
        {
            Object value = Config.get(key, fallback);
            return value instanceof String text ? text : fallback;
        }
        catch (Throwable t) { Logger.e(t); return fallback; }
    }

    private static int readInt(String key, int fallback)
    {
        try
        {
            Object value = Config.get(key, fallback);
            return value instanceof Integer number ? number : fallback;
        }
        catch (Throwable t) { Logger.e(t); return fallback; }
    }

    private static void detachAll()
    {
        try
        {
            synchronized (ATTACHED)
            {
                for (HorizontalScrollView scroller : ATTACHED)
                {
                    try
                    {
                        if (scroller.getParent() instanceof ViewGroup parent)
                            parent.removeView(scroller);
                    }
                    catch (Throwable ignored) { }
                }
                ATTACHED.clear();
            }
        }
        catch (Throwable t) { Logger.e(t); }
    }

    // -------------------------------------------------------------- gestures

    private static final class ChipDragListener implements View.OnTouchListener
    {
        private final LinearLayout row;
        private final Runnable startDrag;
        private boolean dragging;
        private boolean moved;

        ChipDragListener(LinearLayout row)
        {
            this.row = row;
            this.startDrag = () -> dragging = true;
        }

        @Override
        public boolean onTouch(View view, MotionEvent event)
        {
            try
            {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN)
                {
                    dragging = false;
                    moved = false;
                    row.removeCallbacks(startDrag);
                    row.postDelayed(startDrag,
                        ViewConfiguration.get(view.getContext()).getLongPressTimeout());
                }
                else if (action == MotionEvent.ACTION_MOVE && dragging)
                {
                    int[] location = new int[2];
                    row.getLocationOnScreen(location);
                    int x = (int) event.getRawX() - location[0];
                    int y = (int) event.getRawY() - location[1];
                    for (int i = 0; i < row.getChildCount(); i++)
                    {
                        View sibling = row.getChildAt(i);
                        if (sibling == view || x < sibling.getLeft() || x > sibling.getRight()
                            || y < sibling.getTop() || y > sibling.getBottom())
                            continue;
                        int from = row.indexOfChild(view);
                        if (from < 0 || from == i)
                            continue;
                        swapFolderConfig(from, i);
                        row.removeView(view);
                        row.addView(view, i);
                        moved = true;
                        break;
                    }
                }
                else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)
                {
                    row.removeCallbacks(startDrag);
                    dragging = false;
                    if (moved)
                    {
                        refresh(row);
                        moved = false;
                    }
                }
            }
            catch (Throwable t) { Logger.e(t); }
            return false;
        }
    }

    private static void swapFolderConfig(int from, int to)
    {
        String fromName = readString(nameKey(from), "");
        int fromColor = readInt(colorKey(from), 0);
        int fromUnread = readInt(unreadKey(from), 0);
        String toName = readString(nameKey(to), "");
        int toColor = readInt(colorKey(to), 0);
        int toUnread = readInt(unreadKey(to), 0);
        Config.set(nameKey(from), toName);
        Config.set(colorKey(from), toColor);
        Config.set(unreadKey(from), toUnread);
        Config.set(nameKey(to), fromName);
        Config.set(colorKey(to), fromColor);
        Config.set(unreadKey(to), fromUnread);
    }

    private static final class SwipeListener implements View.OnTouchListener
    {
        private final LinearLayout row;
        private float startX;
        private float startY;

        SwipeListener(LinearLayout row) { this.row = row; }

        @Override
        public boolean onTouch(View view, MotionEvent event)
        {
            try
            {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN)
                {
                    startX = event.getX();
                    startY = event.getY();
                }
                else if (event.getActionMasked() == MotionEvent.ACTION_UP)
                {
                    float dx = event.getX() - startX;
                    float dy = event.getY() - startY;
                    float threshold = 60f * view.getResources().getDisplayMetrics().density;
                    if (Math.abs(dx) > threshold && Math.abs(dx) > Math.abs(dy) * 1.5f)
                    {
                        int active = readInt(KEY_ACTIVE, 0);
                        int next = dx < 0 ? active + 1 : active - 1;
                        selectFolder(Math.max(0, Math.min(MAX_FOLDERS - 1, next)));
                    }
                }
            }
            catch (Throwable t) { Logger.e(t); }
            return false;
        }
    }
}
