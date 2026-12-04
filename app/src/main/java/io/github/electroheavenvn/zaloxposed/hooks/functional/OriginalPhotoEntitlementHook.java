package io.github.electroheavenvn.zaloxposed.hooks.functional;

import org.luckypray.dexkit.query.FindField;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.FieldMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.FieldData;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;

/**
 * Port of {@code SendPhotoAsFilePatch.kt} for Zalo 26.11.01: forces the two
 * no-arg static entitlement predicates evaluated by the native photo quality
 * resolver to true and replaces its HD fallback with the ORIGINAL quality enum.
 * The default quality resolver is also pointed at ORIGINAL when identifiable.
 *
 * <p>Default OFF and fail-open: if the resolver, the predicates or the quality
 * enums cannot be located, nothing is hooked.</p>
 */
public class OriginalPhotoEntitlementHook extends BaseHook
{
    /** Unique config key; declared here so Config.java stays untouched. */
    private static final String KEY = "original_photo_entitlement";

    private static final String FIELD_ORIGINAL = "CHAT_PHOTO_ORIGINAL";
    private static final String FIELD_HD = "CHAT_PHOTO_HD";
    private static final String FIELD_QUALITY_ORIGINAL = "ORIGINAL";

    @Override
    public void hook() throws Throwable
    {
        try
        {
            if (!enabled())
            {
                Logger.i("Original photo entitlement disabled");
                return;
            }

            List<MethodData> resolvers = bridge.findMethod(FindMethod.create()
                .matcher(MethodMatcher.create()
                    .modifiers(Modifier.PUBLIC | Modifier.STATIC)
                    .paramCount(8)
                    .addUsingField(FieldMatcher.create().name(FIELD_ORIGINAL))
                    .addUsingField(FieldMatcher.create().name(FIELD_HD))));
            if (resolvers.isEmpty())
            {
                Logger.e("Native photo quality resolver anchor not found; skipping");
                return;
            }

            MethodData resolverData = resolvers.get(0);
            Method resolver = resolverData.getMethodInstance(classLoader);
            hookEntitlements(resolverData);

            Object original = staticFieldValue(FIELD_ORIGINAL);
            Object hd = staticFieldValue(FIELD_HD);
            if (original == null || hd == null)
            {
                Logger.e("Photo quality enum fields not found; HD fallback left unchanged");
                return;
            }
            doHook(resolver, chain ->
            {
                Object result = chain.proceed();
                if (!enabled())
                    return result;
                if (result == hd || result.equals(hd))
                    return original;
                return result;
            });
            Logger.i("Hooked native photo quality HD fallback: " + resolver);

            hookDefaultQuality(original);
        }
        catch (Throwable t) { Logger.e(t); }
    }

    /** Forces the (at most two) no-arg static boolean gates to true. */
    private void hookEntitlements(MethodData resolver)
    {
        try
        {
            int forced = 0;
            for (MethodData invoked : resolver.getInvokes())
            {
                if (forced >= 2)
                    break;
                if (!"boolean".equals(invoked.getReturnTypeName())
                    || !invoked.getParamTypeNames().isEmpty()
                    || !Modifier.isStatic(invoked.getModifiers()))
                    continue;
                try
                {
                    Method predicate = invoked.getMethodInstance(classLoader);
                    doHook(predicate, chain -> enabled() ? Boolean.TRUE : chain.proceed());
                    Logger.i("Forced photo entitlement predicate: " + predicate);
                    forced++;
                }
                catch (Throwable t) { Logger.e(t); }
            }
            if (forced == 0)
                Logger.e("No photo entitlement predicate found; predicates left unchanged");
        }
        catch (Throwable t) { Logger.e(t); }
    }

    /** Makes the picker default to ORIGINAL when its int resolver is unique. */
    private void hookDefaultQuality(Object originalEnum)
    {
        try
        {
            Integer value = enumIntValue(originalEnum);
            if (value == null)
                return;
            List<MethodData> defaults = bridge.findMethod(FindMethod.create()
                .matcher(MethodMatcher.create()
                    .modifiers(Modifier.PUBLIC | Modifier.STATIC)
                    .returnType("int")
                    .paramCount(0)
                    .addUsingField(FieldMatcher.create().name(FIELD_QUALITY_ORIGINAL))));
            if (defaults.size() != 1)
            {
                Logger.e("Default photo quality resolver not uniquely identified; skipping");
                return;
            }
            Method method = defaults.get(0).getMethodInstance(classLoader);
            doHook(method, chain -> enabled() ? value : chain.proceed());
            Logger.i("Hooked default photo quality resolver: " + method);
        }
        catch (Throwable t) { Logger.e(t); }
    }

    private Object staticFieldValue(String name)
    {
        try
        {
            List<FieldData> fields = bridge.findField(FindField.create()
                .matcher(FieldMatcher.create().name(name)));
            for (FieldData data : fields)
            {
                try
                {
                    Field field = data.getFieldInstance(classLoader);
                    if (!Modifier.isStatic(field.getModifiers()))
                        continue;
                    field.setAccessible(true);
                    Object value = field.get(null);
                    if (value != null)
                        return value;
                }
                catch (Throwable t) { Logger.e(t); }
            }
        }
        catch (Throwable t) { Logger.e(t); }
        return null;
    }

    private static Integer enumIntValue(Object value)
    {
        try
        {
            for (Field field : value.getClass().getDeclaredFields())
            {
                if (field.getType() != int.class || Modifier.isStatic(field.getModifiers()))
                    continue;
                field.setAccessible(true);
                return field.getInt(value);
            }
        }
        catch (Throwable t) { Logger.e(t); }
        return null;
    }

    private static boolean enabled()
    {
        return Boolean.TRUE.equals(Config.get(KEY, false));
    }
}
