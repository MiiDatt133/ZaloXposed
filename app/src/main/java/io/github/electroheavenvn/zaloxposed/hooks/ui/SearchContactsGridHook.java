package io.github.electroheavenvn.zaloxposed.hooks.ui;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.WeakHashMap;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;

/**
 * Shows the recent-contact results of Zalo's search screen as a 5x2 grid with
 * at most 10 tiles. LayoutManager / adapter are found by reflection against the
 * host class loader, so no new AndroidX dependency is introduced.
 */
public class SearchContactsGridHook extends BaseHook
{
    private static final String MASTER_KEY = "khoa_du_nhat";
    private static final String KEY_SEARCH_GRID = "zx_search_contacts_grid";
    private static final int COLUMNS = 5;
    private static final int MAX_CONTACTS = COLUMNS * 2;

    private static final WeakHashMap<Object, Boolean> GRID_ADAPTERS = new WeakHashMap<>();
    private static final Set<Method> HOOKED_METHODS = new HashSet<>();

    @Override
    public void hook() throws Throwable
    {
        try
        {
            if (!enabled())
            {
                Logger.i("SearchContactsGridHook: disabled, skipped");
                return;
            }

            Method onStart = Activity.class.getDeclaredMethod("onStart");
            doHook(onStart, chain ->
            {
                Object result = chain.proceed();
                try
                {
                    if (enabled() && chain.getThisObject() instanceof Activity activity)
                    {
                        String name = activity.getClass().getName().toLowerCase(Locale.ROOT);
                        if (name.contains("search"))
                        {
                            View decor = activity.getWindow() != null
                                ? activity.getWindow().getDecorView() : null;
                            if (decor != null)
                                decor.post(() -> scan(activity, decor));
                        }
                    }
                }
                catch (Throwable t) { Logger.e(t); }
                return result;
            });
            Logger.i("SearchContactsGridHook installed");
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
            return Boolean.TRUE.equals(Config.get(KEY_SEARCH_GRID, false));
        }
        catch (Throwable t) { Logger.e(t); return false; }
    }

    // --------------------------------------------------------------- scanning

    private void scan(Activity activity, View root)
    {
        try
        {
            Class<?> recyclerClass = Class.forName(
                "androidx.recyclerview.widget.RecyclerView", false, activity.getClassLoader());
            scanForRecyclers(activity, root, recyclerClass, 0);
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    private void scanForRecyclers(Activity activity, View view, Class<?> recyclerClass, int depth)
    {
        if (view == null || depth > 8)
            return;
        if (recyclerClass.isInstance(view))
        {
            try { installGrid(activity, view); }
            catch (Throwable t) { Logger.e(t); }
        }
        if (view instanceof ViewGroup group)
        {
            for (int i = 0; i < group.getChildCount(); i++)
                scanForRecyclers(activity, group.getChildAt(i), recyclerClass, depth + 1);
        }
    }

    private void installGrid(Activity activity, View recycler)
    {
        try
        {
        Method getAdapter = findMethod(recycler.getClass(), "getAdapter", 0);
        if (getAdapter == null)
            return;
        Object adapter = getAdapter.invoke(recycler);
        if (adapter == null || GRID_ADAPTERS.containsKey(adapter))
            return;

        ClassLoader loader = activity.getClassLoader();
        Class<?> gridType = Class.forName("androidx.recyclerview.widget.GridLayoutManager", false, loader);
        Object grid = gridType.getConstructor(int.class, int.class).newInstance(COLUMNS, 1);
        Class<?> managerType = Class.forName("androidx.recyclerview.widget.k", false, loader);
        Method setLayoutManager = findMethod(recycler.getClass(), "setLayoutManager", 1);
        if (setLayoutManager == null)
            return;
        setLayoutManager.invoke(recycler, grid);
        recycler.setNestedScrollingEnabled(false);
        recycler.setOverScrollMode(View.OVER_SCROLL_NEVER);

        GRID_ADAPTERS.put(adapter, Boolean.TRUE);
        hookAdapter(adapter);
        }
        catch (Throwable t) { Logger.e("Search contacts grid: " + t); }
    }

    // --------------------------------------------------------- adapter hooks

    private void hookAdapter(Object adapter)
    {
        try
        {
            Method getItemCount = findMethod(adapter.getClass(), "getItemCount", 0);
            if (getItemCount != null && HOOKED_METHODS.add(getItemCount))
            {
                doHook(getItemCount, chain ->
                {
                    Object result = chain.proceed();
                    try
                    {
                        if (enabled() && GRID_ADAPTERS.containsKey(chain.getThisObject())
                            && result instanceof Number number)
                            return Math.min(number.intValue(), MAX_CONTACTS);
                    }
                    catch (Throwable t) { Logger.e(t); }
                    return result;
                });
            }

            for (Method method : adapter.getClass().getMethods())
            {
                if (!"onBindViewHolder".equals(method.getName()) || method.getParameterCount() != 2)
                    continue;
                if (!HOOKED_METHODS.add(method))
                    continue;
                doHook(method, chain ->
                {
                    Object result = chain.proceed();
                    try
                    {
                        if (enabled() && GRID_ADAPTERS.containsKey(chain.getThisObject()))
                        {
                            Object holder = chain.getArg(0);
                            View itemView = itemViewOf(holder);
                            if (itemView != null)
                            {
                                fitTile(itemView);
                                itemView.post(() -> fitTile(itemView));
                            }
                        }
                    }
                    catch (Throwable t) { Logger.e(t); }
                    return result;
                });
                break;
            }
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    private static View itemViewOf(Object holder)
    {
        if (holder == null)
            return null;
        try
        {
            for (Class<?> current = holder.getClass(); current != null && current != Object.class;
                 current = current.getSuperclass())
            {
                try
                {
                    Field field = current.getDeclaredField("itemView");
                    field.setAccessible(true);
                    Object value = field.get(holder);
                    return value instanceof View view ? view : null;
                }
                catch (Throwable ignored) { }
            }
        }
        catch (Throwable ignored) { }
        return null;
    }

    private static void fitTile(View tile)
    {
        if (tile == null)
            return;
        try
        {
            float density = tile.getResources().getDisplayMetrics().density;
            ViewGroup.LayoutParams cell = tile.getLayoutParams();
            if (cell != null)
            {
                cell.width = ViewGroup.LayoutParams.MATCH_PARENT;
                cell.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                tile.setMinimumHeight(Math.max(tile.getMinimumHeight(), Math.round(82 * density)));
                tile.setLayoutParams(cell);
            }
            View avatar = findByIdName(tile, "avatarImg");
            if (avatar != null && avatar.getLayoutParams() != null)
            {
                ViewGroup.LayoutParams bounds = avatar.getLayoutParams();
                bounds.width = bounds.height = Math.round(42 * density);
                avatar.setLayoutParams(bounds);
            }
            View label = findByIdName(tile, "nameTxt");
            if (label instanceof TextView name)
            {
                ViewGroup.LayoutParams bounds = name.getLayoutParams();
                if (bounds != null)
                {
                    bounds.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    name.setLayoutParams(bounds);
                }
                name.setMaxLines(2);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            }
        }
        catch (Throwable t) { Logger.e(t); }
    }

    // ---------------------------------------------------------------- helpers

    private static Method findMethod(Class<?> clazz, String name, int parameterCount)
    {
        for (Class<?> current = clazz; current != null && current != Object.class;
             current = current.getSuperclass())
        {
            for (Method method : current.getDeclaredMethods())
            {
                if (name.equals(method.getName()) && method.getParameterCount() == parameterCount)
                {
                    method.setAccessible(true);
                    return method;
                }
            }
        }
        return null;
    }

    private static View findByIdName(View root, String name)
    {
        try
        {
            int id = root.getResources().getIdentifier(name, "id", root.getContext().getPackageName());
            return id == 0 ? null : root.findViewById(id);
        }
        catch (Throwable ignored) { return null; }
    }
}
