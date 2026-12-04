package io.github.electroheavenvn.zaloxposed.hooks.functional;

import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.DexKitCache;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;

/**
 * Complements {@code SilentTypingHook} (one-to-one typing) by suppressing the
 * group typing packet (cmd 206). Anchors come from the readonly
 * {@code HideTextTypingPatch.kt} {@code GroupTextTypingFingerprint}.
 *
 * <p>Default OFF and fail-open: when the anchor moved, nothing is hooked.</p>
 */
public class GroupTypingHook extends BaseHook
{
    /** Unique config key; declared here so Config.java stays untouched. */
    private static final String KEY = "block_group_typing";

    @Override
    public void hook() throws Throwable
    {
        try
        {
            if (!enabled())
            {
                Logger.i("Group typing block disabled");
                return;
            }

            List<Method> methods = DexKitCache.GetMethods("GroupTypingHook_206", () -> bridge.findMethod(FindMethod.create()
                .matcher(MethodMatcher.create()
                    .modifiers(Modifier.PUBLIC | Modifier.FINAL)
                    .returnType("void")
                    .paramTypes("java.lang.String", "int", "boolean", "boolean")
                    .usingNumbers(206, 31)
                )), classLoader);
            if (methods.isEmpty())
            {
                Logger.e("Group typing sender (cmd 206) anchor not found; skipping");
                return;
            }

            for (Method method : methods)
            {
                try
                {
                    doHook(method, chain ->
                    {
                        if (!enabled())
                            return chain.proceed();
                        // readonly suppressTextTyping(): status false is the "started typing"
                        // packet; the "stopped typing" packet is left alone so peers do not
                        // keep showing a stuck indicator.
                        if (Boolean.FALSE.equals(chain.getArg(2)))
                            return null;
                        return chain.proceed();
                    });
                    Logger.i("Hooked group typing sender: " + method);
                }
                catch (Throwable t) { Logger.e(t); }
            }
        }
        catch (Throwable t) { Logger.e(t); }
    }

    private static boolean enabled()
    {
        return Boolean.TRUE.equals(Config.get(KEY, false));
    }
}
