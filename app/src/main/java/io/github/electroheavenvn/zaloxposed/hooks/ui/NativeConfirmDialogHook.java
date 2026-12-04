package io.github.electroheavenvn.zaloxposed.hooks.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;
import io.github.electroheavenvn.zaloxposed.utilities.Utils;

/**
 * Shows a Zalo-native style confirmation dialog before a "recall" menu action.
 *
 * The native MaterialZaloDialog builder is attempted first (w70.e0 / k92.g on
 * Zalo 26.10.02); a platform AlertDialog is used as a fail-open fallback.
 */
public class NativeConfirmDialogHook extends BaseHook
{
    private static final String KEY_NATIVE_RECALL_CONFIRM = "zx_native_recall_confirm";
    private static final String WRAPPED_TAG = "zx_recall_confirm_done";

    @Override
    public void hook() throws Throwable
    {
        try
        {
            if (!enabled())
            {
                Logger.i("NativeConfirmDialogHook: disabled, skipped");
                return;
            }

            Class<?> menuClass;
            try
            {
                menuClass = Class.forName(
                    "com.zing.zalo.ui.chat.contextmenu.ConversationContextMenuView", false, classLoader);
            }
            catch (Throwable t) { Logger.e(t); return; }

            List<MethodData> data = bridge.findMethod(FindMethod.create()
                .matcher(MethodMatcher.create()
                    .declaredClass(menuClass)
                    .returnType("com.zing.zalo.zdesign.component.popover.PopoverView")
                    .paramCount(1)));
            if (data.isEmpty())
            {
                Logger.e("NativeConfirmDialogHook: context menu popover method not found");
                return;
            }

            for (MethodData methodData : data)
            {
                final Method method;
                try { method = methodData.getMethodInstance(classLoader); }
                catch (Throwable t) { Logger.e(t); continue; }
                doHook(method, chain ->
                {
                    Object result = chain.proceed();
                    try
                    {
                        if (result instanceof View popover)
                            wrapRecallItems(popover);
                    }
                    catch (Throwable t) { Logger.e(t); }
                    return result;
                });
            }
            Logger.i("NativeConfirmDialogHook installed");
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    // ------------------------------------------------------------------ gate

    private static boolean enabled()
    {
        try
        {
            return Boolean.TRUE.equals(Config.get(KEY_NATIVE_RECALL_CONFIRM, false));
        }
        catch (Throwable t) { Logger.e(t); return false; }
    }

    // ------------------------------------------------------- context menu UI

    private static void wrapRecallItems(View popover)
    {
        if (popover == null || WRAPPED_TAG.equals(popover.getTag()))
            return;
        popover.setTag(WRAPPED_TAG);
        popover.post(() -> wrapDescendants(popover));
    }

    private static void wrapDescendants(View view)
    {
        if (view instanceof TextView text && text.getText() != null
            && isRecallText(text.getText().toString()))
        {
            wrapClickListener(text);
            return;
        }
        if (view instanceof ViewGroup group)
        {
            for (int i = 0; i < group.getChildCount(); i++)
                wrapDescendants(group.getChildAt(i));
        }
    }

    private static boolean isRecallText(String text)
    {
        if (text == null || text.isEmpty())
            return false;
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFD)
            .replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
            .toLowerCase(Locale.ROOT);
        return normalized.contains("thu hoi") || normalized.contains("recall")
            || normalized.contains("unsend") || normalized.contains("go thu hoi");
    }

    private static void wrapClickListener(View view)
    {
        try
        {
            // On modern Android the click listener lives in View.mListenerInfo,
            // not in a direct View field, so resolve it through the info object.
            Field infoField = View.class.getDeclaredField("mListenerInfo");
            infoField.setAccessible(true);
            Object info = infoField.get(view);
            if (info == null)
                return;
            Field listenerField = info.getClass().getDeclaredField("mOnClickListener");
            listenerField.setAccessible(true);
            Object original = listenerField.get(info);
            if (!(original instanceof View.OnClickListener previous))
                return;
            listenerField.set(info, (View.OnClickListener) clicked ->
            {
                if (!enabled())
                {
                    previous.onClick(clicked);
                    return;
                }
                showRecallConfirmation(clicked.getContext(), () -> previous.onClick(clicked));
            });
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    // ------------------------------------------------------------ dialog ABI

    /** Shows the confirmation, using the native Zalo builder when available. */
    private static void showRecallConfirmation(Context context, Runnable confirmed)
    {
        final AtomicBoolean accepted = new AtomicBoolean(false);
        Runnable acceptOnce = () ->
        {
            if (accepted.compareAndSet(false, true))
                confirmed.run();
        };

        String title = Utils.IsEnglish() ? "Recall message" : "Thu hồi tin nhắn";
        String message = Utils.IsEnglish()
            ? "Are you sure you want to recall this message?"
            : "Bạn có chắc muốn thu hồi tin nhắn này?";
        String positive = Utils.IsEnglish() ? "Recall" : "Thu hồi";
        String negative = Utils.IsEnglish() ? "Cancel" : "Hủy";

        try
        {
            ClassLoader hostLoader = context.getClassLoader();
            Class<?> builderClass = Class.forName("w70.e0", false, hostLoader);
            Class<?> listenerClass = Class.forName("k92.g", false, hostLoader);
            Context activity = resolveActivity(context);
            if (!(activity instanceof Activity host) || host.isFinishing() || host.isDestroyed())
                return;

            Object builder = builderClass.getConstructor(Context.class).newInstance(activity);
            builderClass.getMethod("I", CharSequence.class).invoke(builder, title);
            builderClass.getMethod("y", CharSequence.class).invoke(builder, message);
            Object listener = Proxy.newProxyInstance(listenerClass.getClassLoader(),
                new Class<?>[] { listenerClass }, (proxy, method, args) ->
                {
                    if (method.getDeclaringClass() == Object.class)
                    {
                        switch (method.getName())
                        {
                            case "hashCode": return System.identityHashCode(proxy);
                            case "equals": return args != null && args.length == 1 && proxy == args[0];
                            case "toString": return "ZaloXposedRecallConfirm";
                            default: return null;
                        }
                    }
                    if ("n3".equals(method.getName()) && args != null && args.length == 2
                        && Integer.valueOf(-1).equals(args[0]))
                        acceptOnce.run();
                    return null;
                });
            builderClass.getMethod("G", CharSequence.class, listenerClass)
                .invoke(builder, positive, listener);
            builderClass.getMethod("C", CharSequence.class, listenerClass)
                .invoke(builder, negative, null);
            Object dialog = builderClass.getMethod("j").invoke(builder);
            dialog.getClass().getMethod("C").invoke(dialog);
            return;
        }
        catch (Throwable ignored)
        {
            // Native ABI drift: fall through to the platform dialog.
        }

        try
        {
            new AlertDialog.Builder(context)
                .setTitle(title)
                .setMessage(message)
                .setNegativeButton(negative, null)
                .setPositiveButton(positive, (dialog, which) -> acceptOnce.run())
                .show();
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    private static Context resolveActivity(Context context)
    {
        Context current = context;
        for (int i = 0; i < 16 && !(current instanceof Activity) && current instanceof ContextWrapper; i++)
        {
            Context base = ((ContextWrapper) current).getBaseContext();
            if (base == current)
                break;
            current = base;
        }
        return current;
    }
}
