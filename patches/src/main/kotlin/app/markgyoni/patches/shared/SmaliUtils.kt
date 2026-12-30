package app.markgyoni.patches.shared

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resource.resourceId
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction35c
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction3rc
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation

internal fun MethodReference.toSmali() =
    "$definingClass->$name(${parameterTypes.joinToString("")})$returnType"

internal fun FieldReference.toSmali() = "$definingClass->$name:$type"

internal fun String.toSmaliString() = buildString {
    for (char in this@toSmaliString) {
        when (char) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            else -> append(char)
        }
    }
}

internal fun Long.toSmaliInt(): String {
    if (this !in 0..Int.MAX_VALUE) throw PatchException("Unexpected resource id: $this")
    return "0x" + toString(16)
}

/** Replaces the placeholder method [name] with [smali], which can use [locals] registers from v0. */
internal fun MutableClass.fillPlaceholder(name: String, locals: Int, smali: String) {
    val placeholder = methods.singleOrNull { it.name == name }
        ?: throw PatchException("$type has no single $name method")
    val parameterRegisters = placeholder.parameterTypes.sumOf {
        (if (it.toString() == "J" || it.toString() == "D") 2 else 1).toInt()
    } + if (AccessFlags.STATIC.isSet(placeholder.accessFlags)) 0 else 1

    val filled = ImmutableMethod(
        type,
        name,
        placeholder.parameters,
        placeholder.returnType,
        placeholder.accessFlags,
        null,
        null,
        ImmutableMethodImplementation(locals + parameterRegisters, emptyList(), null, null),
    ).toMutable().apply { addInstructions(0, smali) }
    methods.remove(placeholder)
    methods.add(filled)
}

/** Runs [smali] at the start of the method, but only while the setting [key] is on. It must return. */
internal fun MutableMethod.returnEarlyIfEnabled(key: String, smali: String = "return-void") {
    val parameterRegisters = parameterTypes.sumOf {
        (if (it.toString() == "J" || it.toString() == "D") 2 else 1).toInt()
    } + if (AccessFlags.STATIC.isSet(accessFlags)) 0 else 1
    if (implementation!!.registerCount <= parameterRegisters) {
        throw PatchException("${toSmali()} has no free register")
    }

    addInstructionsWithLabels(
        0,
        """
            const-string v0, "$key"
            invoke-static { v0 }, $SETTINGS_CLASS->isEnabled(Ljava/lang/String;)Z
            move-result v0
            if-eqz v0, :morphe_setting_off
            $smali
        """,
        ExternalLabel("morphe_setting_off", getInstruction(0)),
    )
}

internal const val SETTINGS_CLASS = "Lapp/markgyoni/extension/beeper/settings/Settings;"


/**
 * The feature flags repository of Beeper: it holds a cell for every plan feature, and rewrites the
 * cells when the flags of the account arrive. Its name and the name of its update method are
 * obfuscated, so it is found by two strings that only its update method holds.
 */
internal object FeatureFlagsFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        // In the order of the code.
        string("max-accounts-per-bridge"),
        string("FeatureFlagsRepository"),
    ),
)

/**
 * Finds where the value of the feature flag cell with the server [key] is written in the feature
 * flags update.
 *
 * The cell is located by its stable server [key] (for example `"stealth-mode"`), not by its
 * obfuscated field name: the update loads a const-string with the key right before it reads the
 * cell field of the repository.
 *
 * @return the index to change the value at, right before the instruction that writes the cell, and
 * the register that holds the value there: `registerC` for the boolean cells (a static setter keeps
 * the value first) and `registerE` for the limit cell (a method on the cell keeps it last). A 35c
 * call exposes its three register arguments as `registerC`, `registerD` and `registerE`, in order.
 *
 * The write is returned, not the cell read before it, because the branches that parse the flag jump
 * forward to the read, and adding instructions before an instruction a branch points to leaves the
 * branch on the read, jumping over the added instructions. Between the read and the write the value
 * register already holds the flag, and only the write consumes it.
 */
internal fun BytecodePatchContext.featureFlagCellWrite(key: String): Pair<Int, Int> {
    val method = FeatureFlagsFingerprint.method
    val instructions = method.instructions
    val featureFlagsClass = method.definingClass

    val keyIndex = instructions.indexOfFirst {
        ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == key
    }
    if (keyIndex < 0) throw PatchException("The feature flags update has no \"$key\" cell")

    // The cell is the next field of the feature flags class that the update reads after the key.
    val cellIndex = (keyIndex + 1 until instructions.size).firstOrNull { index ->
        instructions[index].opcode == Opcode.IGET_OBJECT &&
            ((instructions[index] as ReferenceInstruction).reference as? FieldReference)
                ?.definingClass == featureFlagsClass
    } ?: throw PatchException("No cell read follows the \"$key\" key")
    val cellType = ((instructions[cellIndex] as ReferenceInstruction).reference as FieldReference).type

    // The first setter after the read: a static (Z, cell, Object)V for the boolean cells, or a
    // method (Object, Object)Z on the cell itself for the limit cell.
    val writeIndex = (cellIndex + 1 until instructions.size).firstOrNull { index ->
        val reference = (instructions[index] as? ReferenceInstruction)?.reference as? MethodReference
            ?: return@firstOrNull false
        val parameters = reference.parameterTypes.map { it.toString() }
        (instructions[index].opcode == Opcode.INVOKE_STATIC && reference.returnType == "V" &&
            parameters == listOf("Z", cellType, "Ljava/lang/Object;")) ||
            (instructions[index].opcode == Opcode.INVOKE_VIRTUAL && reference.definingClass == cellType &&
                reference.returnType == "Z" && parameters == listOf("Ljava/lang/Object;", "Ljava/lang/Object;"))
    } ?: throw PatchException("No write follows the read of the \"$key\" cell")

    val write = instructions[writeIndex] as? Instruction35c
        ?: throw PatchException("Unexpected write of the \"$key\" cell")
    if (write.registerCount != 3) throw PatchException("Unexpected write of the \"$key\" cell")
    // The boolean setter keeps the value first, and the limit method keeps it last.
    val isBoolean = instructions[writeIndex].opcode == Opcode.INVOKE_STATIC
    return writeIndex to (if (isBoolean) write.registerC else write.registerE)
}

/**
 * The Preferences page, which draws the section headers. The `pref_category_incognito` string resource
 * is loaded only by this lambda, so it pins the method.
 */
internal object PreferencesSectionsFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;", "Ljava/lang/Object;"),
    filters = listOf(resourceLiteral(ResourceType.STRING, "pref_category_incognito")),
)

/**
 * Hides the "+ Plus" pill of the Preferences section with the title resource [titleName] while a
 * condition is true. [isHidden] is smali that puts the condition (0 or 1) in the register it gets.
 *
 * The header passes a literal true for the pill and never asks the account plan, so the billing
 * patches cannot turn it off. The second boolean argument of the header call is the pill flag; it
 * is replaced right before the call.
 */
internal fun MutableMethod.hideSectionBadge(titleName: String, isHidden: (register: String) -> String) {
    val instructions = instructions
    val titleRes = resourceId(ResourceType.STRING, titleName)
    val titleIndex = instructions.indexOfFirst { instruction ->
        (instruction as? NarrowLiteralInstruction)?.narrowLiteral?.toLong() == titleRes
    }
    if (titleIndex < 0) throw PatchException("The Preferences page no longer reads $titleName")

    // The section header: header(title, showPlus, showLocked, ..., changed, defaults). Matched by its
    // signature, not its obfuscated name: a String title, two booleans, and two trailing int flags.
    val callIndex = (titleIndex + 1 until instructions.size).firstOrNull { index ->
        val reference = (instructions[index] as? ReferenceInstruction)?.reference as? MethodReference
            ?: return@firstOrNull false
        val parameters = reference.parameterTypes.map { it.toString() }
        reference.returnType == "V" && parameters.size == 10 &&
            parameters[0] == "Ljava/lang/String;" && parameters[1] == "Z" && parameters[2] == "Z" &&
            parameters[8] == "I" && parameters[9] == "I"
    } ?: throw PatchException("No section header follows $titleName")

    val call = instructions[callIndex] as? Instruction3rc
        ?: throw PatchException("The section header of $titleName is not a range call")
    // The pill flag is the third register of the range.
    val flag = "v${call.startRegister + 2}"
    // The app can use the literal true in this register again after the call.
    addInstructions(callIndex + 1, "const/16 $flag, 0x1")
    addInstructions(callIndex, "${isHidden(flag)}\nxor-int/lit8 $flag, $flag, 0x1")
}

/**
 * The trailing "+ Plus" badge of the App Icon row in Settings. The row builds this lambda with index
 * 1; the index is what distinguishes the badge from the other lambda in the same class.
 */
internal object AppIconBadgeFingerprint : Fingerprint(
    definingClass = "Lkpc;",
    name = "invoke",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;", "Ljava/lang/Object;"),
)

/**
 * Hides the "+ Plus" badge of the App Icon settings row when the App Icon patch setting is on.
 *
 * The row's badge lambda returns early without composing the pill. The other lambda in the same
 * class has index 0 and is left untouched.
 */
internal fun MutableMethod.hideAppIconBadgeWhenEnabled() {
    val instructions = instructions
    if (instructions.any { instruction ->
            val reference = (instruction as? ReferenceInstruction)?.reference as? MethodReference
            reference != null && reference.definingClass == SETTINGS_CLASS
        }
    ) {
        return
    }

    // The lambda returns a Kotlin object singleton (loaded as `sget-object X->field:X`, its own type).
    // Reuse that exact field instead of hard-coding its obfuscated name, so an early return is valid.
    val sentinel = instructions.firstNotNullOfOrNull {
        if (it.opcode != Opcode.SGET_OBJECT) return@firstNotNullOfOrNull null
        ((it as ReferenceInstruction).reference as? FieldReference)?.takeIf { field -> field.type == field.definingClass }
    } ?: throw PatchException("The App Icon badge lambda no longer returns a singleton")

    // Index 1 is the badge lambda; index 0 belongs to another row. v1 holds the lambda index and
    // v2/v3 are free at the entry before the original setup overwrites them.
    addInstructionsWithLabels(
        2,
        """
            const/4 v3, 1
            if-ne v1, v3, :morphe_badge_keep
            const-string v3, "custom_app_icon"
            invoke-static { v3 }, $SETTINGS_CLASS->isEnabled(Ljava/lang/String;)Z
            move-result v3
            if-eqz v3, :morphe_badge_keep
            sget-object v2, ${sentinel.toSmali()}
            return-object v2
        """,
        ExternalLabel("morphe_badge_keep", getInstruction(2)),
    )
}
