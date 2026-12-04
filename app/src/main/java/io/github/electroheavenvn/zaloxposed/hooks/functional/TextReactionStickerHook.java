package io.github.electroheavenvn.zaloxposed.hooks.functional;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputFilter;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.MimeTypeMap;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;
import io.github.electroheavenvn.zaloxposed.utilities.Utils;

/**
 * Text-reaction input and photo-to-sticker buttons for Zalo's chat screens.
 *
 * <p>The hooks run at view-inflation level: the reaction sheet gets a small
 * text input, and the media picker / full-screen photo viewer get a sticker
 * button. Both use Zalo's own send APIs through reflection; when an anchor is
 * missing on the current build the corresponding control is simply not added
 * and the app keeps working. Default OFF, gated by the existing sticker switch.</p>
 */
public class TextReactionStickerHook extends BaseHook
{
    private static final String REACTION_SHEET = "com.zing.zalo.ui.widget.reaction.bottomsheet.ExpandReactionPickerBottomSheet";
    private static final String MEDIA_PICKER = "com.zing.zalo.ui.picker.mediapicker.MediaPickerView";
    private static final String PHOTO_PREVIEW = "com.zing.zalo.ui.picker.landingpage.LandingPageView";
    private static final String SEARCH_FIELD = "com.zing.zalo.zdesign.component.SearchField";
    private static final String INPUT_BAR = "com.zing.zalo.ui.chat.widget.inputbar.ChatInputBar";
    private static final String MEDIA_ITEM = "com.zing.zalo.data.mediapicker.model.MediaItem";

    private static final int REACTION_ROW_ID = 0x5a785101;
    private static final int STICKER_BUTTON_ID = 0x5a785102;
    private static final long MAX_IMAGE_BYTES = 50L * 1024L * 1024L;

    @Override
    public void hook() throws Throwable
    {
        if (!enabled())
        {
            Logger.i("Text reaction / photo sticker disabled");
            return;
        }
        hookExpandedReactionPicker();
        hookMediaPicker();
        hookPhotoPreview();
    }

    private static boolean enabled()
    {
        return Boolean.TRUE.equals(Config.get(Config.KEY_SEND_AS_STICKER, false));
    }

    private static String tr(String vi, String en) { return Utils.IsEnglish() ? en : vi; }

    // ------------------------------------------------------------------ hooks

    private void hookExpandedReactionPicker()
    {
        try
        {
            Method onCreate = viewInitMethod(REACTION_SHEET, LinearLayout.class);
            if (onCreate == null)
            {
                Logger.w("Reaction sheet view anchor unavailable");
                return;
            }
            doHook(onCreate, chain ->
            {
                Object result = chain.proceed();
                try
                {
                    Object sheet = chain.getThisObject();
                    Object parent = chain.getArg(1);
                    if (parent instanceof ViewGroup group)
                        installDirectReactionRow(sheet, group);
                }
                catch (Throwable t) { Logger.e(t); }
                return result;
            });
            Logger.i("Text reaction row installed: " + onCreate);
        }
        catch (Throwable t)
        {
            Logger.e("Reaction sheet hook: " + t);
        }
    }

    private void hookMediaPicker()
    {
        try
        {
            Method onCreate = viewInitMethod(MEDIA_PICKER, ViewGroup.class);
            if (onCreate == null)
            {
                Logger.w("Media picker view anchor unavailable");
                return;
            }
            doHook(onCreate, chain ->
            {
                Object result = chain.proceed();
                try
                {
                    Object picker = chain.getThisObject();
                    if (picker instanceof View view)
                        view.post(() -> installPhotoStickerButton(picker, view));
                }
                catch (Throwable t) { Logger.e(t); }
                return result;
            });
            Logger.i("Media picker sticker hook installed: " + onCreate);
        }
        catch (Throwable t)
        {
            Logger.e("Media picker hook: " + t);
        }
    }

    private void hookPhotoPreview()
    {
        try
        {
            Method onCreate = viewInitMethod(PHOTO_PREVIEW, ViewGroup.class);
            if (onCreate == null)
            {
                Logger.w("Photo preview view anchor unavailable");
                return;
            }
            doHook(onCreate, chain ->
            {
                Object result = chain.proceed();
                try
                {
                    installPreviewPhotoStickerButton(chain.getThisObject());
                }
                catch (Throwable t) { Logger.e(t); }
                return result;
            });
            Logger.i("Photo preview sticker hook installed: " + onCreate);
        }
        catch (Throwable t)
        {
            Logger.e("Photo preview hook: " + t);
        }
    }

    /** Finds the view-inflation method by signature; the method name is version-specific. */
    private Method viewInitMethod(String className, Class<?> containerType) throws Exception
    {
        Class<?> clazz = Class.forName(className, false, classLoader);
        Method exact = null;
        Method fallback = null;
        for (Method method : clazz.getDeclaredMethods())
        {
            Class<?>[] p = method.getParameterTypes();
            if (p.length != 3 || p[0] != LayoutInflater.class || p[1] != containerType || p[2] != Bundle.class)
                continue;
            fallback = method;
            if ("q6".equals(method.getName()) || "n5".equals(method.getName()))
            {
                exact = method;
                break;
            }
        }
        Method target = exact != null ? exact : fallback;
        if (target != null)
            target.setAccessible(true);
        return target;
    }

    // ------------------------------------------------------------ text reaction

    private static void installDirectReactionRow(Object sheet, ViewGroup root)
    {
        try
        {
            View anchor = findView(root, SEARCH_FIELD);
            if (anchor == null || !(anchor.getParent() instanceof ViewGroup parent))
                return;
            if (parent.findViewById(REACTION_ROW_ID) != null)
                return;

            Context context = parent.getContext();
            LinearLayout row = new LinearLayout(context);
            row.setId(REACTION_ROW_ID);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(context, 6), 0, 0);

            EditText input = new EditText(context);
            input.setHint(tr("Nhập chữ", "Enter text"));
            input.setTextColor(0xFFB0B0B0);
            input.setHintTextColor(0xFF727273);
            input.setTextSize(14f);
            input.setSingleLine(true);
            input.setFilters(new InputFilter[]{ new InputFilter.LengthFilter(32) });
            input.setImeOptions(4);
            input.setBackgroundColor(0);
            input.setPadding(dp(context, 8), 0, dp(context, 8), 0);
            LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            row.addView(input, inputParams);

            TextView send = new TextView(context);
            send.setText(tr("Gửi", "Send"));
            send.setTextColor(0xFF72B7FE);
            send.setTextSize(13f);
            send.setGravity(0x11);
            send.setPadding(dp(context, 4), 0, dp(context, 4), 0);
            send.setContentDescription(tr("Gửi cảm xúc chữ trực tiếp", "Send a text reaction"));
            row.addView(send, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            send.setOnClickListener(v -> sendTextReaction(sheet, input));
            input.setOnEditorActionListener((v, actionId, event) ->
            {
                if (actionId == 4 || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN))
                {
                    sendTextReaction(sheet, input);
                    return true;
                }
                return false;
            });

            ViewGroup.LayoutParams source = anchor.getLayoutParams();
            int height = source != null && source.height > 0
                ? source.height : dp(context, 52);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, height);
            parent.addView(row, Math.max(0, parent.indexOfChild(anchor)), params);
        }
        catch (Throwable t)
        {
            Logger.e("Direct reaction row: " + t);
        }
    }

    private static void sendTextReaction(Object sheet, EditText input)
    {
        Context context = input.getContext();
        String text = input.getText().toString().trim();
        if (text.isEmpty() || text.codePointCount(0, text.length()) > 32)
        {
            input.setError(tr("Nhập từ 1 đến 32 ký tự", "Enter 1 to 32 characters"));
            return;
        }
        try
        {
            Object message = readField(sheet, "Y1");
            if (message == null)
            {
                toast(context, tr("Không tìm thấy tin nhắn đang chọn.", "No message is selected."));
                return;
            }
            Class<?> reactionClass = Class.forName("zzk", false, classLoaderOf(sheet));
            Constructor<?> ctor = constructorByParams(reactionClass,
                int.class, int.class, int.class, long.class, String.class);
            Object reaction = ctor.newInstance(0, 0, 0, System.currentTimeMillis(), text);

            Class<?> typeClass = Class.forName("ry3", false, classLoaderOf(sheet));
            Class<?> senderClass = Class.forName("rfg", false, classLoaderOf(sheet));
            Method send = staticMethodByParams(senderClass, "D0",
                typeClass, reactionClass, int.class, boolean.class, JSONObject.class);
            send.invoke(null, message, reaction, 6, false, null);

            Method refresh = noArgMethod(sheet.getClass(), "O6");
            if (refresh != null)
                refresh.invoke(sheet);
            toast(context, tr("Đã gửi yêu cầu cảm xúc trực tiếp.", "Text reaction request sent."));
        }
        catch (Throwable t)
        {
            Logger.e("Text reaction send: " + t);
            toast(context, tr("Không gửi được cảm xúc chữ trên phiên bản Zalo này.",
                "Text reactions are unavailable on this Zalo build."));
        }
    }

    // ------------------------------------------------------------ photo sticker

    private static void installPhotoStickerButton(Object picker, View root)
    {
        try
        {
            View inputBar = findView(root, INPUT_BAR);
            if (inputBar == null)
                return;
            Object bar = readField(inputBar, "x");
            if (!(bar instanceof View))
                return;

            Object chat = invokeNoArgs(bar, "h7");
            boolean inChat = Boolean.TRUE.equals(chat == null ? null : invokeNoArgs(chat, "D"));
            if (inChat && bar instanceof ViewGroup group)
                installInlinePhotoStickerButton(picker, group);
            else
                installBottomStickerButton(picker);
        }
        catch (Throwable t)
        {
            Logger.e("Photo sticker button: " + t);
        }
    }

    private static void installInlinePhotoStickerButton(Object owner, ViewGroup bar)
    {
        try
        {
            Object target = readField(bar, "x");
            if (!(target instanceof ViewGroup container))
                return;
            if (container.findViewById(STICKER_BUTTON_ID) != null)
                return;
            Context context = container.getContext();
            TextView button = createStickerButton(context);
            RelativeLayout.LayoutParams params = new RelativeLayout.LayoutParams(
                dp(context, 48), dp(context, 56));
            params.addRule(RelativeLayout.ALIGN_PARENT_END);
            params.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
            params.rightMargin = dp(context, 56);
            button.setLayoutParams(params);
            container.addView(button);
            button.setOnClickListener(v -> sendSelectedPhotoSticker(owner, button));
        }
        catch (Throwable t)
        {
            Logger.e("Inline sticker button: " + t);
        }
    }

    private static void installBottomStickerButton(Object owner)
    {
        try
        {
            Object holder = readField(owner, "W1");
            Object view0 = orElse(readField(holder, "s"), holder);
            Object sendLayout = orElse(readField(holder, "p"), view0);
            Object anchor = orElse(readField(sendLayout, "E"), sendLayout);
            if (!(view0 instanceof View) || !(sendLayout instanceof FrameLayout layout)
                || !(anchor instanceof View anchorView))
                return;
            if (layout.findViewById(STICKER_BUTTON_ID) != null)
                return;
            Context context = layout.getContext();
            TextView button = createStickerButton(context);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                dp(context, 48), dp(context, 50), 0x50);
            params.rightMargin = dp(context, 64);
            button.setLayoutParams(params);
            layout.addView(button);
            layout.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) ->
                positionButton(layout, anchorView, button));
            anchorView.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) ->
                positionButton(layout, anchorView, button));
            layout.post(() -> positionButton(layout, anchorView, button));
            button.setOnClickListener(v -> sendSelectedPhotoSticker(owner, button));
        }
        catch (Throwable t)
        {
            Logger.e("Bottom sticker button: " + t);
        }
    }

    private static void installPreviewPhotoStickerButton(Object preview)
    {
        try
        {
            if (!"CHAT".equals(String.valueOf(readField(preview, "z2"))))
                return;
            Object sendLayout = readField(preview, "g2");
            Object anchor = readField(preview, "q2");
            if (!(sendLayout instanceof FrameLayout layout) || !(anchor instanceof View anchorView))
                return;
            if (layout.findViewById(STICKER_BUTTON_ID) != null)
                return;
            Context context = layout.getContext();
            TextView button = createStickerButton(context);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                dp(context, 40), dp(context, 48), 0x15);
            params.rightMargin = dp(context, 80);
            button.setLayoutParams(params);
            layout.addView(button);
            layout.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) ->
                positionButton(layout, anchorView, button));
            anchorView.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) ->
                positionButton(layout, anchorView, button));
            layout.post(() -> positionButton(layout, anchorView, button));
            button.setOnClickListener(v -> sendSelectedPhotoSticker(preview, button));
        }
        catch (Throwable t)
        {
            Logger.e("Preview sticker button: " + t);
        }
    }

    private static void positionButton(FrameLayout layout, View anchor, TextView button)
    {
        try
        {
            if (layout.getWidth() == 0 || anchor.getWidth() == 0)
                return;
            ViewGroup.LayoutParams params = button.getLayoutParams();
            if (!(params instanceof FrameLayout.LayoutParams lp))
                return;
            int margin = Math.max(0, layout.getRight() - layout.getPaddingRight() - anchor.getLeft())
                + dp(button.getContext(), 8);
            if (lp.rightMargin != margin)
            {
                lp.rightMargin = margin;
                button.setLayoutParams(lp);
            }
        }
        catch (Throwable t)
        {
            Logger.e("Sticker button position: " + t);
        }
    }

    private static TextView createStickerButton(Context context)
    {
        TextView button = new TextView(context);
        button.setId(STICKER_BUTTON_ID);
        button.setText("Sticker");
        button.setTextColor(0xFFFFFFFF);
        button.setTextSize(13f);
        button.setGravity(0x11);
        button.setContentDescription(tr("Gửi ảnh đã chọn thành sticker", "Send the selected photo as a sticker"));
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xFF172C45);
        background.setCornerRadius(dp(context, 14));
        button.setBackground(background);
        return button;
    }

    private static void sendSelectedPhotoSticker(Object owner, TextView button)
    {
        Context context = button.getContext();
        try
        {
            Object chat = invokeNoArgs(owner, "h7");
            if (!Boolean.TRUE.equals(chat == null ? null : invokeNoArgs(chat, "D")))
            {
                toast(context, tr("Chỉ dùng được khi gửi trong cuộc trò chuyện.",
                    "Only available while sending in a conversation."));
                return;
            }
            Object selectedList = invokeNoArgs(owner, "g7");
            if (!(selectedList instanceof List<?> list) || list.isEmpty())
            {
                toast(context, tr("Chọn một ảnh trước khi bấm Sticker.", "Pick a photo first."));
                return;
            }
            if (list.size() != 1)
            {
                toast(context, tr("Chỉ gửi một ảnh mỗi lần.", "Only one photo can be sent at a time."));
                return;
            }
            Object item = list.get(0);
            Object target = readField(item, "M1");
            if (target != null)
                target = readField(target, "a");
            if (target != null)
                target = readField(target, "M1");
            String path = target == null ? "" : asString(readField(target, "b"));

            Class<?> mediaItem = Class.forName(MEDIA_ITEM, false, classLoaderOf(item));
            if (!mediaItem.isInstance(item))
            {
                toast(context, tr("Không nhận diện được ảnh đã chọn.", "Selected photo was not recognised."));
                return;
            }
            Class<?> helper = Class.forName("t0g", false, classLoaderOf(item));
            Method uriMethod = staticMethodByParams(helper, "o", mediaItem);
            if (uriMethod == null)
                throw new IllegalStateException("Photo URI helper not found");
            String uri = asString(uriMethod.invoke(null, item));
            if (uri == null || uri.trim().isEmpty())
            {
                toast(context, tr("Không được địa chỉ ảnh đã chọn.", "Selected photo has no address."));
                return;
            }
            button.setEnabled(false);
            Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
            new Thread(() ->
            {
                try
                {
                    String local = resolveStickerPath(app, uri);
                    button.post(() -> sendResolvedPhotoSticker(path, local, button));
                }
                catch (Throwable t)
                {
                    Logger.e("Photo sticker source: " + t);
                    button.post(() ->
                    {
                        button.setEnabled(true);
                        toast(context, tr("Không đọc được ảnh. Hãy tải/lưu ảnh vào máy rồi thử lại.",
                            "Could not read the image. Download or save it first."));
                    });
                }
            }, "ZaloXposedPhotoSticker").start();
        }
        catch (Throwable t)
        {
            Logger.e("Selected photo sticker: " + t);
            toast(context, tr("Không được địa chỉ ảnh đã chọn.", "Selected photo has no address."));
        }
    }

    private static void sendResolvedPhotoSticker(String selected, String localPath, TextView button)
    {
        Context context = button.getContext();
        try
        {
            Object sticker = Class.forName("vwn", false, classLoaderOf(button))
                .getDeclaredConstructor().newInstance();
            Class<?> infoClass = Class.forName("g47", false, classLoaderOf(button));
            Constructor<?> infoCtor = constructorByParams(infoClass, int.class, int.class, int.class);
            Object info = infoCtor.newInstance(0, 68, 4);
            Field infoField = findField(sticker.getClass(), "f");
            if (infoField != null)
            {
                infoField.setAccessible(true);
                infoField.set(sticker, info);
            }

            Class<?> senderClass = Class.forName("nxn", false, classLoaderOf(button));
            Method send = staticMethodByParams(senderClass, "M",
                String.class, String.class, String.class, sticker.getClass(),
                String.class, boolean.class, boolean.class);
            send.invoke(null, selected, localPath, "", sticker, "", true, true);
            toast(context, tr("Đang gửi ảnh bằng luồng sticker của Zalo.", "Sending via Zalo's sticker pipeline."));
        }
        catch (Throwable t)
        {
            Logger.e("Photo sticker send: " + t);
            button.setEnabled(true);
            toast(context, tr("Không gửi được ảnh bằng luồng sticker.", "Could not send the photo as a sticker."));
        }
    }

    /** Turns a content:// or file:// URI into a readable local path. */
    private static String resolveStickerPath(Context context, String value) throws Exception
    {
        Uri uri = Uri.parse(value);
        String scheme = uri.getScheme();
        if (scheme != null && scheme.equalsIgnoreCase("file"))
            return uri.getPath();
        if (scheme == null || !scheme.equalsIgnoreCase("content"))
            throw new IllegalStateException("Photo must be downloaded first; scheme=" + scheme);

        String type = context.getContentResolver().getType(uri);
        if (type != null && !type.startsWith("image/"))
            throw new IllegalStateException("Not an image URI");
        String extension = type == null ? null
            : MimeTypeMap.getSingleton().getExtensionFromMimeType(type);
        if (extension == null || !extension.matches("[a-zA-Z0-9]{1,8}"))
            extension = "jpg";

        File folder = new File(context.getCacheDir(), "zx-photo-stickers");
        if (!folder.isDirectory() && !folder.mkdirs())
            throw new IllegalStateException("Cannot create sticker cache");
        long cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L;
        File[] oldFiles = folder.listFiles();
        if (oldFiles != null)
            for (File file : oldFiles)
                if (file.isFile() && file.getName().startsWith("photo-") && file.lastModified() < cutoff)
                    file.delete();

        File target = File.createTempFile("photo-", "." + extension, folder);
        try (InputStream in = context.getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(target))
        {
            if (in == null)
                throw new IllegalStateException("Image provider returned no stream");
            byte[] buffer = new byte[32768];
            long total = 0L;
            for (int read; (read = in.read(buffer)) > 0; )
            {
                total += read;
                if (total > MAX_IMAGE_BYTES)
                    throw new IllegalStateException("Image exceeds 50 MiB");
                out.write(buffer, 0, read);
            }
            if (total == 0L)
                throw new IllegalStateException("Image is empty");
            return target.getAbsolutePath();
        }
        catch (Throwable t)
        {
            target.delete();
            throw t;
        }
    }

    // ----------------------------------------------------------------- helpers

    private static View findView(View root, String className)
    {
        if (root == null)
            return null;
        if (className.equals(root.getClass().getName()))
            return root;
        if (root instanceof ViewGroup group)
            for (int i = 0; i < group.getChildCount(); i++)
            {
                View found = findView(group.getChildAt(i), className);
                if (found != null)
                    return found;
            }
        return null;
    }

    private static ClassLoader classLoaderOf(Object object)
    {
        return object == null ? TextReactionStickerHook.class.getClassLoader()
            : object.getClass().getClassLoader();
    }

    private static Field findField(Class<?> clazz, String name)
    {
        for (Class<?> current = clazz; current != null && current != Object.class;
             current = current.getSuperclass())
            try
            {
                return current.getDeclaredField(name);
            }
            catch (Throwable ignored) { }
        return null;
    }

    private static Object readField(Object object, String name)
    {
        if (object == null)
            return null;
        try
        {
            Field field = findField(object.getClass(), name);
            if (field == null)
                return null;
            field.setAccessible(true);
            return field.get(object);
        }
        catch (Throwable ignored)
        {
            return null;
        }
    }

    private static Object invokeNoArgs(Object object, String name)
    {
        Method method = noArgMethod(object == null ? null : object.getClass(), name);
        if (method == null)
            return null;
        try
        {
            return method.invoke(object);
        }
        catch (Throwable ignored)
        {
            return null;
        }
    }

    private static Method noArgMethod(Class<?> clazz, String name)
    {
        if (clazz == null || name == null)
            return null;
        for (Class<?> current = clazz; current != null && current != Object.class;
             current = current.getSuperclass())
            for (Method method : current.getDeclaredMethods())
                if (name.equals(method.getName()) && method.getParameterCount() == 0)
                {
                    method.setAccessible(true);
                    return method;
                }
        return null;
    }

    private static Constructor<?> constructorByParams(Class<?> clazz, Class<?>... params)
    {
        Constructor<?> found = null;
        for (Constructor<?> constructor : clazz.getDeclaredConstructors())
        {
            if (constructor.getParameterCount() != params.length)
                continue;
            Class<?>[] actual = constructor.getParameterTypes();
            boolean match = true;
            for (int i = 0; i < params.length; i++)
                if (actual[i] != params[i])
                {
                    match = false;
                    break;
                }
            if (match)
            {
                found = constructor;
                break;
            }
        }
        if (found != null)
            found.setAccessible(true);
        return found;
    }

    private static Method staticMethodByParams(Class<?> clazz, String name, Class<?>... params)
    {
        for (Method method : clazz.getDeclaredMethods())
        {
            if (!Modifier.isStatic(method.getModifiers()) || !name.equals(method.getName())
                || method.getParameterCount() != params.length)
                continue;
            Class<?>[] actual = method.getParameterTypes();
            boolean match = true;
            for (int i = 0; i < params.length; i++)
                if (actual[i] != params[i])
                {
                    match = false;
                    break;
                }
            if (match)
            {
                method.setAccessible(true);
                return method;
            }
        }
        return null;
    }

    private static Object orElse(Object value, Object fallback) { return value != null ? value : fallback; }

    private static String asString(Object value) { return value instanceof String ? (String)value : ""; }

    private static int dp(Context context, int value)
    {
        return Math.round(android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_DIP, value,
            context.getResources().getDisplayMetrics()));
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
