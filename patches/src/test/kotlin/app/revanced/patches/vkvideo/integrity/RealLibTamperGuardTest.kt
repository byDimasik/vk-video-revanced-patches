package app.revanced.patches.vkvideo.integrity

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test

/**
 * Runs [TamperGuard] against the stock `libvkcore.so` of the pinned 2.0 build
 * (`patches/src/test/resources/integrity/libvkcore-arm64-2.0.so`, sha256 `345a7234…`).
 *
 * The guard address is pinned: a shifted address means the library changed and the derived
 * pattern has to be re-verified on device before a release.
 */
class RealLibTamperGuardTest {
    private val lib: ByteArray by lazy {
        javaClass.getResourceAsStream("/integrity/libvkcore-arm64-2.0.so")!!.readBytes()
    }

    @Test
    fun `returns the check function early and nops its exit guard`() {
        val result = TamperGuard.neutralizeArm64(lib)

        assertNotNull(result, "no guarded _exit call found in the 2.0 libvkcore.so")
        assertEquals(listOf(0x7560L), result!!.prologueAddresses)
        assertEquals(listOf(0x7580L), result.guardAddresses)
        assertEquals(lib.size, result.bytes.size)

        assertEquals(0xD65F03C0.toInt(), readWord(result.bytes, 0x7560))
        assertEquals(0xD503201F.toInt(), readWord(result.bytes, 0x7580))
    }

    @Test
    fun `leaves the _exit call site itself intact`() {
        val result = TamperGuard.neutralizeArm64(lib)!!

        assertEquals(0x94000000.toInt(), readWord(result.bytes, 0x7624) and 0xFC000000.toInt())
    }

    @Test
    fun `touches nothing besides the guard word`() {
        val result = TamperGuard.neutralizeArm64(lib)!!

        val changed = lib.indices.filter { lib[it] != result.bytes[it] }
        assertEquals(
            listOf(0x7560, 0x7561, 0x7562, 0x7563, 0x7580, 0x7581, 0x7582, 0x7583),
            changed,
        )
    }

    private fun readWord(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)
}
