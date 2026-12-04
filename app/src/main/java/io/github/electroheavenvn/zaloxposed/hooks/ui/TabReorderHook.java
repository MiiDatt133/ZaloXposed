package io.github.electroheavenvn.zaloxposed.hooks.ui;

import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.DexKitCache;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;

/**
 * Drag-and-drop ordering of Zalo's main tab bar plus an optional "first tab on
 * startup" shortcut. Order is persisted in Config as comma separated labels;
 * a missing or ambiguous anchor leaves the original tab bar untouched.
 */
public class TabReorderHook extends BaseHook
{
    private static final String MASTER_KEY = "khoa_du_nhat";
    private static final String KEY_TAB_REORDER = "zx_tab_reorder";
    private static final String KEY_TAB_ORDER = "zx_tab_order";
    private static final String KEY_TAB_FIRST = "zx_tab_first";
    private static final String STRIP_TAG = "zx_tab_reorder_done";
    private static final String DRAG_TAG = "zx_tab_drag_done";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static boolean startupApplied = false;

    @Override
    public void hook() throws Throwable
    {
        try
        {
            if (!enabled())
            {
                Logger.i("TabReorderHook: disabled, skipped");
                return;
            }

            Class<?> mainTabView;
            try
            {
                mainTabView = Class.forName("com.zing.zalo.ui.maintab.MainTabView", false, classLoader);
            }
            catch (Throwable t) { Logger.e(t); return; }

            List<Method> methods = DexKitCache.GetMethods("TabReorder_MainTabView_OnCreateView", () ->
                bridge.findMethod(FindMethod.create().matcher(MethodMatcher.create()
                    .declaredClass(mainTabView)
                    .modifiers(Modifier.PUBLIC | Modifier.FINAL)
                    .returnType("android.view.View")
                    .paramCount(3)
                    .paramTypes("android.view.LayoutInflater", "android.view.ViewGroup",
                        "android.os.Bundle"))), classLoader);

            if (methods.isEmpty())
            {
                Logger.e("TabReorderHook: MainTabView.onCreateView not found");
                return;
            }

            for (Method method : methods)
            {
                doHook(method, chain ->
                {
                    Object result = chain.proceed();
                    try
                    {
                        if (result instanceof FrameLayout root && enabled())
                            attach(root, 0);
                    }
                    catch (Throwable t) { Logger.e(t); }
                    return result;
                });
            }
            Logger.i("TabReorderHook installed (" + methods.size() + " method(s))");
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
            return Boolean.TRUE.equals(Config.get(KEY_TAB_REORDER, false));
        }
        catch (Throwable t) { Logger.e(t); return false; }
    }

    // ---------------------------------------------------------------- strip

    private static void attach(final FrameLayout root, final int attempt)
    {
        if (!enabled() || root == null)
            return;
        if ((!root.isAttachedToWindow() || root.getWidth() <= 0) && attempt < 20)
        {
            MAIN.postDelayed(() -> attach(root, attempt + 1), 120);
            return;
        }

        ViewGroup strip = findBottomStrip(root);
        if (strip == null)
        {
            if (attempt < 25)
                MAIN.postDelayed(() -> attach(root, attempt + 1), 160);
            return;
        }
        if (STRIP_TAG.equals(strip.getTag()))
            return;
        strip.setTag(STRIP_TAG);

        applySavedOrder(strip);
        for (int i = 0; i < strip.getChildCount(); i++)
        {
            View child = strip.getChildAt(i);
            if (child != null && !DRAG_TAG.equals(child.getTag()))
            {
                child.setTag(DRAG_TAG);
                child.setOnTouchListener(new DragListener(strip));
            }
        }

        if (!startupApplied)
        {
            startupApplied = true;
            int first = 0;
            try
            {
                Object value = Config.get(KEY_TAB_FIRST, 0);
                if (value instanceof Integer index)
                    first = index;
            }
            catch (Throwable t) { Logger.e(t); }
            final int target = Math.max(0, Math.min(first, strip.getChildCount() - 1));
            MAIN.postDelayed(() ->
            {
                try
                {
                    if (strip.getChildCount() > target)
                    {
                        View view = strip.getChildAt(target);
                        try { view.callOnClick(); }
                        catch (Throwable ignored) { view.performClick(); }
                    }
                }
                catch (Throwable t) { Logger.e(t); }
            }, 400);
        }
        Logger.i("TabReorderHook: tab strip attached with " + strip.getChildCount() + " tabs");
    }

    private static ViewGroup findBottomStrip(ViewGroup root)
    {
        int rootWidth = root.getWidth();
        int rootHeight = root.getHeight();
        if (rootWidth <= 0 || rootHeight <= 0)
            return null;
        float density = root.getResources().getDisplayMetrics().density;
        int minHeight = Math.round(32 * density);
        int maxHeight = Math.round(110 * density);
        List<ViewGroup> candidates = new ArrayList<>();
        collect(root, root, rootWidth, rootHeight, minHeight, maxHeight, candidates);

        ViewGroup best = null;
        int bestScore = Integer.MIN_VALUE;
        for (ViewGroup candidate : candidates)
        {
            int score = 0;
            String className = candidate.getClass().getName().toLowerCase(Locale.ROOT);
            if (className.contains("tab") || className.contains("bottom"))
                score += 30;
            try
            {
                int id = candidate.getId();
                if (id != View.NO_ID)
                {
                    String resource = candidate.getResources().getResourceEntryName(id)
                        .toLowerCase(Locale.ROOT);
                    if (resource.contains("tab") || resource.contains("bottom"))
                        score += 30;
                }
            }
            catch (Throwable ignored) { }
            score += visibleChildren(candidate).size();
            if (score > bestScore)
            {
                bestScore = score;
                best = candidate;
            }
        }
        return best;
    }

    private static void collect(ViewGroup root, ViewGroup node, int rootWidth, int rootHeight,
                                int minHeight, int maxHeight, List<ViewGroup> out)
    {
        if (node == null || node.getVisibility() != View.VISIBLE)
            return;
        if (node != root && likelyStrip(node, root, rootWidth, rootHeight, minHeight, maxHeight))
            out.add(node);
        for (int i = 0; i < node.getChildCount(); i++)
        {
            View child = node.getChildAt(i);
            if (child instanceof ViewGroup group)
                collect(root, group, rootWidth, rootHeight, minHeight, maxHeight, out);
        }
    }

    private static boolean likelyStrip(ViewGroup view, ViewGroup root, int rootWidth, int rootHeight,
                                       int minHeight, int maxHeight)
    {
        int width = view.getWidth();
        int height = view.getHeight();
        if (width < rootWidth * 0.6f || height < minHeight || height > maxHeight)
            return false;
        int[] location = new int[2];
        int[] rootLocation = new int[2];
        view.getLocationInWindow(location);
        root.getLocationInWindow(rootLocation);
        if (location[1] - rootLocation[1] < rootHeight * 0.72f)
            return false;
        List<View> children = visibleChildren(view);
        if (children.size() < 3 || children.size() > 7)
            return false;
        int previous = Integer.MIN_VALUE;
        for (View child : children)
        {
            int center = child.getLeft() + child.getWidth() / 2;
            if (center <= previous)
                return false;
            previous = center;
        }
        return true;
    }

    private static List<View> visibleChildren(ViewGroup group)
    {
        List<View> result = new ArrayList<>();
        for (int i = 0; i < group.getChildCount(); i++)
        {
            View child = group.getChildAt(i);
            if (child != null && child.getVisibility() == View.VISIBLE && child.getWidth() > 0)
                result.add(child);
        }
        return result;
    }

    // --------------------------------------------------------------- reorder

    private static void applySavedOrder(ViewGroup strip)
    {
        try
        {
            Object value = Config.get(KEY_TAB_ORDER, "");
            if (!(value instanceof String saved) || saved.isEmpty())
                return;
            String[] labels = saved.split(",");
            List<View> original = visibleChildren(strip);
            List<View> remaining = new ArrayList<>(original);
            List<View> ordered = new ArrayList<>();
            for (String label : labels)
            {
                String trimmed = label.trim();
                if (trimmed.isEmpty())
                    continue;
                for (View candidate : new ArrayList<>(remaining))
                {
                    if (trimmed.equals(labelOf(candidate)))
                    {
                        ordered.add(candidate);
                        remaining.remove(candidate);
                        break;
                    }
                }
            }
            ordered.addAll(remaining);
            if (ordered.equals(original))
                return;
            strip.removeAllViews();
            for (View view : ordered)
                strip.addView(view);
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    private static void persistOrder(ViewGroup strip)
    {
        try
        {
            StringBuilder builder = new StringBuilder();
            for (View child : visibleChildren(strip))
            {
                if (builder.length() > 0)
                    builder.append(',');
                builder.append(labelOf(child));
            }
            Config.set(KEY_TAB_ORDER, builder.toString());
        }
        catch (Throwable t) { Logger.e(t); }
    }

    private static String labelOf(View view)
    {
        CharSequence description = view.getContentDescription();
        if (description != null && description.length() > 0)
            return description.toString().trim();
        TextView text = findTextView(view);
        return text != null && text.getText() != null ? text.getText().toString().trim() : "";
    }

    private static TextView findTextView(View view)
    {
        if (view instanceof TextView text && text.getText() != null
            && !text.getText().toString().matches("^[0-9+]+$"))
            return text;
        if (view instanceof ViewGroup group)
        {
            for (int i = 0; i < group.getChildCount(); i++)
            {
                TextView found = findTextView(group.getChildAt(i));
                if (found != null)
                    return found;
            }
        }
        return null;
    }

    private static final class DragListener implements View.OnTouchListener
    {
        private final ViewGroup strip;
        private final Runnable startDrag;
        private boolean dragging;
        private boolean moved;
        private int startX;
        private int startY;

        DragListener(ViewGroup strip)
        {
            this.strip = strip;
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
                    startX = (int) event.getX();
                    startY = (int) event.getY();
                    strip.removeCallbacks(startDrag);
                    strip.postDelayed(startDrag,
                        ViewConfiguration.get(view.getContext()).getLongPressTimeout());
                }
                else if (action == MotionEvent.ACTION_MOVE && dragging)
                {
                    int slop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
                    if (Math.abs(event.getX() - startX) < slop
                        && Math.abs(event.getY() - startY) < slop)
                        return false;
                    int[] stripLocation = new int[2];
                    strip.getLocationOnScreen(stripLocation);
                    int x = (int) event.getRawX() - stripLocation[0];
                    int y = (int) event.getRawY() - stripLocation[1];
                    for (View sibling : visibleChildren(strip))
                    {
                        if (sibling == view || x < sibling.getLeft() || x > sibling.getRight()
                            || y < sibling.getTop() || y > sibling.getBottom())
                            continue;
                        int from = strip.indexOfChild(view);
                        int to = strip.indexOfChild(sibling);
                        if (from < 0 || to < 0 || from == to)
                            continue;
                        strip.removeView(view);
                        strip.addView(view, to);
                        moved = true;
                        break;
                    }
                }
                else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)
                {
                    strip.removeCallbacks(startDrag);
                    dragging = false;
                    if (moved)
                    {
                        persistOrder(strip);
                        moved = false;
                    }
                }
            }
            catch (Throwable t) { Logger.e(t); }
            return false;
        }
    }
}
