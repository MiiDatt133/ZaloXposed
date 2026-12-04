package io.github.electroheavenvn.zaloxposed.hooks.ui;

import android.view.View;
import android.view.ViewGroup;

import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.WeakHashMap;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.DexKitCache;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;

/**
 * Conversation-row icon and text tweaks ported from AnhpanUiHelper:
 * hide My Cloud / official-account / mute icons and strip emoji from previews
 * and names. Every sub-feature has its own Config key and defaults to OFF.
 */
public class ChatListIconTweaksHook extends BaseHook
{
    private static final String MASTER_KEY = "khoa_du_nhat";
    private static final String KEY_HIDE_MY_CLOUD = "zx_hide_mycloud_icon";
    private static final String KEY_HIDE_OA = "zx_hide_oa_icon";
    private static final String KEY_HIDE_MUTE = "zx_hide_mute_icon";
    private static final String KEY_STRIP_EMOJI = "zx_strip_emoji";

    private static final String[] CLOUD_WORDS = { "cloud", "my documents", "cloud của tôi" };
    private static final String[] CLOUD_ICON_WORDS = { "cloud", "mydocs", "my_doc" };
    private static final String[] OA_ICON_WORDS = { "oa", "official", "page" };
    private static final String[] MUTE_ICON_WORDS = { "mute", "silent", "bell", "notification_off" };

    private static final WeakHashMap<View, Integer> ORIGINAL_VISIBILITY = new WeakHashMap<>();

    @Override
    public void hook() throws Throwable
    {
        try
        {
            if (!masterEnabled() || !anyFeature())
            {
                Logger.i("ChatListIconTweaksHook: disabled, skipped");
                return;
            }

            Config.addOnConfigChangedListener((key, oldValue, newValue) ->
            {
                try
                {
                    if (MASTER_KEY.equals(key) && !masterEnabled())
                        restoreAll();
                }
                catch (Throwable t) { Logger.e(t); }
            });

            Class<?> rowClass;
            try
            {
                rowClass = Class.forName("com.zing.zalo.ui.moduleview.message.NormalMsgModuleView",
                    false, classLoader);
            }
            catch (Throwable t) { Logger.e(t); return; }

            Method bind = DexKitCache.GetMethod("ChatListIconTweaks_NormalMsgBind", () ->
                bridge.findMethod(FindMethod.create().matcher(MethodMatcher.create()
                    .declaredClass(rowClass)
                    .name("T")
                    .returnType("void")
                    .paramCount(3))), classLoader);

            if (bind == null)
            {
                Logger.e("ChatListIconTweaksHook: NormalMsgModuleView.T not found");
                return;
            }

            doHook(bind, chain ->
            {
                Object result = chain.proceed();
                try
                {
                    if (!masterEnabled() || !anyFeature())
                        return result;
                    Object self = chain.getThisObject();
                    Object conversation = chain.getArg(0);
                    if (self instanceof View view)
                    {
                        String conversationId = conversationIdOf(conversation);
                        apply(view, conversation, conversationId);
                        view.post(() -> apply(view, conversation, conversationId));
                    }
                }
                catch (Throwable t) { Logger.e(t); }
                return result;
            });
            Logger.i("ChatListIconTweaksHook installed");
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    // ------------------------------------------------------------------ gate

    private static boolean masterEnabled()
    {
        try
        {
            return true;
        }
        catch (Throwable t) { Logger.e(t); return false; }
    }

    private static boolean flag(String key)
    {
        try
        {
            return Boolean.TRUE.equals(Config.get(key, false));
        }
        catch (Throwable t) { Logger.e(t); return false; }
    }

    private static boolean anyFeature()
    {
        return flag(KEY_HIDE_MY_CLOUD) || flag(KEY_HIDE_OA)
            || flag(KEY_HIDE_MUTE) || flag(KEY_STRIP_EMOJI);
    }

    // ------------------------------------------------------------ reflection

    private static Method findNoArgMethod(Object target, String name)
    {
        if (target == null)
            return null;
        for (Class<?> current = target.getClass(); current != null && current != Object.class;
             current = current.getSuperclass())
        {
            try
            {
                Method method = current.getDeclaredMethod(name);
                if (method.getParameterCount() == 0)
                {
                    method.setAccessible(true);
                    return method;
                }
            }
            catch (Throwable ignored) { }
        }
        return null;
    }

    private static String conversationIdOf(Object conversation)
    {
        Method method = findNoArgMethod(conversation, "e");
        if (method == null)
            return null;
        try
        {
            Object value = method.invoke(conversation);
            return value instanceof String text && !text.isEmpty() ? text : null;
        }
        catch (Throwable ignored) { return null; }
    }

    private static Object invokeNoArg(Object target, String name)
    {
        Method method = findNoArgMethod(target, name);
        if (method == null)
            return null;
        try { return method.invoke(target); }
        catch (Throwable ignored) { return null; }
    }

    private static void invokeInt(Object target, String name, int value)
    {
        if (target == null)
            return;
        try
        {
            for (Class<?> current = target.getClass(); current != null && current != Object.class;
                 current = current.getSuperclass())
            {
                for (Method method : current.getDeclaredMethods())
                {
                    if (!name.equals(method.getName()) || method.getParameterCount() != 1
                        || method.getParameterTypes()[0] != int.class)
                        continue;
                    method.setAccessible(true);
                    method.invoke(target, value);
                    return;
                }
            }
        }
        catch (Throwable ignored) { }
    }

    private static List<Method> charSequenceSetters(Object target)
    {
        List<Method> result = new ArrayList<>();
        if (target == null)
            return result;
        for (Method method : target.getClass().getMethods())
        {
            if (method.getParameterCount() != 1 || method.getReturnType() != void.class)
                continue;
            Class<?> parameter = method.getParameterTypes()[0];
            if (parameter == CharSequence.class || parameter == String.class)
                result.add(method);
        }
        return result;
    }

    // --------------------------------------------------------------- tweaks

    private static void apply(View row, Object conversation, String conversationId)
    {
        if (row == null)
            return;

        Object listItem = invokeNoArg(row, "getMListItemModule");
        boolean cloud = isMyCloud(conversationId, listItem);
        boolean official = isOfficialAccount(conversation);

        if (flag(KEY_HIDE_MY_CLOUD) && cloud)
        {
            hideIcons(row, CLOUD_ICON_WORDS);
            invokeInt(invokeNoArg(row, "getMAvatar"), "o0", View.GONE);
        }
        if (flag(KEY_HIDE_OA) && official)
            hideIcons(row, OA_ICON_WORDS);
        if (flag(KEY_HIDE_MUTE))
            hideIcons(row, MUTE_ICON_WORDS);

        if (flag(KEY_STRIP_EMOJI))
            stripEmoji(listItem);
    }

    private static boolean isMyCloud(String conversationId, Object listItem)
    {
        if (conversationId != null)
        {
            String id = conversationId.toLowerCase(Locale.ROOT);
            if (id.contains("cloud") || "0".equals(id))
                return true;
        }
        if (listItem == null)
            return false;
        try
        {
            for (Class<?> current = listItem.getClass(); current != null && current != Object.class;
                 current = current.getSuperclass())
            {
                for (Field field : current.getDeclaredFields())
                {
                    if (!CharSequence.class.isAssignableFrom(field.getType()))
                        continue;
                    field.setAccessible(true);
                    Object value = field.get(listItem);
                    if (!(value instanceof CharSequence))
                        continue;
                    String text = value.toString().toLowerCase(Locale.ROOT);
                    for (String word : CLOUD_WORDS)
                        if (text.contains(word))
                            return true;
                }
            }
        }
        catch (Throwable ignored) { }
        return false;
    }

    private static boolean isOfficialAccount(Object conversation)
    {
        Method method = findNoArgMethod(conversation, "g");
        if (method == null)
            return false;
        try { return Boolean.TRUE.equals(method.invoke(conversation)); }
        catch (Throwable ignored) { return false; }
    }

    private static void hideIcons(View root, String[] keywords)
    {
        hideIconsRecursive(root, keywords, 0);
    }

    private static void hideIconsRecursive(View view, String[] keywords, int depth)
    {
        if (view == null || depth > 4)
            return;
        if (view.getVisibility() != View.GONE && matches(view, keywords))
        {
            ORIGINAL_VISIBILITY.put(view, view.getVisibility());
            view.setVisibility(View.GONE);
            return;
        }
        if (view instanceof ViewGroup group)
        {
            for (int i = 0; i < group.getChildCount(); i++)
                hideIconsRecursive(group.getChildAt(i), keywords, depth + 1);
        }
    }

    private static boolean matches(View view, String[] keywords)
    {
        String name = "";
        try
        {
            int id = view.getId();
            if (id != View.NO_ID)
                name = view.getResources().getResourceEntryName(id);
        }
        catch (Throwable ignored) { }
        CharSequence description = view.getContentDescription();
        String text = (name + " " + (description == null ? "" : description.toString()))
            .toLowerCase(Locale.ROOT);
        if (text.isEmpty())
            return false;
        for (String keyword : keywords)
            if (text.contains(keyword))
                return true;
        return false;
    }

    private static void stripEmoji(Object listItem)
    {
        if (listItem == null)
            return;
        try
        {
            List<String> changed = new ArrayList<>();
            for (Class<?> current = listItem.getClass(); current != null && current != Object.class;
                 current = current.getSuperclass())
            {
                for (Field field : current.getDeclaredFields())
                {
                    if (!CharSequence.class.isAssignableFrom(field.getType()))
                        continue;
                    field.setAccessible(true);
                    Object value = field.get(listItem);
                    if (!(value instanceof CharSequence))
                        continue;
                    String original = value.toString();
                    String stripped = stripPreviewEmojis(original);
                    if (stripped == null || stripped.equals(original))
                        continue;
                    field.set(listItem, stripped);
                    changed.add(stripped);
                }
            }
            List<Method> setters = charSequenceSetters(listItem);
            for (int i = 0; i < setters.size() && i < changed.size(); i++)
            {
                try { setters.get(i).invoke(listItem, changed.get(i)); }
                catch (Throwable ignored) { }
            }
        }
        catch (Throwable t) { Logger.e(t); }
    }

    /** Removes emoji code points while keeping normal text, mirroring AnhpanUiHelper. */
    private static String stripPreviewEmojis(String input)
    {
        if (input == null || input.isEmpty())
            return input;
        StringBuilder builder = new StringBuilder();
        int emojiCount = 0;
        int index = 0;
        while (index < input.length())
        {
            int codePoint = input.codePointAt(index);
            int charCount = Character.charCount(codePoint);
            if (isEmojiCodePoint(codePoint))
                emojiCount++;
            else
                builder.appendCodePoint(codePoint);
            index += charCount;
        }
        String stripped = builder.toString().trim();
        if (emojiCount > 0 && stripped.isEmpty())
            return "emoji";
        return stripped;
    }

    private static boolean isEmojiCodePoint(int codePoint)
    {
        return (codePoint >= 0x1F300 && codePoint <= 0x1FAFF)
            || (codePoint >= 0x2600 && codePoint <= 0x27BF)
            || (codePoint >= 0xFE00 && codePoint <= 0xFE0F)
            || codePoint == 0x200D;
    }

    private static void restoreAll()
    {
        try
        {
            synchronized (ORIGINAL_VISIBILITY)
            {
                for (java.util.Map.Entry<View, Integer> entry : ORIGINAL_VISIBILITY.entrySet())
                {
                    try { entry.getKey().setVisibility(entry.getValue()); }
                    catch (Throwable ignored) { }
                }
                ORIGINAL_VISIBILITY.clear();
            }
        }
        catch (Throwable t) { Logger.e(t); }
    }
}
