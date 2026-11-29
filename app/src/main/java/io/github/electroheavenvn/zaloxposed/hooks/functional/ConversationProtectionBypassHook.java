package io.github.electroheavenvn.zaloxposed.hooks.functional;

import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Method;
import java.util.List;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;

/**
 * Lifts Zalo's "protected conversation" restrictions so screenshots,
 * screen recording, forwarding, copying and media saving keep working in
 * conversations that normally block them.
 *
 * <p>The state is exposed through two methods: a boolean predicate and a
 * Kotlin flow. Both are forced to {@code false} while the setting is on.</p>
 */
public class ConversationProtectionBypassHook extends BaseHook
{
    private Object falseFlow;

    @Override
    public void hook() throws Throwable
    {
        if (!Config.getBypassConversationProtection())
            return;
        hookPredicate();
        hookFlow();
    }

    private void hookPredicate()
    {
        try
        {
            List<MethodData> methods = bridge.findMethod(FindMethod.create()
                .matcher(MethodMatcher.create()
                    .returnType("boolean")
                    .paramTypes("java.lang.String")
                    .addInvoke(MethodMatcher.create().name("get"))
                    .addInvoke(MethodMatcher.create().name("getValue"))));

            for (MethodData data : methods)
            {
                try
                {
                    Method method = data.getMethodInstance(classLoader);
                    module.hook(method).intercept(chain ->
                        Config.getBypassConversationProtection()
                            ? Boolean.FALSE
                            : chain.proceed());
                    Logger.i("Hooking conversation protection predicate: " + method);
                }
                catch (Throwable t)
                {
                    Logger.e(t);
                }
            }
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    private void hookFlow()
    {
        try
        {
            List<MethodData> methods = bridge.findMethod(FindMethod.create()
                .matcher(MethodMatcher.create()
                    .returnType("kotlinx.coroutines.flow.Flow")
                    .paramTypes("java.lang.String")
                    .addInvoke(MethodMatcher.create().name("computeIfAbsent"))));

            for (MethodData data : methods)
            {
                try
                {
                    Method method = data.getMethodInstance(classLoader);
                    module.hook(method).intercept(chain ->
                    {
                        if (!Config.getBypassConversationProtection())
                            return chain.proceed();
                        Object flow = falseFlow();
                        return flow != null ? flow : chain.proceed();
                    });
                    Logger.i("Hooking conversation protection flow: " + method);
                }
                catch (Throwable t)
                {
                    Logger.e(t);
                }
            }
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    /** Builds {@code flowOf(false)} once; returns null when the builder is unavailable. */
    private Object falseFlow()
    {
        if (falseFlow != null)
            return falseFlow;
        try
        {
            Class<?> flowKt = Class.forName("kotlinx.coroutines.flow.FlowKt", false, classLoader);
            for (Method method : flowKt.getDeclaredMethods())
            {
                if (!"flowOf".equals(method.getName()) || method.getParameterCount() != 1)
                    continue;
                method.setAccessible(true);
                Class<?> parameter = method.getParameterTypes()[0];
                Object argument = parameter.isArray()
                    ? new Object[]{Boolean.FALSE}
                    : Boolean.FALSE;
                if (!parameter.isArray() && parameter.isPrimitive())
                    continue;
                Object value = method.invoke(null, argument);
                if (value != null)
                {
                    falseFlow = value;
                    break;
                }
            }
        }
        catch (Throwable t)
        {
            Logger.e("Cannot build false flow: " + t.getMessage());
        }
        return falseFlow;
    }
}
