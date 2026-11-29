package io.github.electroheavenvn.zaloxposed.utilities;

import android.content.Context;
import android.content.res.AssetManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.settingsmenu.ListSelectionSettingFeature;

/**
 * Reads the downloadable font catalogue from the module's assets.
 *
 * <p>The catalogue is data, not code: editing {@code assets/font.json} is
 * enough to add another font or point the downloads at a different host.</p>
 */
public final class FontCatalog
{
    private FontCatalog() { }

    public static final class Entry
    {
        public final String name;
        public final String path;
        public final String fileName;

        Entry(String name, String path, String fileName)
        {
            this.name = name;
            this.path = path;
            this.fileName = fileName;
        }

        public String url(Context context)
        {
            String base = baseUrl(context);
            return base.endsWith("/") ? base + path : base + "/" + path;
        }
    }

    private static JSONObject catalog;
    private static List<Entry> fonts;
    private static Entry emoji;

    private static synchronized JSONObject catalog(Context context)
    {
        if (catalog != null)
            return catalog;
        try
        {
            AssetManager assets = BaseHook.getModuleAssets();
            InputStream input = assets != null
                ? assets.open("font.json")
                : context.getAssets().open("font.json");
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) != -1)
                output.write(buffer, 0, count);
            input.close();
            JSONObject parsed = new JSONObject(new String(output.toByteArray(), StandardCharsets.UTF_8));
            if (parsed.optJSONArray("fonts") == null && parsed.optJSONObject("emoji") == null)
                return parsed; // keep retrying; module assets may not be ready yet
            catalog = parsed;
            return catalog;
        }
        catch (Throwable t)
        {
            Logger.e("Cannot read font catalogue: " + t.getMessage());
            return new JSONObject();
        }
    }

    public static String baseUrl(Context context)
    {
        return catalog(context).optString("baseUrl",
            "https://raw.githubusercontent.com/soctrungkien/ZaloXposed/main/download/");
    }

    private static Entry entry(JSONObject object)
    {
        if (object == null)
            return null;
        String name = object.optString("name", "");
        String path = object.optString("path", "");
        String fileName = object.optString("fileName", path.substring(path.lastIndexOf('/') + 1));
        if (name.isEmpty() || path.isEmpty())
            return null;
        return new Entry(name, path, fileName);
    }

    public static synchronized Entry emoji(Context context)
    {
        if (emoji == null)
            emoji = entry(catalog(context).optJSONObject("emoji"));
        return emoji;
    }

    public static synchronized List<Entry> fonts(Context context)
    {
        if (fonts != null && !fonts.isEmpty())
            return fonts;
        List<Entry> result = new ArrayList<>();
        JSONArray array = catalog(context).optJSONArray("fonts");
        if (array != null)
        {
            for (int i = 0; i < array.length(); i++)
            {
                Entry entry = entry(array.optJSONObject(i));
                if (entry != null)
                    result.add(entry);
            }
        }
        if (!result.isEmpty())
            fonts = result;
        return result;
    }

    public static List<ListSelectionSettingFeature.Selection> fontSelections(Context context)
    {
        List<Entry> entries = fonts(context);
        List<ListSelectionSettingFeature.Selection> result = new ArrayList<>();
        for (Entry entry : entries)
            result.add(new ListSelectionSettingFeature.Selection(entry.name, entry.fileName, true));
        return result;
    }

    public static Entry find(Context context, String fileName)
    {
        for (Entry entry : fonts(context))
            if (entry.fileName.equals(fileName))
                return entry;
        return null;
    }
}
