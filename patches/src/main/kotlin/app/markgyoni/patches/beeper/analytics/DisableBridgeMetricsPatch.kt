package app.markgyoni.patches.beeper.analytics

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.rawResourcePatch
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

private const val LIBRARY = "lib/arm64-v8a/libgojni.so"

/** Sends the metrics of the bridges on the phone to the server of Beeper. Returns only an error. */
private const val UPLOAD_METRICS =
    "github.com/beeper/beeper-client-sdk/pkg/beepermatrix.(*BeeperMatrixClient).UploadMetrics"

/** `ldr x16, [x28, #16]`: every Go function with a stack check starts with this. */
private const val GO_PROLOGUE = 0xf9400b90.toInt()

/** `mov x0, xzr`, `mov x1, xzr`, `ret`: return a nil error. */
private val returnNil = intArrayOf(0xaa1f03e0.toInt(), 0xaa1f03e1.toInt(), 0xd65f03c0.toInt())

private const val GO_TABLE_MAGIC = 0xfffffff1.toInt()

/** The place of the start of the Go code in the module data of the runtime: after pcHeader and 6 slices. */
private const val MODULE_MIN_PC = 160L
private const val MODULE_TEXT = 176L

private const val RELATIVE_RELOCATION = 1027L

private class Section(val address: Long, val offset: Long, val size: Long)

/**
 * The bridge library uploads these metrics by itself, and the app has no switch for it. So this makes the
 * function in the library return at once. It cannot be turned on again in the settings.
 */
internal val disableBridgeMetricsPatch = rawResourcePatch {
    execute {
        val library = get(LIBRARY, true)
        if (!library.isFile) throw PatchException("The app has no $LIBRARY")

        RandomAccessFile(library, "rw").use { file ->
            // Mapped, because the library is too large for the memory of the patcher on a phone.
            val data = file.channel.map(FileChannel.MapMode.READ_ONLY, 0, file.length())
                .order(ByteOrder.LITTLE_ENDIAN)
            val sections = data.sections()
            fun section(name: String) = sections[name] ?: throw PatchException("$LIBRARY has no $name section")

            val table = section(".gopclntab").offset.toInt()
            if (data.getInt(table) != GO_TABLE_MAGIC) throw PatchException("Unknown Go version of $LIBRARY")
            val functionCount = data.getLong(table + 8).toInt()
            val names = table + data.getLong(table + 32).toInt()
            val functions = table + data.getLong(table + 64).toInt()

            val name = UPLOAD_METRICS.toByteArray() + 0
            val entry = (0 until functionCount).firstNotNullOfOrNull { index ->
                val function = functions + data.getInt(functions + 8 * index + 4)
                val nameStart = names + data.getInt(function + 4)
                if (name.indices.all { data.get(nameStart + it) == name[it] }) {
                    data.getInt(function).toLong() and 0xffffffffL
                } else {
                    null
                }
            } ?: throw PatchException("$LIBRARY has no UploadMetrics function")

            // The addresses are relative to the start of the Go code, which is known only from a relocation.
            val module = section(".go.module").address
            val relocations = section(".rela.dyn")
            val pointers = mutableMapOf<Long, Long>()
            for (at in relocations.offset until relocations.offset + relocations.size step 24) {
                val field = data.getLong(at.toInt()) - module
                if ((field == MODULE_MIN_PC || field == MODULE_TEXT) &&
                    data.getLong(at.toInt() + 8) == RELATIVE_RELOCATION
                ) {
                    pointers[field] = data.getLong(at.toInt() + 16)
                }
            }
            val start = pointers[MODULE_TEXT]
            if (start == null || start + data.getInt(functions) != pointers[MODULE_MIN_PC]) {
                throw PatchException("Unexpected Go module data in $LIBRARY")
            }

            val text = section(".text")
            val offset = (start + entry - text.address + text.offset).toInt()
            if (data.getInt(offset) != GO_PROLOGUE) throw PatchException("Unexpected code of UploadMetrics")
            file.seek(offset.toLong())
            // RandomAccessFile writes the highest byte first.
            returnNil.forEach { file.writeInt(Integer.reverseBytes(it)) }
        }
    }
}

/** The sections of a 64-bit ELF file. */
private fun ByteBuffer.sections(): Map<String, Section> {
    val headers = getLong(40).toInt()
    val count = getShort(60).toInt()
    fun offset(index: Int) = getLong(headers + 64 * index + 24)
    val names = offset(getShort(62).toInt()).toInt()
    return (0 until count).associate { index ->
        val header = headers + 64 * index
        val start = names + getInt(header)
        val name = generateSequence(start) { it + 1 }.map { get(it).toInt() }.takeWhile { it != 0 }
            .map { it.toChar() }.joinToString("")
        name to Section(getLong(header + 16), offset(index), getLong(header + 32))
    }
}
