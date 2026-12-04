package io.github.electroheavenvn.zaloxposed.utilities.bot;

import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.UnderlineSpan;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import io.github.electroheavenvn.zaloxposed.utilities.CoreUtilityHelper;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;

/**
 * Command parsing and reply generation for the optional chat command engine.
 * The engine has no dependency on Zalo internals: callers supply a message and
 * send the returned replies through their own bridge.
 *
 * <p>The plain-text {@link #execute(Incoming)} API is unchanged. Callers that
 * can send formatted messages may use {@link #executeRich(Incoming)} instead;
 * it returns the same plain text plus an Android {@link Spanned} rendering and
 * a Zalo rtf {@code params} string (NameServer style: icon, bold, italic,
 * underline, size, colour). Nothing is enabled by default.</p>
 */
public final class BotCommandEngine
{
    /** One incoming message, already normalised by the hook. */
    public static final class Incoming
    {
        public final String threadId;
        public final String senderId;
        public final String senderName;
        public final String content;
        public final long timestamp;

        public Incoming(String threadId, String senderId, String senderName, String content, long timestamp)
        {
            this.threadId = threadId == null ? "" : threadId;
            this.senderId = senderId == null ? "" : senderId;
            this.senderName = senderName == null || senderName.isEmpty() ? this.senderId : senderName;
            this.content = content == null ? "" : content.trim();
            this.timestamp = timestamp;
        }
    }

    /** A mention found in a rich reply. Zalo's own wire text is left to the sender. */
    public static final class Mention
    {
        public final String userId;
        public final String display;
        public final int start;
        public final int end;

        public Mention(String userId, String display, int start, int end)
        {
            this.userId = userId == null ? "" : userId;
            this.display = display == null ? "" : display;
            this.start = start;
            this.end = end;
        }
    }

    /** One reply in three interchangeable shapes. */
    public static final class RichReply
    {
        /** Plain text; this is what the existing bridge sends today. */
        public final String text;
        /** Android-spanned rendering, or the plain text when styling is off/unavailable. */
        public final CharSequence display;
        /** Zalo rtf params, or null when there is nothing to style. */
        public final String rtfParams;
        /** Best-effort @mentions found in {@link #text}. */
        public final List<Mention> mentions;

        RichReply(String text, CharSequence display, String rtfParams, List<Mention> mentions)
        {
            this.text = text == null ? "" : text;
            this.display = display == null ? this.text : display;
            this.rtfParams = rtfParams;
            this.mentions = mentions == null ? Collections.emptyList() : Collections.unmodifiableList(mentions);
        }

        public String plainText()
        {
            return text;
        }

        public CharSequence styled()
        {
            return display;
        }

        public String params()
        {
            return rtfParams;
        }
    }

    private static final long START_MS = System.currentTimeMillis();
    private static final long MAX_AGE_MS = 30_000L;
    private static final long DEFAULT_COOLDOWN_MS = 1_200L;
    private static final int MAX_REPEATS = 5;
    private static final int MAX_ROLE = 5;

    private static final Random RANDOM = new Random();
    private static final Map<String, Long> LAST_USED = new ConcurrentHashMap<>();
    private static final Map<String, Long> SEEN = new ConcurrentHashMap<>();
    private static final Map<String, Set<String>> NAMES = new ConcurrentHashMap<>();
    private static final Map<String, Map<String, String>> NAMES_BY_ID = new ConcurrentHashMap<>();
    private static final Set<String> MODERATED = ConcurrentHashMap.newKeySet();

    private static final String[] BALL_ANSWERS = {
        "Yes", "No", "Maybe", "Ask again later", "Very likely", "Doubtful", "Cannot tell"
    };
    private static final String[] FACTS = {
        "Water boils at 100 degrees Celsius at sea level.",
        "A day on Venus is longer than its year.",
        "Honey does not spoil in normal conditions.",
        "Octopuses have three hearts.",
        "The shortest war on record lasted under an hour."
    };
    private static final String[] COMMANDS = {
        "help", "ping", "time", "dice", "coin", "8ball", "fact", "pick", "calc",
        "uptime", "say", "tagall", "role", "spam", "setcmd", "prefix", "info",
        "members", "roll", "sys", "clearbot", "mute", "unmute", "mutelist",
        "block", "unblock", "setrole", "kick", "kickblock", "admins", "syncqtv", "style"
    };

    private BotCommandEngine() { }

    /** Keeps small per-thread name caches used by tagall, mentions and members. */
    public static void remember(String threadId, String senderId, String senderName)
    {
        if (threadId == null || senderId == null || senderId.isEmpty())
            return;
        try
        {
            String name = senderName == null || senderName.isEmpty() ? senderId : senderName;
            Set<String> names = NAMES.computeIfAbsent(threadId, key -> Collections.synchronizedSet(new LinkedHashSet<>()));
            synchronized (names)
            {
                names.add(name);
                while (names.size() > 50)
                    names.remove(names.iterator().next());
            }
            Map<String, String> byId = NAMES_BY_ID.computeIfAbsent(threadId, key -> new LinkedHashMap<>());
            synchronized (byId)
            {
                byId.put(senderId, name);
                while (byId.size() > 50)
                {
                    String oldest = byId.keySet().iterator().next();
                    byId.remove(oldest);
                }
            }
        }
        catch (Throwable t)
        {
            Logger.e("Could not remember bot member name", t);
        }
    }

    /** Returns true when a message is a fresh command that should be handled. */
    public static boolean isCommand(Incoming message)
    {
        if (message == null || message.content.isEmpty() || message.senderId.isEmpty())
            return false;
        String prefix = BotStore.getPrefix();
        if (!message.content.startsWith(prefix))
            return false;
        long now = System.currentTimeMillis();
        if (message.timestamp > 0 && now - message.timestamp > MAX_AGE_MS)
            return false;
        String self = CoreUtilityHelper.GetCurrentUserID();
        if (self != null && !self.isEmpty() && !"0".equals(self) && self.equals(message.senderId))
            return false;
        try
        {
            if (BotStore.getRole(message.senderId) <= 0 || BotStore.isMuted(message.threadId, message.senderId))
                return false;
        }
        catch (Throwable t)
        {
            // Fail open: a broken store must not stop the existing bot behaviour.
            Logger.e("Could not read bot role", t);
        }
        String key = message.threadId + '|' + message.senderId + '|' + message.content.hashCode() + '|' + message.timestamp;
        Long previous = SEEN.put(key, now);
        if (previous != null && now - previous < 60_000L)
            return false;
        if (SEEN.size() > 1_000)
            SEEN.clear();
        return true;
    }

    /** Runs one command and returns zero or more reply texts. */
    public static List<String> execute(Incoming message)
    {
        List<String> result = new ArrayList<>();
        for (RichReply reply : executeCore(message))
            result.add(reply.text);
        return result;
    }

    /**
     * Same commands and rate limits as {@link #execute(Incoming)}, but each
     * reply also carries a NameServer-styled rendering and rtf params.
     */
    public static List<RichReply> executeRich(Incoming message)
    {
        return executeCore(message);
    }

    /** Updates the known group staff. Safe to call from any hook that sees group info. */
    public static void syncAdmins(String threadId, java.util.Collection<String> adminIds, String ownerId)
    {
        if (threadId == null || threadId.isEmpty())
            return;
        try
        {
            BotStore.syncAdmins(threadId, adminIds, ownerId);
        }
        catch (Throwable t)
        {
            Logger.e("Could not sync bot admins", t);
        }
    }

    private static List<RichReply> executeCore(Incoming message)
    {
        List<RichReply> empty = Collections.emptyList();
        if (message == null)
            return empty;
        String prefix = BotStore.getPrefix();
        String body = message.content.substring(prefix.length()).trim();
        if (body.isEmpty())
            return styled(Collections.singletonList("Type " + prefix + "help to see the commands."), message);
        int split = body.indexOf(' ');
        String command = (split < 0 ? body : body.substring(0, split)).toLowerCase(Locale.ROOT);
        String args = split < 0 ? "" : body.substring(split + 1).trim();

        long cooldown = cooldownFor(command);
        String rateKey = message.threadId + '|' + message.senderId + '|' + command;
        long now = System.currentTimeMillis();
        Long last = LAST_USED.get(rateKey);
        if (last != null && now - last < cooldown)
            return empty;
        LAST_USED.put(rateKey, now);
        if (LAST_USED.size() > 500)
            LAST_USED.clear();

        String reply;
        try
        {
            reply = run(command, args, message);
        }
        catch (Throwable t)
        {
            Logger.e("Could not run bot command " + command, t);
            return empty;
        }
        if (reply == null || reply.isEmpty())
            return empty;
        return styled(splitReplies(reply), message);
    }

    private static List<RichReply> styled(List<String> lines, Incoming message)
    {
        List<RichReply> result = new ArrayList<>(lines.size());
        for (String line : lines)
            result.add(NameServerStyle.build(line, message));
        return result;
    }

    private static long cooldownFor(String command)
    {
        switch (command)
        {
            case "spam":
                return 60_000L;
            case "say":
            case "tagall":
                return 10_000L;
            case "setcmd":
            case "prefix":
            case "clearbot":
            case "mute":
            case "unmute":
            case "mutelist":
            case "block":
            case "unblock":
            case "kick":
            case "kickblock":
            case "admins":
            case "syncqtv":
            case "style":
            case "setrole":
                return 3_000L;
            default:
                return DEFAULT_COOLDOWN_MS;
        }
    }

    private static String run(String command, String args, Incoming message)
    {
        switch (command)
        {
            case "help":
                return "Commands: " + String.join(", ", COMMANDS);
            case "ping":
                return "pong";
            case "time":
                return new SimpleDateFormat("HH:mm:ss dd/MM/yyyy", Locale.getDefault()).format(new Date());
            case "dice":
                return "Dice: " + (RANDOM.nextInt(6) + 1);
            case "roll":
                int sides = parsePositive(args, 100);
                return "Roll: " + (RANDOM.nextInt(sides) + 1);
            case "coin":
                return RANDOM.nextBoolean() ? "Heads" : "Tails";
            case "8ball":
                return BALL_ANSWERS[RANDOM.nextInt(BALL_ANSWERS.length)];
            case "fact":
                return FACTS[RANDOM.nextInt(FACTS.length)];
            case "pick":
                return pick(args);
            case "calc":
                try
                {
                    return formatNumber(eval(args));
                }
                catch (RuntimeException e)
                {
                    return "Could not calculate that expression.";
                }
            case "uptime":
                return "Uptime: " + duration(System.currentTimeMillis() - START_MS);
            case "say":
                return limit(args);
            case "tagall":
                String header = args.isEmpty() ? "" : limit(args) + "\n";
                return header + tagAll(message.threadId);
            case "members":
                return "Known members: " + names(message.threadId).size();
            case "info":
                return "Thread: " + safe(message.threadId) + " | Sender: " + safe(message.senderId);
            case "sys":
                return "Java " + System.getProperty("java.version") + " | " + duration(System.currentTimeMillis() - START_MS);
            case "role":
            case "setrole":
                return role(command, args, message);
            case "spam":
                int count = Math.min(MAX_REPEATS, Math.max(1, parsePositive(args, 1)));
                StringBuilder spam = new StringBuilder();
                for (int i = 0; i < count; i++)
                    spam.append("ping").append(i + 1 < count ? "\n" : "");
                return spam.toString();
            case "setcmd":
                return setCommand(args, message);
            case "prefix":
                return setPrefix(args, message);
            case "clearbot":
                if (!isOperator(message))
                    return null;
                BotStore.clearCustoms();
                MODERATED.clear();
                return "Custom commands cleared.";
            case "mute":
            case "block":
                return moderate(args, message, false);
            case "unmute":
            case "unblock":
                return unmute(args, message);
            case "mutelist":
                return muteList(message.threadId);
            case "kick":
            case "kickblock":
                return kick(args, message, "kickblock".equals(command));
            case "admins":
            case "syncqtv":
                return admins(command, args, message);
            case "style":
                return style(args, message);
            default:
                String custom = BotStore.getCustom(command);
                return custom == null ? null : custom;
        }
    }

    /** Local moderation: role 0 blocks commands from that sender. */
    private static String moderate(String args, Incoming message, boolean block)
    {
        if (!isOperator(message))
            return null;
        String[] parts = args.split("\\s+");
        String userId = parts.length == 0 ? "" : resolveTarget(parts[0], message.threadId);
        if (userId.isEmpty())
            return "Usage: mute <user id> [minutes]";
        long minutes = parts.length > 1 ? parsePositive(parts[1], 0) : 0L;
        if (userId.equals(message.senderId))
            return "Không thể tự mute chính mình.";
        if (BotStore.getRole(userId) >= effectiveRole(message.threadId, message.senderId))
            return "Không thể mute người có quyền cao hơn hoặc bằng bạn.";

        BotStore.setRole(userId, 0);
        BotStore.setMuteUntil(message.threadId, userId, minutes > 0
            ? System.currentTimeMillis() + minutes * 60_000L : 0L);
        MODERATED.add(userId);

        Moderation.Result real = Moderation.mute(message.threadId, userId, minutes);
        String local = minutes > 0 ? " (local, " + minutes + " phút)" : " (local, vĩnh viễn)";
        if (real.ok)
            return "🔇 Đã mute " + safe(userId) + local + " · " + real.detail;
        if (real.attempted)
            return "🔇 Đã mute local " + safe(userId) + local + ", nhưng API nhóm báo lỗi: " + real.detail;
        return "🔇 Đã mute local " + safe(userId) + local + ". " + real.detail;
    }

    private static String unmute(String args, Incoming message)
    {
        if (!isOperator(message))
            return null;
        String userId = resolveTarget(args.trim(), message.threadId);
        if (userId.isEmpty())
            return "Usage: unmute <user id>";
        BotStore.setRole(userId, 1);
        BotStore.setMuteUntil(message.threadId, userId, 0L);
        MODERATED.remove(userId);
        Moderation.Result real = Moderation.unmute(message.threadId, userId);
        return "🔊 Đã unmute local " + safe(userId) + (real.ok ? " · " + real.detail : " · " + real.detail);
    }

    private static String muteList(String threadId)
    {
        List<String> users = new ArrayList<>(MODERATED);
        for (String user : BotStore.getMutedUsers(threadId))
        {
            if (!users.contains(user))
                users.add(user);
        }
        if (users.isEmpty())
            return "No muted members.";
        return "Muted: " + String.join(", ", users);
    }

    private static String kick(String args, Incoming message, boolean alsoBlock)
    {
        if (!isOperator(message))
            return null;
        String userId = resolveTarget(args.trim(), message.threadId);
        if (userId.isEmpty())
            return "Usage: kick <user id>\nHay @tag, reply hoặc nhập UID cần kick.";
        if (userId.equals(message.senderId))
            return "Không thể kick chính mình.";
        int targetRole = effectiveRole(message.threadId, userId);
        if (targetRole >= effectiveRole(message.threadId, message.senderId))
            return "Không thể kick người có quyền cao hơn hoặc bằng bạn (" + targetRole + ").";

        Moderation.Result real = Moderation.kick(message.threadId, userId);
        if (!real.ok)
        {
            // Never pretend a real kick happened.
            String hint = real.attempted
                ? "API nhóm từ chối hoặc lỗi: " + real.detail
                : real.detail;
            if (alsoBlock)
            {
                BotStore.setRole(userId, 0);
                MODERATED.add(userId);
                return "⚠️ Không kick được qua Zalo (" + hint + "). Đã chặn lệnh local với " + safe(userId) + ".";
            }
            return "⚠️ Không kick được qua Zalo (" + hint + "). Không có thay đổi nào được áp dụng.";
        }
        if (alsoBlock)
        {
            BotStore.setRole(userId, 0);
            MODERATED.add(userId);
        }
        return "👊 Đã gửi lệnh kick " + safe(userId) + " tới Zalo (best-effort). " + real.detail;
    }

    /** Resolve an @name, a raw uid, or a cached display name to a stable id. */
    private static String resolveTarget(String value, String threadId)
    {
        if (value == null)
            return "";
        String text = value.trim();
        if (text.startsWith("@"))
            text = text.substring(1).trim();
        if (text.isEmpty())
            return "";
        Map<String, String> byId = NAMES_BY_ID.get(threadId);
        if (byId != null)
        {
            synchronized (byId)
            {
                for (Map.Entry<String, String> entry : byId.entrySet())
                {
                    if (entry.getValue().equalsIgnoreCase(text))
                        return entry.getKey();
                }
                if (byId.containsKey(text))
                    return text;
            }
        }
        return text;
    }

    private static String pick(String args)
    {
        if (args.isEmpty())
            return "Give me something to pick from.";
        String[] choices = args.contains(",") ? args.split(",") : args.split("\\s+");
        List<String> cleaned = new ArrayList<>();
        for (String choice : choices)
        {
            String value = choice.trim();
            if (!value.isEmpty())
                cleaned.add(value);
        }
        if (cleaned.isEmpty())
            return "Give me something to pick from.";
        return "Picked: " + cleaned.get(RANDOM.nextInt(cleaned.size()));
    }

    private static String role(String command, String args, Incoming message)
    {
        int mine = effectiveRole(message.threadId, message.senderId);
        if (args.isEmpty())
            return "Your role: " + BotStore.getRole(message.senderId);
        String[] parts = args.split("\\s+");
        if (parts.length == 1 && ("me".equalsIgnoreCase(parts[0]) || "list".equalsIgnoreCase(parts[0])))
        {
            if ("me".equalsIgnoreCase(parts[0]))
                return "Role: " + mine + " (stored: " + BotStore.getRole(message.senderId) + ")";
            return "Owner: " + safe(BotStore.getOwner(message.threadId))
                + "\nAdmins: " + (BotStore.getAdmins(message.threadId).isEmpty()
                    ? "-" : String.join(", ", BotStore.getAdmins(message.threadId)));
        }
        if (!isOperator(message))
            return null;

        String target;
        String levelText;
        if ("setrole".equals(command) || "set".equalsIgnoreCase(parts[0]))
        {
            // role set <1..5> <uid> | setrole <uid> <1..5> (legacy order accepted)
            if (parts.length < 3)
                return "Usage: role set <1..5> <user>";
            levelText = parts[1];
            target = resolveTarget(parts[2], message.threadId);
        }
        else if ("del".equalsIgnoreCase(parts[0]) || "unset".equalsIgnoreCase(parts[0]))
        {
            if (parts.length < 2)
                return "Usage: role del <user>";
            levelText = "1";
            target = resolveTarget(parts[1], message.threadId);
        }
        else
        {
            if (parts.length < 2)
                return "Usage: role <user> <0|1|2|3|4|5>";
            target = resolveTarget(parts[0], message.threadId);
            levelText = parts[1];
        }
        if (target.isEmpty())
            return "Usage: role <user> <0|1|2|3|4|5>";
        try
        {
            int level = Integer.parseInt(levelText);
            if (level < 0 || level > MAX_ROLE)
                return "Role must be 0..5.\n1=member | 2=group admin | 3=bot admin | 4=high admin | 5=leader";
            if (level >= 5 && mine < 5)
                return "Chỉ Bot Leader (5) mới có thể đặt quyền 5.";
            if (level == 4 && mine < 4)
                return "Cần quyền 4 trở lên để đặt Admin High.";
            if (target.equals(message.senderId) && level < mine)
                return "Không thể hạ quyền của chính mình.";
            if (level >= mine && !target.equals(message.senderId))
                return "Không thể đặt quyền cao hơn hoặc bằng quyền của bạn.";
            BotStore.setRole(target, level);
            if (level == 0)
                MODERATED.add(target);
            else
                MODERATED.remove(target);
            return "Role updated: " + safe(target) + " -> " + level;
        }
        catch (NumberFormatException e)
        {
            return "Role must be 0..5.\n1=member | 2=group admin | 3=bot admin | 4=high admin | 5=leader";
        }
    }

    private static String setCommand(String args, Incoming message)
    {
        if (!isOperator(message))
            return null;
        int split = args.indexOf(' ');
        if (split <= 0)
            return "Usage: setcmd <name> <response>";
        BotStore.setCustom(args.substring(0, split), limit(args.substring(split + 1)));
        return "Command saved.";
    }

    private static String setPrefix(String args, Incoming message)
    {
        if (!isOperator(message))
            return null;
        String prefix = args.trim();
        if (prefix.isEmpty() || prefix.length() > 4 || prefix.matches(".*\\s.*"))
            return "Prefix must be 1 to 4 non-space characters.";
        BotStore.setPrefix(prefix);
        return "Prefix is now " + prefix;
    }

    private static boolean isOperator(Incoming message)
    {
        return effectiveRole(message.threadId, message.senderId) >= 3;
    }

    /** Stored role, plus best-effort admin/owner information from group sync. */
    private static int effectiveRole(String threadId, String userId)
    {
        if (userId == null || userId.isEmpty())
            return 0;
        int role = BotStore.getRole(userId);
        if (BotStore.isAdmin(threadId, userId))
            role = Math.max(role, 2);
        if (userId.equals(BotStore.getOwner(threadId)))
            role = Math.max(role, 4);
        return role;
    }

    private static String admins(String command, String args, Incoming message)
    {
        if (!isOperator(message))
            return null;
        String thread = message.threadId;
        String[] parts = args.split("\\s+");
        if (args.isEmpty() || "list".equalsIgnoreCase(parts[0]))
        {
            Set<String> admins = BotStore.getAdmins(thread);
            return "👑 QTV nhóm: " + safe(BotStore.getOwner(thread))
                + "\nAdmins (" + admins.size() + "): " + (admins.isEmpty() ? "-" : String.join(", ", admins));
        }
        String action = parts[0].toLowerCase(Locale.ROOT);
        if ("sync".equalsIgnoreCase(action) || "syncqtv".equalsIgnoreCase(action))
        {
            if (parts.length < 2)
                return "Usage: syncqtv <uid,uid,...> [owner]";
            Set<String> values = new LinkedHashSet<>();
            for (String id : parts[1].split(","))
            {
                if (!id.trim().isEmpty())
                    values.add(id.trim());
            }
            String owner = parts.length > 2 ? parts[2].trim() : "";
            BotStore.syncAdmins(thread, values, owner);
            return "Synced " + values.size() + " admin(s)" + (owner.isEmpty() ? "" : " and owner " + owner) + ".";
        }
        if (parts.length < 2)
            return "Usage: admins add|del|owner <user id>";
        String userId = resolveTarget(parts[1], thread);
        if (userId.isEmpty())
            return "Usage: admins add|del|owner <user id>";
        if ("add".equalsIgnoreCase(action))
        {
            BotStore.addAdmin(thread, userId);
            return "Added admin: " + safe(userId);
        }
        if ("del".equalsIgnoreCase(action) || "remove".equalsIgnoreCase(action))
        {
            BotStore.removeAdmin(thread, userId);
            return "Removed admin: " + safe(userId);
        }
        if ("owner".equalsIgnoreCase(action))
        {
            if (effectiveRole(thread, message.senderId) < 5)
                return "Cần quyền 5 để đổi owner nhóm.";
            BotStore.setOwner(thread, userId);
            return "Owner is now " + safe(userId);
        }
        return "Usage: admins add|del|owner|sync <user id>";
    }

    /** Configures NameServer styling. Every value defaults to off. */
    private static String style(String args, Incoming message)
    {
        if (!isOperator(message))
            return null;
        String[] parts = args.split("\\s+");
        if (args.isEmpty())
            return "Style: icon=" + BotStore.isStyleIcon() + " bold=" + BotStore.isStyleBold()
                + " italic=" + BotStore.isStyleItalic() + " underline=" + BotStore.isStyleUnderline()
                + "\nNameServer: size=" + BotStore.getNsSize() + " color="
                + Integer.toHexString(Math.max(0, BotStore.getNsColor())) + " | text size=" + BotStore.getTextSize()
                + "\nUsage: style bold|italic|underline|icon <true|false> | color <gr|r|yl|or|bl|hex6|off> | size|textsize <13..20|off> | reset";
        String key = parts[0].toLowerCase(Locale.ROOT);
        if ("reset".equals(key))
        {
            BotStore.setNsColor(-1);
            BotStore.setNsSize(0);
            BotStore.setTextSize(0);
            BotStore.setStyleBold(false);
            BotStore.setStyleItalic(false);
            BotStore.setStyleItalicAll(false);
            BotStore.setStyleUnderline(false);
            BotStore.setStyleUnderlineAll(false);
            BotStore.setStyleIcon(false);
            return "Style reset (plain replies).";
        }
        if (parts.length < 2)
            return "Missing value for " + key;
        String value = parts[1].trim();
        boolean on = "true".equalsIgnoreCase(value) || "1".equals(value)
            || "trueall".equalsIgnoreCase(value) || "text".equalsIgnoreCase(value);
        switch (key)
        {
            case "bold":
                BotStore.setStyleBold(on);
                return "Bold: " + on;
            case "italic":
                BotStore.setStyleItalic(on);
                BotStore.setStyleItalicAll("trueall".equalsIgnoreCase(value));
                return "Italic: " + value;
            case "underline":
                BotStore.setStyleUnderline(on);
                BotStore.setStyleUnderlineAll("trueall".equalsIgnoreCase(value) || "text".equalsIgnoreCase(value));
                return "Underline: " + value;
            case "icon":
                BotStore.setStyleIcon(on);
                return "Icon trạng thái: " + on;
            case "color":
                if ("off".equalsIgnoreCase(value) || "none".equalsIgnoreCase(value))
                {
                    BotStore.setNsColor(-1);
                    return "Color: off";
                }
                if (!BotStore.setNsColorName(value))
                    return "Dùng color:gr|r|yl|or|bl|<hex6>|off";
                return "Color: " + Integer.toHexString(BotStore.getNsColor());
            case "size":
            case "ns":
            case "nameserver":
                int ns = "off".equalsIgnoreCase(value) ? 0 : BotStore.parseSize(value);
                if (ns == 0 && !"off".equalsIgnoreCase(value))
                    return "Dùng size:13..20 hoặc off";
                BotStore.setNsSize(ns);
                return "Size nameServer: " + (ns == 0 ? "off" : ns);
            case "textsize":
            case "text":
                int ts = "off".equalsIgnoreCase(value) ? 0 : BotStore.parseSize(value);
                if (ts == 0 && !"off".equalsIgnoreCase(value))
                    return "Dùng textsize:13..20 hoặc off";
                BotStore.setTextSize(ts);
                return "Size text: " + (ts == 0 ? "off" : ts);
            case "moderation":
                BotStore.setModerationEnabled(on);
                return "Best-effort moderation: " + on;
            default:
                return "Unknown style option: " + safe(key);
        }
    }

    private static String tagAll(String threadId)
    {
        Set<String> names = names(threadId);
        if (names.isEmpty())
            return "No known members in this conversation yet.";
        List<String> limited = new ArrayList<>();
        synchronized (names)
        {
            for (String name : names)
            {
                if (limited.size() >= 20)
                    break;
                limited.add("@" + name);
            }
        }
        return "📢 TAGALL (" + limited.size() + ")\n" + String.join(" ", limited);
    }

    private static Set<String> names(String threadId)
    {
        Set<String> names = NAMES.get(threadId);
        return names == null ? Collections.emptySet() : names;
    }

    private static List<String> splitReplies(String reply)
    {
        String[] lines = reply.split("\\n");
        List<String> result = new ArrayList<>();
        for (String line : lines)
        {
            if (!line.trim().isEmpty())
                result.add(limit(line));
        }
        return result;
    }

    private static String limit(String value)
    {
        String safe = value == null ? "" : value.trim();
        return safe.length() > 200 ? safe.substring(0, 200) : safe;
    }

    private static String safe(String value)
    {
        return value == null || value.isEmpty() ? "-" : value;
    }

    private static int parsePositive(String value, int fallback)
    {
        try
        {
            int parsed = Integer.parseInt(value.trim());
            return parsed > 0 ? parsed : fallback;
        }
        catch (RuntimeException ignored)
        {
            return fallback;
        }
    }

    private static String formatNumber(double value)
    {
        if (Double.isNaN(value) || Double.isInfinite(value))
            return "Invalid result";
        if (value == Math.rint(value) && Math.abs(value) < 1e15)
            return Long.toString((long)value);
        return String.format(Locale.ROOT, "%.4f", value).replaceAll("0+$", "");
    }

    private static String duration(long millis)
    {
        long seconds = Math.max(0, millis / 1000);
        long hours = seconds / 3600;
        long minutes = (seconds % 3600) / 60;
        return hours + "h " + minutes + "m " + (seconds % 60) + "s";
    }

    /** Minimal arithmetic evaluator: + - * / % and parentheses. */
    private static double eval(String expression) throws RuntimeException
    {
        if (expression == null || expression.trim().isEmpty())
            throw new IllegalArgumentException("empty");
        Parser parser = new Parser(expression);
        double value = parser.expression();
        if (!parser.atEnd())
            throw new IllegalArgumentException("trailing input");
        return value;
    }

    // ------------------------------------------------------------------
    // NameServer styling. Android is touched only here and only when the
    // user enabled a style; the plain execute() path stays Android-free.
    // ------------------------------------------------------------------

    private static final class NameServerStyle
    {
        private static final String ICON = "👑 ";
        private static final float NORMAL_REFERENCE = 15f;

        private NameServerStyle() { }

        static RichReply build(String text, Incoming message)
        {
            List<Mention> mentions = findMentions(text, message == null ? "" : message.threadId);
            if (message == null || !BotStore.isStylingEnabled() || !available())
                return new RichReply(text, text, null, mentions);
            try
            {
                String name = safe(message.senderName);
                String plain = (BotStore.isStyleIcon() ? ICON : "") + name + ": " + text;
                SpannableStringBuilder spanned = new SpannableStringBuilder(plain);
                int nameStart = plain.startsWith(ICON) ? ICON.length() : 0;
                int nameEnd = nameStart + name.length();
                int bodyStart = nameEnd + 2;
                int bodyEnd = plain.length();

                StringBuilder tokensName = new StringBuilder();
                if (BotStore.isStyleBold())
                {
                    spanned.setSpan(new StyleSpan(Typeface.BOLD), nameStart, nameEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    tokensName.append("b,");
                }
                boolean italic = BotStore.isStyleItalic();
                boolean italicAll = BotStore.isStyleItalicAll();
                if (italic)
                {
                    spanned.setSpan(new StyleSpan(Typeface.ITALIC), nameStart, nameEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    tokensName.append("i,");
                }
                boolean underline = BotStore.isStyleUnderline();
                boolean underlineAll = BotStore.isStyleUnderlineAll();
                if (underline)
                {
                    spanned.setSpan(new UnderlineSpan(), nameStart, nameEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    tokensName.append("u,");
                }
                int nsSize = BotStore.getNsSize();
                if (nsSize > 0)
                {
                    spanned.setSpan(new RelativeSizeSpan(nsSize / NORMAL_REFERENCE), nameStart, nameEnd,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    tokensName.append("f_").append(nsSize).append(',');
                }
                int color = BotStore.getNsColor();
                if (color >= 0)
                {
                    spanned.setSpan(new ForegroundColorSpan(0xFF000000 | (color & 0xFFFFFF)), nameStart, nameEnd,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    tokensName.append("c_").append(String.format(Locale.ROOT, "%06x", color & 0xFFFFFF)).append(',');
                }
                if (italicAll && bodyEnd > bodyStart)
                    spanned.setSpan(new StyleSpan(Typeface.ITALIC), bodyStart, bodyEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (underlineAll && bodyEnd > bodyStart)
                    spanned.setSpan(new UnderlineSpan(), bodyStart, bodyEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

                StringBuilder params = new StringBuilder("{\"styles\":[");
                boolean first = true;
                if (tokensName.length() > 0)
                {
                    params.append("{\"start\":").append(nameStart).append(",\"len\":").append(nameEnd - nameStart)
                        .append(",\"st\":\"").append(trimComma(tokensName)).append("\"}");
                    first = false;
                }
                int textSize = BotStore.getTextSize();
                if (textSize > 0 && bodyEnd > bodyStart)
                {
                    if (!first)
                        params.append(',');
                    params.append("{\"start\":").append(bodyStart).append(",\"len\":").append(bodyEnd - bodyStart)
                        .append(",\"st\":\"f_").append(textSize).append("\"}");
                    first = false;
                }
                if (first)
                    return new RichReply(plain, spanned, null, shiftMentions(mentions, plain.length() - text.length()));
                params.append("],\"ver\":0}");
                return new RichReply(plain, spanned, params.toString(), shiftMentions(mentions, plain.length() - text.length()));
            }
            catch (Throwable t)
            {
                Logger.e("Could not style bot reply", t);
                return new RichReply(text, text, null, mentions);
            }
        }

        private static String trimComma(StringBuilder value)
        {
            int length = value.length();
            return length > 0 && value.charAt(length - 1) == ',' ? value.substring(0, length - 1) : value.toString();
        }

        private static List<Mention> findMentions(String text, String threadId)
        {
            List<Mention> result = new ArrayList<>();
            Map<String, String> byId = NAMES_BY_ID.get(threadId);
            if (byId == null || text == null)
                return result;
            try
            {
                synchronized (byId)
                {
                    for (Map.Entry<String, String> entry : byId.entrySet())
                    {
                        String needle = "@" + entry.getValue();
                        int from = 0;
                        while (true)
                        {
                            int start = text.indexOf(needle, from);
                            if (start < 0)
                                break;
                            result.add(new Mention(entry.getKey(), needle, start, start + needle.length()));
                            from = start + needle.length();
                            if (result.size() >= 20)
                                return result;
                        }
                    }
                }
            }
            catch (Throwable t)
            {
                Logger.e("Could not find bot mentions", t);
            }
            return result;
        }

        /** Rich replies prepend the name, so mention offsets shift by that prefix. */
        private static List<Mention> shiftMentions(List<Mention> mentions, int shift)
        {
            if (shift <= 0 || mentions.isEmpty())
                return mentions;
            List<Mention> moved = new ArrayList<>(mentions.size());
            for (Mention mention : mentions)
                moved.add(new Mention(mention.userId, mention.display, mention.start + shift, mention.end + shift));
            return moved;
        }

        private static boolean available()
        {
            try
            {
                Class.forName("android.text.SpannableStringBuilder");
                return true;
            }
            catch (Throwable t)
            {
                return false;
            }
        }
    }

    // ------------------------------------------------------------------
    // Best-effort real moderation through the existing bridge. Nothing is
    // guessed: when no safe API is found the caller gets a clear message and
    // no success is claimed. Opt-in via "style moderation true".
    // ------------------------------------------------------------------

    private static final class Moderation
    {
        private static final class Result
        {
            final boolean attempted;
            final boolean ok;
            final String detail;

            Result(boolean attempted, boolean ok, String detail)
            {
                this.attempted = attempted;
                this.ok = ok;
                this.detail = detail == null ? "" : detail;
            }
        }

        static Result kick(String threadId, String userId)
        {
            return invoke(threadId, userId, "kick", false);
        }

        static Result mute(String threadId, String userId, long minutes)
        {
            return invoke(threadId, userId, "mute", true);
        }

        static Result unmute(String threadId, String userId)
        {
            return invoke(threadId, userId, "unmute", false);
        }

        private static Result invoke(String threadId, String userId, String keyword, boolean withDuration)
        {
            if (!BotStore.isModerationEnabled())
                return new Result(false, false,
                    "chế độ best-effort chưa bật (dùng: style moderation true).");
            Object sender = senderFor(threadId);
            if (sender == null)
                return new Result(false, false, "không có sender của cuộc hội thoại này.");
            Method method = findMethod(sender, keyword);
            if (method == null)
                return new Result(false, false,
                    "không tìm thấy API " + keyword + " trên phiên bản Zalo này.");
            Object[] arguments = argumentsFor(method, threadId, userId, withDuration);
            if (arguments == null)
                return new Result(false, false, "chữ ký API " + keyword + " không tương thích.");
            try
            {
                method.setAccessible(true);
                method.invoke(sender, arguments);
                return new Result(true, true, "đã gửi lệnh " + keyword + "; kết quả tuỳ quyền QTV nhóm.");
            }
            catch (Throwable t)
            {
                Logger.e("Could not call Zalo " + keyword + " API", t);
                return new Result(true, false, "lỗi khi gọi API: " + t.getClass().getSimpleName());
            }
        }

        /** Reads the bridge's captured sender without changing the bridge. */
        private static Object senderFor(String threadId)
        {
            try
            {
                Class<?> bridge = BotMessageBridge.class;
                Field mapField = bridge.getDeclaredField("THREAD_SENDERS");
                mapField.setAccessible(true);
                Object value = mapField.get(null);
                if (value instanceof Map)
                {
                    Object reference = ((Map<?, ?>)value).get(threadId);
                    if (reference instanceof WeakReference)
                    {
                        Object sender = ((WeakReference<?>)reference).get();
                        if (sender != null)
                            return sender;
                    }
                }
                Field fallback = bridge.getDeclaredField("fallbackSender");
                fallback.setAccessible(true);
                Object reference = fallback.get(null);
                return reference instanceof WeakReference ? ((WeakReference<?>)reference).get() : null;
            }
            catch (Throwable t)
            {
                Logger.e("Could not read bot message bridge sender", t);
                return null;
            }
        }

        /**
         * Conservative discovery: only methods whose name mentions the action
         * and whose first two parameters look like (thread, user). Unknown
         * shapes are ignored instead of being invoked with guessed arguments.
         */
        private static Method findMethod(Object sender, String keyword)
        {
            Class<?> type = sender == null ? null : sender.getClass();
            while (type != null)
            {
                for (Method method : type.getDeclaredMethods())
                {
                    String name = method.getName().toLowerCase(Locale.ROOT);
                    if (!name.contains(keyword))
                        continue;
                    Class<?>[] params = method.getParameterTypes();
                    if (params.length < 1 || params.length > 3 || !compatible(params[0]))
                        continue;
                    if (params.length > 1 && !compatible(params[1]) && !isNumber(params[1]))
                        continue;
                    if (params.length > 2 && !isNumber(params[2]) && params[2] != boolean.class)
                        continue;
                    return method;
                }
                type = type.getSuperclass();
            }
            return null;
        }

        private static boolean compatible(Class<?> type)
        {
            return type == String.class || type == CharSequence.class || type == Object.class;
        }

        private static boolean isNumber(Class<?> type)
        {
            return type == int.class || type == long.class || type == short.class || type == Integer.class || type == Long.class;
        }

        private static Object[] argumentsFor(Method method, String threadId, String userId, boolean withDuration)
        {
            Class<?>[] params = method.getParameterTypes();
            Object[] args = new Object[params.length];
            for (int i = 0; i < params.length; i++)
            {
                if (compatible(params[i]))
                    args[i] = i == 0 ? threadId : userId;
                else if (isNumber(params[i]))
                {
                    long value = withDuration && i == 2 ? 30L : 0L;
                    if (params[i] == long.class || params[i] == Long.class)
                        args[i] = Long.valueOf(value);
                    else if (params[i] == short.class)
                        args[i] = Short.valueOf((short)value);
                    else
                        args[i] = Integer.valueOf((int)value);
                }
                else if (params[i] == boolean.class)
                    args[i] = Boolean.TRUE;
                else
                    return null;
            }
            return args;
        }
    }

    private static final class Parser
    {
        private final String text;
        private int position;

        Parser(String text)
        {
            this.text = text;
        }

        boolean atEnd()
        {
            return position >= text.length();
        }

        double expression()
        {
            double value = term();
            while (!atEnd())
            {
                char op = text.charAt(position);
                if (op != '+' && op != '-')
                    break;
                position++;
                double right = term();
                value = op == '+' ? value + right : value - right;
            }
            return value;
        }

        private double term()
        {
            double value = factor();
            while (!atEnd())
            {
                char op = text.charAt(position);
                if (op != '*' && op != '/' && op != '%')
                    break;
                position++;
                double right = factor();
                if (op == '*')
                    value *= right;
                else if (op == '/')
                    value /= right;
                else
                    value %= right;
            }
            return value;
        }

        private double factor()
        {
            skipSpaces();
            if (atEnd())
                throw new IllegalArgumentException("missing operand");
            char c = text.charAt(position);
            if (c == '+')
            {
                position++;
                return factor();
            }
            if (c == '-')
            {
                position++;
                return -factor();
            }
            if (c == '(')
            {
                position++;
                double value = expression();
                skipSpaces();
                if (atEnd() || text.charAt(position) != ')')
                    throw new IllegalArgumentException("missing bracket");
                position++;
                return value;
            }
            int start = position;
            while (!atEnd())
            {
                char digit = text.charAt(position);
                if (!(Character.isDigit(digit) || digit == '.'))
                    break;
                position++;
            }
            if (start == position)
                throw new IllegalArgumentException("bad number");
            try
            {
                return Double.parseDouble(text.substring(start, position));
            }
            catch (NumberFormatException e)
            {
                throw new IllegalArgumentException("bad number");
            }
        }

        private void skipSpaces()
        {
            while (!atEnd() && Character.isWhitespace(text.charAt(position)))
                position++;
        }
    }
}
