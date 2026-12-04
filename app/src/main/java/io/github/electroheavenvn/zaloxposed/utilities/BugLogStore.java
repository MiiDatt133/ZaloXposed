package io.github.electroheavenvn.zaloxposed.utilities;

import android.app.ActivityManager;
import android.content.Context;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Bug-log store for the runtime port of the Nezumi bug-log patch.
 *
 * <p>Completely local: a bounded in-memory ring buffer, the last crashes and a small ANR
 * watchdog. Nothing is uploaded and no WorkManager/Ketch job is scheduled. Exports land in
 * {@code <ZaloXposed dir>/buglog/}. Basic redaction (phone numbers, e-mails, bearer tokens and
 * long hex blobs) is applied to every line before it is kept.</p>
 *
 * <p>Fail-open: every public method swallows its own failures and logs them through
 * {@link Logger}. A broken log must never take Zalo down.</p>
 */
public final class BugLogStore
{
    private BugLogStore() { }

    private static final String TAG = "BugLog";

    /** Ring buffer capacity. Old lines are dropped first. */
    private static final int MAX_LINES = 512;
    private static final int MAX_CRASHES = 8;

    private static final Object LOCK = new Object();
    private static final Deque<String> LINES = new ArrayDeque<>();
    private static final List<String> CRASHES = new ArrayList<>();

    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern PHONE = Pattern.compile("(?<![0-9])(?:\\+?84|0)[0-9 .-]{8,13}(?![0-9])");
    private static final Pattern BEARER = Pattern.compile("(?i)(bearer\\s+)[A-Za-z0-9._-]{12,}");
    private static final Pattern LONG_HEX = Pattern.compile("(?i)\\b[a-f0-9]{32,}\\b");

    private static Thread anrWatcher;
    private static volatile String lastErrorState = "";

    /** Adds one already-formatted line to the ring buffer. */
    public static void add(String tag, String message)
    {
        try
        {
            String line = timestamp() + " " + tag + ": " + redact(message == null ? "" : message);
            synchronized (LOCK)
            {
                while (LINES.size() >= MAX_LINES)
                    LINES.pollFirst();
                LINES.addLast(line);
            }
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    /** Convenience overload used by other hooks: {@code BugLogHook.record(tag, msg)}. */
    public static void record(String tag, String message) { add(tag, message); }

    /** Records an uncaught exception together with the thread that died. */
    public static void recordCrash(Throwable throwable, Thread thread)
    {
        try
        {
            StringWriter sw = new StringWriter();
            PrintWriter pw = new PrintWriter(sw);
            pw.println("FATAL EXCEPTION on thread '" + (thread == null ? "?" : thread.getName()) + "'");
            if (throwable != null)
                throwable.printStackTrace(pw);
            pw.flush();
            String text = timestamp() + "\n" + redact(sw.toString());
            synchronized (LOCK)
            {
                while (CRASHES.size() >= MAX_CRASHES)
                    CRASHES.remove(0);
                CRASHES.add(text);
            }
            add(TAG, "crash captured");
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    /** Starts a tiny daemon watchdog that notices ActivityManager error states (ANRs). */
    public static void startAnrWatchdog()
    {
        try
        {
            if (anrWatcher != null && anrWatcher.isAlive())
                return;
            anrWatcher = new Thread(() ->
            {
                while (!Thread.currentThread().isInterrupted())
                {
                    try
                    {
                        Thread.sleep(5000L);
                        Context context = HookUtils.currentApplication();
                        if (context == null)
                            continue;
                        ActivityManager am = (ActivityManager)context.getSystemService(Context.ACTIVITY_SERVICE);
                        if (am == null)
                            continue;
                        List<ActivityManager.ProcessErrorStateInfo> states = am.getProcessesInErrorState();
                        if (states == null || states.isEmpty())
                        {
                            lastErrorState = "";
                            continue;
                        }
                        StringBuilder sb = new StringBuilder();
                        for (ActivityManager.ProcessErrorStateInfo info : states)
                        {
                            if (info != null)
                                sb.append(info).append('\n');
                        }
                        String signature = sb.toString();
                        if (!signature.isEmpty() && !signature.equals(lastErrorState))
                        {
                            lastErrorState = signature;
                            add(TAG, "possible ANR / process error state: " + signature);
                        }
                    }
                    catch (InterruptedException e)
                    {
                        Thread.currentThread().interrupt();
                        break;
                    }
                    catch (Throwable t)
                    {
                        Logger.e(t);
                    }
                }
            }, "ZaloXposedBugLogAnr");
            anrWatcher.setDaemon(true);
            anrWatcher.start();
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    public static void stopAnrWatchdog()
    {
        try
        {
            if (anrWatcher != null)
            {
                anrWatcher.interrupt();
                anrWatcher = null;
            }
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    /** Writes the current buffer to a fresh file under ZaloXposed/buglog and returns it. */
    @SuppressWarnings("ResultOfMethodCallIgnored")
    public static File export()
    {
        try
        {
            File dir = new File(Utils.GetZaloXposedDir(), "buglog");
            if (!dir.exists() && !dir.mkdirs())
                return null;
            String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
            File out = new File(dir, "buglog-" + stamp + ".txt");
            List<String> snapshot = snapshot();
            try (FileWriter fw = new FileWriter(out, false))
            {
                fw.write("ZaloXposed bug log export " + new Date() + "\n");
                fw.write("lang=" + (Utils.IsEnglish() ? "EN" : "VI")
                    + " lines=" + snapshot.size() + "\n\n");
                for (String line : snapshot)
                    fw.write(line + "\n");
            }
            return out;
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return null;
        }
    }

    public static void clear()
    {
        try
        {
            synchronized (LOCK)
            {
                LINES.clear();
                CRASHES.clear();
            }
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
    }

    private static List<String> snapshot()
    {
        synchronized (LOCK)
        {
            List<String> copy = new ArrayList<>(CRASHES.size() + LINES.size());
            copy.addAll(CRASHES);
            copy.addAll(LINES);
            return copy;
        }
    }

    private static String timestamp()
    {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
    }

    /** Basic, best-effort redaction. It is intentionally simple and never throws. */
    public static String redact(String input)
    {
        if (input == null)
            return "";
        try
        {
            String out = EMAIL.matcher(input).replaceAll("<email>");
            out = PHONE.matcher(out).replaceAll("<phone>");
            out = BEARER.matcher(out).replaceAll("$1<redacted>");
            out = LONG_HEX.matcher(out).replaceAll("<hex>");
            return out;
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return input;
        }
    }
}
