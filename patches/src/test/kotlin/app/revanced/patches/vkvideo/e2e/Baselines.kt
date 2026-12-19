package app.revanced.patches.vkvideo.e2e

import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import java.security.MessageDigest

/**
 * A pinned real-APK baseline (#114 Phase 3, gate lesson "anchor drift surfaces at
 * PR time").
 *
 * Before this layer existed the real-APK tests picked the newest `vkvideo-*.apk`
 * in `.cache/` and pinned it with literals, so "supported" silently meant "whatever
 * happens to be newest on this machine" and a re-pull could shift every anchor
 * under a green suite. A baseline is now a named, hashed file: the test resolves
 * it by content, and the literals it asserts are keyed by version
 * ([BaselinePins]) instead of being scattered through the test bodies.
 *
 * The APKs are large and stay untracked (`e2e/baselines.tsv` is the committed
 * table); a missing compat file skips in the local lane and fails a strict one.
 */
public class Baseline(
    val version: String,
    val sha256: String,
    val fileName: String,
    private val role: String,
) {
    /** The base the patches are built for (version.mk pin). */
    val isPrimary: Boolean get() = role == "primary"

    lateinit var file: File

    override fun toString(): String = "vkvideo-$version"
}

/**
 * Baseline table + cache resolution.
 *
 * Strict mode (`-Dvkvideo.e2e=true`, the `make test-e2e` lane) requires every
 * declared baseline to be present with its pinned bytes. Otherwise a baseline is
 * only used when a matching file exists, and an entirely empty cache skips the
 * test — same contract the individual tests had before.
 */
public object Baselines {
    private const val STRICT_PROPERTY = "vkvideo.e2e"

    private val candidateDirs = listOf(File(".cache"), File("/app/.cache"), File("../.cache"))

    // "1" is the shell idiom (`VKVIDEO_E2E=1 make test-e2e`), "true" the JVM one;
    // both must enable strict mode or the run silently skips instead of failing.
    fun isStrict(): Boolean =
        System.getProperty(STRICT_PROPERTY).let { it == "true" || it == "1" } ||
            System.getenv("VKVIDEO_E2E").let { it == "true" || it == "1" }

    fun all(): List<Baseline> {
        val table = javaClass.getResourceAsStream("/e2e/baselines.tsv")
            ?: error("e2e/baselines.tsv is missing from the test resources")
        return table.bufferedReader().useLines { lines ->
            lines.map(String::trim)
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .map { line ->
                    val columns = line.split('\t')
                    check(columns.size == 4) { "malformed baseline row: $line" }
                    Baseline(columns[0], columns[1], columns[2], columns[3])
                }
                .toList()
        }
    }

    /**
     * Baselines usable by [testName], with [Baseline.file] set.
     *
     * A file whose bytes differ from the pin is an error, not a skip: that is the
     * case the layer exists for (the base moved and nothing was re-pinned).
     */
    fun present(testName: String): List<Baseline> {
        val strict = isStrict()
        val found = mutableListOf<Baseline>()
        for (baseline in all()) {
            val file = locate(baseline)
            if (file == null) {
                if (strict) {
                    check(false) {
                        "$testName: baseline ${baseline.version} is missing " +
                            "(${baseline.fileName}, sha256 ${baseline.sha256}) — put it in .cache/"
                    }
                }
                continue
            }
            baseline.file = file
            found += baseline
        }
        if (!strict) {
            assumeTrue(found.isNotEmpty(), "Skipping $testName: no pinned baseline APK in .cache")
        }
        return found
    }

    /** Exact pin check for one baseline file, for tests that only need one. */
    fun onlyPrimary(testName: String): Baseline = present(testName).firstOrNull { it.isPrimary }
        ?: error("$testName: the primary baseline is required")

    private fun locate(baseline: Baseline): File? {
        for (dir in candidateDirs) {
            val file = File(dir, baseline.fileName)
            if (!file.isFile) continue
            val actual = sha256(file)
            check(actual == baseline.sha256) {
                "${baseline.fileName} no longer matches its pin: expected ${baseline.sha256}, got $actual " +
                    "(re-pin e2e/baselines.tsv only after a deliberate re-pull)"
            }
            return file
        }
        return null
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

/**
 * Version-keyed expectations. The values were read out of each APK's resource
 * table / dexes when the baseline was pinned; a mismatch means the anchor moved
 * and the entry has to be re-derived (never loosened).
 */
public object BaselinePins {
    data class Ids(
        val chromeLayoutId: Int,
        val contentId: Int,
        val legacyToolbarId: Int,
        val shadowId: Int,
        val appBarLayoutId: Int,
        val accessibilityBackId: Int,
        val seekBarViewId: Int,
        val seekBarId: Int,
        val sponsorSkipIconId: Int,
        val chromeHideHelperRef: String,
        val chromeCheckRef: String,
    )

    data class SectionDrawables(val card: String, val page: String)

    fun ids(baseline: Baseline): Ids = when (baseline.version) {
        "2.0" -> Ids(
            chromeLayoutId = 0x7f0e0062,
            contentId = 0x7f0b01a5,
            legacyToolbarId = 0x7f0b2787,
            shadowId = 0x7f0b22f0,
            appBarLayoutId = 0x7f0b0196,
            accessibilityBackId = 0x7f140052,
            seekBarViewId = 0x7f0b2289,
            seekBarId = 0x7f0b2282,
            sponsorSkipIconId = 0x7f082060,
            chromeHideHelperRef = "Lu02/h0;->m(Landroid/view/View;)V",
            chromeCheckRef = "Lq87/a;->f(Lcom/vk/core/fragments/FragmentImpl;Lcom/vk/core/view/components/topbar/VkTopBar;)Z",
        )
        "1.171" -> Ids(
            chromeLayoutId = 0x7f0e0062,
            contentId = 0x7f0b01a3,
            legacyToolbarId = 0x7f0b2731,
            shadowId = 0x7f0b22a4,
            appBarLayoutId = 0x7f0b0194,
            accessibilityBackId = 0x7f140052,
            seekBarViewId = 0x7f0b223d,
            seekBarId = 0x7f0b2236,
            sponsorSkipIconId = 0x7f082060,
            chromeHideHelperRef = "Lxy1/j0;->m(Landroid/view/View;)V",
            chromeCheckRef = "Lv57/a;->f(Lcom/vk/core/fragments/FragmentImpl;Lcom/vk/core/view/components/topbar/VkTopBar;)Z",
        )
        else -> error("no id pins for baseline ${baseline.version}")
    }

    /**
     * Profile-menu entry constructor the injected row must call. Both bases' own call
     * site uses the int-title `(I, I, Function1, Z)` form (a string-resource id we do
     * not ship) and both declare a `(I, String, Function1, Z)` overload, which is what
     * the template targets with the literal title. Only the title parameter moves,
     * so each version pins where its String sits.
     */
    fun menuEntryCtor(baseline: Baseline): List<String> = if (baseline.isPrimary) {
        listOf("Ljava/lang/String;", "I", "Z", "Lkotlin/jvm/functions/Function1;")
    } else {
        listOf("I", "Ljava/lang/String;", "Lkotlin/jvm/functions/Function1;", "Z")
    }

    /** `VideoFile` user-id getter; `P0` is the int canary in both, the getter moves. */
    fun videoFileUserIdGetter(baseline: Baseline): String = if (baseline.isPrimary) "Q0" else "O0"

    /** The card- and page-owned section drawable families (both layer drawables). */
    fun sectionDrawables(baseline: Baseline): SectionDrawables = when (baseline.version) {
        "2.0" -> SectionDrawables(card = "Lyr7/c;", page = "Lis7/c;")
        "1.171" -> SectionDrawables(card = "Ldp7/c;", page = "Lnp7/c;")
        else -> error("no section drawable pins for baseline ${baseline.version}")
    }
}
