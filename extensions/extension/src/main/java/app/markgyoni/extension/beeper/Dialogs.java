package app.markgyoni.extension.beeper;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.Configuration;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;

/** Dialogs that the pages of the Morphe settings share. Main thread only. */
final class Dialogs {
    private Dialogs() {
    }

    static AlertDialog.Builder builder(Activity activity) {
        boolean dark = (activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        return new AlertDialog.Builder(activity, dark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert);
    }

    static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    /**
     * Shows a list with a search field. It closes when the user picks an item.
     *
     * @param searchTexts what the search looks in, for each item.
     * @param onPick      gets the index of the item in {@code items}.
     */
    static void showSearchList(Activity activity, String title, List<String> items, List<String> searchTexts,
                               IntConsumer onPick) {
        AlertDialog.Builder builder = builder(activity);
        Context context = builder.getContext();

        List<Integer> shown = new ArrayList<>();
        ArrayAdapter<String> adapter = new ArrayAdapter<>(context, android.R.layout.simple_list_item_1);
        Runnable[] update = new Runnable[1];
        EditText search = new EditText(context);
        search.setHint("Search");
        search.setSingleLine(true);
        update[0] = () -> {
            String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
            shown.clear();
            List<String> visible = new ArrayList<>();
            for (int i = 0; i < items.size(); i++) {
                if (query.isEmpty() || searchTexts.get(i).toLowerCase(Locale.ROOT).contains(query)) {
                    shown.add(i);
                    visible.add(items.get(i));
                }
            }
            adapter.setNotifyOnChange(false);
            adapter.clear();
            adapter.addAll(visible);
            adapter.notifyDataSetChanged();
        };
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable text) {
                update[0].run();
            }
        });
        update[0].run();

        ListView list = new ListView(context);
        list.setAdapter(adapter);

        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        int side = dp(context, 16);
        layout.setPadding(side, dp(context, 8), side, 0);
        layout.addView(search, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        layout.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        AlertDialog dialog = builder.setTitle(title).setView(layout)
                .setNegativeButton(android.R.string.cancel, null).create();
        list.setOnItemClickListener((parent, view, position, id) -> {
            int index = shown.get(position);
            dialog.dismiss();
            onPick.accept(index);
        });
        dialog.show();
    }
}
