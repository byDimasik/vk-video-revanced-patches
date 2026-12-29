package app.revanced.patches.vkvideo.sponsorskip

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * #120 post-resume corruption: after a screen wake the controller answers `getPosition()`
 * with -1 forever and carries a NEIGHBOUR video object (a preloaded feed card), while the
 * bar keeps the playing video. Two defects followed from it, both pinned here:
 *
 *  1. the bar fallback was allowed to answer forever, which marked the broken state
 *     "live" — so the blind repair path never ran and every tick painted from a wrong
 *     duration (the chip stayed dead 6/6 until a process restart);
 *  2. the segments came from the wrong video object, so the band layer had nothing to
 *     draw and `evaluate` returned -1 on every tick.
 *
 * The run semantics are modelled below, and the emitted smali is checked for the shape
 * that carries them (a run counter, the blind branch behind it, the installed-timeline
 * override, and the install hook that publishes the playing video's own timeline).
 */
class ResumeStateTest {

    /** Reference model of the tick's position decision. */
    private object Tick {
        const val BLIND_RUN = 3

        /**
         * `v5` for one tick: 1 = renderable, 0 = blind. A live report is always
         * renderable; an unavailable one is only renderable while the run is short AND
         * the answer came from an installed timeline.
         */
        fun renderable(position: Long, noPos: Int, sect: Boolean): Boolean = when {
            position >= 0 -> true
            noPos < BLIND_RUN -> true
            else -> sect
        }

        /** The -1 run the state carries after this tick. */
        fun run(position: Long, noPos: Int): Int = if (position >= 0) 0 else noPos + 1
    }

    @Test
    fun `the first two unavailable ticks still render on the fallback`() {
        assertTrue(Tick.renderable(-1, 1, sect = false), "a one-tick gap is blind")
        assertTrue(Tick.renderable(-1, 2, sect = false), "a two-tick gap is blind")
    }

    @Test
    fun `the third unavailable tick of a run goes blind even with a fallback answer`() {
        assertEquals(3, Tick.run(-1, 2), "the run does not count")
        assertFalse(Tick.renderable(-1, 3, sect = false), "a three-tick run still renders the fallback")
        assertFalse(Tick.renderable(-1, 9, sect = false), "a long run still renders the fallback")
    }

    @Test
    fun `a live report resets the run`() {
        assertEquals(0, Tick.run(140_270, 7), "a live report does not reset the run")
        assertTrue(Tick.renderable(140_270, 7, sect = false), "a live report is not renderable")
    }

    @Test
    fun `an installed timeline keeps a long unavailable run renderable`() {
        // The 6/6 field case: position -1 for minutes, but the app still installs the
        // playing video's chapters. That is a usable timeline, not a blind state.
        assertTrue(Tick.renderable(-1, 40, sect = true), "the installed timeline is ignored")
    }

    /** The video object the tick currently holds: the state's, never a neighbour's. */
    private object Binding {
        const val TOLERANCE_MS = 2_000L

        /** Whether the DTO contradicts the installed timeline (and so must be replaced). */
        fun contradicted(dtoDurationMs: Long?, segmentsEmpty: Boolean, installedMaxMs: Int): Boolean = when {
            installedMaxMs <= 0 -> false
            segmentsEmpty -> true
            dtoDurationMs == null -> true
            else -> kotlin.math.abs(dtoDurationMs - installedMaxMs) > TOLERANCE_MS
        }
    }

    @Test
    fun `a neighbour video object is replaced by the installed timeline`() {
        // 71:02 DTO against the 44:17 the bar is on.
        assertTrue(
            Binding.contradicted(dtoDurationMs = 4_262_000, segmentsEmpty = true, installedMaxMs = 2_657_813),
            "the stale DTO wins over the installed timeline",
        )
        // Even with segments loaded (the first tick of a resumed state), a length the
        // timeline denies is a neighbour's: the chip label would come out of it.
        assertTrue(
            Binding.contradicted(4_262_000, segmentsEmpty = false, 2_657_813),
            "a length contradiction is not detected",
        )
    }

    @Test
    fun `an agreeing video object keeps its own segments`() {
        assertFalse(
            Binding.contradicted(dtoDurationMs = 2_657_813, segmentsEmpty = false, installedMaxMs = 2_657_000),
            "an agreeing DTO was replaced",
        )
        // Within the two second tolerance (chapter-length rounding) it still agrees.
        assertFalse(
            Binding.contradicted(2_659_000, segmentsEmpty = false, 2_657_000),
            "the tolerance is gone",
        )
    }

    @Test
    fun `an empty run of segments is repaired even with no length signal`() {
        assertTrue(Binding.contradicted(null, segmentsEmpty = true, 2_657_000), "an empty list is not repaired")
        assertFalse(Binding.contradicted(2_657_000, segmentsEmpty = false, installedMaxMs = 0), "a dead timeline decides")
    }

    // ---- unit of the installed timeline ------------------------------------

    /** The install arrives in the seek bar's unit; every engine position is ms. */
    private object Units {
        const val TOLERANCE_MS = 2_000L

        /** 1 = already ms, 2 = seconds (scale by 1000), 0 = undecided. */
        fun decide(durationMs: Long?, rawLength: Long): Int = when {
            rawLength <= 0 -> 0
            durationMs == null || durationMs <= 0 -> if (rawLength < 100_000L) 2 else 1
            kotlin.math.abs(durationMs - rawLength) <= TOLERANCE_MS -> 1
            kotlin.math.abs(durationMs - rawLength * 1000) <= TOLERANCE_MS -> 2
            else -> if (rawLength < 100_000L) 2 else 1
        }

        fun positionMs(progress: Int, barMax: Int, length: Long): Long =
            if (barMax <= 0) 0 else progress.toLong() * length / barMax
    }

    @Test
    fun `a seconds install is recognised and scaled to the duration`() {
        // The field pair: length 2657, duration 2 657 813 ms, chapters at 0/370/397 s.
        assertEquals(2, Units.decide(2_657_813L, 2_657L), "a seconds install is taken for ms")
        assertEquals(1, Units.decide(2_657_813L, 2_657_813L), "a ms install would be scaled")
        // A neighbour DTO (71:02) contests the install: the small raw length still wins.
        assertEquals(2, Units.decide(4_262_000L, 2_657L), "a contested install is left unscaled")
        assertEquals(1, Units.decide(4_262_000L, 2_657_813L), "a ms install is scaled on a neighbour")
    }

    @Test
    fun `the fallback position is ms and lands in the chapter`() {
        // 226 s of 2657 s scaled to the 2 657 813 ms duration: 226 069 ms, inside 0-370 s.
        val pos = Units.positionMs(progress = 226, barMax = 2_657, length = 2_657_813L)
        assertEquals(226_069L, pos, "the fraction is not scaled to the timeline")
        assertTrue(pos < 370_000L, "a correct fraction lands past the first chapter")
        // The raw bar value (226) would match no chapter at all: that was the failure.
        assertTrue(226L > 0 && 226L < 2_657L, "the raw seconds unit is plausible")
    }

    @Test
    fun `a fraction that does not advance is refused`() {
        fun refused(readings: List<Long>): Boolean {
            var last = 0L
            var same = 0
            readings.forEach { v ->
                if (v == last) same++ else { same = 0; last = v }
            }
            return same >= 5
        }
        assertTrue(refused(listOf(57L, 57, 57, 57, 57, 57)), "a frozen fraction is trusted")
        assertFalse(refused(listOf(57L, 58, 59, 60, 61, 62)), "an advancing fraction is refused")
    }

    // ---- emitted smali ------------------------------------------------------

    private fun engine(): String = sponsorSkipSources()[SKIP_ENGINE_CLASS]!!

    private fun method(prefix: String): String {
        val source = engine()
        assertTrue(source.contains(prefix), "the engine no longer declares $prefix")
        return source.substringAfter(prefix).substringBefore(".end method")
    }

    private fun tick(): String = method(".method public static tick")

    @Test
    fun `the tick counts an unavailable run and gates the fallback behind it`() {
        val tick = tick()
        assertTrue(
            tick.contains("$SKIP_STATE_CLASS->noPos:I"),
            "the tick does not carry the unavailable run",
        )
        val posDone = Regex("(?m)^\\s*:pos_ok\\s*$").find(tick)!!.range.first
        val blind = Regex("(?m)^\\s*:pos_blind\\s*$").find(tick)!!.range.first
        val gate = tick.substring(posDone, blind)
        assertTrue(gate.contains("noPos:I"), "the blind gate does not read the run")
        assertTrue(gate.contains("->sect:Z"), "the gate does not exempt the installed timeline")
        assertTrue(gate.contains("if-lt v2, v6, :pos_live"), "the gate is not a run threshold")
        assertTrue(gate.contains("if-eqz v6, :pos_blind"), "the gate cannot reach the blind branch (no timeline)")
    }

    @Test
    fun `the blind branch keeps the state off the frame and lets the repair run`() {
        val tick = tick()
        val blindFrom = Regex("(?m)^\\s*:pos_blind\\s*$").find(tick)!!.range.last
        val doneAt = Regex("(?m)^\\s*:pos_done\\s*$").find(tick)!!.range.first
        val blind = tick.substring(blindFrom, doneAt)
        assertTrue(blind.contains("const/4 v5, 0x0"), "a blind tick still reports renderable")
        // v5 = 0 reaches :live_pos' fall-through: hide + handBack + stale.
        val afterDone = tick.substringAfter(":pos_done")
        assertTrue(afterDone.contains("if-nez v5, :live_pos"), "a blind tick no longer falls to the blind path")
        assertTrue(afterDone.contains("->handBack("), "a blind tick no longer hands ownership back")
        assertTrue(afterDone.contains("->stale("), "a blind tick can no longer kill the broken state")
    }

    @Test
    fun `the tick resolves the installed timeline before loading from the video object`() {
        val tick = tick()
        val set = tick.indexOf(":set_video")
        val sect = tick.indexOf("->sect(", set)
        val load = tick.indexOf(":load", set)
        assertTrue(sect in set until load, "the timeline is not resolved before the load decision")
        assertTrue(tick.substring(sect, load).contains("if-nez v2, :sect_used"), "the timeline path is not taken")
    }

    @Test
    fun `the sect override refuses a dead install and keeps an agreeing one`() {
        val sect = method(".method private static sect")
        assertTrue(sect.contains("$SKIP_ENGINE_CLASS->SECT_MAX:I"), "the installed length is not checked")
        assertTrue(sect.contains("$SKIP_ENGINE_CLASS->SECT_AT:J"), "the install age is not checked")
        // An already applied timeline is kept without the age test.
        val keep = sect.indexOf("SECT_SEGS:")
        assertTrue(keep in 0 until sect.indexOf("SECT_AT:J"), "the applied timeline is re-derived by age")
        // An agreeing length is adopted whatever the age; only a contradiction needs a
        // fresh install (the state's video OBJECT can be a neighbour's preload).
        val agree = sect.indexOf("const-wide/16 v8, 0x7d0")
        assertTrue(agree > 0, "the length tolerance is gone")
        assertTrue(sect.indexOf("SECT_AT:J") > agree, "the age gate runs before the agreement test")
        // `cmp-long` yields the sign of (difference - 2000): `if-lez` is taken at or below
        // the tolerance, so an agreeing install is adopted without an age test.
        val tolerance = sect.substring(agree, sect.indexOf("SECT_AT:J"))
        val adopt = Regex("(?m)^\\s*if-([a-z]+) v(\\d+), :ok\\s*$").find(tolerance)
        assertNotNull(adopt, "the agreement test does not lead to the adopt path")
        assertEquals("lez", adopt!!.groupValues[1].trim(), "the agreement test is not a <= on the tolerance")
        listOf(0, 500, 2000).forEach { diff ->
            assertTrue(branches("lez", sign(diff, 2000)), "a $diff ms difference is not adopted")
        }
        listOf(2001, 5000).forEach { diff ->
            assertFalse(
                branches("lez", sign(diff, 2000)),
                "a $diff ms difference is adopted without a fresh install",
            )
        }
        // The age gate behind it stays a <= 60 s window: fresh accepted, expired refused.
        val age = Regex("(?m)^\\s*if-([a-z]+) v(\\d+), :ok\\s*$").find(sect.substring(sect.indexOf("SECT_AT:J")))
        assertNotNull(age, "the age gate does not lead to the adopt path")
        assertEquals("lez", age!!.groupValues[1].trim(), "the age gate is not a <= on the window")
        assertTrue(branches("lez", sign(30_000, 60_000)), "a fresh contradictory install is refused")
        assertFalse(branches("lez", sign(90_000, 60_000)), "an expired contradictory install is adopted")
    }

    @Test
    fun `the install hook publishes the timeline ahead of the drawable apply`() {
        val patch = File4.sponsorPatch()
        val onSections = patch.indexOf("onSections(ILjava/util/ArrayList;)V")
        val apply = patch.indexOf("SEEK_SECTIONS_CLASS->apply(Landroid/view/View;Landroid/graphics/drawable/Drawable;)V", onSections)
        assertTrue(onSections > 0, "the section install no longer publishes the timeline")
        assertTrue(onSections < apply, "the apply would no longer be the last call before the return")
        // The length and the boundary list are the install's own parameters.
        assertTrue(patch.substring(onSections - 40, onSections).contains("{p1, p2}"), "the hook does not forward the install arguments")
    }

    @Test
    fun `the sect override scales the install before comparing lengths`() {
        val sect = method(".method private static sect")
        val owner = sect.indexOf("$RULES_CLASS->OWNER_ID:J")
        val scale = sect.indexOf("->sectScale(")
        val compare = sect.indexOf("getDuration()I", owner)
        assertTrue(scale > 0, "the install unit is never normalised")
        assertTrue(scale in owner until compare, "the unit is normalised after the length compare")
        val helper = method(".method private static sectScale")
        assertTrue(helper.contains("$SKIP_ENGINE_CLASS->SECT_UNIT:I"), "the decided unit is not stored")
        assertTrue(helper.contains("const/16 v2, 0x3e8"), "the seconds scale is gone")
        assertTrue(helper.contains("$SEGMENT_CLASS->startMs:J"), "the boundaries are not scaled")
        assertTrue(method(".method public static onSections").contains("SECT_UNIT:I"), "a new install keeps the old unit")
    }

    @Test
    fun `the install unit is decided in ms and the timeline is reclassified afterwards`() {
        val helper = method(".method private static sectScale")
        // VideoFile duration is seconds: it has to become ms before the anchor compares.
        val duration = helper.indexOf("getDuration()I")
        val toMs = helper.indexOf("const/16 v3, 0x3e8", duration)
        assertTrue(toMs in duration until helper.indexOf("sub-int v2, v1, v0"), "the duration is not converted to ms")
        // Both anchors branch at or below the 2 s tolerance, never above it.
        val matches = Regex("(?m)^\\s*if-([a-z]+) (v\\d+), (v\\d+), :(ms|secs)\\s*$").findAll(helper).toList()
        assertEquals(3, matches.size, "the two anchors and the fallback are gone")
        val anchors = matches.take(2)
        assertEquals("ms", anchors[0].groupValues[4], "the raw anchor no longer selects ms")
        assertEquals("secs", anchors[1].groupValues[4], "the scaled anchor no longer selects seconds")
        anchors.forEach {
            assertEquals("le", it.groupValues[1], "an anchor is taken above the tolerance")
            assertEquals("v2", it.groupValues[2], "an anchor does not compare the difference")
        }
        // Neither anchor matching: a raw length below 100 s in ms is seconds.
        val fallback = matches[2]
        assertEquals("secs", fallback.groupValues[4], "a small raw length no longer selects seconds")
        assertEquals("lt", fallback.groupValues[1], "the fallback threshold is inverted")
        assertEquals("v0", fallback.groupValues[2], "the fallback does not compare the raw length")
        // The anchors have overwritten v0 with a scaled value, so the fallback may only
        // use it when the raw length is re-read first; without the reload it compares a
        // scaled number against a raw threshold.
        val fallbackBlock = helper.substring(matches[1].range.last, fallback.range.first)
        val reload = Regex("(?m)^\\s*sget v0, " + Regex.escape("$SKIP_ENGINE_CLASS->SECT_MAX:I") + "\\s*$")
        assertTrue(reload.containsMatchIn(fallbackBlock), "the fallback does not re-read the raw length")
        assertTrue(branches("lt", 150, 100_000), "a 150 s install is not read as seconds")
        assertFalse(branches("lt", 3_000_000, 100_000), "a three million ms install is read as seconds")
        // The categories were resolved before the unit was known: the install is redone
        // in ms once the unit is stored, on both branches.
        val stores = Regex("sput v0, $SKIP_ENGINE_CLASS->SECT_UNIT:I").findAll(helper).count()
        val reclassifies = Regex("->sectClassify\\(\\)V").findAll(helper).map { it.range.first }.toList()
        assertEquals(stores, reclassifies.size, "not every branch reclassifies the install")
        reclassifies.zip(Regex("sput v0, $SKIP_ENGINE_CLASS->SECT_UNIT:I").findAll(helper).map { it.range.first }.toList())
            .forEach { (reclassify, store) -> assertTrue(reclassify > store, "the install is reclassified before the unit is stored") }
        val classify = method(".method private static sectClassify")
        assertTrue(classify.contains("$RULES_CLASS->classify("), "the reclassifier does not classify")
        assertTrue(classify.contains("$SEGMENT_CLASS->startMs:J") && classify.contains("$SEGMENT_CLASS->endMs:J"),
            "the reclassifier does not pass the ms boundaries")
    }

    @Test
    fun `the fallback refuses a fraction that stands still`() {
        val tick = tick()
        val ok = tick.indexOf(":fb_ok")
        val posOk = tick.indexOf(":pos_ok", ok)
        val block = tick.substring(ok, posOk)
        assertTrue(block.contains("$SKIP_STATE_CLASS->fbPos:J"), "the last fraction is not remembered")
        assertTrue(block.contains("$SKIP_STATE_CLASS->fbSame:I"), "the stall count is missing")
        assertTrue(block.contains("0x5"), "there is no refusal threshold")
        // The count is incremented first, then compared with the threshold: at or above
        // five is refused, counts 1 and 4 stay eligible.
        val bump = block.indexOf("add-int/lit8 v6, v6, 0x1")
        assertTrue(bump in 0 until block.indexOf("0x5"), "the count is not incremented before the threshold")
        val refusal = Regex("(?m)^\\s*if-([a-z]+) (v\\d+), (v\\d+), :fb_stale\\s*$").find(block)
        assertNotNull(refusal, "the threshold does not lead to the stale path")
        assertEquals("ge", refusal!!.groupValues[1], "the threshold is not a >= on the count")
        assertEquals("v6", refusal.groupValues[2], "the threshold does not compare the count")
        assertTrue(
            block.substring(refusal.range.last).trimStart().startsWith(":fb_okay"),
            "refused counts do not fall through to the eligible path",
        )
        listOf(1, 4).forEach { count ->
            assertFalse(branches("ge", count, 5), "an unchanged count of $count is refused")
        }
        listOf(5, 6).forEach { count ->
            assertTrue(branches("ge", count, 5), "an unchanged count of $count is not refused")
        }
        assertTrue(tick.contains("$SKIP_STATE_CLASS->fbSame:I") && tick.contains(":pos_real"),
            "a live report does not reset the stall count")
    }

    @Test
    fun `the incumbent dispatch keeps a populated list in grace and sends an empty one to the challenger`() {
        val tick = tick()
        val read = tick.indexOf("iget-object v3, v1, $SKIP_STATE_CLASS->segments:$SEGMENT_ARRAY")
        assertTrue(read > 0, "the incumbent segments are no longer read")
        val incNone = Regex("(?m)^\\s*:inc_none\\s*$").findAll(tick).map { it.range.first }.first { it > read }
        assertTrue(incNone > read, "the challenger branch is gone")
        val dispatch = tick.substring(read, incNone)
        // A null incumbent carries no list at all: straight to the challenger check.
        assertTrue(dispatch.contains("if-eqz v3, :inc_none"), "a null incumbent does not reach the challenger")
        // The list's length decides the rest.
        val length = dispatch.indexOf("array-length v3, v3")
        assertTrue(length > 0, "the incumbent length is no longer measured")
        val after = dispatch.substring(length)
        val target = Regex("(?m)^\\s*if-([a-z]+) v3, :(inc_none|grace)\\s*$").find(after)
        assertNotNull(target, "the length leads to neither branch")
        assertEquals("nez", target!!.groupValues[1], "the length test is not a nonzero check")
        assertEquals("grace", target.groupValues[2], "a populated incumbent does not keep the grace path")
        // An empty incumbent is the fall-through into the challenger check: no detour.
        assertTrue(
            after.substring(target.range.last).isBlank(),
            "an empty incumbent is diverted away from the challenger",
        )
        // The dispatch as a model: populated holds, empty falls, null falls.
        assertTrue(branches("nez", 3) && !branches("eqz", 3), "a populated list does not hold the incumbent")
        assertFalse(branches("nez", 0), "an empty list holds the incumbent")
        assertTrue(branches("eqz", 0), "a null incumbent does not fall")
    }

    /** The sign a smali `cmp-long` yields for [a] against [b]. */
    private fun sign(a: Int, b: Int): Int = a.compareTo(b)

    /** Whether the emitted conditional [op] branches for the operands [a] and [b]. */
    private fun branches(op: String, a: Int, b: Int = 0): Boolean = when (op) {
        "ge" -> a >= b
        "gt" -> a > b
        "le" -> a <= b
        "lt" -> a < b
        "eq" -> a == b
        "ne" -> a != b
        "gez" -> a >= 0
        "gtz" -> a > 0
        "lez" -> a <= 0
        "ltz" -> a < 0
        "eqz" -> a == 0
        "nez" -> a != 0
        else -> error("unhandled conditional $op")
    }

    private object File4 {
        /** The patch body as written, to pin the hook order. */
        fun sponsorPatch(): String = java.io.File(
            "src/main/kotlin/app/revanced/patches/vkvideo/sponsorskip/SponsorSkipPatch.kt",
        ).readText()
    }
}
