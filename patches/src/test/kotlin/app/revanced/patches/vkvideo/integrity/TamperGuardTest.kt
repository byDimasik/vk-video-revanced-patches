package app.revanced.patches.vkvideo.integrity

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream

/** Builds a minimal AArch64 ELF that mirrors the guard shape of the real `libvkcore.so`. */
private class SyntheticElf {
    fun debugPage() = Integer.toHexString(0x600L.toInt()) + ":" + java.lang.Long.toHexString(0x600L and (-0x1000L)) + ":" + java.lang.Long.toHexString(0x800L - (0x600L and (-0x1000L)))
    fun debugAdrp() = Integer.toHexString(adrp(16, 0x400, 0x800))
    fun debugLdr() = Integer.toHexString(ldrUnsignedOffset(17, 16, 0x400))
    fun debugAdd() = Integer.toHexString(addImmediate(16, 16, 0x400))
    fun debugBcond() = Integer.toHexString(branchCondition(0, 12))

    private val text = mutableListOf<Int>()
    private val textOffset = 0x600

    val prologueIndex = 4
    val guardIndex = 6
    val callIndex = 10

    fun build(): ByteArray {
        val gotSlot = 0x800L
        val stubAddress = textOffset.toLong()

        text += adrp(16, stubAddress, gotSlot)
        text += ldrUnsignedOffset(17, 16, gotSlot - (stubAddress / 0x1000L) * 0x1000L)
        text += addImmediate(16, 16, gotSlot - (stubAddress / 0x1000L) * 0x1000L)
        text += 0xD61F0220.toInt() // br x17
        text += 0xD100C3FF.toInt() // sub sp, sp, #0x30 (function prologue)
        text += 0xD503201F.toInt() // nop padding
        text += branchCondition(0, exitBlockAddress() - (textOffset + guardIndex * 4L)) // b.eq exit block
        text += 0xD503201F.toInt() // fall-through body
        text += 0xD503201F.toInt()
        text += 0x52800020.toInt() // mov w0, #1
        text += branchLink(callIndex, stubAddress)
        text += 0xD503201F.toInt() // nop padding

        val bytes = ByteArray(textOffset + text.size * 4 + 0x200)
        for ((index, word) in text.withIndex()) writeInt(bytes, textOffset + index * 4, word)

        val dynstr = ByteArrayOutputStream().apply { write("_exit\u0000".toByteArray()); write(0) }.toByteArray()
        val dynstrOffset = 0x100
        dynstr.copyInto(bytes, dynstrOffset)

        val dynsymOffset = 0x140
        writeInt(bytes, dynsymOffset, 0) // st_name of symbol 0
        writeInt(bytes, dynsymOffset + 24, 0) // st_name of `_exit`

        val relaOffset = 0x180
        writeLong(bytes, relaOffset, gotSlot) // r_offset
        writeLong(bytes, relaOffset + 8, 1L shl 32) // r_info: symbol 1, JUMP_SLOT

        val nameSection = ByteArrayOutputStream().apply {
            for (name in listOf("", ".dynsym", ".dynstr", ".rela.plt", ".text", ".shstrtab")) {
                write(name.toByteArray()); write(0)
            }
        }.toByteArray()
        val nameOffset = 0x200
        nameSection.copyInto(bytes, nameOffset)

        writeInt(bytes, 0, 0x464C457F)
        bytes[4] = 2 // ELF64
        writeShort(bytes, 0x12, 0xB7) // AArch64
        writeLong(bytes, 0x20, 0x40) // program header table
        writeShort(bytes, 0x36, 56)
        writeShort(bytes, 0x38, 1)
        writeLong(bytes, 0x28, 0x300) // section header table
        writeShort(bytes, 0x3A, 64)
        writeShort(bytes, 0x3C, 6)
        writeShort(bytes, 0x3E, 5)
        writeInt(bytes, 0x40, 1) // PT_LOAD
        writeLong(bytes, 0x48, 0) // p_offset
        writeLong(bytes, 0x50, 0) // p_vaddr
        writeLong(bytes, 0x60, bytes.size.toLong()) // p_filesz

        val sectionNames = listOf("", ".dynsym", ".dynstr", ".rela.plt", ".text", ".shstrtab")
        val offsets = listOf(0, dynsymOffset, dynstrOffset, relaOffset, textOffset, nameOffset)
        val sizes = listOf(0, 48, dynstr.size, 24, text.size * 4, nameSection.size)
        val flags = listOf(0L, 0L, 0L, 0L, 0x4L, 0L)
        val types = listOf(0L, 11L, 3L, 4L, 1L, 3L)
        var nameCursor = 0
        for (index in 0 until 6) {
            val header = 0x300 + index * 64
            writeInt(bytes, header, nameCursor)
            writeInt(bytes, header + 4, types[index].toInt())
            writeLong(bytes, header + 8, flags[index])
            writeLong(bytes, header + 24, offsets[index].toLong())
            writeLong(bytes, header + 32, sizes[index].toLong())
            nameCursor += sectionNames[index].length + 1
        }
        return bytes
    }

    fun guardAddress() = textOffset + guardIndex * 4L
    fun prologueAddress() = textOffset + prologueIndex * 4L

    private fun exitBlockAddress() = textOffset + (guardIndex + 3) * 4L

    private fun adrp(register: Int, pc: Long, target: Long): Int {
        val delta = (target - (pc / 0x1000L) * 0x1000L) shr 12
        val immlo = (delta and 0x3).toInt()
        val immhi = ((delta shr 2) and 0x7FFFF).toInt()
        return 0x90000000.toInt() or (immlo shl 29) or (immhi shl 5) or register
    }

    private fun ldrUnsignedOffset(register: Int, base: Int, offset: Long): Int =
        0xF9400000.toInt() or (((offset / 8).toInt() and 0xFFF) shl 10) or (base shl 5) or register

    private fun addImmediate(register: Int, base: Int, immediate: Long): Int =
        0x91000000.toInt() or ((immediate.toInt() and 0xFFF) shl 10) or (base shl 5) or register

    private fun branchCondition(condition: Int, delta: Long): Int =
        0x54000000.toInt() or ((((delta / 4).toInt()) and 0x7FFFF) shl 5) or condition

    private fun branchLink(fromIndex: Int, target: Long): Int {
        val from = textOffset + fromIndex * 4L
        return 0x94000000.toInt() or ((((target - from) / 4).toInt()) and 0x3FFFFFF)
    }
}

private fun writeInt(target: ByteArray, offset: Int, value: Int) {
    target[offset] = value.toByte()
    target[offset + 1] = (value ushr 8).toByte()
    target[offset + 2] = (value ushr 16).toByte()
    target[offset + 3] = (value ushr 24).toByte()
}

private fun writeLong(target: ByteArray, offset: Int, value: Long) {
    for (index in 0 until 8) target[offset + index] = (value ushr (8 * index)).toByte()
}

private fun writeShort(target: ByteArray, offset: Int, value: Int) {
    target[offset] = value.toByte()
    target[offset + 1] = (value ushr 8).toByte()
}

class TamperGuardTest {
    @Test
    fun `returns early from the function holding the _exit call`() {
        val result = TamperGuard.neutralizeArm64(SyntheticElf().build())

        assertNotNull(result)
        assertEquals(listOf(SyntheticElf().prologueAddress()), result!!.prologueAddresses)
        assertEquals(0xD65F03C0.toInt(), readWord(result.bytes, SyntheticElf().prologueAddress().toInt()))
    }

    @Test
    fun `nops the branch guarding the _exit call`() {
        val result = TamperGuard.neutralizeArm64(SyntheticElf().build())!!

        assertEquals(listOf(SyntheticElf().guardAddress()), result.guardAddresses)
        assertEquals(0xD503201F.toInt(), readWord(result.bytes, SyntheticElf().guardAddress().toInt()))
    }

    @Test
    fun `keeps the _exit call itself`() {
        val result = TamperGuard.neutralizeArm64(SyntheticElf().build())!!

        val callWord = readWord(result.bytes, (SyntheticElf().guardAddress().toInt()) + 16)
        assertEquals(0x94000000.toInt(), callWord and 0xFC000000.toInt())
    }

    @Test
    fun `changes nothing but the prologue and guard words`() {
        val original = SyntheticElf().build()
        val patched = TamperGuard.neutralizeArm64(original)!!.bytes

        val differing = original.indices.filter { original[it] != patched[it] }
        assertEquals(8, differing.size)
        assertEquals(SyntheticElf().prologueAddress().toInt(), differing.first())
    }

    @Test
    fun `stays stable when applied to an already neutralized image`() {
        val once = TamperGuard.neutralizeArm64(SyntheticElf().build())!!
        val twice = TamperGuard.neutralizeArm64(once.bytes)

        assertNotNull(twice)
        assertTrue(twice!!.guardAddresses.isEmpty())
        assertEquals(once.bytes.toList(), twice.bytes.toList())
    }

    @Test
    fun `debug stages`() {
        val elf = SyntheticElf().build()
        val image = TamperGuard.Elf64Image.parse(elf)
        
        if (image != null) {
            println("syms=" + image.dynamicSymbolIndices("_exit"))
            println("got=" + image.jumpSlotAddresses(image.dynamicSymbolIndices("_exit")))
            println("code size=" + image.code.size)
            println("words=" + (0 until minOf(12, image.code.size)).map { Integer.toHexString(image.code.word(it)) })
            println("dbg textOffset=" + SyntheticElf().run { 0 } )
            println("page " + SyntheticElf().debugPage())
            println("enc " + SyntheticElf().debugAdrp() + " " + SyntheticElf().debugLdr() + " " + SyntheticElf().debugAdd() + " " + SyntheticElf().debugBcond())
            println("raw=" + elf.copyOfRange(0x400, 0x42c).joinToString("") { "%02x".format(it) })
            println("target=" + image.branchTarget(9))
        }
    }

    @Test
    fun `returns null for a non-ELF input`() {
        assertNull(TamperGuard.neutralizeArm64(ByteArray(0x200)))
    }

    private fun readWord(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)
}
