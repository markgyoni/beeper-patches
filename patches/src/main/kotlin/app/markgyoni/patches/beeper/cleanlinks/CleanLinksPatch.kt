package app.markgyoni.patches.beeper.cleanlinks

import app.markgyoni.patches.beeper.settings.SettingsSection
import app.markgyoni.patches.beeper.settings.registerSwitch
import app.markgyoni.patches.beeper.settings.settingsRegistryPatch
import app.markgyoni.patches.shared.Constants.COMPATIBILITY_BEEPER
import app.markgyoni.patches.shared.toSmali
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val CLEAN = "Lapp/markgyoni/extension/beeper/CleanLinks;->clean(Ljava/lang/String;)Ljava/lang/String;"

/** Must be the same as SETTING_KEY in CleanLinks.java. */
private const val SETTING_KEY = "clean_links"

private const val GET_URL = "Landroid/text/style/URLSpan;->getURL()Ljava/lang/String;"

/** openUri(uri) of the Compose AndroidUriHandler, which opens the links that the user taps. */
private object OpenUriFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Ljava/lang/String;"),
    filters = listOf(string("android.intent.action.VIEW"), string("Can't open ")),
)

private fun Instruction.callsGetUrl() =
    ((this as? ReferenceInstruction)?.reference as? MethodReference)?.toSmali() == GET_URL

@Suppress("unused")
val cleanLinksPatch = bytecodePatch(
    name = "Clean links",
    description = "Remove tracking parameters from the links that you open.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_BEEPER)

    dependsOn(settingsRegistryPatch)

    execute {
        registerSwitch(
            section = SettingsSection.PRIVACY,
            key = SETTING_KEY,
            title = "Clean links",
            summary = "Remove tracking parameters, such as utm_source and fbclid, from the links that you open",
        )

        OpenUriFingerprint.method.addInstructions(
            0,
            """
                invoke-static/range { p1 .. p1 }, $CLEAN
                move-result-object p1
            """,
        )

        // The app finds the links in the text of a message with Linkify, and reads them from its spans.
        // The "copy link" action uses these too.
        val callers = mutableListOf<Pair<String, String>>()
        classDefForEach { classDef ->
            classDef.methods.forEach { method ->
                if (method.implementation?.instructions?.any { it.callsGetUrl() } == true) {
                    callers += classDef.type to method.toSmali()
                }
            }
        }
        if (callers.isEmpty()) throw PatchException("The app does not read links from spans")
        callers.forEach { (type, smali) ->
            val method = mutableClassDefBy(type).methods.single { it.toSmali() == smali }
            method.instructions.indices.filter { method.getInstruction<Instruction>(it).callsGetUrl() }
                .asReversed().forEach { index ->
                    val register = method.getInstruction<OneRegisterInstruction>(index + 1).registerA
                    method.addInstructions(
                        index + 2,
                        """
                            invoke-static/range { v$register .. v$register }, $CLEAN
                            move-result-object v$register
                        """,
                    )
                }
        }
    }
}
