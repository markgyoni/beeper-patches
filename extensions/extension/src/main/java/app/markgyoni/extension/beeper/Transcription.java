package app.markgyoni.extension.beeper;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.security.NetworkSecurityPolicy;
import android.text.InputType;
import android.util.Log;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import app.markgyoni.extension.beeper.settings.Settings;

/**
 * Sends voice messages to OpenRouter or to a server of the user instead of to Beeper. Both have the same API:
 * {@code POST {base}/audio/transcriptions}. The "Transcription service" patch calls this from the app code.
 */
@SuppressWarnings("unused")
public final class Transcription {
    private static final String TAG = "MorpheTranscription";

    /** App-private, and the app has no backups. The API keys are here. */
    private static final String PREFERENCES_NAME = "morphe_transcription";
    private static final String SERVICE = "service";
    private static final String OPENROUTER = "openrouter";
    private static final String SELF_HOSTED = "selfhosted";

    private static final String OPENROUTER_URL = "https://openrouter.ai/api/v1";
    private static final String OPENROUTER_MODELS = OPENROUTER_URL + "/models?output_modalities=transcription";

    private static final int CONNECT_TIMEOUT = 15_000;
    /** A server without a GPU can need minutes for a long voice message. */
    private static final int READ_TIMEOUT = 300_000;

    private Transcription() {
    }

    // region Called by the patched app code.

    /** @return true if the user chose a service of their own, and filled in what it needs. */
    public static boolean isActive() {
        try {
            return config() != null;
        } catch (Throwable throwable) {
            Log.e(TAG, "Could not read the settings", throwable);
            return false;
        }
    }

    /** The app limits free transcriptions, because they cost Beeper money. These do not. */
    public static boolean force(boolean original) {
        return original || isActive();
    }

    /**
     * Called on a background thread, instead of the request to Beeper.
     *
     * @return the result object of the app.
     */
    public static Object transcribe(String fileName, byte[] audio, String language) {
        try {
            Config config = config();
            if (config == null) {
                throw new IOException("No transcription service is set");
            }
            String text = request(config, fileName, audio, language);
            if (text.isEmpty()) {
                throw new IOException("No speech was recognized");
            }
            return success(text, config.model, language);
        } catch (Throwable throwable) {
            Log.e(TAG, "Could not transcribe", throwable);
            // The app only says that it failed.
            toast("Transcription: " + message(throwable));
            return failure(throwable);
        }
    }

    // endregion

    // region Placeholders. The patch replaces them with code that makes the obfuscated result classes.

    private static Object success(String text, String model, String language) {
        return null;
    }

    private static Object failure(Throwable throwable) {
        return null;
    }

    // endregion

    private static final class Config {
        final String url;
        final String key;
        final String model;

        Config(String url, String key, String model) {
            this.url = url;
            this.key = key;
            this.model = model;
        }
    }

    private static Config config() {
        Context context = Settings.getContext();
        if (context == null) {
            return null;
        }
        SharedPreferences preferences = preferences(context);
        String service = preferences.getString(SERVICE, "");
        if (service.isEmpty()) {
            return null;
        }
        String url = OPENROUTER.equals(service) ? OPENROUTER_URL : preferences.getString(service + "_url", "");
        String key = preferences.getString(service + "_key", "");
        String model = preferences.getString(service + "_model", "");
        boolean complete = !url.isEmpty() && !model.isEmpty() && (!OPENROUTER.equals(service) || !key.isEmpty());
        return complete ? new Config(url, key, model) : null;
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE);
    }

    private static String request(Config config, String fileName, byte[] audio, String language) throws Exception {
        String boundary = "morphe-" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream(audio.length + 1024);
        writeField(body, boundary, "model", config.model);
        writeField(body, boundary, "response_format", "json");
        if (language != null && !language.isEmpty()) {
            writeField(body, boundary, "language", language);
        }
        String safeName = fileName == null ? "audio.ogg" : fileName.replaceAll("[\"\\r\\n]", "_");
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + safeName
                + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(audio);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        String response = http(config.url + "/audio/transcriptions", config.key,
                "multipart/form-data; boundary=" + boundary, body.toByteArray());
        return new JSONObject(response).getString("text").trim();
    }

    private static void writeField(OutputStream body, String boundary, String name, String value) throws IOException {
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n"
                + value + "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    /** Sends a POST request if there is a body, else a GET request. */
    private static String http(String url, String key, String contentType, byte[] body) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try {
            connection.setConnectTimeout(CONNECT_TIMEOUT);
            connection.setReadTimeout(READ_TIMEOUT);
            // Do not send the key and the recording to another server.
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "application/json");
            if (key != null && !key.isEmpty()) {
                connection.setRequestProperty("Authorization", "Bearer " + key);
            }
            if (body != null) {
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", contentType);
                connection.setFixedLengthStreamingMode(body.length);
                try (OutputStream stream = connection.getOutputStream()) {
                    stream.write(body);
                }
            }
            int status = connection.getResponseCode();
            boolean ok = status >= 200 && status < 300;
            String response = read(ok ? connection.getInputStream() : connection.getErrorStream());
            if (!ok) {
                throw new IOException(errorMessage(status, response));
            }
            return response;
        } finally {
            connection.disconnect();
        }
    }

    private static String read(InputStream stream) throws IOException {
        if (stream == null) {
            return "";
        }
        try (InputStream input = stream) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) > 0) {
                output.write(buffer, 0, count);
            }
            return output.toString("UTF-8");
        }
    }

    private static String errorMessage(int status, String response) {
        String detail = "";
        try {
            JSONObject json = new JSONObject(response);
            Object error = json.opt("error");
            detail = error instanceof JSONObject ? ((JSONObject) error).optString("message")
                    : error != null ? error.toString() : json.optString("detail");
        } catch (Exception ignored) {
            // Not JSON, for example the error page of a proxy.
        }
        if (status == 401 || status == 403) {
            detail = "the server refused the API key";
        } else if (detail.isEmpty()) {
            detail = status >= 300 && status < 400 ? "the server redirects, so check the address"
                    : status == 404 ? "not found, so check the address and the model" : "the server failed";
        }
        return detail + " (" + status + ")";
    }

    private static String message(Throwable throwable) {
        String message = throwable.getMessage();
        return message == null || message.isEmpty() ? throwable.getClass().getSimpleName() : message;
    }

    private static void toast(String text) {
        Context context = Settings.getContext();
        if (context != null) {
            new Handler(Looper.getMainLooper()).post(
                    () -> Toast.makeText(context, text, Toast.LENGTH_LONG).show());
        }
    }

    // region Settings

    /** Settings action: choose the service. */
    public static void showSettings() {
        Activity activity = Settings.getActivity();
        if (activity == null) {
            return;
        }
        String[] services = {"", OPENROUTER, SELF_HOSTED};
        String[] names = {"Beeper", "OpenRouter", "Self-hosted server"};
        String current = preferences(activity).getString(SERVICE, "");
        int checked = OPENROUTER.equals(current) ? 1 : SELF_HOSTED.equals(current) ? 2 : 0;
        Dialogs.builder(activity).setTitle("Transcription service")
                .setSingleChoiceItems(names, checked, (dialog, which) -> {
                    dialog.dismiss();
                    if (which == 0) {
                        preferences(activity).edit().remove(SERVICE).apply();
                        toast("Voice messages are transcribed by Beeper");
                    } else {
                        showServiceSettings(activity, services[which], names[which]);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private static void showServiceSettings(Activity activity, String service, String name) {
        boolean openRouter = OPENROUTER.equals(service);
        SharedPreferences preferences = preferences(activity);
        AlertDialog.Builder builder = Dialogs.builder(activity);
        Context context = builder.getContext();

        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        int side = Dialogs.dp(context, 24);
        layout.setPadding(side, Dialogs.dp(context, 8), side, 0);

        TextView note = new TextView(context);
        note.setText(openRouter
                ? "Voice messages that you transcribe are sent to OpenRouter and the provider of the model. "
                + "OpenRouter bills them to your account."
                : "The server needs an OpenAI-compatible /v1/audio/transcriptions API, "
                + "for example Speaches or LocalAI.");
        layout.addView(note);

        EditText url = openRouter ? null : field(layout, "Address, for example https://stt.example.com",
                InputType.TYPE_TEXT_VARIATION_URI, preferences.getString(service + "_url", ""));
        EditText key = field(layout, openRouter ? "API key" : "API key (if the server needs one)",
                InputType.TYPE_TEXT_VARIATION_PASSWORD, preferences.getString(service + "_key", ""));
        EditText model = field(layout, "Model", InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                preferences.getString(service + "_model", ""));

        Button choose = new Button(context, null, android.R.attr.borderlessButtonStyle);
        choose.setText("Choose a model");
        layout.addView(choose);
        choose.setOnClickListener(view -> {
            try {
                String base = openRouter ? OPENROUTER_URL : normalizeUrl(url.getText().toString());
                chooseModel(activity, openRouter ? OPENROUTER_MODELS : base + "/models",
                        openRouter ? "" : key.getText().toString().trim(), model);
            } catch (IOException exception) {
                toast(message(exception));
            }
        });

        AlertDialog dialog = builder.setTitle(name).setView(layout)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Save", null)
                .create();
        dialog.show();
        // Set here, because a listener of the builder always closes the dialog.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                String newUrl = openRouter ? "" : normalizeUrl(url.getText().toString());
                String newKey = key.getText().toString().trim();
                String newModel = model.getText().toString().trim();
                if (openRouter && newKey.isEmpty()) {
                    throw new IOException("Enter your OpenRouter API key");
                }
                if (newModel.isEmpty()) {
                    throw new IOException("Choose a model");
                }
                preferences.edit().putString(SERVICE, service)
                        .putString(service + "_url", newUrl)
                        .putString(service + "_key", newKey)
                        .putString(service + "_model", newModel)
                        .apply();
                // Else there is no button to start a transcription with.
                Settings.set("hide_transcribe_button", false);
                dialog.dismiss();
                toast("Saved. Restart Beeper to remove its limit of free transcriptions.");
            } catch (IOException exception) {
                toast(message(exception));
            }
        });
    }

    private static EditText field(LinearLayout layout, String hint, int variation, String value) {
        EditText field = new EditText(layout.getContext());
        field.setHint(hint);
        field.setInputType(InputType.TYPE_CLASS_TEXT | variation);
        field.setSingleLine(true);
        field.setText(value);
        layout.addView(field, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return field;
    }

    /** Accepts the address of the server, of its API, or of the transcription endpoint. */
    static String normalizeUrl(String input) throws IOException {
        String url = input.trim().replaceAll("/+$", "").replaceAll("/audio/transcriptions$", "");
        if (url.isEmpty()) {
            throw new IOException("Enter the address of the server");
        }
        if (!url.contains("://")) {
            url = "https://" + url;
        }
        Uri uri = Uri.parse(url);
        String host = uri.getHost();
        boolean http = "http".equalsIgnoreCase(uri.getScheme());
        if (host == null || host.isEmpty() || !(http || "https".equalsIgnoreCase(uri.getScheme()))) {
            throw new IOException("This is not a web address");
        }
        if (http && !NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(host)) {
            throw new IOException("Beeper can only connect to https addresses");
        }
        String path = uri.getPath();
        return path == null || path.isEmpty() ? url + "/v1" : url;
    }

    private static void chooseModel(Activity activity, String url, String key, EditText target) {
        toast("Loading the models\u2026");
        new Thread(() -> {
            try {
                JSONArray data = new JSONObject(http(url, key, null, null)).getJSONArray("data");
                List<String> ids = new ArrayList<>();
                List<String> labels = new ArrayList<>();
                for (int i = 0; i < data.length(); i++) {
                    JSONObject model = data.getJSONObject(i);
                    String id = model.getString("id");
                    String name = model.optString("name");
                    ids.add(id);
                    labels.add(name.isEmpty() || name.equals(id) ? id : name + "\n" + id);
                }
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) {
                        return;
                    }
                    if (ids.isEmpty()) {
                        toast("The server has no models yet");
                        return;
                    }
                    Dialogs.showSearchList(activity, "Choose a model", labels, labels,
                            index -> target.setText(ids.get(index)));
                });
            } catch (Throwable throwable) {
                Log.e(TAG, "Could not load the models", throwable);
                toast("Could not load the models: " + message(throwable));
            }
        }, "morphe-models").start();
    }

    // endregion
}
