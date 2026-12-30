package app.markgyoni.extension.beeper;

import app.markgyoni.extension.beeper.settings.Settings;

/** Called by the "Disable telemetry" patch where the app sets up a reporting server. */
@SuppressWarnings("unused")
public final class Telemetry {
    /** Must be the same as in DisableTelemetryPatch.kt. */
    private static final String SETTING_KEY = "disable_telemetry";

    /** Port 9 of the phone itself. Nothing listens there, and other apps cannot open it. */
    private static final String NOWHERE = "https://127.0.0.1:9";

    private Telemetry() {
    }

    /** @return the server to send reports to. */
    public static String server(String url) {
        return Settings.isEnabled(SETTING_KEY) ? NOWHERE : url;
    }

    /** @return whether the bridge library may send events. */
    public static boolean allow(boolean enabled) {
        return enabled && !Settings.isEnabled(SETTING_KEY);
    }
}
