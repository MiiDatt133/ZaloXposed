package io.github.electroheavenvn.zaloxposed.hooks.functional;

import android.content.Context;

import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.enums.StringMatchType;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.CustomFont;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;
import io.github.electroheavenvn.zaloxposed.utilities.ZaloModel;

/**
 * Adds the native download action to the story "more" menu for photo and
 * video stories that belong to other accounts.
 *
 * <p>The menu already contains the download row for the user's own stories.
 * The hook only appends the same row when it is missing, so the native click
 * handler performs the actual download.</p>
 */
public class StorySaveHook extends BaseHook
{
    /** Native story download action id, handled by Zalo's own menu click code. */
    private static final int STORY_DOWNLOAD_ID = 36;
    private static final int DEFAULTS_MASK = 0x1f0;

    private Method rowFactory;
    private Object rowCompanion;

    @Override
    public void hook() throws Throwable
    {
        if (!Config.getEnableSaveStories())
            return;

        try
        {
            List<MethodData> methods = bridge.findMethod(FindMethod.create()
                .matcher(MethodMatcher.create()
                    .returnType("java.util.List")
                    .paramCount(1)
                    .addUsingString("report_zvideo_story", StringMatchType.Equals)));

            for (MethodData data : methods)
            {
                resolveFactory(data);
                if (rowFactory == null || rowCompanion == null)
                    continue;
                Method method = data.getMethodInstance(classLoader);
                module.hook(method).intercept(chain ->
                {
                    Object result = chain.proceed();
                    if (Config.getEnableSaveStories() && result instanceof List)
                        addRow((List<Object>)result, chain.getArg(0));
                    return result;
                });
                Logger.i("Hooking story save: " + method);
            }
        }
        catch (Throwable t)
        {
            Logger.e("Story save setup failed: " + t.getMessage());
        }
    }

    private void resolveFactory(MethodData data)
    {
        for (MethodData invoked : data.getInvokes())
        {
            if (!Modifier.isStatic(invoked.getModifiers()) || invoked.getParamCount() != 10)
                continue;
            List<String> types = invoked.getParamTypeNames();
            if (!"int".equals(types.get(1)) || !"int".equals(types.get(2))
                || !"java.lang.String".equals(types.get(3))
                || !"boolean".equals(types.get(5))
                || !"android.graphics.drawable.Drawable".equals(types.get(6))
                || !"int".equals(types.get(9)))
                continue;
            // The first parameter is the row builder's companion object and is
            // also the factory's declaring class.
            if (!invoked.getDeclaredClassName().equals(types.get(0)))
                continue;
            try
            {
                Method factory = invoked.getMethodInstance(classLoader);
                factory.setAccessible(true);
                Object companion = findCompanion(factory);
                if (companion == null)
                    continue;
                rowFactory = factory;
                rowCompanion = companion;
                return;
            }
            catch (Throwable t)
            {
                Logger.e(t);
            }
        }
    }

    private static Object findCompanion(Method factory) throws IllegalAccessException
    {
        Class<?> companionType = factory.getParameterTypes()[0];
        for (Field field : factory.getReturnType().getDeclaredFields())
        {
            if (!Modifier.isStatic(field.getModifiers()) || field.getType() != companionType)
                continue;
            field.setAccessible(true);
            return field.get(null);
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private void addRow(List<Object> items, Object story)
    {
        try
        {
            if (story == null || items == null || hasId(items, STORY_DOWNLOAD_ID))
                return;
            if (!canSave(story))
                return;
            Context context = CustomFont.getAppContext();
            if (context == null)
                return;
            String pkg = context.getPackageName();
            int icon = context.getResources().getIdentifier(
                "ic_bottom_sheet_story_download", "drawable", pkg);
            int titleId = context.getResources().getIdentifier(
                "str_bottom_sheet_story_download_tittle", "string", pkg);
            if (icon == 0 || titleId == 0)
                return;
            Object row = rowFactory.invoke(null, rowCompanion, STORY_DOWNLOAD_ID,
                icon, context.getString(titleId), null, false, null, null, null,
                DEFAULTS_MASK);
            if (row != null)
                items.add(row);
        }
        catch (Throwable t)
        {
            Logger.e("Story save row failed: " + t.getMessage());
        }
    }

    /** Mirrors the native gate: ordinary photo/video stories only. */
    private static boolean canSave(Object story)
    {
        int kind = intField(story, "p", -1);
        int media = intField(story, "d", -1);
        if (kind == -1 && media == -1)
            return true;
        return (kind == 1 || kind == 5) && (media == 1 || media == 2);
    }

    private static boolean hasId(List<Object> items, int id)
    {
        for (Object item : items)
        {
            if (ZaloModel.holdsInt(item, id))
                return true;
        }
        return false;
    }

    private static int intField(Object target, String name, int fallback)
    {
        if (target == null)
            return fallback;
        try
        {
            for (Class<?> c = target.getClass(); c != null && c != Object.class; c = c.getSuperclass())
            {
                try
                {
                    Field field = c.getDeclaredField(name);
                    if (field.getType() != int.class)
                        continue;
                    field.setAccessible(true);
                    return field.getInt(target);
                }
                catch (NoSuchFieldException ignored) { }
            }
        }
        catch (Throwable ignored) { }
        return fallback;
    }
}
