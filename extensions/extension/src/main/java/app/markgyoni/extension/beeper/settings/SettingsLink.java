package app.markgyoni.extension.beeper.settings;

import android.content.Context;
import android.content.Intent;
import android.util.Log;
import android.widget.Toast;

import app.markgyoni.extension.beeper.SavedMessages;
import app.markgyoni.extension.beeper.Transcription;

/**
 * A row of the Morphe settings page that opens an activity of another app, or runs an in-app action.
 * The patch adds the obfuscated Kotlin Function0 interface to this class.
 */
@SuppressWarnings("unused")
public final class SettingsLink {
    /** Action ids. Must match the ids the patches register. */
    public static final String ACTION_CLEAR_SAVED_MESSAGES = "clear_saved_messages";
    public static final String ACTION_TRANSCRIPTION = "transcription_service";

    final String section;
    final String title;
    final String summary;
    /** Null for an in-app action row, which then uses {@link #actionId}. */
    private final String packageName;
    private final String activityName;
    private final String notFoundMessage;
    /** The in-app action, when {@link #packageName} is null. */
    private final String actionId;

    SettingsLink(String section, String title, String summary, String packageName, String activityName,
                 String notFoundMessage, String actionId) {
        this.section = section;
        this.title = title;
        this.summary = summary;
        this.packageName = packageName;
        this.activityName = activityName;
        this.notFoundMessage = notFoundMessage;
        this.actionId = actionId;
    }

    /** The onClick action. */
    public Object invoke() {
        if (packageName == null) {
            if (ACTION_TRANSCRIPTION.equals(actionId)) {
                Transcription.showSettings();
            } else {
                SavedMessages.confirmClear();
            }
            return null;
        }
        Context context = Settings.getContext();
        if (context == null) {
            return null;
        }
        try {
            context.startActivity(new Intent().setClassName(packageName, activityName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception exception) {
            Log.w("MorpheSettings", "Could not open " + packageName, exception);
            Toast.makeText(context, notFoundMessage, Toast.LENGTH_LONG).show();
        }
        return null;
    }
}
