package app.markgyoni.extension.beeper;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.text.format.DateUtils;
import android.util.Log;
import android.util.LruCache;
import android.widget.Toast;

import java.util.concurrent.TimeUnit;

import app.markgyoni.extension.beeper.settings.Settings;

/**
 * Keeps the text of messages that the app is about to erase or overwrite, in a small database of its own.
 * {@link SavedMedia} keeps their media.
 * The database of the app is not changed. The "Keep deleted messages" and "Edit history" patches call this.
 */
@SuppressWarnings("unused")
public final class SavedMessages {
    private static final String TAG = "MorpheSavedMessages";

    /** These must be the same as in SavedMessagesPatches.kt. */
    private static final String KEEP_DELETED_KEY = "keep_deleted_messages";
    private static final String KEEP_DISAPPEARING_KEY = "keep_disappearing_messages";
    private static final String EDIT_HISTORY_KEY = "edit_history";

    private static final String DATABASE_NAME = "morphe_saved_messages.db";
    private static final long MAX_AGE_MILLIS = TimeUnit.DAYS.toMillis(90);

    private static final int KIND_EDITED = 0;
    private static final int KIND_REMOVED = 1;

    /** Text of removed messages by message id. An empty text means that nothing is saved. */
    private static final LruCache<String, String> removedTexts = new LruCache<>(500);

    private static SQLiteOpenHelper helper;

    /** Main thread only: the message of the deleted text or "Edited" label that the app draws now. */
    private static Object deletedMessage;
    private static Object editedMessage;

    /** The message that {@link #onMessageCleared} wants to keep in the chat, until {@link #keepInChat} reads it. */
    private static final ThreadLocal<Object> messageToKeep = new ThreadLocal<>();
    /** The stored message that the app is about to replace. */
    private static final ThreadLocal<Object> storedMessage = new ThreadLocal<>();

    private SavedMessages() {
    }

    // region Called by the patched app code.

    /**
     * Called when the app makes the copy of a message that has no content any more.
     *
     * @param redactionId id of the deletion, or null if the message expired or the user removed it only here.
     * @param viewedOnce  true if this is media that can be viewed only once, and was viewed.
     */
    public static void onMessageCleared(Object message, String redactionId, boolean viewedOnce) {
        messageToKeep.remove();
        try {
            String id = getId(message);
            boolean disappearing = hasExpiry(message);
            if (redactionId == null && !(disappearing && isExpired(message, System.currentTimeMillis()))) {
                // "Delete for me", so also forget what was saved.
                forget(id);
                return;
            }
            boolean keep = disappearing ? Settings.isEnabled(KEEP_DISAPPEARING_KEY)
                    : !isSentByMe(message) && Settings.isEnabled(KEEP_DELETED_KEY);
            if (keep) {
                String text = getText(message);
                if (text != null && !text.isEmpty()) {
                    save(id, KIND_REMOVED, text);
                }
                removedTexts.remove(id);
                boolean expired = disappearing && isExpired(message, System.currentTimeMillis());
                if (!viewedOnce && SavedMedia.keep(id, getMedia(message), expired ? "Expired" : "Deleted")) {
                    messageToKeep.set(message);
                }
            } else {
                forget(id);
            }
        } catch (Throwable throwable) {
            Log.e(TAG, "Could not handle a removed message", throwable);
        }
    }

    /**
     * Called right after {@link #onMessageCleared}, before the app makes the copy without content.
     *
     * @return true if the copy must keep the content, so that the media stays in the chat.
     */
    public static boolean keepInChat(Object message) {
        boolean keep = messageToKeep.get() == message;
        messageToKeep.remove();
        return keep;
    }

    /** Called with the stored message, or null, when the server sends a deleted message again. */
    public static void setStoredMessage(Object message) {
        storedMessage.set(message);
    }

    /** Called right after {@link #setStoredMessage}, with the empty message that would replace the stored one. */
    public static Object getReplacement(Object replacement) {
        Object stored = storedMessage.get();
        storedMessage.remove();
        try {
            return stored != null && SavedMedia.getLabel(getId(stored)) != null ? stored : replacement;
        } catch (Throwable throwable) {
            Log.e(TAG, "Could not check a stored message", throwable);
            return replacement;
        }
    }

    /** Called before the app replaces the text of a message with an edited one. */
    public static void onMessageEdited(Object message) {
        try {
            if (message == null || !Settings.isEnabled(EDIT_HISTORY_KEY)) {
                return;
            }
            String text = getText(message);
            if (text != null && !text.isEmpty()) {
                save(getId(message), KIND_EDITED, text);
            }
        } catch (Throwable throwable) {
            Log.e(TAG, "Could not save an edited message", throwable);
        }
    }

    /** Called when the app chooses the label of a deleted message, for example "Message Deleted". */
    public static void setDeletedMessage(Object message) {
        deletedMessage = message;
    }

    /** Called with the label, right after {@link #setDeletedMessage}. */
    public static String getDeletedText(String label) {
        Object message = deletedMessage;
        deletedMessage = null;
        try {
            if (message == null || !Settings.isEnabled(
                    hasExpiry(message) ? KEEP_DISAPPEARING_KEY : KEEP_DELETED_KEY)) {
                return label;
            }
            String text = removedText(getId(message));
            return text.isEmpty() ? label : label + "\n" + text;
        } catch (Throwable throwable) {
            Log.e(TAG, "Could not read a removed message", throwable);
            return label;
        }
    }

    /** Called when the app starts to draw the time and "Edited" label of a message. */
    public static void setEditedLabel(Object label) {
        editedMessage = getLabelMessage(label);
    }

    /** Called with the text of the "Edited" label. Messages that are kept in the chat use the same label. */
    public static String getEditedText(String label) {
        String kept = keptLabel(editedMessage);
        return kept == null ? label : kept;
    }

    /** Called with the Compose modifier of the "Edited" label. Makes the label open the edit history. */
    public static Object getEditedModifier(Object modifier) {
        Object message = editedMessage;
        if (message == null || !Settings.isEnabled(EDIT_HISTORY_KEY) || keptLabel(message) != null) {
            return modifier;
        }
        return addClick(modifier, new EditedLabelClick(message));
    }

    // endregion

    /** @return "Deleted" or "Expired" if the message is kept in the chat, or null. */
    private static String keptLabel(Object message) {
        try {
            return message == null ? null : SavedMedia.getLabel(getId(message));
        } catch (Throwable throwable) {
            Log.e(TAG, "Could not check a message", throwable);
            return null;
        }
    }

    static void showEditHistory(Object message) {
        Activity activity = Settings.getActivity();
        if (activity == null) {
            return;
        }
        try {
            String current = getText(message);
            StringBuilder history = new StringBuilder();
            try (Cursor cursor = database().query("versions", new String[]{"text", "saved_at"},
                    "message_id = ? AND kind = ?", new String[]{getId(message), String.valueOf(KIND_EDITED)},
                    null, null, "rowid")) {
                while (cursor.moveToNext()) {
                    String text = cursor.getString(0);
                    if (text.equals(current)) {
                        continue;
                    }
                    history.append("Before ")
                            .append(DateUtils.formatDateTime(activity, cursor.getLong(1),
                                    DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME
                                            | DateUtils.FORMAT_ABBREV_ALL))
                            .append(":\n").append(text).append("\n\n");
                }
            }
            if (history.length() == 0) {
                Toast.makeText(activity, "No earlier version was saved", Toast.LENGTH_SHORT).show();
                return;
            }
            history.append("Now:\n").append(current == null ? "" : current);
            Dialogs.builder(activity).setTitle("Edit history").setMessage(history)
                    .setPositiveButton(android.R.string.ok, null).show();
        } catch (Throwable throwable) {
            Log.e(TAG, "Could not show the edit history", throwable);
        }
    }

    /** Asks the user, and then deletes everything that was saved. */
    public static void confirmClear() {
        Activity activity = Settings.getActivity();
        if (activity == null) {
            return;
        }
        Dialogs.builder(activity).setTitle("Clear saved messages?")
                .setMessage("This deletes the saved texts, and the copies of deleted media. Media that is still "
                        + "in the storage of Beeper stays in the chat until you delete its message.")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    try {
                        database().delete("versions", null, null);
                        SavedMedia.deleteCopies();
                        removedTexts.evictAll();
                        Toast.makeText(activity, "Saved messages cleared", Toast.LENGTH_SHORT).show();
                    } catch (Throwable throwable) {
                        Log.e(TAG, "Could not clear the saved messages", throwable);
                        Toast.makeText(activity, "Could not clear the saved messages", Toast.LENGTH_LONG).show();
                    }
                }).show();
    }

    private static String removedText(String id) {
        String text = removedTexts.get(id);
        if (text == null) {
            text = "";
            try (Cursor cursor = database().query("versions", new String[]{"text"},
                    "message_id = ? AND kind = ?", new String[]{id, String.valueOf(KIND_REMOVED)},
                    null, null, "rowid DESC", "1")) {
                if (cursor.moveToFirst()) {
                    text = cursor.getString(0);
                }
            }
            removedTexts.put(id, text);
        }
        return text;
    }

    private static void save(String id, int kind, String text) {
        ContentValues values = new ContentValues();
        values.put("message_id", id);
        values.put("kind", kind);
        values.put("text", text);
        values.put("saved_at", System.currentTimeMillis());
        database().insertWithOnConflict("versions", null, values, SQLiteDatabase.CONFLICT_IGNORE);
    }

    private static void forget(String id) {
        if (hasDatabase()) {
            database().delete("versions", "message_id = ?", new String[]{id});
            SavedMedia.forget(id);
            removedTexts.remove(id);
        }
    }

    /** @return false for users who never turned these settings on. */
    static boolean hasDatabase() {
        Context context = Settings.getContext();
        return context != null && context.getDatabasePath(DATABASE_NAME).exists();
    }

    static synchronized SQLiteDatabase database() {
        if (helper == null) {
            SQLiteOpenHelper newHelper = new SQLiteOpenHelper(Settings.getContext(), DATABASE_NAME, null, 3) {
                @Override
                public void onCreate(SQLiteDatabase database) {
                    database.execSQL("CREATE TABLE versions (message_id TEXT NOT NULL, kind INTEGER NOT NULL, "
                            + "text TEXT NOT NULL, saved_at INTEGER NOT NULL, UNIQUE (message_id, kind, text))");
                    SavedMedia.createTables(database);
                }

                @Override
                public void onUpgrade(SQLiteDatabase database, int oldVersion, int newVersion) {
                    SavedMedia.createTables(database);
                }
            };
            SQLiteDatabase database = newHelper.getWritableDatabase();
            String[] oldest = {String.valueOf(System.currentTimeMillis() - MAX_AGE_MILLIS)};
            database.delete("versions", "saved_at < ?", oldest);
            database.delete("attachments", "seen_at < ?", oldest);
            helper = newHelper;
        }
        return helper.getWritableDatabase();
    }

    // region Placeholders. The patches replace them with code that reads the obfuscated message class.

    private static String getId(Object message) {
        return "";
    }

    private static String getText(Object message) {
        return null;
    }

    /** @return the image, video, voice, audio or file object of the message, or null. */
    private static Object getMedia(Object message) {
        return null;
    }

    private static boolean isSentByMe(Object message) {
        return false;
    }

    private static boolean hasExpiry(Object message) {
        return false;
    }

    private static boolean isExpired(Object message, long now) {
        return false;
    }

    private static Object getLabelMessage(Object label) {
        return null;
    }

    private static Object addClick(Object modifier, Object onClick) {
        return modifier;
    }

    // endregion
}
