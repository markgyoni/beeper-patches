package app.markgyoni.extension.beeper;

import app.markgyoni.extension.beeper.settings.Settings;

/**
 * Removes the "+" plan badge of a settings feature while its patch is on.
 * The settings badge comes from the billing plan, not from the feature flag cell, so it stays after
 * the feature is unlocked. The badge gate calls this with the feature and what the plan said.
 */
@SuppressWarnings("unused")
public final class PremiumBadge {
    private PremiumBadge() {
    }

    /**
     * @param feature the plan feature of the settings row, e.g. CustomAppIcon or StealthMode.
     * @param locked  true when the account plan does not include the feature, so the "+" would show.
     * @return false to hide the "+", else what the plan said.
     */
    public static boolean badge(Object feature, boolean locked) {
        if (!locked || feature == null) {
            return locked;
        }
        switch (feature.toString()) {
            case "CustomAppIcon":
                return !Settings.isEnabled("custom_app_icon");
            case "StealthMode":
                return !Settings.isEnabled("incognito_mode");
            default:
                return locked;
        }
    }
}
