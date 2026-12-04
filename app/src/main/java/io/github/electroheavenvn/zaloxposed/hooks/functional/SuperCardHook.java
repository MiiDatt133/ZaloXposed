package io.github.electroheavenvn.zaloxposed.hooks.functional;

import android.app.AlertDialog;
import android.content.Context;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;

import org.json.JSONObject;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.enums.StringMatchType;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;
import io.github.electroheavenvn.zaloxposed.utilities.Utils;

/**
 * Best-effort runtime port of the Van Chien {@code SuperCardHelper} Zinstant cards.
 *
 * <p>The original smali injects cards deep inside Zalo's chat view hierarchy and talks to
 * obfuscated local-DB adapters. Those anchors are build-specific, so this class deliberately
 * stays at a framework level: a picker in the ZaloXposed settings builds the same logical
 * payload (bank / friend / reaction / ZCloud / join group / ZStyle / card) before asking
 * Zalo's own Zinstant sender to send it through reflection. No overlay is added to Zalo.</p>
 *
 * <p><b>best-effort, no reliable anchor on this build</b>: when no sender is resolved the card
 * is simply not sent. Default OFF, fail-open, no SMALI and no new dependency.</p>
 */
public class SuperCardHook extends BaseHook
{
    private static final String KEY = "enable_super_card";

    /** Card ids copied from SuperCardHelper's card catalogue. */
    private static final int BANK = 15919;
    private static final int FRIEND = 16321;
    private static final int REACTION = 15543;
    private static final int ZCLOUD = 15723;
    private static final int JOIN_GROUP = 16663;
    private static final int ZSTYLE = 17139;
    private static final int CARD = 16471;

    private static volatile SuperCardHook INSTANCE;

    @Override
    public void hook() throws Throwable
    {
        // The card sender is invoked from the ZaloXposed settings menu, so no
        // overlay bar is attached to Zalo screens.
        INSTANCE = this;
        Logger.i("Super card sender available from settings");
    }

    /** Settings entry point: pick a card type and try to send it. */
    public static void showDialog(Context context)
    {
        try
        {
            if (!enabled())
            {
                Toast.makeText(context, tr("Bật siêu thẻ trước", "Enable super cards first"),
                    Toast.LENGTH_SHORT).show();
                return;
            }
            int[] cards = new int[]{ BANK, FRIEND, REACTION, ZCLOUD, JOIN_GROUP, ZSTYLE, CARD };
            String[] labels = new String[]
            {
                tr("Ngân hàng", "Bank"), tr("Bạn bè", "Friend"), tr("Cảm xúc", "Reaction"),
                "ZCloud", tr("Vào nhóm", "Join group"), "ZStyle", tr("Thẻ", "Card")
            };
            LinearLayout box = new LinearLayout(context);
            box.setOrientation(LinearLayout.VERTICAL);
            int pad = Math.round(16 * context.getResources().getDisplayMetrics().density);
            box.setPadding(pad, pad, pad, pad);
            for (int i = 0; i < cards.length; i++)
            {
                final int id = cards[i];
                android.widget.Button button = new android.widget.Button(context);
                button.setAllCaps(false);
                button.setText(labels[i]);
                button.setOnClickListener(v ->
                {
                    boolean sent = sendCard(id);
                    Toast.makeText(context,
                        sent ? tr("Đã chuyển thẻ cho Zalo", "Card handed to Zalo")
                             : tr("Bản Zalo này không có hàm gửi thẻ", "No card sender found on this build"),
                        Toast.LENGTH_SHORT).show();
                });
                box.addView(button);
            }
            ScrollView scroll = new ScrollView(context);
            scroll.addView(box);
            new AlertDialog.Builder(context)
                .setTitle(tr("Siêu thẻ Zinstant", "Zinstant cards"))
                .setView(scroll)
                .setNegativeButton(tr("Đóng", "Close"), null)
                .show();
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    public static boolean enabled()
    {
        try
        {
            return Boolean.TRUE.equals(Config.get(KEY, false));
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return false;
        }
    }

    private static String tr(String vi, String en) { return Utils.IsEnglish() ? en : vi; }

    /** Builds a Zinstant-like payload and tries every plausible Zalo sender. */
    public static boolean sendCard(int id)
    {
        try
        {
            if (!enabled())
                return false;
            JSONObject payload = new JSONObject();
            payload.put("id", id);
            payload.put("action", "zinstant");
            payload.put("title", labelOf(id));
            payload.put("params", new JSONObject().put("cardId", id));

            SuperCardHook hook = INSTANCE;
            if (hook == null || hook.bridge == null)
            {
                Logger.d("SuperCard: no DexKit bridge, best-effort no-op");
                return false;
            }
            List<MethodData> found = hook.bridge.findMethod(FindMethod.create().matcher(
                MethodMatcher.create().addUsingString("zinstant", StringMatchType.Contains)));
            if (found != null)
            {
                for (MethodData data : found)
                {
                    try
                    {
                        Method m = data.getMethodInstance(hook.classLoader);
                        m.setAccessible(true);
                        for (Class<?> p : m.getParameterTypes())
                        {
                            if (p != JSONObject.class)
                                continue;
                            Object target = java.lang.reflect.Modifier.isStatic(m.getModifiers()) ? null : newInstance(m.getDeclaringClass());
                            if (target == null)
                                continue;
                            Object result = m.invoke(target, payload);
                            Logger.i("SuperCard: sent card " + id + " via " + m);
                            return !Boolean.FALSE.equals(result);
                        }
                    }
                    catch (Throwable ignored) { }
                }
            }
            // Obfuscated local-card messenger from the readonly build (o00.c0(JSONObject)).
            try
            {
                Class<?> clazz = hook.classLoader.loadClass("o00.c0");
                Constructor<?> ctor = clazz.getDeclaredConstructor(JSONObject.class);
                ctor.setAccessible(true);
                ctor.newInstance(payload);
                Logger.i("SuperCard: handed card " + id + " to o00.c0");
                return true;
            }
            catch (Throwable ignored) { }

            // best-effort, no anchor on this build: leave Zalo's chat untouched.
            Logger.d("SuperCard: best-effort, no anchor on this build (card " + id + ")");
            return false;
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return false;
        }
    }

    private static Object newInstance(Class<?> clazz)
    {
        try
        {
            Constructor<?> c = clazz.getDeclaredConstructor();
            c.setAccessible(true);
            return c.newInstance();
        }
        catch (Throwable t)
        {
            return null;
        }
    }

    private static String labelOf(int id)
    {
        switch (id)
        {
            case BANK: return "bank";
            case FRIEND: return "friend";
            case REACTION: return "reaction";
            case ZCLOUD: return "zcloud";
            case JOIN_GROUP: return "join_group";
            case ZSTYLE: return "zstyle";
            case CARD: return "card";
            default: return "unknown";
        }
    }
}
