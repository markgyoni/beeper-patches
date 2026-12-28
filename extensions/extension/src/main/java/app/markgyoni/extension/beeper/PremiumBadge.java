package app.markgyoni.extension.beeper;

import android.util.Log;
import app.markgyoni.extension.beeper.settings.Settings;

/**
 * Keeps the "+" plan badge of a settings feature off while its patch is on, and keeps the value the
 * feature reports to the app on. The badge and the feature rows ask the billing plan and the
 * feature's own setting cell, not the flag cell the patch unlocks, so they stay on the plan. The
 * patched gates call these with the feature or the key of the setting. Every call logs under the
 * tag MorpheBadge, so a connected adb can see which gate the app really asks.
 */
@SuppressWarnings("unused")
public final class PremiumBadge {
    private static final String TAG = "MorpheBadge";

    private PremiumBadge() {
    }

    /**
     * @param feature the plan feature of the settings row, e.g. CustomAppIcon or StealthMode.
     * @param locked  true when the account plan does not include the feature, so the "+" would show.
     * @return false to hide the "+", else what the plan said.
     */
    public static boolean badge(Object feature, boolean locked) {
        boolean result = locked;
        if (locked && feature != null) {
            switch (feature.toString()) {
                case "CustomAppIcon":
                    result = !Settings.isEnabled("custom_app_icon");
                    break;
                case "StealthMode":
                    result = !Settings.isEnabled("incognito_mode");
                    break;
                default:
                    break;
            }
            Log.i(TAG, "gate " + feature + " locked=" + locked + " -> " + result);
        }
        return result;
    }

    /**
     * @param value      the value the feature reads from its own setting cell.
     * @param settingKey the key of the patch setting of the feature.
     * @return the value unchanged, logging it so adb can see the feature report.
     */
    public static Object value(Object value, String settingKey) {
        Log.i(TAG, "value " + settingKey + " cell = " + value);
        return value;
    }

    /**
     * @param plan the raw account plan string, e.g. "FREE" or "PLUS", may be null.
     * @return the plan unchanged, logging it so adb can see what the rows compare to "FREE".
     */
    public static String tracePlan(String plan) {
        Log.i(TAG, "plan = " + plan);
        return plan;
    }

    /**
     * The settings benefit row draws its "+ ..." pill while the feature reports on and the plan is
     * "FREE". True hides the whole row check, so the row renders like a free feature: no pill, and
     * the feature keeps working, exactly what unlocking the feature should look like.
     *
     * @param row the settings benefit row, holding its plan feature in its "d" field.
     */
    public static boolean hideBenefit(Object row) {
        try {
            Object feature = row.getClass().getField("d").get(row);
            if (feature != null) {
                String name = feature.toString();
                boolean hidden;
                if (name.equals("CustomAppIcon")) {
                    hidden = Settings.isEnabled("custom_app_icon");
                } else if (name.equals("StealthMode")) {
                    hidden = Settings.isEnabled("incognito_mode");
                } else {
                    return false;
                }
                Log.i(TAG, "benefit " + name + " -> hidden=" + hidden);
                return hidden;
            }
        } catch (Throwable ignored) {
            // A renamed row field or an unexpected row: keep the pill, never crash.
        }
        return false;
    }
}
