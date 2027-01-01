package com.audio.lifelog.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import android.widget.TextView;

import com.audio.lifelog.R;

/**
 * Monochrome spinner adapter with a selected-row checkmark, activated highlight, and hairline
 * separators. Reading the spinner's live selection keeps the dropdown accurate without adding a
 * second selection listener beside the screen's persistence listener.
 */
public final class LifelogDropdownAdapter extends ArrayAdapter<CharSequence> {
    private final LayoutInflater inflater;
    private final Spinner spinner;

    public LifelogDropdownAdapter(Context context, Spinner spinner, int arrayResId) {
        super(context, R.layout.item_lifelog_spinner,
                context.getResources().getTextArray(arrayResId));
        this.inflater = LayoutInflater.from(context);
        this.spinner = spinner;
        setDropDownViewResource(R.layout.item_lifelog_dropdown);
    }

    @Override
    public View getDropDownView(int position, View convertView, ViewGroup parent) {
        View row = convertView != null
                ? convertView
                : inflater.inflate(R.layout.item_lifelog_dropdown, parent, false);
        CharSequence label = getItem(position);
        TextView text = row.findViewById(android.R.id.text1);
        TextView check = row.findViewById(R.id.dropdown_selected_check);
        View divider = row.findViewById(R.id.dropdown_divider);
        boolean selected = spinner != null && spinner.getSelectedItemPosition() == position;
        text.setText(label);
        check.setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
        row.setActivated(selected);
        row.setContentDescription(selected && label != null
                ? getContext().getString(R.string.dropdown_selected_item, label)
                : label);
        divider.setVisibility(position < getCount() - 1 ? View.VISIBLE : View.INVISIBLE);
        return row;
    }
}
