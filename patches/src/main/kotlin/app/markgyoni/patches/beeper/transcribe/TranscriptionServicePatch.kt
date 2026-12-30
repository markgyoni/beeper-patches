package app.markgyoni.patches.beeper.transcribe

import app.markgyoni.patches.beeper.settings.SettingsSection
import app.markgyoni.patches.beeper.settings.registerAction
import app.markgyoni.patches.beeper.settings.settingsRegistryPatch
import app.markgyoni.patches.shared.Constants.COMPATIBILITY_BEEPER
import app.markgyoni.patches.shared.FeatureFlagsFingerprint
import app.markgyoni.patches.shared.PreferencesSectionsFingerprint
import app.markgyoni.patches.shared.featureFlagCellWrite
import app.markgyoni.patches.shared.fillPlaceholder
import app.markgyoni.patches.shared.hideSectionBadge
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.string
import app.morphe.patcher.util.smali.ExternalLabel

private const val EXTENSION_CLASS = "Lapp/markgyoni/extension/beeper/Transcription;"

private const val STRING = "Ljava/lang/String;"
private const val OBJECT = "Ljava/lang/Object;"

/**
 * The request to Beeper: transcribe(fileName, bytes, language, continuation). It runs on the IO dispatcher and
 * returns a Kotlin Result, which is the value itself or a Result.Failure.
 */
private object TranscribeRequestFingerprint : Fingerprint(
    returnType = OBJECT,
    filters = listOf(string("transcribe")),
    custom = { method, _ ->
        method.parameterTypes.size == 4 &&
            method.parameterTypes.take(3).map { it.toString() } == listOf(STRING, "[B", STRING)
    },
)

private object TranscribeResultFingerprint : Fingerprint(
    name = "toString",
    filters = listOf(string("TranscribeResultWithInfo(text=")),
)

/** kotlin.Result.Failure */
private object ResultFailureFingerprint : Fingerprint(
    name = "toString",
    filters = listOf(string("Failure(")),
    custom = { _, classDef ->
        classDef.methods.any {
            it.name == "<init>" && it.parameterTypes.map { type -> type.toString() } == listOf("Ljava/lang/Throwable;")
        }
    },
)

@Suppress("unused")
val transcriptionServicePatch = bytecodePatch(
    name = "Transcription service",
    description = "Transcribe voice messages with OpenRouter or your own server. Uses Beeper until you set it up.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_BEEPER)

    dependsOn(settingsRegistryPatch)

    execute {
        registerAction(
            section = SettingsSection.CHATS,
            title = "Transcription service",
            summary = "Transcribe voice messages with OpenRouter or your own server instead of Beeper",
            // Must be the same as ACTION_TRANSCRIPTION in SettingsLink.java.
            actionId = "transcription_service",
        )

        val result = TranscribeResultFingerprint.classDef
        val constructor = result.methods.singleOrNull {
            it.name == "<init>" && it.parameterTypes.map { type -> type.toString() } == List(3) { STRING }
        } ?: throw PatchException("${result.type} has no constructor with 3 strings")
        val failure = ResultFailureFingerprint.classDef.type

        mutableClassDefBy(EXTENSION_CLASS).apply {
            fillPlaceholder(
                "success", 1,
                """
                    new-instance v0, ${result.type}
                    invoke-direct { v0, p0, p1, p2 }, ${result.type}->${constructor.name}($STRING$STRING$STRING)V
                    return-object v0
                """,
            )
            fillPlaceholder(
                "failure", 1,
                """
                    new-instance v0, $failure
                    invoke-direct { v0, p0 }, $failure-><init>(Ljava/lang/Throwable;)V
                    return-object v0
                """,
            )
        }

        TranscribeRequestFingerprint.method.apply {
            addInstructionsWithLabels(
                0,
                """
                    invoke-static { }, $EXTENSION_CLASS->isActive()Z
                    move-result v0
                    if-eqz v0, :morphe_beeper
                    invoke-static/range { p1 .. p3 }, $EXTENSION_CLASS->transcribe($STRING[B$STRING)$OBJECT
                    move-result-object v0
                    return-object v0
                """,
                ExternalLabel("morphe_beeper", getInstruction(0)),
            )
        }

        // Without this flag, the app counts the free transcriptions of the account, also when Beeper does not
        // do the work. It changes nothing while the service is Beeper.
        val (writeIndex, register) = featureFlagCellWrite("voice-transcription")
        FeatureFlagsFingerprint.method.addInstructions(
            writeIndex,
            """
                invoke-static { v$register }, $EXTENSION_CLASS->force(Z)Z
                move-result v$register
            """,
        )

        // The Transcriptions section of the Beeper preferences has a "+ Plus" pill.
        PreferencesSectionsFingerprint.method.hideSectionBadge("pref_category_transcriptions") { register ->
            """
                invoke-static { }, $EXTENSION_CLASS->isActive()Z
                move-result $register
            """
        }
    }
}
