package app.revanced.patches.vkvideo.integrity

/**
 * Neutralizes the APK-signature guard inside `libvkcore.so` without touching Java code.
 *
 * `libvkcore.so` compares the APK signer certificate against a hardcoded whitelist from a
 * thread that `JNI_OnLoad` starts and reports a mismatch by either calling `_exit(1)` or
 * throwing `java.lang.Exception` — both kill the process, so no dex patch can help.
 *
 * The check sits at the end of its own function: the exit path is guarded by a conditional
 * branch before `mov w0, #1; bl _exit`. Returning early from that function clears the check
 * entirely, so the prologue is replaced with `ret` (the device-test recipe) and the guard
 * branch is NOP-ed so the two sites stay in step with the shipped bypass.
 */
internal object TamperGuard {
    private const val NO_OP = 0xD503201F.toInt()
    private const val RETURN = 0xD65F03C0.toInt()
    private const val MAX_FUNCTION_LOOKBACK = 512
    private const val MAX_GUARD_DISTANCE = 64

    /** AArch64 encodings, written out instead of depending on a disassembler. */
    private const val ADRP_MASK = 0x9F000000.toInt()
    private const val ADRP_VALUE = 0x90000000.toInt()
    private const val LDR_UNSIGNED_OFFSET_MASK = 0xFFC00000.toInt()
    private const val LDR_UNSIGNED_OFFSET_VALUE = 0xF9400000.toInt()
    private const val ADD_IMMEDIATE_MASK = 0xFF800000.toInt()
    private const val ADD_IMMEDIATE_VALUE = 0x91000000.toInt()
    private const val BRANCH_LINK_MASK = 0xFC000000.toInt()
    private const val BRANCH_LINK_VALUE = 0x94000000.toInt()
    private const val BRANCH_REGISTER_MASK = 0xFFFFFC1F.toInt()
    private const val BRANCH_REGISTER_VALUE = 0xD61F0000.toInt()
    private const val BRANCH_CONDITION_MASK = 0xFF000010.toInt()
    private const val BRANCH_CONDITION_VALUE = 0x54000000.toInt()
    private const val COMPARE_BRANCH_MASK = 0x7E000000
    private const val COMPARE_BRANCH_VALUE = 0x34000000
    private const val TEST_BIT_BRANCH_MASK = 0x7E000000
    private const val TEST_BIT_BRANCH_VALUE = 0x36000000
    private const val MOVE_WIDE_IMMEDIATE_MASK = 0xFFFFFC1F.toInt()
    private const val MOVE_WIDE_IMMEDIATE_VALUE = 0x52800000.toInt()

    private const val PAGE_SIZE = 0x1000L

    private const val REGISTER_X16 = 16
    private const val REGISTER_X17 = 17

    class Result(
        val bytes: ByteArray,
        val prologueAddresses: List<Long>,
        val guardAddresses: List<Long>,
    ) {
        val isNeutralized get() = prologueAddresses.isNotEmpty()
    }

    /** Returns a patched copy of [elf], or `null` when no guarded `_exit` call is found. */
    fun neutralizeArm64(elf: ByteArray): Result? {
        val image = Elf64Image.parse(elf) ?: return null
        val exitStubs = exitStubs(image)
        if (exitStubs.isEmpty()) return null

        val callSites = image.code.indices.filter { index ->
            isBranchLink(image.code.word(index)) && image.branchTarget(index) in exitStubs
        }
        if (callSites.isEmpty()) return null

        val patched = elf.copyOf()
        val prologueAddresses = mutableListOf<Long>()
        val guardAddresses = mutableListOf<Long>()
        for (index in callSites) {
            guardIndex(image, index)?.let { guard ->
                image.fileOffset(image.code.address(guard))?.let { offset ->
                    writeInt(patched, offset, NO_OP)
                    guardAddresses += image.code.address(guard)
                }
            }
            val prologue = functionStart(image, index) ?: continue
            val prologueOffset = image.fileOffset(prologue) ?: continue
            writeInt(patched, prologueOffset, RETURN)
            prologueAddresses += prologue
        }
        return if (prologueAddresses.isEmpty()) null else Result(patched, prologueAddresses, guardAddresses)
    }

    /** Addresses of the PLT stubs that tail-call the `_exit` GOT slot. */
    private fun exitStubs(image: Elf64Image): Set<Long> {
        val exitSymbols = image.dynamicSymbolIndices("_exit")
        if (exitSymbols.isEmpty()) return emptySet()
        val gotSlots = image.jumpSlotAddresses(exitSymbols)
        if (gotSlots.isEmpty()) return emptySet()

        val stubs = mutableSetOf<Long>()
        for (index in 0 until image.code.size - 3) {
            val page = image.adrpPage(index) ?: continue
            val loadOffset = image.loadOffsetX17(index + 1) ?: continue
            val addImmediate = image.addImmediateX16(index + 2) ?: continue
            if (loadOffset != addImmediate) continue
            if (image.branchRegisterDestination(index + 3) != REGISTER_X17) continue
            if (page + loadOffset in gotSlots) stubs += image.code.address(index)
        }
        return stubs
    }

    /**
     * Index of the conditional branch guarding the exit block, or `null`.
     *
     * The exit block starts at the `mov w0, #1` that precedes the call; the guard is the
     * nearest conditional branch in front of it that jumps to exactly that address.
     */
    private fun guardIndex(image: Elf64Image, callSite: Int): Int? {
        val exitBlock = if (callSite > 0 && isMoveZeroRegisterTo(1, image.code.word(callSite - 1))) callSite - 1 else callSite
        val exitBlockAddress = image.code.address(exitBlock)
        val lowestIndex = maxOf(0, callSite - MAX_GUARD_DISTANCE)
        for (candidate in callSite - 1 downTo lowestIndex) {
            if (!isConditionalBranch(image.code.word(candidate))) continue
            if (image.branchTarget(candidate) == exitBlockAddress) return candidate
        }
        return null
    }

    /** Address of the prologue instruction that opens the function containing [callSite]. */
    private fun functionStart(image: Elf64Image, callSite: Int): Long? {
        val lowestIndex = maxOf(0, callSite - MAX_FUNCTION_LOOKBACK)
        var nearestReturn: Long? = null
        for (candidate in callSite downTo lowestIndex) {
            val instruction = image.code.word(candidate)
            if (isFrameSetup(instruction)) return image.code.address(candidate)
            if (nearestReturn == null && instruction == RETURN) nearestReturn = image.code.address(candidate)
        }
        return nearestReturn
    }

    private fun isFrameSetup(instruction: Int): Boolean {
        if (instruction and 0xFFC003FF.toInt() == 0xD10003FF.toInt()) return true // sub sp, sp, #imm
        if (instruction and 0xFFC00000.toInt() != 0xA9800000.toInt()) return false // stp x29, x30, [sp, #-imm]!
        return instruction and 0x1F == 29 && instruction ushr 5 and 0x1F == 31
    }

    private fun isBranchLink(instruction: Int): Boolean = instruction and BRANCH_LINK_MASK == BRANCH_LINK_VALUE

    private fun isConditionalBranch(instruction: Int): Boolean =
        instruction and BRANCH_CONDITION_MASK == BRANCH_CONDITION_VALUE ||
            instruction and COMPARE_BRANCH_MASK == COMPARE_BRANCH_VALUE ||
            instruction and TEST_BIT_BRANCH_MASK == TEST_BIT_BRANCH_VALUE

    private fun isMoveZeroRegisterTo(value: Int, instruction: Int): Boolean =
        instruction and MOVE_WIDE_IMMEDIATE_MASK == MOVE_WIDE_IMMEDIATE_VALUE &&
            instruction and 0x1F == 0 &&
            (instruction ushr 5) and 0xFFFF == value

    /** Executable bytes of one image, addressed by virtual address. */
    class InstructionStream(private val words: IntArray, private val addresses: LongArray) {
        val size: Int get() = words.size
        val indices: IntRange get() = words.indices

        fun word(index: Int): Int = words[index]

        fun address(index: Int): Long = addresses[index]
    }

    private fun writeInt(target: ByteArray, offset: Int, value: Int) {
        target[offset] = value.toByte()
        target[offset + 1] = (value ushr 8).toByte()
        target[offset + 2] = (value ushr 16).toByte()
        target[offset + 3] = (value ushr 24).toByte()
    }

    /** Minimal little-endian ELF64 reader: sections, dynamic symbols, program headers. */
    class Elf64Image private constructor(
        private val source: ByteArray,
        private val segments: List<Segment>,
        private val dynamicSymbols: Section,
        private val dynamicStrings: Section,
        private val jumpSlots: Section,
        private val jumpSlotsAreRela: Boolean,
        executable: Executable,
    ) {
        val code = InstructionStream(executable.words, executable.addresses)

        fun fileOffset(address: Long): Int? {
            for (segment in segments) {
                val delta = address - segment.virtualAddress
                if (delta >= 0 && delta < segment.fileSize) return (segment.fileOffset + delta).toInt()
            }
            return null
        }

        fun dynamicSymbolIndices(name: String): Set<Int> {
            val result = mutableSetOf<Int>()
            for (index in 0 until dynamicSymbols.size / 24) {
                val nameOffset = readInt(source, dynamicSymbols.offset + index * 24)
                if (readCString(dynamicStrings.offset + nameOffset) == name) result += index
            }
            return result
        }

        fun jumpSlotAddresses(symbolIndices: Set<Int>): Set<Long> {
            val entrySize = if (jumpSlotsAreRela) 24 else 8
            val result = mutableSetOf<Long>()
            for (index in 0 until jumpSlots.size / entrySize) {
                val entry = jumpSlots.offset + index * entrySize
                val info = readLong(source, entry + 8)
                val symbol = (if (jumpSlotsAreRela) info ushr 32 else info ushr 8).toInt()
                if (symbol in symbolIndices) result += readLong(source, entry)
            }
            return result
        }

        fun branchTarget(index: Int): Long {
            val instruction = code.word(index)
            val from = code.address(index)
            return when {
                instruction and BRANCH_CONDITION_MASK == BRANCH_CONDITION_VALUE ->
                    from + signExtend(instruction ushr 5, 19) * 4
                instruction and COMPARE_BRANCH_MASK == COMPARE_BRANCH_VALUE ->
                    from + signExtend(instruction ushr 5, 19) * 4
                instruction and TEST_BIT_BRANCH_MASK == TEST_BIT_BRANCH_VALUE ->
                    from + signExtend(instruction ushr 5, 14) * 4
                else -> from + signExtend(instruction, 26) * 4
            }
        }

        fun adrpPage(index: Int): Long? {
            val instruction = code.word(index)
            if (instruction and ADRP_MASK != ADRP_VALUE) return null
            if (instruction and 0x1F != REGISTER_X16) return null
            val immediate = ((instruction ushr 5 and 0x7FFFF).toLong() shl 2) or (instruction ushr 29 and 0x3).toLong()
            return (code.address(index) / PAGE_SIZE) * PAGE_SIZE + signExtend(immediate, 21) * 4096
        }

        fun loadOffsetX17(index: Int): Long? {
            val instruction = code.word(index)
            if (instruction and LDR_UNSIGNED_OFFSET_MASK != LDR_UNSIGNED_OFFSET_VALUE) return null
            if (instruction and 0x1F != REGISTER_X17) return null
            if (instruction ushr 5 and 0x1F != REGISTER_X16) return null
            return (instruction ushr 10 and 0xFFF).toLong() * 8
        }

        fun addImmediateX16(index: Int): Long? {
            val instruction = code.word(index)
            if (instruction and ADD_IMMEDIATE_MASK != ADD_IMMEDIATE_VALUE) return null
            if (instruction ushr 22 and 0x3 != 0) return null
            if (instruction and 0x1F != REGISTER_X16) return null
            if (instruction ushr 5 and 0x1F != REGISTER_X16) return null
            return (instruction ushr 10 and 0xFFF).toLong()
        }

        fun branchRegisterDestination(index: Int): Int? {
            val instruction = code.word(index)
            if (instruction and BRANCH_REGISTER_MASK != BRANCH_REGISTER_VALUE) return null
            return instruction ushr 5 and 0x1F
        }

        private fun readCString(offset: Int): String {
            val end = (offset until source.size).first { source[it] == 0.toByte() }
            return String(source, offset, end - offset, Charsets.UTF_8)
        }

        companion object {
            private const val ELF_CLASS_64 = 2
            private const val MACHINE_AARCH64 = 0xB7
            private const val SECTION_FLAG_EXECUTABLE = 0x4L
            private const val PROGRAM_TYPE_LOAD = 1

            fun parse(source: ByteArray): Elf64Image? {
                if (source.size < 0x40) return null
                if (source[0] != 0x7F.toByte() || source[1] != 'E'.code.toByte() ||
                    source[2] != 'L'.code.toByte() || source[3] != 'F'.code.toByte()
                ) return null
                if (source[4] != ELF_CLASS_64.toByte()) return null
                if (readShort(source, 0x12) != MACHINE_AARCH64) return null

                val sections = readSections(source) ?: return null
                val byName = sections.byName
                val dynamicSymbols = byName[".dynsym"] ?: return null
                val dynamicStrings = byName[".dynstr"] ?: return null
                val rela = byName[".rela.plt"]
                val rel = byName[".rel.plt"]
                val jumpSlots = rela ?: rel ?: return null

                val segments = readSegments(source) ?: return null
                val executable = readExecutable(source, sections.ordered, segments) ?: return null

                return Elf64Image(
                    source, segments, dynamicSymbols, dynamicStrings, jumpSlots, rela != null, executable,
                )
            }

            private fun readSections(source: ByteArray): NamedSections? {
                val headerOffset = readLong(source, 0x28)
                val headerSize = readShort(source, 0x3A)
                val count = readShort(source, 0x3C)
                val nameIndex = readShort(source, 0x3E)
                if (headerOffset <= 0 || headerSize <= 0 || count == 0 || nameIndex >= count) return null

                val sections = (0 until count).map { index ->
                    val offset = (headerOffset + index.toLong() * headerSize).toInt()
                    Section(
                        type = readInt(source, offset + 4).toLong(),
                        flags = readLong(source, offset + 8),
                        offset = readLong(source, offset + 24).toInt(),
                        size = readLong(source, offset + 32).toInt(),
                        nameOffset = readInt(source, offset),
                    )
                }
                val names = sections[nameIndex]
                fun nameOf(section: Section): String {
                    val start = names.offset + section.nameOffset
                    val end = (start until source.size).first { source[it] == 0.toByte() }
                    return String(source, start, end - start, Charsets.UTF_8)
                }
                return NamedSections(sections, sections.associateBy(::nameOf))
            }

            private fun readSegments(source: ByteArray): List<Segment>? {
                val headerOffset = readLong(source, 0x20)
                val headerSize = readShort(source, 0x36)
                val count = readShort(source, 0x38)
                if (headerOffset <= 0 || headerSize <= 0 || count == 0) return null
                return (0 until count).mapNotNull { index ->
                    val offset = (headerOffset + index.toLong() * headerSize).toInt()
                    if (readInt(source, offset) != PROGRAM_TYPE_LOAD) return@mapNotNull null
                    Segment(
                        fileOffset = readLong(source, offset + 8),
                        virtualAddress = readLong(source, offset + 16),
                        fileSize = readLong(source, offset + 32),
                    )
                }
            }

            private fun readExecutable(source: ByteArray, sections: List<Section>, segments: List<Segment>): Executable? {
                val executable = sections.filter { it.flags and SECTION_FLAG_EXECUTABLE != 0L && it.size > 0 }
                if (executable.isEmpty()) return null

                val words = mutableListOf<Int>()
                val addresses = mutableListOf<Long>()
                for (section in executable) {
                    val base = segments.firstOrNull { section.offset >= it.fileOffset && section.offset < it.fileOffset + it.fileSize }
                        ?.let { it.virtualAddress + (section.offset - it.fileOffset) } ?: continue
                    var cursor = section.offset
                    while (cursor + 4 <= section.offset + section.size) {
                        words += readInt(source, cursor)
                        addresses += base + (cursor - section.offset)
                        cursor += 4
                    }
                }
                return if (words.isEmpty()) null else Executable(words.toIntArray(), addresses.toLongArray())
            }

            private fun readShort(source: ByteArray, offset: Int): Int =
                (source[offset].toInt() and 0xFF) or ((source[offset + 1].toInt() and 0xFF) shl 8)

            private fun readInt(source: ByteArray, offset: Int): Int =
                readShort(source, offset) or (readShort(source, offset + 2) shl 16)

            private fun readLong(source: ByteArray, offset: Int): Long =
                (readInt(source, offset).toLong() and 0xFFFFFFFFL) or (readInt(source, offset + 4).toLong() shl 32)

        }
    }

    private class Executable(val words: IntArray, val addresses: LongArray)

    private class Section(val type: Long, val flags: Long, val offset: Int, val size: Int, val nameOffset: Int)

    private class NamedSections(val ordered: List<Section>, val byName: Map<String, Section>)

    private class Segment(val fileOffset: Long, val virtualAddress: Long, val fileSize: Long)

    private fun readInt(source: ByteArray, offset: Int): Int =
        (source[offset].toInt() and 0xFF) or
            ((source[offset + 1].toInt() and 0xFF) shl 8) or
            ((source[offset + 2].toInt() and 0xFF) shl 16) or
            ((source[offset + 3].toInt() and 0xFF) shl 24)

    private fun readLong(source: ByteArray, offset: Int): Long =
        (readInt(source, offset).toLong() and 0xFFFFFFFFL) or (readInt(source, offset + 4).toLong() shl 32)

    private fun signExtend(value: Int, bits: Int): Long = ((value shl (32 - bits)) shr (32 - bits)).toLong()

    private fun signExtend(value: Long, bits: Int): Long = (value shl (64 - bits)) shr (64 - bits)
}
