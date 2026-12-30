package app.markgyoni.patches.beeper.analytics

import app.markgyoni.patches.beeper.settings.SettingsSection
import app.markgyoni.patches.beeper.settings.registerSwitch
import app.markgyoni.patches.beeper.settings.settingsRegistryPatch
import app.markgyoni.patches.shared.Constants.COMPATIBILITY_BEEPER
import app.markgyoni.patches.shared.returnEarlyIfEnabled
import app.markgyoni.patches.shared.toSmali
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction35c
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/** Must be the same as in Telemetry.java. */
private const val SETTING_KEY = "disable_telemetry"
private const val EXTENSION_CLASS = "Lapp/markgyoni/extension/beeper/Telemetry;"

private const val STRING = "Ljava/lang/String;"

/** The interface of the Go library that runs the bridges. It sends events to the same server as the app. */
private const val SDK_CLASS = "Lsdk/BeeperAPI;"
private const val SDK_CONFIGURE = "configureEventserv"
private const val SDK_ENABLE = "setEventservEnabled"

@Suppress("unused")
val disableTelemetryPatch = bytecodePatch(
    name = "Disable telemetry",
    description = "Stop all usage analytics, automatic crash reports and metrics.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_BEEPER)

    dependsOn(settingsRegistryPatch, disableBridgeMetricsPatch)

    execute {
        registerSwitch(
            section = SettingsSection.PRIVACY,
            key = SETTING_KEY,
            title = "Disable telemetry",
            summary = "Do not send usage data, automatic crash reports or metrics. Restart Beeper after a change.",
        )

        // RudderStack. The app keeps a null client while the user is opted out, so it handles null.
        AnalyticsClientBuilderFingerprint.method.returnEarlyIfEnabled(
            SETTING_KEY,
            """
                const/4 v0, 0x0
                return-object v0
            """,
        )
        // Also drop the events, in case the app gets a client in another way.
        AnalyticsSendEventFingerprint.method.returnEarlyIfEnabled(SETTING_KEY)

        // The event server. After PERMANENT the app deletes the events, also those from before the patch.
        // It is the last result that the method loads, for the statuses that are not a success or a 5xx.
        val post = EventServerPostFingerprint.method
        val permanent = post.instructions.mapNotNull {
            ((it as? ReferenceInstruction)?.reference as? FieldReference)
                ?.takeIf { field -> field.type == field.definingClass }
        }.filter { field ->
            classDefBy(field.definingClass).superclass == "Ljava/lang/Enum;"
        }.lastOrNull() ?: throw PatchException("${post.toSmali()} does not return a result")
        post.returnEarlyIfEnabled(
            SETTING_KEY,
            """
                sget-object v0, ${permanent.toSmali()}
                return-object v0
            """,
        )

        SentryInitFingerprint.method.returnEarlyIfEnabled(SETTING_KEY)
        NotificationStatisticsFingerprint.method.returnEarlyIfEnabled(SETTING_KEY)
        DataTransportUploadFingerprint.method.returnEarlyIfEnabled(SETTING_KEY)

        // The Go library gets its event server and its switch from the app.
        val callers = mutableListOf<Pair<String, String>>()
        classDefForEach { classDef ->
            classDef.methods.forEach { method ->
                if (method.sdkCalls().isNotEmpty()) callers += classDef.type to method.toSmali()
            }
        }
        val patched = mutableSetOf<String>()
        callers.forEach { (type, name) ->
            val method = mutableClassDefBy(type).methods.single { it.toSmali() == name }
            method.sdkCalls().asReversed().forEach { (index, call) ->
                // The first register is the library, and the second is the address or the switch.
                val register = method.getInstruction<Instruction35c>(index).registerD
                method.addInstructions(
                    index,
                    if (call == SDK_CONFIGURE) {
                        serverCall(register)
                    } else {
                        """
                            invoke-static { v$register }, $EXTENSION_CLASS->allow(Z)Z
                            move-result v$register
                        """
                    },
                )
                patched += call
            }
        }
        if (patched != setOf(SDK_CONFIGURE, SDK_ENABLE)) {
            throw PatchException("The app sets up the events of the bridge library in another way: $patched")
        }
    }
}

private fun serverCall(register: Int) = """
    invoke-static/range { v$register .. v$register }, $EXTENSION_CLASS->server($STRING)$STRING
    move-result-object v$register
"""

/** The index and name of each call that sets up the events of the Go library. */
private fun Method.sdkCalls(): List<Pair<Int, String>> =
    implementation?.instructions?.withIndex()?.mapNotNull { (index, instruction) ->
        if (instruction.opcode != Opcode.INVOKE_INTERFACE) return@mapNotNull null
        val reference = (instruction as ReferenceInstruction).reference as MethodReference
        if (reference.definingClass != SDK_CLASS) return@mapNotNull null
        reference.name.takeIf { it == SDK_CONFIGURE || it == SDK_ENABLE }?.let { index to it }
    }.orEmpty()
