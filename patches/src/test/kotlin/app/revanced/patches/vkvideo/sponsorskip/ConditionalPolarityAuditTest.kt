package app.revanced.patches.vkvideo.sponsorskip

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Conditional audit: every conditional instruction in the emitted smali is
 * snapshotted per method in `conditional-manifest.tsv`. A new branch cannot slip
 * in without the manifest changing, and any changed row must come with a
 * structural assertion in `E2eStructuralInvariantsTest`.
 *
 * The lesson behind it: #107 shipped an inverted `if-gez`/`if-ltz` gate pair that
 * every JVM and behaviour test still passed; only the device caught it (#104/#108).
 * Mnemonics carry meaning here, so the sequence is pinned, not the count.
 *
 * Regenerate after an intentional change:
 *   E2E_MANIFEST_WRITE=1 ./gradlew :patches:test --tests '*ConditionalPolarityAuditTest*'
 */
class ConditionalPolarityAuditTest {

    private val manifestFile = File("src/test/resources/e2e/conditional-manifest.tsv")
    private val invariantsFile = File("src/test/kotlin/app/revanced/patches/vkvideo/sponsorskip/E2eStructuralInvariantsTest.kt")

    /** Methods whose polarity decides a gate; each must be named in the structural suite. */
    private val polarityCritical = setOf("evaluate", "indexAt", "redraw", "tick", "onPage", "skip", "onSeek")

    private fun signatureOf(declaration: String): String =
        declaration.substringAfterLast(' ').trim()

    private fun scan(): Map<String, List<String>> {
        val result = sortedMapOf<String, List<String>>()
        sponsorSkipSources().forEach { (descriptor, source) ->
            var cursor = 0
            while (true) {
                val start = source.indexOf(".method ", cursor)
                if (start < 0) break
                val lineEnd = source.indexOf('\n', start)
                val end = source.indexOf(".end method", lineEnd)
                if (lineEnd < 0 || end < 0) break
                val declaration = source.substring(start, lineEnd).trim()
                val signature = signatureOf(declaration)
                val body = source.substring(lineEnd, end)
                val mnemonics = body.lineSequence()
                    .map { it.trim() }
                    .mapNotNull { Regex("^(if-[a-z0-9]+) ").find(it)?.groupValues?.get(1) }
                    .toList()
                if (mnemonics.isNotEmpty()) result["$descriptor#$signature"] = mnemonics
                cursor = end
            }
        }
        return result
    }

    private fun render(scan: Map<String, List<String>>): String =
        scan.entries.joinToString("\n") { (key, mnemonics) -> "$key\t${mnemonics.joinToString(",")}" } + "\n"

    @Test
    fun `conditional manifest is current`() {
        val rendered = render(scan())
        if (System.getenv("E2E_MANIFEST_WRITE") == "1") {
            manifestFile.parentFile.mkdirs()
            manifestFile.writeText(rendered)
        }
        assertTrue(manifestFile.exists(), "missing ${manifestFile.path}; regenerate with E2E_MANIFEST_WRITE=1")
        assertEquals(
            manifestFile.readText(),
            rendered,
            "smali conditionals changed; review the polarity and add a structural assertion, then regenerate the manifest",
        )
    }

    @Test
    fun `every polarity-critical method is covered by the structural suite`() {
        val keys = scan().keys.map { it.substringAfter('#').substringBefore('(') }.toSet()
        val uncovered = polarityCritical - keys
        assertTrue(uncovered.isEmpty(), "polarity-critical methods gone from the smali: $uncovered")

        val invariants = invariantsFile.readText()
        val unnamed = polarityCritical.filterNot { name -> Regex("\\b$name\\b").containsMatchIn(invariants) }
        assertTrue(unnamed.isEmpty(), "no structural assertion names these gate methods: $unnamed")
    }
}
