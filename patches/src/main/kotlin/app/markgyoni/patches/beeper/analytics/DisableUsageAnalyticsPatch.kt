package app.markgyoni.patches.beeper.analytics

import app.markgyoni.patches.shared.Constants.COMPATIBILITY_BEEPER
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.bytecodePatch

@Suppress("unused")
val disableUsageAnalyticsPatch = bytecodePatch(
    name = "Disable usage analytics",
    description = "Turns off the RudderStack usage analytics. Crash reports are still sent to Beeper.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_BEEPER)

    execute {
        // The app keeps a null client while the user is opted out, so it handles null.
        AnalyticsClientBuilderFingerprint.method.addInstructions(
            0,
            """
                const/4 v0, 0x0
                return-object v0
            """,
        )

        // Also drop the events, in case the app gets a client in another way.
        AnalyticsSendEventFingerprint.method.addInstructions(0, "return-void")
    }
}
