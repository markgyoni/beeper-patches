package app.markgyoni.patches.beeper.analytics

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.string

/** Creates the RudderStack client. RudderClient.getInstance() is inlined into it. */
internal object AnalyticsClientBuilderFingerprint : Fingerprint(
    isStatic = true,
    parameters = listOf(),
    filters = listOf(
        string("rudderstack.beeper-tools.com"),
        string("getInstance: instance null. creating instance"),
    ),
)

/** All RudderStack events (track, identify, ...) go through this method. */
internal object AnalyticsSendEventFingerprint : Fingerprint(
    isStatic = true,
    returnType = "V",
    filters = listOf(
        string("User Opted out for tracking the activity, hence dropping the event"),
    ),
)

/** Sends a batch of events to the event server of Beeper. Returns the enum OK, RETRY or PERMANENT. */
internal object EventServerPostFingerprint : Fingerprint(
    returnType = "Ljava/lang/Enum;",
    filters = listOf(string("https://es.beeper-tools.com/track")),
)

/** SentryAndroid.init(context, logger, configuration). Without it, all calls to Sentry do nothing. */
internal object SentryInitFingerprint : Fingerprint(
    isStatic = true,
    returnType = "V",
    filters = listOf(string("Fatal error during SentryAndroid.init(...)")),
)

/** Firebase Messaging: reports each received notification to the BigQuery project of Beeper. */
internal object NotificationStatisticsFingerprint : Fingerprint(
    isStatic = true,
    returnType = "V",
    parameters = listOf("Landroid/content/Intent;"),
    filters = listOf(
        string("FCM_CLIENT_EVENT_LOGGING"),
        string("Failed to send big query analytics payload."),
    ),
)

/** The uploader of Google DataTransport, which ML Kit and Firebase use only for statistics. */
internal object DataTransportUploadFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        string("Unknown backend for %s, deleting event batch for it..."),
        string("GDT_CLIENT_METRICS"),
    ),
)
