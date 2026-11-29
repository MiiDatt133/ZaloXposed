package io.github.electroheavenvn.zaloxposed.settingsmenu;

import android.content.Context;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import io.github.electroheavenvn.zaloxposed.utilities.Config;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;
import io.github.electroheavenvn.zaloxposed.utilities.S;

public final class ListSelectionSettingFeature extends SettingFeature
{
    public static class Selection
    {
        private final String titleKey;
        private final Object value;
        private final boolean literal;

        public Selection(String titleKey, Object value)
        {
            this(titleKey, value, false);
        }

        public Selection(String titleKey, Object value, boolean literal)
        {
            this.titleKey = titleKey;
            this.value = value;
            this.literal = literal;
        }

        public String getTitle()
        {
            return literal ? titleKey : S.tr(titleKey);
        }

        public Object getValue()
        {
            return value;
        }
    }

    public interface OnSelectedListener
    {
        void onSelected(Selection selection);
    }

    public interface OnValidateSelectionListener
    {
        boolean canSelect(Context context, Selection selection);
    }

    private final String configKey;
    private List<Selection> selections;
    private int index = -1;
    private Function<Context, List<Selection>> selectionsProvider;
    private OnSelectedListener onSelected;
    private OnValidateSelectionListener validator;

    public ListSelectionSettingFeature(String keyTitle, String keyDesc, String configKey, List<Selection> initialSelections)
    {
        super(keyTitle, keyDesc, FeatureConfigType.LIST);
        this.configKey = configKey;
        this.selections = initialSelections;
        setOnLoadListener((item, context) ->
        {
            if (selectionsProvider != null)
            {
                try
                {
                    List<Selection> provided = selectionsProvider.apply(context);
                    if (provided != null)
                        this.selections = provided;
                }
                catch (Throwable t)
                {
                    Logger.e(t);
                }
            }
            Object savedValue = Config.get(configKey, null);
            index = -1;
            currentState = null;
            for (int i = 0; i < this.selections.size(); i++)
            {
                Selection selection = this.selections.get(i);
                if (!Objects.equals(selection.value, savedValue))
                    continue;
                currentState = selection;
                index = i;
                break;
            }
            if (currentState == null && !this.selections.isEmpty())
                currentState = this.selections.get(index = 0);
        });
    }

    public ListSelectionSettingFeature setSelectionsProvider(Function<Context, List<Selection>> provider)
    {
        this.selectionsProvider = provider;
        return this;
    }

    public ListSelectionSettingFeature setOnSelectedListener(OnSelectedListener listener)
    {
        this.onSelected = listener;
        return this;
    }

    public ListSelectionSettingFeature setSelectionValidator(OnValidateSelectionListener validator)
    {
        this.validator = validator;
        return this;
    }

    public boolean canSelect(Context context, int newIndex)
    {
        if (newIndex < 0 || newIndex >= selections.size())
            return false;
        return validator == null || validator.canSelect(context, selections.get(newIndex));
    }

    public void select(int newIndex)
    {
        if (newIndex < 0 || newIndex >= selections.size())
            return;
        index = newIndex;
        currentState = selections.get(index);
        Config.set(configKey, ((Selection)currentState).getValue());
        if (onSelected != null)
            onSelected.onSelected((Selection)currentState);
    }

    public List<Selection> getSelections() { return selections; }
    public int getSelectedIndex() { return index; }

    public Selection getSelected()
    {
        return index >= 0 && index < selections.size() ? selections.get(index) : null;
    }

    public String getSelectedTitle()
    {
        Selection selection = getSelected();
        return selection == null ? S.tr("optionUnavailable") : selection.getTitle();
    }

    public Object getSelectedValue()
    {
        Selection selection = getSelected();
        return selection == null ? null : selection.getValue();
    }
}
