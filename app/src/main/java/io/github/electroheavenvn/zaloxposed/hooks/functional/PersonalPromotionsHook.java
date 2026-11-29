package io.github.electroheavenvn.zaloxposed.hooks.functional;

import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.enums.StringMatchType;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Locale;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;

/**
 * Removes zBusiness, zCloud and the zStyle promotion rows from the Personal
 * tab while leaving ordinary rows untouched.
 */
public class PersonalPromotionsHook extends BaseHook
{
    @Override
    public void hook() throws Throwable
    {
        if (!Config.getHidePersonalPromotions())
            return;

        try
        {
            List<MethodData> methods = bridge.findMethod(FindMethod.create()
                .matcher(MethodMatcher.create()
                    .returnType("java.util.ArrayList")
                    .paramCount(1)
                    .addUsingString("tab_me_promote_ba", StringMatchType.Equals)
                    .addUsingString("tab_me_saved_message", StringMatchType.Equals)
                    .addUsingString("tab_me_z_cloud", StringMatchType.Equals)));

            for (MethodData data : methods)
            {
                try
                {
                    Method method = data.getMethodInstance(classLoader);
                    module.hook(method).intercept(chain ->
                    {
                        Object result = chain.proceed();
                        if (Config.getHidePersonalPromotions() && result instanceof List)
                            removePromotions((List<Object>)result);
                        return result;
                    });
                    Logger.i("Hooking personal promotions: " + method);
                }
                catch (Throwable t)
                {
                    Logger.e(t);
                }
            }
        }
        catch (Throwable t)
        {
            Logger.e("Hide personal promotions setup failed: " + t.getMessage());
        }
    }

    private static void removePromotions(List<Object> items)
    {
        for (int i = items.size() - 1; i >= 0; i--)
        {
            try
            {
                if (isPromotion(items.get(i)))
                    items.remove(i);
            }
            catch (Throwable t)
            {
                Logger.e(t);
            }
        }
    }

    private static boolean isPromotion(Object item) throws Exception
    {
        if (item == null)
            return false;
        String type = item.getClass().getName();
        if (type.endsWith(".qdn"))
        {
            Object kind = field(item, "c");
            if (kind instanceof Enum)
            {
                String name = ((Enum<?>)kind).name();
                return "PROMOTE_BA".equals(name) || "ZALO_CLOUD".equals(name);
            }
            return false;
        }
        if (type.endsWith(".jlw"))
        {
            Object holder = field(item, "c");
            Object data = field(holder, "b");
            Object json = invokeNoArg(data, "e");
            if (json == null)
                return false;
            String text = String.valueOf(json).toLowerCase(Locale.ROOT);
            return text.contains("zstyle")
                && text.contains("nổi bật trên zalo")
                && text.contains("nhạc cho cuộc gọi zalo");
        }
        return false;
    }

    private static Object field(Object target, String name)
    {
        if (target == null)
            return null;
        try
        {
            for (Class<?> c = target.getClass(); c != null && c != Object.class; c = c.getSuperclass())
            {
                try
                {
                    Field field = c.getDeclaredField(name);
                    if (Modifier.isStatic(field.getModifiers()))
                        continue;
                    field.setAccessible(true);
                    return field.get(target);
                }
                catch (NoSuchFieldException ignored) { }
            }
        }
        catch (Throwable ignored) { }
        return null;
    }

    private static Object invokeNoArg(Object target, String name) throws Exception
    {
        if (target == null)
            return null;
        for (Class<?> c = target.getClass(); c != null && c != Object.class; c = c.getSuperclass())
        {
            for (Method method : c.getDeclaredMethods())
            {
                if (!name.equals(method.getName()) || method.getParameterCount() != 0
                    || method.getReturnType().isPrimitive())
                    continue;
                method.setAccessible(true);
                return method.invoke(target);
            }
        }
        return null;
    }
}
