package io.github.electroheavenvn.zaloxposed.hooks.functional;

import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.enums.StringMatchType;
import org.luckypray.dexkit.query.matchers.MethodMatcher;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.DexKitCache;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;

/**
 * Complements {@code ExtraFeaturesHook} with GROUP delivery acknowledgements.
 * The anchor and the command ids (0x2781 / 0x27e5) come from the readonly
 * {@code HideDeliveryReceiptsPatch.kt}.
 *
 * <p>Default OFF and fail-open: when the anchor moved, nothing is hooked.</p>
 */
public class DeliveryReceiptGroupHook extends BaseHook
{
    /** Unique config key; declared here so Config.java stays untouched. */
    private static final String KEY = "block_group_delivery_receipt";

    private static final int GROUP_DELIVERY_LEGACY = 0x2781;
    private static final int GROUP_DELIVERY_NEW = 0x27e5;

    @Override
    public void hook() throws Throwable
    {
        try
        {
            if (!enabled())
            {
                Logger.i("Group delivery receipt block disabled");
                return;
            }

            // The sender is an instance method (List, boolean, int, int, callback); the
            // command id is the third declared parameter (arg index 2 in reflection).
            List<Method> methods = DexKitCache.GetMethods("DeliveryReceiptGroupHook_Ack", () -> bridge.findMethod(FindMethod.create()
                .matcher(MethodMatcher.create()
                    .modifiers(Modifier.PUBLIC | Modifier.FINAL)
                    .returnType("void")
                    .paramCount(5)
                    .addUsingString("seen", StringMatchType.Equals)
                    .addUsingString("data", StringMatchType.Equals)
                    .usingNumbers(GROUP_DELIVERY_LEGACY, GROUP_DELIVERY_NEW)
                )), classLoader);
            if (methods.isEmpty())
            {
                Logger.e("Group delivery ACK anchor not found; skipping");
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
                        Object cmd = chain.getArg(2);
                        if (cmd instanceof Integer)
                        {
                            int id = (Integer)cmd;
                            if (id == GROUP_DELIVERY_LEGACY || id == GROUP_DELIVERY_NEW)
                                return null;
                        }
                        return chain.proceed();
                    });
                    Logger.i("Hooked group delivery ACK sender: " + method);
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
