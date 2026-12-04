package io.github.electroheavenvn.zaloxposed.utilities.bot;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import io.github.electroheavenvn.zaloxposed.utilities.Logger;
import io.github.electroheavenvn.zaloxposed.utilities.Utils;

/**
 * Small persistent store for the optional chat command engine.
 *
 * <p>Values are plain text and live in the module's own directory. A failed
 * read or write only loses persistence; the in-memory copy keeps working.</p>
 *
 * <p>Added keys (roles 2/4/5, NameServer style, admin/owner sync, timed mutes)
 * all default to the previous behaviour, so existing installations are
 * unchanged until a command explicitly opts in.</p>
 */
public final class BotStore
{
    private static final String FILE_NAME = "bot_engine.properties";
    private static final String PREFIX_KEY = "prefix";
    private static final String CUSTOM_KEY = "custom.";
    private static final String ROLE_KEY = "role.";
    private static final String ADMIN_KEY = "admin.";
    private static final String OWNER_KEY = "owner.";
    private static final String MUTE_KEY = "mute.";
    private static final String STYLE_NS_COLOR = "style.ns.color";
    private static final String STYLE_NS_SIZE = "style.ns.size";
    private static final String STYLE_TEXT_SIZE = "style.text.size";
    private static final String STYLE_BOLD = "style.bold";
    private static final String STYLE_ITALIC = "style.italic";
    private static final String STYLE_ITALIC_ALL = "style.italic.all";
    private static final String STYLE_UNDERLINE = "style.underline";
    private static final String STYLE_UNDERLINE_ALL = "style.underline.all";
    private static final String STYLE_ICON = "style.icon";
    private static final String MODERATION_KEY = "moderation.enabled";
    private static final String DEFAULT_PREFIX = "!";

    /** No colour selected; Zalo keeps its normal text colour. */
    public static final int NO_COLOR = -1;
    /** Maximum number of admin ids kept per conversation. */
    private static final int MAX_ADMINS = 100;

    /** Zalo's default whitelist, used by the {@code style color} command. */
    private static final Map<String, Integer> COLOR_NAMES = new HashMap<>();
    static
    {
        COLOR_NAMES.put("gr", 0x15a85f);
        COLOR_NAMES.put("green", 0x15a85f);
        COLOR_NAMES.put("r", 0xdb342e);
        COLOR_NAMES.put("red", 0xdb342e);
        COLOR_NAMES.put("yl", 0xf7b503);
        COLOR_NAMES.put("yellow", 0xf7b503);
        COLOR_NAMES.put("or", 0xf27806);
        COLOR_NAMES.put("orange", 0xf27806);
        COLOR_NAMES.put("bl", 0x050a19);
        COLOR_NAMES.put("black", 0x050a19);
    }

    private static final Properties VALUES = new Properties();
    private static boolean loaded;

    private BotStore() { }

    private static synchronized void ensureLoaded()
    {
        if (loaded)
            return;
        loaded = true;
        File file = storeFile();
        if (file == null || !file.isFile())
            return;
        try (FileInputStream in = new FileInputStream(file))
        {
            VALUES.load(in);
        }
        catch (IOException | RuntimeException e)
        {
            Logger.e("Could not read bot settings", e);
        }
    }

    private static File storeFile()
    {
        String dir = Utils.GetZaloXposedDir();
        if (dir == null || dir.isEmpty())
            return null;
        return new File(dir, FILE_NAME);
    }

    private static synchronized void save()
    {
        File file = storeFile();
        if (file == null)
            return;
        try
        {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists())
                parent.mkdirs();
            try (FileOutputStream out = new FileOutputStream(file, false))
            {
                VALUES.store(out, "chat command settings");
            }
        }
        catch (IOException | RuntimeException e)
        {
            Logger.e("Could not save bot settings", e);
        }
    }

    private static void set(String key, String value)
    {
        try
        {
            ensureLoaded();
            if (value == null || value.isEmpty())
                VALUES.remove(key);
            else
                VALUES.setProperty(key, value);
            save();
        }
        catch (Throwable t)
        {
            Logger.e("Could not update bot setting " + key, t);
        }
    }

    private static String get(String key, String fallback)
    {
        try
        {
            ensureLoaded();
            String value = VALUES.getProperty(key);
            return value == null || value.isEmpty() ? fallback : value;
        }
        catch (Throwable t)
        {
            Logger.e("Could not read bot setting " + key, t);
            return fallback;
        }
    }

    // ------------------------------------------------------------------
    // Existing API (unchanged semantics)
    // ------------------------------------------------------------------

    public static synchronized String getPrefix()
    {
        ensureLoaded();
        String value = VALUES.getProperty(PREFIX_KEY);
        if (value == null || value.isEmpty())
            return DEFAULT_PREFIX;
        return value;
    }

    public static synchronized void setPrefix(String prefix)
    {
        if (prefix == null || prefix.isEmpty())
            return;
        ensureLoaded();
        VALUES.setProperty(PREFIX_KEY, prefix);
        save();
    }

    public static synchronized String getCustom(String name)
    {
        ensureLoaded();
        if (name == null)
            return null;
        return VALUES.getProperty(CUSTOM_KEY + name.toLowerCase(Locale.ROOT));
    }

    public static synchronized Map<String, String> getCustoms()
    {
        ensureLoaded();
        Map<String, String> result = new HashMap<>();
        for (String key : VALUES.stringPropertyNames())
        {
            if (key.startsWith(CUSTOM_KEY))
                result.put(key.substring(CUSTOM_KEY.length()), VALUES.getProperty(key));
        }
        return result;
    }

    public static synchronized void setCustom(String name, String response)
    {
        if (name == null || name.isEmpty() || response == null || response.isEmpty())
            return;
        ensureLoaded();
        VALUES.setProperty(CUSTOM_KEY + name.toLowerCase(Locale.ROOT), response);
        save();
    }

    public static synchronized void clearCustoms()
    {
        ensureLoaded();
        for (String key : VALUES.stringPropertyNames())
        {
            if (key.startsWith(CUSTOM_KEY) || key.startsWith(ROLE_KEY))
                VALUES.remove(key);
        }
        save();
    }

    /**
     * Roles are local labels: 0 blocked, 1 member, 2 group admin, 3 bot
     * operator, 4 high admin, 5 bot leader. Older installations only ever
     * stored 0, 1 or 3, which keep their original meaning.
     */
    public static synchronized int getRole(String userId)
    {
        ensureLoaded();
        if (userId == null)
            return 1;
        try
        {
            String value = VALUES.getProperty(ROLE_KEY + userId, "1");
            int role = Integer.parseInt(value);
            if (role < 0 || role > 5)
                return 1;
            return role;
        }
        catch (NumberFormatException ignored)
        {
            return 1;
        }
    }

    public static synchronized void setRole(String userId, int role)
    {
        if (userId == null)
            return;
        ensureLoaded();
        VALUES.setProperty(ROLE_KEY + userId, Integer.toString(Math.max(0, Math.min(5, role))));
        save();
    }

    // ------------------------------------------------------------------
    // NameServer reply style. Everything defaults to "off"/neutral.
    // ------------------------------------------------------------------

    /** 0xRRGGBB, or {@link #NO_COLOR} when the name uses the normal colour. */
    public static synchronized int getNsColor()
    {
        return parseColor(get(STYLE_NS_COLOR, ""));
    }

    public static synchronized void setNsColor(int rgb)
    {
        set(STYLE_NS_COLOR, rgb < 0 ? "" : String.format(Locale.ROOT, "%06x", rgb & 0xFFFFFF));
    }

    /** Accepts a short name (gr/r/yl/or/bl) or a six digit hex colour. */
    public static synchronized boolean setNsColorName(String value)
    {
        int color = parseColor(value);
        if (color < 0)
            return false;
        setNsColor(color);
        return true;
    }

    /** Font token for the name, 0 when unset. */
    public static synchronized int getNsSize()
    {
        return parseSize(get(STYLE_NS_SIZE, "0"));
    }

    public static synchronized void setNsSize(int size)
    {
        set(STYLE_NS_SIZE, size <= 0 ? "" : Integer.toString(parseSize(Integer.toString(size))));
    }

    /** Font token for the reply body, 0 when unset. */
    public static synchronized int getTextSize()
    {
        return parseSize(get(STYLE_TEXT_SIZE, "0"));
    }

    public static synchronized void setTextSize(int size)
    {
        set(STYLE_TEXT_SIZE, size <= 0 ? "" : Integer.toString(parseSize(Integer.toString(size))));
    }

    public static synchronized boolean isStyleBold()
    {
        return Boolean.parseBoolean(get(STYLE_BOLD, "false"));
    }

    public static synchronized void setStyleBold(boolean value)
    {
        set(STYLE_BOLD, value ? "true" : "");
    }

    public static synchronized boolean isStyleItalic()
    {
        return Boolean.parseBoolean(get(STYLE_ITALIC, "false"));
    }

    public static synchronized void setStyleItalic(boolean value)
    {
        set(STYLE_ITALIC, value ? "true" : "");
    }

    /** "trueall" also italicises the reply body, not just the NameServer name. */
    public static synchronized boolean isStyleItalicAll()
    {
        return Boolean.parseBoolean(get(STYLE_ITALIC_ALL, "false"));
    }

    public static synchronized void setStyleItalicAll(boolean value)
    {
        set(STYLE_ITALIC_ALL, value ? "true" : "");
    }

    public static synchronized boolean isStyleUnderline()
    {
        return Boolean.parseBoolean(get(STYLE_UNDERLINE, "false"));
    }

    public static synchronized void setStyleUnderline(boolean value)
    {
        set(STYLE_UNDERLINE, value ? "true" : "");
    }

    /** "trueall"/"text" also underlines the reply body. */
    public static synchronized boolean isStyleUnderlineAll()
    {
        return Boolean.parseBoolean(get(STYLE_UNDERLINE_ALL, "false"));
    }

    public static synchronized void setStyleUnderlineAll(boolean value)
    {
        set(STYLE_UNDERLINE_ALL, value ? "true" : "");
    }

    public static synchronized boolean isStyleIcon()
    {
        return Boolean.parseBoolean(get(STYLE_ICON, "false"));
    }

    public static synchronized void setStyleIcon(boolean value)
    {
        set(STYLE_ICON, value ? "true" : "");
    }

    /** True only after the user explicitly enabled at least one style. */
    public static synchronized boolean isStylingEnabled()
    {
        try
        {
            return getNsColor() >= 0 || getNsSize() > 0 || getTextSize() > 0
                || isStyleBold() || isStyleItalic() || isStyleUnderline() || isStyleIcon();
        }
        catch (Throwable t)
        {
            Logger.e("Could not read bot style settings", t);
            return false;
        }
    }

    /** Best-effort reflection moderation. Off by default so nothing is guessed. */
    public static synchronized boolean isModerationEnabled()
    {
        return Boolean.parseBoolean(get(MODERATION_KEY, "false"));
    }

    public static synchronized void setModerationEnabled(boolean value)
    {
        set(MODERATION_KEY, value ? "true" : "");
    }

    /** Parses a colour name or #RRGGBB/RRGGBB; -1 means "not set". */
    public static int parseColor(String value)
    {
        if (value == null)
            return NO_COLOR;
        String text = value.trim().toLowerCase(Locale.ROOT);
        if (text.isEmpty())
            return NO_COLOR;
        try
        {
            Integer named = COLOR_NAMES.get(text);
            if (named != null)
                return named;
            if (text.startsWith("#"))
                text = text.substring(1);
            if (text.length() != 6)
                return NO_COLOR;
            int color = Integer.parseInt(text, 16);
            return (color & 0xFFFFFF) == 0 ? 0 : color & 0xFFFFFF;
        }
        catch (RuntimeException e)
        {
            return NO_COLOR;
        }
    }

    /** Zalo's useful range; 0 means "unset". */
    public static int parseSize(String value)
    {
        try
        {
            int size = Integer.parseInt(value.trim());
            if (size <= 0)
                return 0;
            return Math.max(13, Math.min(20, size));
        }
        catch (RuntimeException e)
        {
            return 0;
        }
    }

    // ------------------------------------------------------------------
    // Admin / owner sync (best-effort, persisted per conversation)
    // ------------------------------------------------------------------

    /** Known group admins for a conversation; never null. */
    public static synchronized Set<String> getAdmins(String threadId)
    {
        Set<String> result = new LinkedHashSet<>();
        if (threadId == null || threadId.isEmpty())
            return result;
        String value = get(ADMIN_KEY + threadId, "");
        for (String part : value.split(","))
        {
            String id = part.trim();
            if (!id.isEmpty())
                result.add(id);
            if (result.size() >= MAX_ADMINS)
                break;
        }
        return result;
    }

    public static synchronized void setAdmins(String threadId, Collection<String> admins)
    {
        if (threadId == null || threadId.isEmpty())
            return;
        LinkedHashSet<String> values = new LinkedHashSet<>();
        if (admins != null)
        {
            for (String id : admins)
            {
                if (id == null || id.trim().isEmpty())
                    continue;
                values.add(id.trim());
                if (values.size() >= MAX_ADMINS)
                    break;
            }
        }
        set(ADMIN_KEY + threadId, String.join(",", values));
    }

    public static synchronized void addAdmin(String threadId, String userId)
    {
        if (userId == null || userId.trim().isEmpty())
            return;
        Set<String> admins = getAdmins(threadId);
        admins.add(userId.trim());
        setAdmins(threadId, admins);
    }

    public static synchronized boolean removeAdmin(String threadId, String userId)
    {
        if (userId == null || userId.trim().isEmpty())
            return false;
        Set<String> admins = getAdmins(threadId);
        boolean removed = admins.remove(userId.trim());
        setAdmins(threadId, admins);
        return removed;
    }

    public static synchronized boolean isAdmin(String threadId, String userId)
    {
        return userId != null && getAdmins(threadId).contains(userId);
    }

    /** Group owner for a conversation, or an empty string when unknown. */
    public static synchronized String getOwner(String threadId)
    {
        if (threadId == null || threadId.isEmpty())
            return "";
        return get(OWNER_KEY + threadId, "");
    }

    public static synchronized void setOwner(String threadId, String userId)
    {
        if (threadId == null || threadId.isEmpty())
            return;
        set(OWNER_KEY + threadId, userId == null ? "" : userId.trim());
    }

    /** Replaces what we know about a group's moderation staff. */
    public static synchronized void syncAdmins(String threadId, Collection<String> admins, String ownerId)
    {
        try
        {
            if (admins != null)
                setAdmins(threadId, admins);
            if (ownerId != null && !ownerId.trim().isEmpty())
                setOwner(threadId, ownerId);
        }
        catch (Throwable t)
        {
            Logger.e("Could not sync group admins", t);
        }
    }

    // ------------------------------------------------------------------
    // Timed mutes (local command block; real group mute is best-effort)
    // ------------------------------------------------------------------

    /** Expiry in epoch millis, 0 when not muted. */
    public static synchronized long getMuteUntil(String threadId, String userId)
    {
        if (threadId == null || userId == null)
            return 0L;
        try
        {
            return Long.parseLong(get(MUTE_KEY + threadId + '|' + userId, "0"));
        }
        catch (RuntimeException e)
        {
            return 0L;
        }
    }

    public static synchronized void setMuteUntil(String threadId, String userId, long untilMillis)
    {
        if (threadId == null || userId == null)
            return;
        set(MUTE_KEY + threadId + '|' + userId, untilMillis > 0 ? Long.toString(untilMillis) : "");
    }

    public static synchronized boolean isMuted(String threadId, String userId)
    {
        long until = getMuteUntil(threadId, userId);
        if (until <= 0)
            return false;
        if (System.currentTimeMillis() < until)
            return true;
        setMuteUntil(threadId, userId, 0L);
        return false;
    }

    /** Currently muted users in one conversation (expired entries are dropped). */
    public static synchronized Set<String> getMutedUsers(String threadId)
    {
        Set<String> result = new LinkedHashSet<>();
        if (threadId == null || threadId.isEmpty())
            return result;
        try
        {
            ensureLoaded();
            String prefix = MUTE_KEY + threadId + '|';
            for (String key : VALUES.stringPropertyNames())
            {
                if (!key.startsWith(prefix))
                    continue;
                String userId = key.substring(prefix.length());
                long until = getMuteUntil(threadId, userId);
                if (until <= 0 || System.currentTimeMillis() >= until)
                {
                    VALUES.remove(key);
                    continue;
                }
                result.add(userId);
            }
            save();
        }
        catch (Throwable t)
        {
            Logger.e("Could not list muted bot users", t);
        }
        return result;
    }
}
