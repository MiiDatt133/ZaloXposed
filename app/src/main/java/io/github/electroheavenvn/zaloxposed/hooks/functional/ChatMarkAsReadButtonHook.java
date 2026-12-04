package io.github.electroheavenvn.zaloxposed.hooks.functional;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.enums.StringMatchType;
import org.luckypray.dexkit.query.matchers.FieldMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.DexKitCache;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;
import io.github.electroheavenvn.zaloxposed.utilities.Utils;

/**
 * Adds a one-shot "Mark as read" button to the chat toolbar/drawer. This is the
 * UI-chat counterpart of the notification read actions in
 * {@code NotificationEnhancementsHook}; it never runs from a notification.
 * Ported from {@code readonly/.../extension/zalo/chat/MarkAsRead.java} with the
 * drawer anchor from {@code HideReadReceiptsPatch.kt}.
 *
 * <p>Default OFF and fail-open: if the drawer refresh or any reflected Zalo
 * field/class is missing, the feature is simply skipped.</p>
 */
public class ChatMarkAsReadButtonHook extends BaseHook
{
    /** Unique config key; declared here so Config.java stays untouched. */
    private static final String KEY = "chat_mark_as_read_button";

    private static final String VIEW_TAG = "zaloxposed_mark_as_read";
    private static final int ICON_FALLBACK = 0x7f081632;
    private static final int TITLE_FALLBACK = 0x7f1018eb;

    @Override
    public void hook() throws Throwable
    {
        try
        {
            if (!enabled())
            {
                Logger.i("Chat mark-as-read button disabled");
                return;
            }

            List<Method> anchors = DexKitCache.GetMethods("ChatMarkAsReadButtonHook_Drawer", () -> bridge.findMethod(FindMethod.create()
                .matcher(MethodMatcher.create()
                    .declaredClass("com.zing.zalo.ui.chat.ChatView")
                    .modifiers(Modifier.PUBLIC | Modifier.FINAL)
                    .returnType("void")
                    .paramCount(0)
                    .addUsingField(FieldMatcher.create().name("zds_ic_list_1_line_24"))
                    .addInvoke(MethodMatcher.create().declaredClass("android.view.View").name("bringToFront"))
                )), classLoader);
            if (anchors.isEmpty())
            {
                Logger.e("Chat drawer button refresh anchor not found; skipping");
                return;
            }

            for (Method method : anchors)
            {
                try
                {
                    doHook(method, chain ->
                    {
                        Object result = chain.proceed();
                        Object chatView = chain.getThisObject();
                        if (chatView != null)
                            new Handler(Looper.getMainLooper()).post(() -> attach(chatView));
                        return result;
                    });
                    Logger.i("Hooked chat drawer refresh: " + method);
                }
                catch (Throwable t) { Logger.e(t); }
            }
        }
        catch (Throwable t) { Logger.e(t); }
    }

    /** Called on the UI thread at the end of ChatView's drawer button refresh. */
    private void attach(Object chatView)
    {
        if (!enabled())
            return;
        try
        {
            Object drawerValue = fieldValue(chatView, "v4");
            if (!(drawerValue instanceof View))
                return;
            View drawer = (View)drawerValue;
            if (!(drawer.getParent() instanceof ViewGroup))
                return;
            ViewGroup container = (ViewGroup)drawer.getParent();
            View button = findButton(container);
            Object presenter = fieldValue(chatView, "H1");
            Context context = container.getContext();

            boolean alreadyRead = false;
            try { alreadyRead = Boolean.TRUE.equals(invokeNoArg(presenter, "I3")); }
            catch (Throwable ignored) { }

            boolean show = enabled() && presenter != null && !alreadyRead
                && drawer.getVisibility() == View.VISIBLE;
            if (!show)
            {
                if (button != null)
                    container.removeView(button);
                return;
            }

            if (button == null)
                button = createButton(context);
            if (button == null)
                return;
            button.setOnClickListener(view -> onClick(view.getContext(), chatView));
            if (button.getParent() instanceof ViewGroup)
                ((ViewGroup)button.getParent()).removeView(button);
            container.addView(button, Math.max(0, container.indexOfChild(drawer)));
        }
        catch (Throwable t) { Logger.e(t); }
    }

    private static View findButton(ViewGroup container)
    {
        for (int i = 0; i < container.getChildCount(); i++)
        {
            View child = container.getChildAt(i);
            if (VIEW_TAG.equals(child.getTag()))
                return child;
        }
        return null;
    }

    private View createButton(Context context)
    {
        try
        {
            Class<?> buttonClass = Class.forName(
                "com.zing.zalo.ui.chat.actionbar.ChatViewActionBarButton", false, classLoader);
            Constructor<?> constructor = buttonClass.getConstructor(Context.class, AttributeSet.class);
            View button = (View)constructor.newInstance(context, null);

            int icon = context.getResources().getIdentifier(
                "zds_ic_read_message_line_24", "drawable", context.getPackageName());
            if (icon == 0)
                icon = ICON_FALLBACK;
            int title = context.getResources().getIdentifier(
                "str_mark_as_read_title", "string", context.getPackageName());
            if (title == 0)
                title = TITLE_FALLBACK;
            try
            {
                Drawable drawable = context.getDrawable(icon);
                if (drawable != null)
                {
                    Method setter = buttonClass.getMethod("setIconDrawable", Drawable.class);
                    setter.invoke(button, drawable.mutate());
                }
            }
            catch (Throwable ignored) { }

            CharSequence label;
            try { label = context.getText(title); }
            catch (Throwable ignored) { label = label(); }
            button.setContentDescription(label);
            button.setTooltipText(label);
            button.setTag(VIEW_TAG);
            return button;
        }
        catch (Throwable t)
        {
            Logger.e("Unable to create chat mark-as-read button: " + t);
            return null;
        }
    }

    private void onClick(Context context, Object chatView)
    {
        try
        {
            Object presenter = fieldValue(chatView, "H1");
            if (presenter == null)
                return;
            String convId = (String)invokeNoArg(presenter, "e2");
            if (convId == null || convId.isEmpty())
                return;
            boolean group = Boolean.TRUE.equals(invokeNoArg(presenter, "B3"));
            Object chat = invokeNoArg(presenter, "f2");
            List<?> messages = null;
            if (chat != null)
            {
                Object value = invokeNoArg(chat, "d0");
                if (value instanceof List)
                    messages = (List<?>)value;
            }
            Context app = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
            final List<?> snapshot = messages;
            new Thread(() -> run(app, convId, group, snapshot), "zx-chat-mark-read").start();
        }
        catch (Throwable t) { Logger.e("Chat mark-as-read click failed: " + t); }
    }

    private void run(Context context, String convId, boolean group, List<?> messages)
    {
        boolean ok = false;
        try
        {
            sendSeen(convId, group, messages);
            ok = true;
        }
        catch (Throwable t) { Logger.e("Unable to send one-shot seen ACK: " + t); }
        try
        {
            clearLocalUnread(convId);
        }
        catch (Throwable t) { Logger.e("Unable to clear local unread state: " + t); }
        if (ok)
        {
            new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(
                context, label(), Toast.LENGTH_SHORT).show());
        }
    }

    /** Sends the one-shot ACK through the low-level manager used by the readonly port. */
    private void sendSeen(String convId, boolean group, List<?> messages) throws Exception
    {
        Object qc = lastIncomingAck(convId, messages);
        if (qc == null)
            throw new IllegalStateException("No incoming message to acknowledge");
        setIntField(qc, "a", 3);
        ArrayList<Object> list = new ArrayList<>();
        list.add(qc);
        Object manager = Class.forName("w4n", false, classLoader).getMethod("c").invoke(null);
        manager.getClass().getMethod("j", ArrayList.class).invoke(manager, list);
        manager.getClass().getMethod("i", ArrayList.class, boolean.class).invoke(manager, list, group);
    }

    private Object lastIncomingAck(String convId, List<?> messages) throws Exception
    {
        Object tracked = null;
        try
        {
            Object store = Class.forName("y8g", false, classLoader).getMethod("a").invoke(null);
            tracked = store.getClass().getMethod("z", String.class).invoke(store, convId);
        }
        catch (Throwable t) { Logger.e("Tracked conversation lookup (y8g) unavailable: " + t); }
        if (tracked != null && !isValid(tracked))
            tracked = null;

        Object latest = null;
        if (messages != null)
        {
            Class<?> messageClass = Class.forName("vv3", false, classLoader);
            Constructor<?> qcConstructor = Class.forName("qc", false, classLoader)
                .getConstructor(messageClass);
            for (int i = messages.size() - 1; i >= 0; i--)
            {
                Object message = messages.get(i);
                if (message == null || !messageClass.isInstance(message))
                    continue;
                if (Boolean.TRUE.equals(invokeNoArg(message, "R3")))
                    continue;
                Object candidate = qcConstructor.newInstance(message);
                if (isValid(candidate))
                {
                    latest = candidate;
                    break;
                }
            }
        }
        if (tracked == null)
            return latest;
        if (latest == null)
            return tracked;
        return longField(latest, "c") > longField(tracked, "c") ? latest : tracked;
    }

    private static boolean isValid(Object qc) throws Exception
    {
        return longField(qc, "b") != 0L && longField(qc, "c") != 0L;
    }

    private void clearLocalUnread(String convId) throws Exception
    {
        Object useCase = Class.forName("cfj", false, classLoader).getMethod("A0").invoke(null);
        ArrayList<String> ids = new ArrayList<>();
        ids.add(convId);
        Object request = Class.forName("hcf", false, classLoader)
            .getConstructor(List.class).newInstance(ids);
        useCase.getClass().getMethod("L", Object.class).invoke(useCase, request);
    }

    private static Object invokeNoArg(Object target, String name) throws Exception
    {
        Class<?> type = target.getClass();
        while (type != null && type != Object.class)
        {
            try
            {
                Method method = type.getDeclaredMethod(name);
                method.setAccessible(true);
                return method.invoke(target);
            }
            catch (NoSuchMethodException ignored) { type = type.getSuperclass(); }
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

    private static void setIntField(Object target, String name, int value) throws Exception
    {
        for (Field field : Utils.GetAllFields(target.getClass()))
        {
            if (!name.equals(field.getName()))
                continue;
            field.setAccessible(true);
            field.setInt(target, value);
            return;
        }
        throw new NoSuchFieldException(name);
    }

    private static String label()
    {
        return Utils.IsEnglish() ? "Mark as read" : "Đánh dấu đã đọc";
    }

    private static boolean enabled()
    {
        return Boolean.TRUE.equals(Config.get(KEY, false));
    }
}
