package io.github.electroheavenvn.zaloxposed.settingsmenu;

import android.widget.Toast;

import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.S;

public class BooleanSettingFeature extends SettingFeature
{
    private final String configKey;
    public BooleanSettingFeature(String keyTitle, String keyDesc, String configKey, FeatureConfigType configType)
    {
        super(keyTitle, keyDesc, configType);
        this.configKey = configKey;
        setOnLoadListener((item, context) -> {
            Object value = Config.get(configKey, false);
            if (value == null || value instanceof Boolean)
                currentState = value;
        });
        setOnCheckedChangedListener((item, context, value) -> {
            Config.set(configKey, value);
            currentState = value;
            if (context != null)
                Toast.makeText(context, S.tr("settingSavedHint"), Toast.LENGTH_SHORT).show();
        });
    }
}
