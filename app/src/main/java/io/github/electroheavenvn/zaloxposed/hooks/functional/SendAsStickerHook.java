package io.github.electroheavenvn.zaloxposed.hooks.functional;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.enums.StringMatchType;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.CustomFont;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;
import io.github.electroheavenvn.zaloxposed.utilities.S;

/**
 * Optional button in photo/gallery screens that turns the next sent photo into
 * a custom sticker. The sticker payload patch is best-effort: if Zalo's send
 * path is not recognised, the photo is sent normally.
 */
public class SendAsStickerHook extends BaseHook
{
    private static final String TAG_BUTTON = "zxp_btn_send_as_sticker";
    private static final AtomicBoolean ARMED = new AtomicBoolean(false);

    public static final class WebpResult
    {
        public final File file;
        public final int width;
        public final int height;

        WebpResult(File file, int width, int height)
        {
            this.file = file;
            this.width = width;
            this.height = height;
        }
    }

    @Override
    public void hook()
    {
        try
        {
            Method onCreate = Activity.class.getDeclaredMethod("onCreate", Bundle.class);
            doHook(onCreate, chain ->
            {
                Object result = chain.proceed();
                try
                {
                    if (chain.getThisObject() instanceof Activity activity)
                    {
                        String name = activity.getClass().getName().toLowerCase(Locale.ROOT);
                        if (name.contains("photo") || name.contains("gallery") || name.contains("picker")
                            || name.contains("media") || name.contains("image"))
                            activity.getWindow().getDecorView().post(() -> attachButton(activity));
                    }
                }
                catch (Throwable t)
                {
                    Logger.e("Send-as-sticker button: " + t);
                }
                return result;
            });
            hookSendPayload();
            Logger.i("Send-as-sticker hook installed");
        }
        catch (Throwable t)
        {
            Logger.e("Send-as-sticker setup failed: " + t);
        }
    }

    private static void attachButton(Activity activity)
    {
        try
        {
            if (!Boolean.TRUE.equals(Config.get(Config.KEY_SEND_AS_STICKER, false)))
                return;
            ViewGroup root = activity.findViewById(android.R.id.content);
            if (root == null || root.findViewWithTag(TAG_BUTTON) != null)
                return;
            TextView button = new TextView(activity);
            button.setTag(TAG_BUTTON);
            button.setTextColor(Color.WHITE);
            button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            button.setGravity(Gravity.CENTER);
            int padH = dp(activity, 12);
            int padV = dp(activity, 6);
            button.setPadding(padH, padV, padH, padV);
            button.setElevation(dp(activity, 4));
            style(button, activity, ARMED.get());
            button.setOnClickListener(v ->
            {
                boolean next = !ARMED.get();
                ARMED.set(next);
                style(button, activity, next);
                toast(activity, S.tr(next ? "stickerArmed" : "stickerDisarmed"));
            });
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.gravity = Gravity.TOP | Gravity.END;
            params.topMargin = dp(activity, 56);
            params.rightMargin = dp(activity, 12);
            root.addView(button, params);
        }
        catch (Throwable t)
        {
            Logger.e("Cannot attach sticker button: " + t);
        }
    }

    private static void style(TextView button, Context context, boolean active)
    {
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(context, 18));
        background.setColor(Color.parseColor(active ? "#0068FF" : "#B31E1E1E"));
        background.setStroke(dp(context, 1), Color.parseColor(active ? "#66B2FF" : "#66FFFFFF"));
        button.setBackground(background);
        button.setText(active ? "✓ " + S.tr("stickerButton") : S.tr("stickerButton"));
    }

    private static int dp(Context context, int value)
    {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
            context.getResources().getDisplayMetrics()));
    }

    /** Converts an image to a 512px WebP sticker file. */
    public static WebpResult convertToWebp(File input, File cacheDir)
    {
        try
        {
            Bitmap original = BitmapFactory.decodeFile(input.getAbsolutePath());
            if (original == null)
                return null;
            float scale = Math.min(Math.min(512f / original.getWidth(), 512f / original.getHeight()), 1.0f);
            int width = Math.max(1, Math.round(original.getWidth() * scale));
            int height = Math.max(1, Math.round(original.getHeight() * scale));
            Bitmap resized = scale < 1.0f
                ? Bitmap.createScaledBitmap(original, width, height, true) : original;
            if (resized != original)
                original.recycle();
            File output = new File(cacheDir, "zsticker_" + System.currentTimeMillis() + ".webp");
            Bitmap.CompressFormat format = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                ? Bitmap.CompressFormat.WEBP_LOSSY : Bitmap.CompressFormat.WEBP;
            try (FileOutputStream stream = new FileOutputStream(output))
            {
                resized.compress(format, 85, stream);
            }
            resized.recycle();
            return new WebpResult(output, width, height);
        }
        catch (Throwable t)
        {
            Logger.e("Sticker WebP conversion failed: " + t);
            return null;
        }
    }

    /** Patches a Zalo send payload into a custom-sticker message. */
    public static void patchStickerPayload(JSONObject payload, String url, int width, int height)
    {
        try
        {
            JSONObject webp = new JSONObject();
            webp.put("width", width);
            webp.put("height", height);
            webp.put("url", url);
            JSONObject jcp = new JSONObject();
            jcp.put("pStickerType", 1);
            JSONObject ext = new JSONObject();
            ext.put("sSrcStr", "");
            ext.put("sSrcType", -1);
            JSONObject properties = new JSONObject();
            properties.put("subType", 0);
            properties.put("color", -1);
            properties.put("size", -1);
            properties.put("type", 3);
            properties.put("ext", ext.toString());
            payload.put("oriUrl", url);
            payload.put("hdUrl", url);
            payload.put("webp", webp.toString());
            payload.put("jcp", jcp.toString());
            payload.put("properties", properties.toString());
            ARMED.set(false);
            Logger.i("Sticker payload patched: " + url);
        }
        catch (Throwable t)
        {
            Logger.e("Cannot patch sticker payload: " + t);
        }
    }

    private void hookSendPayload()
    {
        try
        {
            List<MethodData> methods = bridge.findMethod(FindMethod.create()
                .matcher(MethodMatcher.create()
                    .addUsingString("oriUrl", StringMatchType.Equals)));
            for (MethodData data : methods)
            {
                Method method = data.getMethodInstance(classLoader);
                doHook(method, chain ->
                {
                    if (!Boolean.TRUE.equals(Config.get(Config.KEY_SEND_AS_STICKER, false)) || !ARMED.get())
                        return chain.proceed();
                    try
                    {
                        List<Object> args = chain.getArgs();
                        JSONObject payload = null;
                        String url = null;
                        int width = 0;
                        int height = 0;
                        for (Object arg : args)
                        {
                            if (arg instanceof JSONObject object && payload == null)
                                payload = object;
                            else if (arg instanceof String value && value.startsWith("http") && url == null)
                                url = value;
                            else if (arg instanceof Integer number)
                            {
                                if (width == 0) width = number;
                                else if (height == 0) height = number;
                            }
                        }
                        if (payload != null && url != null)
                            patchStickerPayload(payload, url, Math.max(width, 512), Math.max(height, 512));
                    }
                    catch (Throwable t)
                    {
                        Logger.e("Sticker payload hook: " + t);
                    }
                    return chain.proceed();
                });
            }
            Logger.i("Sticker payload hooks: " + methods.size());
        }
        catch (Throwable t)
        {
            Logger.e("Sticker payload hook setup failed: " + t);
        }
    }

    private static void toast(Context context, String message)
    {
        try
        {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
        }
        catch (Throwable ignored) { }
    }
}
