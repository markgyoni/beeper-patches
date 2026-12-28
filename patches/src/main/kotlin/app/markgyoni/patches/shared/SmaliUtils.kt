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
    // The gate already calls the extension when it was patched by another patch.
    val alreadyHooked = instructions.any {
        val reference = (it as? ReferenceInstruction)?.reference as? MethodReference
        reference != null && reference.definingClass == PREMIUM_BADGE_CLASS
    }
    if (alreadyHooked) return

    // The gate looks the lock state up with zk1.U(feature, context), and the feature arrives in the
    // call's second argument register. The lookup result overwrites that register before the return,
    // so the feature is set aside right at the lookup, in the third argument's register, which holds
    // the call context and stays dead from the lookup on.
    val lookupIndex = instructions.indexOfFirst { instruction ->
        val reference = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        reference != null && reference.definingClass == "Lzk1;" && reference.name == "U"
    }
    if (lookupIndex < 0) throw PatchException("The premium badge gate does not look the feature up")
    val lookup = instructions[lookupIndex] as? Instruction35c
        ?: throw PatchException("Unexpected feature lookup of the premium badge gate")
    if (instructions[lookupIndex + 1].opcode != Opcode.MOVE_RESULT_OBJECT) {
        throw PatchException("Unexpected result of the feature lookup")
    }
    val featureRegister = lookup.registerD.toInt()
    val contextRegister = lookup.registerE.toInt()
    addInstructions(lookupIndex + 2, "move-object v$contextRegister, v$featureRegister")

    val returnIndex = instructions.indexOfFirst { it.opcode == Opcode.RETURN }
    if (returnIndex < 0) throw PatchException("The premium badge gate does not return a value")
    val value = instructions[returnIndex] as? OneRegisterInstruction
        ?: throw PatchException("Unexpected return of the premium badge gate")

    addInstructions(
        returnIndex,
        """
            invoke-static { v$contextRegister, v${value.registerA} }, $PREMIUM_BADGE_CLASS->badge(Ljava/lang/Object; Z)Z
            move-result v${value.registerA}
        """,
    )
}

/**
 * The value getter of a plan feature: the settings rows and their "+ ..." pills ask the feature for
 * its own value, which the feature reads from its own setting cell of [FeatureFlagsFingerprint],
 * never from the flag cell the patches force. The obfuscated class names of the version.
 */
internal open class PlanFeatureValueFingerprint(definingClass: String) : Fingerprint(
    definingClass = definingClass,
    name = "b",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Lrw5;"),
)

internal object CustomAppIconValueFingerprint : PlanFeatureValueFingerprint("Liv0;")

internal object StealthModeValueFingerprint : PlanFeatureValueFingerprint("Lsv0;")

/**
 * The plan name reader: it maps the account plan to "FREE"/"PLUS", and the settings benefit rows
 * compare it to "FREE" to decide the "+ ..." pill. Obfuscated name of the version.
 */
internal object PlanNameFingerprint : Fingerprint(
    definingClass = "Lk5l;",
    name = "g",
    returnType = "Ljava/lang/String;",
    isStatic = true,
    parameters = listOf("Ljava/lang/String;"),
)

/**
 * Keeps the value a plan feature reports on while the feature's patch setting is on.
 *
 * The feature reads its own setting cell, which the flag cell unlock leaves on the plan, so the rows
 * reading the value keep showing the plan state: the "+" pill of the settings row among them. The
 * value now goes through the extension with the setting key, which reports true while the setting is
 * on. The getter returns at a single place: the value in the first register, and the key of the
 * setting takes the second register, which held the repository and is dead at the return.
 */
internal fun MutableMethod.forcePlanFeatureValue(settingKey: String) {
    val returnIndex = instructions.indexOfFirst { it.opcode == Opcode.RETURN_OBJECT }
    if (returnIndex < 0) throw PatchException("${toSmali()} does not return a value")
    val value = instructions[returnIndex] as? OneRegisterInstruction
        ?: throw PatchException("Unexpected return of ${toSmali()}")
    val keyRegister = value.registerA + 1
    if (implementation!!.registerCount <= keyRegister) {
        throw PatchException("${toSmali()} has no free register for the setting key")
    }

    addInstructions(
        returnIndex,
        """
            const-string v$keyRegister, "$settingKey"
            invoke-static { v${value.registerA}, v$keyRegister }, $PREMIUM_BADGE_CLASS->value(Ljava/lang/Object; Ljava/lang/String;)Ljava/lang/Object;
            move-result-object v${value.registerA}
        """,
    )
}

/**
 * Logs every account plan name the app reads, without changing it, until adb has seen which gate
 * really draws the "+ ..." pill. Every return of the reader [PlanNameFingerprint] passes through
 * the extension; doing it again does nothing.
 */
internal fun MutableMethod.tracePlanName() {
    val alreadyHooked = instructions.any {
        val reference = (it as? ReferenceInstruction)?.reference as? MethodReference
        reference != null && reference.definingClass == PREMIUM_BADGE_CLASS
    }
    if (alreadyHooked) return

    val returns = instructions.indices.mapNotNull { index ->
        (instructions[index] as? OneRegisterInstruction)?.registerA?.toInt()
            ?.let { index to it }?.takeIf { instructions[index].opcode == Opcode.RETURN_OBJECT }
    }
    if (returns.isEmpty()) throw PatchException("${toSmali()} returns no string")

    // Adding backwards keeps every not yet shifted index valid.
    for ((index, register) in returns.reversed()) {
        addInstructions(
            index,
            """
                invoke-static { v$register }, $PREMIUM_BADGE_CLASS->tracePlan(Ljava/lang/String;)Ljava/lang/String;
                move-result-object v$register
            """,
        )
    }
}

/**
 * The settings benefit row: it draws its "+ ..." pill while the feature of its "d" field reports on
 * and the account plan reads "FREE". Unlocking the feature with its flag cell turns that check on,
 * so the pill comes with the unlock. Obfuscated name of the version.
 */
internal object BenefitBadgeFingerprint : Fingerprint(
    definingClass = "Lqve;",
    name = "a",
    returnType = "Z",
    parameters = listOf("Ll53;"),
)

/**
 * Hides the "+ ..." pill of a settings benefit row whose patch is on: the row of the feature reads
 * like a free feature then, without the pill and without losing the unlock. The check is taken away
 * at the very start, before the row enters its composer, so leaving early stays balanced, and the
 * extension reads the feature off the row itself. Doing it again does nothing.
 */
internal fun MutableMethod.hideBenefitBadgeWhenEnabled() {
    val alreadyHooked = instructions.any {
        val reference = (it as? ReferenceInstruction)?.reference as? MethodReference
        reference != null && reference.definingClass == PREMIUM_BADGE_CLASS
    }
    if (alreadyHooked) return

    // The row is the first parameter, so it arrives in the first parameter register.
    val thisRegister = implementation!!.registerCount - 2
    if (thisRegister < 1) throw PatchException("${toSmali()} has no parameter register")

    addInstructionsWithLabels(
        0,
        """
            invoke-static { v$thisRegister }, $PREMIUM_BADGE_CLASS->hideBenefit(Ljava/lang/Object;)Z
            move-result v0
            if-eqz v0, :morphe_benefit_keep
            const/4 v0, 0
            return v0
        """,
        ExternalLabel("morphe_benefit_keep", getInstruction(0)),
    )
}
