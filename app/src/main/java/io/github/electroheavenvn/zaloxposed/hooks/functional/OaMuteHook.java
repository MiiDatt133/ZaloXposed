package io.github.electroheavenvn.zaloxposed.hooks.functional;

import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.enums.StringMatchType;
import org.luckypray.dexkit.query.matchers.MethodMatcher;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.CoreUtilityHelper;
import io.github.electroheavenvn.zaloxposed.utilities.DexKitCache;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;
import io.github.electroheavenvn.zaloxposed.utilities.Utils;

/**
 * Mutes confirmed Official Accounts by UID. {@code ExtraFeaturesHook} only
 * removes OA rows from the Messages list; this hook goes one step further and
 * dispatches Zalo's native "permanent mute" flow for each OA it sees there.
 * Ported from {@code readonly/.../extension/zalo/messages/OfficialAccounts.java}.
 *
 * <p>Default OFF and fail-open: a missing anchor or a reflected Zalo class
 * changing simply leaves the conversation untouched.</p>
 */
public class OaMuteHook extends BaseHook
{
    /** Unique config key; declared here so Config.java stays untouched. */
    private static final String KEY = "oa_mute_by_uid";

    private static final Object LOCK = new Object();

    @Override
    public void hook() throws Throwable
    {
        try
        {
            if (!enabled())
            {
                Logger.i("Per-OA mute disabled");
                return;
            }

            List<Method> anchors = DexKitCache.GetMethods("OaMuteHook_MessagesList", () -> bridge.findMethod(FindMethod.create()
                .matcher(MethodMatcher.create()
                    .modifiers(Modifier.PUBLIC | Modifier.FINAL)
                    .returnType("java.util.List")
                    .paramTypes("java.util.ArrayList")
                    .addUsingString("LatestMention", StringMatchType.Equals)
                    .usingNumbers(45)
                )), classLoader);
            if (anchors.isEmpty())
            {
                Logger.e("Messages list anchor for OA mute not found; skipping");
                return;
            }

            for (Method method : anchors)
            {
                try
                {
                    doHook(method, chain ->
                    {
                        Object result = chain.proceed();
                        if (!enabled() || !(result instanceof List))
                            return result;
                        for (Object item : (List<?>)result)
                        {
                            try { muteIfOfficial(item); }
                            catch (Throwable t) { Logger.e(t); }
                        }
                        return result;
                    });
                    Logger.i("Hooked messages list for OA mute: " + method);
                }
                catch (Throwable t) { Logger.e(t); }
            }
        }
        catch (Throwable t) { Logger.e(t); }
    }

    private void muteIfOfficial(Object item) throws Exception
    {
        Class<?> itemClass = Class.forName("r24", false, classLoader);
        if (item == null || !itemClass.isInstance(item))
            return;
        Object conversation = fieldValue(item, "f");
        if (conversation == null)
            return;
        String uid = (String)fieldValue(conversation, "b");
        if (uid == null || uid.isEmpty() || uid.startsWith("group_"))
            return;
        if (isOfficialAccount(conversation, uid))
            mute(uid);
    }

    private boolean isOfficialAccount(Object conversation, String uid)
    {
        Object cached = null;
        try
        {
            Class<?> profileCache = Class.forName("huj", false, classLoader);
            cached = profileCache.getMethod("l", String.class).invoke(null, uid);
        }
        catch (Throwable t) { Logger.e("OA profile cache lookup unavailable: " + t); }
        if (hasOfficialFlag(cached))
            return true;
        try
        {
            return hasOfficialFlag(fieldValue(conversation, "a"));
        }
        catch (Throwable t)
        {
            Logger.e("OA conversation profile unavailable: " + t);
            return false;
        }
    }

    private static boolean hasOfficialFlag(Object profile)
    {
        if (profile == null)
            return false;
        try
        {
            Method flag = findNoArgMethod(profile.getClass(), "B2");
            return Boolean.TRUE.equals(flag.invoke(profile));
        }
        catch (Throwable t)
        {
            Logger.e("Official-account flag (B2) unavailable: " + t);
            return false;
        }
    }

    private void mute(String uid)
    {
        String account = CoreUtilityHelper.GetCurrentUserID();
        if (account == null || account.isEmpty() || account.equals(uid))
            return;
        String storeKey = "oa_muted_uids_" + account;
        String stored = String.valueOf(Config.get(storeKey, ""));
        if (containsUid(stored, uid))
            return;

        synchronized (LOCK)
        {
            if (containsUid(String.valueOf(Config.get(storeKey, "")), uid))
                return;
            try
            {
                Object dispatcher = Class.forName("kc7", false, classLoader).getMethod("e").invoke(null);
                Object repository = fieldValue(dispatcher, "j");
                Object existing = null;
                if (repository != null)
                {
                    Method lookup = findMethod(repository.getClass(), "b", String.class);
                    existing = lookup.invoke(repository, uid);
                }
                if (existing != null && longField(existing, "d") >= 0 && intField(existing, "e") == 0)
                    return; // already muted natively

                Class<?> itemClass = Class.forName(
                    "com.zing.zalo.comm.mutechatsetting.data.model.MuteSettingItem", false, classLoader);
                Constructor<?> itemConstructor = itemClass.getDeclaredConstructor(
                    int.class, int.class, long.class, long.class, String.class);
                itemConstructor.setAccessible(true);
                Object setting = itemConstructor.newInstance(1, 0, System.currentTimeMillis(), -1L, uid);

                Class<?> trackingClass = Class.forName("v3h", false, classLoader);
                Class<?> entryClass = Class.forName("t1h", false, classLoader);
                Object tracking = enumValue(trackingClass, "TAB_MSG");
                Object entry = enumValue(entryClass, "MUTE_SHEET");

                Class<?> eventClass = Class.forName("ap", false, classLoader);
                Constructor<?> eventConstructor = eventClass.getDeclaredConstructor(
                    itemClass, trackingClass, entryClass);
                eventConstructor.setAccessible(true);
                Object event = eventConstructor.newInstance(setting, tracking, entry);

                Method dispatch = findMethod(dispatcher.getClass(), "p1", Object.class);
                dispatch.invoke(dispatcher, event);
                Config.set(storeKey, appendUid(String.valueOf(Config.get(storeKey, "")), uid));
                Logger.i("Muted Official Account uid");
            }
            catch (Throwable t) { Logger.e("Automatic OA mute unavailable: " + t); }
        }
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private static Object enumValue(Class<?> type, String constant)
    {
        return Enum.valueOf((Class)type, constant);
    }

    private static boolean containsUid(String stored, String uid)
    {
        if (stored == null || stored.isEmpty())
            return false;
        for (String entry : stored.split(","))
        {
            if (uid.equals(entry))
                return true;
        }
        return false;
    }

    private static String appendUid(String stored, String uid)
    {
        if (stored == null || stored.isEmpty())
            return uid;
        return stored + "," + uid;
    }

    private static Method findNoArgMethod(Class<?> type, String name) throws NoSuchMethodException
    {
        Class<?> current = type;
        while (current != null && current != Object.class)
        {
            try
            {
                Method method = current.getDeclaredMethod(name);
                method.setAccessible(true);
                return method;
            }
            catch (NoSuchMethodException ignored) { current = current.getSuperclass(); }
        }
        throw new NoSuchMethodException(name);
    }

    private static Method findMethod(Class<?> type, String name, Class<?>... params) throws NoSuchMethodException
    {
        Class<?> current = type;
        while (current != null && current != Object.class)
        {
            try
            {
                Method method = current.getDeclaredMethod(name, params);
                method.setAccessible(true);
                return method;
            }
            catch (NoSuchMethodException ignored) { current = current.getSuperclass(); }
        }
        throw new NoSuchMethodException(name);
    }

    private static Object fieldValue(Object target, String name) throws Exception
    {
        for (Field field : Utils.GetAllFields(target.getClass()))
        {
            if (!name.equals(field.getName()))
                continue;
            field.setAccessible(true);
            return field.get(target);
        }
        return null;
    }

    private static long longField(Object target, String name) throws Exception
    {
        Object value = fieldValue(target, name);
        return value instanceof Number ? ((Number)value).longValue() : 0L;
    }

    private static int intField(Object target, String name) throws Exception
    {
        Object value = fieldValue(target, name);
        return value instanceof Number ? ((Number)value).intValue() : 0;
    }

    private static boolean enabled()
    {
        return Boolean.TRUE.equals(Config.get(KEY, false));
    }
}
