package io.github.electroheavenvn.zaloxposed.utilities;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import java.util.ArrayList;
import java.util.List;

import io.github.electroheavenvn.zaloxposed.settingsmenu.ListSelectionSettingFeature;

/**
 * Switches between the launcher icon aliases that an APK patch declares.
 *
 * <p>The runtime module cannot add launcher activities by itself, so the
 * feature only works when the installed Zalo APK already contains
 * {@code activity-alias} components whose name contains {@code .icon.} and
 * whose target is Zalo's launcher activity. When no such alias exists the
 * feature reports itself as unavailable and never changes anything.</p>
 */
public final class AppIconManager
{
    private static final String LAUNCHER_TARGET = "com.zing.zalo.ui.ZaloLauncherActivity";
    private static final String ICON_MARKER = ".icon.";

    private AppIconManager() { }

    public static final class Preset
    {
        public final String alias;
        public final String name;

        Preset(String alias, String name)
        {
            this.alias = alias;
            this.name = name;
        }
    }

    /** All icon aliases declared by the installed APK, in manifest order. */
    public static List<Preset> presets(Context context)
    {
        List<Preset> result = new ArrayList<>();
        if (context == null)
            return result;
        try
        {
            PackageManager manager = context.getPackageManager();
            String packageName = context.getPackageName();
            int flags = PackageManager.GET_ACTIVITIES | PackageManager.MATCH_DISABLED_COMPONENTS;
            PackageInfo info;
            if (Build.VERSION.SDK_INT >= 33)
                info = manager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags));
            else
                info = manager.getPackageInfo(packageName, flags);
            ActivityInfo[] activities = info.activities;
            if (activities == null)
                return result;
            for (ActivityInfo activity : activities)
            {
                if (activity == null || activity.name == null)
                    continue;
                if (activity.targetActivity == null || !LAUNCHER_TARGET.equals(activity.targetActivity))
                    continue;
                int marker = activity.name.lastIndexOf(ICON_MARKER);
                if (marker < 0)
                    continue;
                String name = activity.name.substring(marker + ICON_MARKER.length());
                if (name.isEmpty())
                    continue;
                result.add(new Preset(activity.name, name));
            }
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
        return result;
    }

    public static boolean isPatched(Context context)
    {
        return !presets(context).isEmpty();
    }

    /** Selection list for the settings menu, synced with the enabled alias. */
    public static List<ListSelectionSettingFeature.Selection> selections(Context context)
    {
        List<Preset> presets = presets(context);
        if (!presets.isEmpty())
        {
            String enabled = selectedAlias(context);
            if (enabled != null)
                Config.set(Config.KEY_APP_ICON, enabled);
        }
        List<ListSelectionSettingFeature.Selection> result = new ArrayList<>();
        for (Preset preset : presets)
            result.add(new ListSelectionSettingFeature.Selection(preset.name, preset.alias, true));
        return result;
    }

    /** Full class name of the enabled icon alias, or {@code null} when the APK was not patched. */
    public static String selectedAlias(Context context)
    {
        List<Preset> presets = presets(context);
        if (presets.isEmpty())
            return null;
        try
        {
            PackageManager manager = context.getPackageManager();
            String packageName = context.getPackageName();
            for (Preset preset : presets)
            {
                int state = manager.getComponentEnabledSetting(new ComponentName(packageName, preset.alias));
                if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
                    return preset.alias;
                if (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
                {
                    try
                    {
                        ActivityInfo info = manager.getActivityInfo(
                            new ComponentName(packageName, preset.alias),
                            PackageManager.MATCH_DISABLED_COMPONENTS);
                        if (info.enabled)
                            return preset.alias;
                    }
                    catch (Throwable ignored) { }
                }
            }
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
        return presets.get(0).alias;
    }

    /**
     * Enables the chosen alias and disables every other icon alias.
     * Returns false when the value is not one of the patched aliases.
     */
    public static boolean select(Object value)
    {
        if (!(value instanceof String))
            return false;
        String alias = (String)value;
        Context context = CustomFont.getAppContext();
        if (context == null)
            return false;
        List<Preset> presets = presets(context);
        boolean found = false;
        for (Preset preset : presets)
        {
            if (preset.alias.equals(alias))
            {
                found = true;
                break;
            }
        }
        if (!found)
            return false;
        try
        {
            PackageManager manager = context.getPackageManager();
            String packageName = context.getPackageName();
            manager.setComponentEnabledSetting(new ComponentName(packageName, alias),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP);
            for (Preset preset : presets)
            {
                if (preset.alias.equals(alias))
                    continue;
                manager.setComponentEnabledSetting(new ComponentName(packageName, preset.alias),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
            }
            Config.set(Config.KEY_APP_ICON, alias);
            return true;
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return false;
        }
    }
}
