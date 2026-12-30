package app.markgyoni.extension.beeper;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.util.Log;
import android.util.LruCache;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.markgyoni.extension.beeper.settings.Settings;

/**
 * Remembers which removed messages stay in their chat, because they have a photo, video, voice message, audio or
 * file. The app has its files in the cache, which Android can empty, so this also keeps a copy of each file. The app
 * gets the copy when its own file is gone.
 */
@SuppressWarnings("unused")
public final class SavedMedia {
    private static final String TAG = "MorpheSavedMedia";

    /** Must be the same as in SavedMessagesPatches.kt. */
    private static final String KEEP_MEDIA_KEY = "keep_deleted_media";

    /** In a folder that the app can share files from, and that it deletes when the user logs out. */
    private static final String DIRECTORY = "attachments/morphe_kept";
    private static final long MAX_FILE_SIZE = 100L * 1024 * 1024;

    /** Local files by attachment address, because a message has only the address. */
    private static final LruCache<String, String> localFiles = new LruCache<>(2000);
    private static final ExecutorService executor = Executors.newSingleThreadExecutor();

    /** The rows of the media table: labels by message id, and copies by attachment address. */
    private static final Map<String, String> labels = new ConcurrentHashMap<>();
    private static final Map<String, File> copies = new ConcurrentHashMap<>();
    private static volatile boolean loaded;

    private SavedMedia() {
    }

    static void createTables(SQLiteDatabase database) {
        // Earlier test versions had another media table.
        database.execSQL("DROP TABLE IF EXISTS media");
        database.execSQL("CREATE TABLE media (message_id TEXT PRIMARY KEY, address TEXT NOT NULL, "
                + "file TEXT NOT NULL, label TEXT NOT NULL)");
        database.execSQL("CREATE TABLE IF NOT EXISTS attachments (address TEXT PRIMARY KEY, local TEXT NOT NULL, "
                + "seen_at INTEGER NOT NULL)");
    }

    /**
     * Called by the patched app code when it makes its record of an attachment, for example when it reads one from
     * its database. This can be often, and on any thread.
     *
     * @param local address of the downloaded file, or null if the app has not downloaded it.
     * @return the address of the file that the app must use.
     */
    public static String onAttachment(String address, String local) {
        try {
            if (address == null) {
                return local;
            }
            load();
            File copy = copies.get(address);
            boolean missing = local == null || local.isEmpty()
                    || (local.startsWith("file:") && toFile(local) == null);
            if (copy != null && missing && copy.isFile()) {
                return Uri.fromFile(copy).toString();
            }
            if (!missing && Settings.isEnabled(KEEP_MEDIA_KEY) && !local.equals(localFiles.get(address))) {
                localFiles.put(address, local);
                // Also saved, because a message can be deleted after a restart of the app, before its chat is opened.
                executor.execute(() -> saveLocal(address, local));
            }
        } catch (Throwable throwable) {
            Log.e(TAG, "Could not handle an attachment", throwable);
        }
        return local;
    }

    private static void saveLocal(String address, String local) {
        try {
            ContentValues values = new ContentValues();
            values.put("address", address);
            values.put("local", local);
            values.put("seen_at", System.currentTimeMillis());
            SavedMessages.database().insertWithOnConflict("attachments", null, values,
                    SQLiteDatabase.CONFLICT_REPLACE);
        } catch (Throwable throwable) {
            Log.e(TAG, "Could not save the place of an attachment", throwable);
        }
    }

    /**
     * Called for a message that the app is about to erase.
     *
     * @param content the media object of the message, or null if it has none.
     * @return true if the message must stay in the chat.
     */
    static boolean keep(String messageId, Object content, String label) {
        if (content == null) {
            return false;
        }
        load();
        if (labels.containsKey(messageId)) {
            return true;
        }
        if (!Settings.isEnabled(KEEP_MEDIA_KEY)) {
            return false;
        }
        try {
            String address = readAddress(content);
            if (address == null) {
                return false;
            }
            File copy = copy(address);
            ContentValues values = new ContentValues();
            values.put("message_id", messageId);
            values.put("address", address);
            values.put("file", copy == null ? "" : copy.getPath());
            values.put("label", label);
            SavedMessages.database().insertWithOnConflict("media", null, values, SQLiteDatabase.CONFLICT_REPLACE);
            labels.put(messageId, label);
            if (copy != null) {
                copies.put(address, copy);
            }
            return true;
        } catch (Throwable throwable) {
            Log.e(TAG, "Could not keep the media of a removed message", throwable);
            return false;
        }
    }

    /** @return the label of a message that stays in the chat, or null for all other messages. */
    static String getLabel(String messageId) {
        load();
        return labels.get(messageId);
    }

    /** Called when the user deletes a message, so that it does not stay in the chat. */
    static void forget(String messageId) {
        load();
        if (labels.remove(messageId) == null) {
            return;
        }
        String[] id = {messageId};
        try (Cursor cursor = SavedMessages.database().query("media", new String[]{"address", "file"},
                "message_id = ?", id, null, null, null)) {
            while (cursor.moveToNext()) {
                // A forwarded message can have the same address, and then the newest copy is in the map.
                File file = new File(cursor.getString(1));
                copies.remove(cursor.getString(0), file);
                delete(file);
            }
        }
        SavedMessages.database().delete("media", "message_id = ?", id);
    }

    /** Deletes the copies, but not the labels of the messages, because these are still in the chats. */
    static void deleteCopies() {
        load();
        File[] files = directory().listFiles();
        if (files != null) {
            for (File file : files) {
                delete(file);
            }
        }
        copies.clear();
        ContentValues values = new ContentValues();
        values.put("file", "");
        SavedMessages.database().update("media", values, null, null);
    }

    private static synchronized void load() {
        if (loaded || !SavedMessages.hasDatabase()) {
            return;
        }
        try (Cursor cursor = SavedMessages.database().query("media", new String[]{"message_id", "address", "file",
                "label"}, null, null, null, null, null)) {
            while (cursor.moveToNext()) {
                labels.put(cursor.getString(0), cursor.getString(3));
                if (!cursor.getString(2).isEmpty()) {
                    copies.put(cursor.getString(1), new File(cursor.getString(2)));
                }
            }
        }
        loaded = true;
    }

    private static File directory() {
        return new File(Settings.getContext().getFilesDir(), DIRECTORY);
    }

    private static void delete(File file) {
        if (file.isFile() && !file.delete()) {
            Log.w(TAG, "Could not delete a copy");
        }
    }

    /** @return the new copy, or null if the file is not on this phone, is too large or can not be copied. */
    private static File copy(String address) {
        File source = findFile(address);
        if (source == null || source.length() > MAX_FILE_SIZE) {
            Log.i(TAG, "No copy of a removed file: " + (source == null ? "not on this phone" : "too large"));
            return null;
        }
        // The app uses the extension of a file to find its type.
        String name = source.getName();
        int dot = name.lastIndexOf('.');
        File copy = new File(directory(), UUID.randomUUID() + (dot < 0 ? "" : name.substring(dot)));
        try {
            Files.createDirectories(directory().toPath());
            Files.copy(source.toPath(), copy.toPath());
            return copy;
        } catch (IOException exception) {
            Log.e(TAG, "Could not copy a removed file", exception);
            delete(copy);
            return null;
        }
    }

    private static File findFile(String address) {
        File file = toFile(address);
        if (file == null) {
            file = toFile(localFiles.get(address));
        }
        if (file != null) {
            return file;
        }
        try (Cursor cursor = SavedMessages.database().query("attachments", new String[]{"local"}, "address = ?",
                new String[]{address}, null, null, null)) {
            return cursor.moveToFirst() ? toFile(cursor.getString(0)) : null;
        }
    }

    private static File toFile(String uri) {
        if (uri == null || !uri.startsWith("file:")) {
            return null;
        }
        String path = Uri.parse(uri).getPath();
        File file = path == null ? null : new File(path);
        return file != null && file.isFile() ? file : null;
    }

    /**
     * Finds the address of a media object by what it looks like. The names of the fields are obfuscated and are
     * different in every version of the app.
     */
    private static String readAddress(Object content) throws IllegalAccessException {
        for (Field field : content.getClass().getDeclaredFields()) {
            if (field.getType() != String.class || Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            String value = (String) field.get(content);
            if (value != null && value.matches("(?s)(mxc|localmxc|file|content)://.*")) {
                return value;
            }
        }
        return null;
    }
}
