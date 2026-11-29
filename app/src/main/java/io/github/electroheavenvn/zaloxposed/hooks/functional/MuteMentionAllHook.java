package io.github.electroheavenvn.zaloxposed.hooks.functional;

import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.enums.StringMatchType;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Method;
import java.util.List;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;

/**
 * Stops {@code @All} and forced notifications from bypassing a muted group.
 *
 * <p>Zalo builds a small notification input holder whose debug string names
 * every flag. When the message mentions everyone, the chat is muted and the
 * mention is not a direct mention of the user, the notification gate is
 * short-circuited to false.</p>
 */
public class MuteMentionAllHook extends BaseHook
{
    @Override
    public void hook() throws Throwable
    {
        if (!Config.getMuteMentionAll())
            return;

        try
        {
            List<MethodData> methods = bridge.findMethod(FindMethod.create()
                .matcher(MethodMatcher.create()
                    .returnType("boolean")
                    .paramCount(2)
                    .addUsingString("canEnterNotificationFlow skip by empty uid: ",
                        StringMatchType.Equals)));

            for (MethodData data : methods)
            {
                try
                {
                    Method method = data.getMethodInstance(classLoader);
                    int count = method.getParameterCount();
                    module.hook(method).intercept(chain ->
                    {
                        if (Config.getMuteMentionAll() && shouldBlock(chain, count))
                            return Boolean.FALSE;
                        return chain.proceed();
                    });
                    Logger.i("Hooking @All notification gate: " + method);
                }
                catch (Throwable t)
                {
                    Logger.e(t);
                }
            }
        }
        catch (Throwable t)
        {
            Logger.e("Mute @All setup failed: " + t.getMessage());
        }
    }

    private static boolean shouldBlock(io.github.libxposed.api.XposedInterface.Chain chain, int count)
    {
        try
        {
            for (int i = 0; i < count; i++)
            {
                Object argument = chain.getArg(i);
                if (argument == null)
                    continue;
                String text = String.valueOf(argument);
                if (!text.startsWith("InputDataHolder("))
                    continue;
                boolean mentionAll = flag(text, "isMentionAll");
                boolean mentionMe = flag(text, "isMentionMe");
                boolean muted = flag(text, "isMutedChat");
                boolean allowed = flag(text, "isAllowedByMuteMentionException");
                return mentionAll && mentionMe && (muted || allowed);
            }
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
        return false;
    }

    private static boolean flag(String text, String name)
    {
        String marker = name + "=";
        int start = text.indexOf(marker);
        if (start < 0)
            return false;
        start += marker.length();
        return text.startsWith("true", start);
    }
}
