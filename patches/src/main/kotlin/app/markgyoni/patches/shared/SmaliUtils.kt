package app.markgyoni.patches.shared

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction35c
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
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

private const val PREMIUM_BADGE_CLASS = "Lapp/markgyoni/extension/beeper/PremiumBadge;"

/**
 * The feature flags repository of Beeper: it holds a cell for every plan feature, and rewrites the
 * cells when the flags of the account arrive. Its name is obfuscated.
 */
internal object FeatureFlagsFingerprint : Fingerprint(
    definingClass = "Lrw5;",
    name = "f",
    returnType = "V",
    parameters = listOf(),
)

/**
 * Finds where the value of the [cellName] flag cell is written in the feature flags update.
 *
 * @return the index to change that value at, right before the instruction that writes the cell,
 * and the register that holds the value there: `registerC` for the boolean cells (`zn5.C` keeps the
 * value first) and `registerE` for the limit cell (`bbf.m` keeps it last). A 35c call exposes its
 * three register arguments as `registerC`, `registerD` and `registerE`, in order.
 *
 * The write is returned, not the cell read before it, because the branches that parse the flag jump
 * forward to the read, and adding instructions before an instruction a branch points to leaves the
 * branch on the read, jumping over the added instructions. Between the read and the write the value
 * register already holds the flag, and only the write consumes it.
 */
internal fun BytecodePatchContext.featureFlagCellWrite(cellName: String): Pair<Int, Int> {
    val method = FeatureFlagsFingerprint.method
    val instructions = method.instructions
    val cellIndex = instructions.indexOfFirst {
        it.opcode == Opcode.IGET_OBJECT &&
            ((it as? ReferenceInstruction)?.reference as? FieldReference)?.let { reference ->
                reference.definingClass == "Lrw5;" && reference.name == cellName
            } == true
    }
    if (cellIndex < 0) throw PatchException("The feature flags update does not read the $cellName cell")

    val writeIndex = (cellIndex + 1 until instructions.size).firstOrNull { index ->
        val reference = (instructions[index] as? ReferenceInstruction)?.reference as? MethodReference
        reference != null &&
            ((reference.definingClass == "Lzn5;" && reference.name == "C") ||
                (reference.definingClass == "Lbbf;" && reference.name == "m"))
    } ?: throw PatchException("No write follows the read of the $cellName cell")

    val write = instructions[writeIndex] as? Instruction35c
        ?: throw PatchException("Unexpected write of the $cellName cell")
    if (write.registerCount != 3) throw PatchException("Unexpected write of the $cellName cell")
    val reference = (instructions[writeIndex] as ReferenceInstruction).reference as MethodReference
    // zn5.C(value, cell, cause) keeps the value first, and bbf.m(cause, value) keeps it last.
    val register = if (reference.definingClass == "Lzn5;") write.registerC else write.registerE
    return writeIndex to register
}

/**
 * The billing gate of a settings feature: it returns true when the account plan does not include the
 * feature, so the row draws its "+" premium badge. Obfuscated name of the version.
 */
internal object PlanBadgeGateFingerprint : Fingerprint(
    definingClass = "Lmx0;",
    name = "o",
    returnType = "Z",
    isStatic = true,
    parameters = listOf("Lcx0;", "Ltlc;", "Ll53;"),
)

/**
 * Makes the "+" premium badge of a settings feature turn off with the feature's own switch.
 *
 * The badge comes from the billing gate [PlanBadgeGateFingerprint], which reads the account plan, not
 * the feature's flag cell. Unlocking a feature with its cell leaves the billing, so its "+" stays.
 * The gate now calls the extension with the feature, which returns false while the feature's setting
 * is on, so the "+" disappears together with the lock. The gate is the only source of the "+", so
 * patching it is enough; doing it again does nothing.
 */
internal fun MutableMethod.hidePlanBadgeWhenEnabled() {
    val instructions = this.instructions

    // The gate already calls the extension when it was patched by another patch.
    val alreadyHooked = instructions.any {
        val reference = (it as? ReferenceInstruction)?.reference as? MethodReference
        reference != null && reference.definingClass == PREMIUM_BADGE_CLASS
    }
    if (alreadyHooked) return

    // The feature is the second argument of the call to zk1.U(cx0, feature).
    val featureRegister = instructions.firstNotNullOfOrNull { instruction ->
        val reference = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        if (reference != null && reference.definingClass == "Lzk1;" && reference.name == "U") {
            (instruction as? Instruction35c)?.registerE?.toInt()
        } else {
            null
        }
    } ?: throw PatchException("The premium badge gate does not read the feature")

    val returnIndex = instructions.indexOfFirst { it.opcode == Opcode.RETURN }
    if (returnIndex < 0) throw PatchException("The premium badge gate does not return a value")
    val value = instructions[returnIndex] as? OneRegisterInstruction
        ?: throw PatchException("Unexpected return of the premium badge gate")

    addInstructions(
        returnIndex,
        """
            invoke-static { v$featureRegister, v${value.registerA} }, $PREMIUM_BADGE_CLASS->badge(Ljava/lang/Object; Z)Z
            move-result v${value.registerA}
        """,
    )
}
