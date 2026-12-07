package app.revanced.patches.vkvideo.sponsorskip

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Kills the whole `iget` vs `iget-boolean` class of escapes for every injected class.
 *
 * ART verifies field access at class load: a `Z` field read with generic `iget` is
 * `VerifyError: expected field ... to have type descriptor starting with 'I' or 'F' but
 * found 'Z'` — and that surfaces as a hard crash in the app's layout callback, not in
 * any JVM test (#118, Pixel gate 2026-12-06). JVM compilation cannot see it, but the
 * opcode/descriptor pairing is purely structural, so it is enforced here against the
 * emitted smali: for every field instruction on the class's own fields the opcode suffix
 * must be the one dexlib/ART assigns to the declared descriptor.
 */
class FieldOpcodeAuditTest {

    /** Opcode suffix ART requires for a field of this descriptor. `""` means the plain opcode. */
    private fun expected(descriptor: String): String = when {
        descriptor.startsWith("L") || descriptor.startsWith("[") -> "object"
        descriptor == "Z" -> "boolean"
        descriptor == "B" -> "byte"
        descriptor == "C" -> "char"
        descriptor == "S" -> "short"
        descriptor == "J" || descriptor == "D" -> "wide"
        descriptor == "I" || descriptor == "F" -> ""
        else -> "unknown($descriptor)"
    }

    private val instruction = Regex(
        """\b([is](?:get|put)(?:-(?:object|boolean|byte|char|short|wide))?)\b[^\n]*?(L[\w/$;]+;->(\w+):(\S+?))(?:[\s,)]|$)""",
    )
    private val declaration = Regex("""\.field[^\n]*?\b(\w+):(\S+)""")

    @Test
    fun `every field access opcode matches the declared field type`() {
        val violations = mutableListOf<String>()
        var checked = 0

        sponsorSkipSources().forEach { (descriptor, source) ->
            val declared = declaration.findAll(source)
                .associate { it.groupValues[1] to it.groupValues[2] }

            instruction.findAll(source).forEach { match ->
                val (opcode, access, name, rawType) = match.destructured
                val type = rawType.trimEnd(';')
                if (access.substringBefore("->") != descriptor) return@forEach
                checked++
                val suffix = opcode.substringAfter('-', "")
                val field = declared[name]?.trimEnd(';')
                when {
                    field == null -> violations += "$descriptor -> $name:$type is undeclared"
                    field != type -> violations +=
                        "$descriptor -> $name declared $field but accessed as $type"
                    expected(field) != suffix -> violations +=
                        "$descriptor -> $name:$field needs '${expected(field)}' opcode, got $opcode"
                }
            }
        }

        assertTrue(checked > 100, "the scan found no field accesses ($checked)")
        assertEquals(emptyList<String>(), violations, violations.joinToString("\n"))
    }
}
