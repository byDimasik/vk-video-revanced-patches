package app.revanced.patches.vkvideo.sponsorskip

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * #124: a chip armed from the PREVIOUS video survived a player view recycle (phone unlock,
 * app resume, next video on the recycled surface) and showed up on a chapter-less video.
 *
 * A recycled surface is driven by a NEW controller, but the old state's controller still
 * holds its old VideoFile, so an identity probe alone stays true. Ownership must be live:
 * only the state whose controller is the ACTIVE one renders, recomputed on every tick.
 */
private object StaleSurface {

    data class Segment(val startMs: Long, val endMs: Long)

    data class View(val attached: Boolean, val id: Int)

    class State(val video: String, val segments: List<Segment>) {
        var view: View? = null
        var consumed = BooleanArray(segments.size)
    }

    class World {
        var active: State? = null

        /** onVideoChanged -> put(): the new build becomes the active state. */
        fun build(state: State, surface: View?) {
            state.view = surface
            active = state
        }

        /** onViewAttached: records the surface only; the tick decides ownership. */
        fun attach(state: State, surface: View) {
            state.view = surface
        }

        fun owns(state: State): Boolean = active === state && state.view?.attached == true

        /** tick(): moves on only for the active state over an attached surface. */
        fun tickClaim(state: State): Boolean {
            val view = state.view ?: return false
            return view.attached && active === state
        }

        /** evaluate(): a segment enclosing the position renders a chip, none hides; an
         *  already-consumed one stays hidden until a seek re-arms it. */
        fun chip(state: State, positionMs: Long): Segment? {
            if (!tickClaim(state)) return null
            val hit = state.segments.indexOfFirst { positionMs in it.startMs until it.endMs }
            if (hit < 0 || state.consumed[hit]) return null
            state.consumed[hit] = true
            return state.segments[hit]
        }

        /** onSeek(): landing inside a segment clears its consumed flag. */
        fun seek(state: State, positionMs: Long) {
            state.segments.forEachIndexed { index, segment ->
                if (positionMs in segment.startMs until segment.endMs) state.consumed[index] = false
            }
        }
    }
}

class StaleSurfaceTest {

    private val surface = StaleSurface.View(attached = true, id = 42)

    @Test
    fun `a recycled surface drops the previous video's chip`() {
        val world = StaleSurface.World()
        val chaptered = StaleSurface.State("video-a", listOf(StaleSurface.Segment(5_600_000, 5_900_000)))
        world.build(chaptered, surface)
        // Owner report: chip visible at 1:33:20 on the chaptered video.
        assertEquals(5_600_000, world.chip(chaptered, 5_600_000)?.startMs)

        // The surface is recycled for a chapter-less video.
        val plain = StaleSurface.State("video-b", emptyList())
        world.build(plain, surface)

        assertEquals(null, world.chip(plain, 5_600_000), "chapter-less video renders nothing")
        assertEquals(null, world.chip(chaptered, 5_600_000), "the old state kept re-showing its chip")
    }

    @Test
    fun `the old state loses ownership even while its own controller still reports the video`() {
        val world = StaleSurface.World()
        val chaptered = StaleSurface.State("video-a", listOf(StaleSurface.Segment(0, 10_000)))
        world.build(chaptered, surface)
        // A tick of the old state overwrites its view with the very surface again.
        chaptered.view = surface
        assertTrue(world.owns(chaptered))

        world.build(StaleSurface.State("video-b", emptyList()), surface)
        chaptered.view = surface
        assertFalse(world.owns(chaptered), "the recycled surface still belongs to the old video")
    }

    @Test
    fun `a build on a detached surface does not own it`() {
        val world = StaleSurface.World()
        val detached = StaleSurface.View(attached = false, id = 43)
        val state = StaleSurface.State("video-a", listOf(StaleSurface.Segment(0, 10_000)))
        world.build(state, detached)
        assertFalse(world.owns(state))
    }

    @Test
    fun `an attach event does not hand the surface back to the old state`() {
        val world = StaleSurface.World()
        val old = StaleSurface.State("video-a", listOf(StaleSurface.Segment(0, 10_000)))
        world.build(old, surface)
        val fresh = StaleSurface.State("video-b", emptyList())
        world.build(fresh, surface)
        world.attach(old, surface)
        assertFalse(world.owns(old))
        assertTrue(world.owns(fresh))
    }

    @Test
    fun `a reopen after the recycle cycle still arms the chip`() {
        val world = StaleSurface.World()
        val chaptered = StaleSurface.State(
            "video-a",
            listOf(StaleSurface.Segment(0, 88_000), StaleSurface.Segment(88_000, 120_000)),
        )
        world.build(chaptered, surface)
        assertEquals(0, world.chip(chaptered, 2_000)?.startMs)

        // Recycle cycle: home, the chapter-less stream takes the surface.
        val plain = StaleSurface.State("video-b", emptyList())
        world.build(plain, surface)
        assertEquals(null, world.chip(plain, 2_000))

        // Reopen a chaptered video: the hand-off builds the new state first…
        val reopened = StaleSurface.State(
            "video-a",
            listOf(StaleSurface.Segment(0, 88_000), StaleSurface.Segment(88_000, 120_000)),
        )
        world.build(reopened, surface)
        // …and the old controller then re-attaches the recycled view for its old video.
        world.attach(plain, surface)

        // Inside the sponsor segment the chip must arm within the next ticks.
        assertEquals(0, world.chip(reopened, 2_000)?.startMs, "the reopen never claimed the surface")
        world.seek(reopened, 35_000)
        assertEquals(0, world.chip(reopened, 35_000)?.startMs)
        assertEquals(null, world.chip(plain, 35_000), "the chapter-less state still renders")
    }

    // The exact device failure of the last round: arming used to be 1 of 3, only the first
    // open. A live resolve has no ordering left to lose, so every reopen must arm.
    @Test
    fun `arming after a recycle is 3 of 3`() {
        val world = StaleSurface.World()
        val segs = listOf(StaleSurface.Segment(0, 88_000), StaleSurface.Segment(88_000, 120_000))
        val first = StaleSurface.State("video-a", segs)
        world.build(first, surface)
        assertEquals(0, world.chip(first, 2_000)?.startMs, "the first open never arms")

        repeat(3) { round ->
            // Recycle to the chapter-less stream, then reopen the chaptered video at 50 s.
            val plain = StaleSurface.State("video-b", emptyList())
            world.build(plain, surface)
            assertEquals(null, world.chip(plain, 50_000), "the chapter-less state renders")

            val reopened = StaleSurface.State("video-a", segs)
            world.build(reopened, surface)
            // The stale attach of the old state lands after the hand-off (the old race).
            world.attach(plain, surface)

            assertEquals(0, world.chip(reopened, 50_000)?.startMs, "reopen ${round + 1} did not arm")
            assertEquals(null, world.chip(plain, 50_000), "the stale state renders over the reopen")
        }
    }

    @Test
    fun `the chip re-arms mid-segment when the position moves back inside`() {
        val world = StaleSurface.World()
        val state = StaleSurface.State("video-a", listOf(StaleSurface.Segment(10_000, 20_000)))
        world.build(state, surface)
        assertEquals(null, world.chip(state, 25_000), "past the segment renders")
        assertEquals(10_000, world.chip(state, 12_000)?.startMs, "the segment does not arm")
        assertEquals(null, world.chip(state, 13_000), "a consumed segment renders again without a seek")
        world.seek(state, 12_500)
        assertEquals(10_000, world.chip(state, 12_500)?.startMs, "the seek does not clear the consumed flag")
    }

    private fun engineMethod(prefix: String): String =
        sponsorSkipSources()[SKIP_ENGINE_CLASS]!!.substringAfter(prefix).substringBefore(".end method")

    @Test
    fun `segmentsFor reuses the key it already holds`() {
        val seg = engineMethod(".method private static segmentsFor")
        assertEquals(1, Regex("""->vidKey\(""").findAll(seg).count(),
            "the classified block recomputes the key from p0, which the classification clobbered")
        assertTrue(seg.indexOf("->vidKey(") < seg.indexOf(":classify"), "the key is computed after the loop")
        assertTrue(seg.contains("invoke-direct {v3, v0, v1}"), "the cached key pair is not reused")
    }

    @Test
    fun `a new state loads its segments immediately, not after the retry deadline`() {
        val tick = engineMethod(".method public static tick")
        val load = Regex("(?m)^\\s*:load\\s*$").find(tick)!!.range.first
        val loaded = Regex("(?m)^\\s*:loaded\\s*$").find(tick)!!.range.first
        assertTrue(load > loaded, "the :load block is not after :loaded")
        // A null list loads at once; a non-empty one is already loaded.
        assertTrue(tick.contains("if-eqz v2, :load"), "a null segment list waits for the deadline")
        assertTrue(tick.contains("if-nez v2, :loaded"), "a non-empty list is reloaded")
        // The deadline only bounds the retry of an empty list: an as-yet-unattempted read
        // runs first, and :load records the attempt.
        val deadline = tick.indexOf("emptyUntil:J")
        val attempt = tick.indexOf("loadTried:Z")
        assertTrue(attempt in 1 until deadline, "the first read is not exempted from the deadline")
        assertTrue(tick.substring(attempt, deadline).contains("if-eqz v2, :load"), "an unattempted read does not load")
        assertTrue(deadline > 0 && tick.substring(deadline).contains("if-lez v4, :load"), "the deadline no longer retries")
        assertTrue(tick.substringAfter("\n        :load\n").contains("iput-boolean v2, v14, ${SKIP_STATE_CLASS}->loadTried:Z"), "the load does not record the attempt")
    }

    private object Seed {
        const val TOL = 1500L
        /** Reference copy: live report, else the retained seek target, else remembered. */
        fun target(live: Long, settleEnd: Long, last: Long): Long = when {
            live != -1L -> live
            settleEnd != 0L -> settleEnd - TOL
            else -> last
        }
    }

    @Test
    fun `the load rearm can fall back to a retained seek target`() {
        assertEquals(45_000, Seed.target(45_000, 46_500, 0), "a live report is not used")
        // The field pos was -1 and onSeek armed the gate at 46_500: the target survives.
        assertEquals(45_000, Seed.target(-1, 46_500, 0), "an unavailable position lost the seek target")
        assertEquals(20_000, Seed.target(-1, 0, 20_000), "a disarmed gate does not fall back to lastPos")
    }

    @Test
    fun `an off-main seek carries its target across the hop`() {
        val seek = engineMethod(".method public static onSeek")
        val main = sponsorSkipSources()[SKIP_MAIN_CLASS]!!
        assertTrue(seek.contains("iput-wide p1, v0, $SKIP_MAIN_CLASS->pos:J"), "the target is dropped on the post")
        val op2 = main.substringAfter(Regex("(?m)^\\s*:op2\\s*$").find(main)!!.value)
            .substringBefore(Regex("(?m)^\\s*:op4\\s*$").find(main)!!.value)
        assertTrue(op2.contains("iget-wide v2, p0, $SKIP_MAIN_CLASS->pos:J"), "the run does not forward the carried target")
        assertFalse(op2.contains("const-wide/16 v2, 0x0"), "the run still forwards zero")
    }

    @Test
    fun `loading re-arms an early seek over the restored flags`() {
        val tick = engineMethod(".method public static tick")
        val load = tick.indexOf(":load")
        val rearm = tick.indexOf("->rearm(", load)
        assertTrue(rearm > load, "a seek landing before the first load is lost to the restored flags")
        val read = tick.indexOf("->getPosition()J", load)
        val settle = tick.indexOf("settleEndMs:J", read)
        val last = tick.indexOf("lastPosMs:J", load)
        assertTrue(read in load until rearm, "the rearm does not read the live position")
        assertTrue(settle in read until rearm, "the retained seek target is not a fallback")
        assertTrue(last in settle until rearm, "the remembered position is not the last fallback")
    }

    // ---- the band cache of a recycled bar ------------------------------------

    private class Wrapper {
        var segments: List<StaleSurface.Segment>? = null

        /** draw(): adopts the live state's segments, or clears when it has none. */
        fun draw(liveStateSegments: List<StaleSurface.Segment>?): List<StaleSurface.Segment>? {
            segments = liveStateSegments
            return segments?.takeIf { it.isNotEmpty() }
        }
    }

    @Test
    fun `a recycled bar drops the previous video's bands on rebind`() {
        val wrapper = Wrapper()
        wrapper.segments = listOf(StaleSurface.Segment(1_000, 2_000))

        // The live state of the chapter-less video carries no segments.
        assertEquals(null, wrapper.draw(emptyList()), "the previous video's bands survived the recycle")
    }

    @Test
    fun `a resume of the same video keeps the bands`() {
        val wrapper = Wrapper()
        wrapper.segments = listOf(StaleSurface.Segment(1_000, 2_000))

        assertEquals(1, wrapper.draw(listOf(StaleSurface.Segment(1_000, 2_000)))?.size, "the bands of the same video were dropped")
    }

    // ---- the emitted smali must carry these rules ------------------------------

    private fun method(descriptor: String, prefix: String): String =
        sponsorSkipSources()[descriptor]!!.substringAfter(prefix).substringBefore(".end method")

    @Test
    fun `put publishes the new build and hides the old chip`() {
        val put = method(SKIP_ENGINE_CLASS, ".method private static put")
        assertTrue(put.contains("ACTIVE:$SKIP_STATE_CLASS"), "put does not publish the new build")
        assertTrue(put.contains("->hide("), "put leaves the previous chip standing")
        assertFalse(put.contains("LAST_OWNER"), "put still publishes a stored owner")
    }

    @Test
    fun `tick retires a non-active state`() {
        val tick = method(SKIP_ENGINE_CLASS, ".method public static tick")
        val live = tick.indexOf("->current(")
        assertTrue(live > 0, "tick does not resolve the live state")
        assertTrue(tick.substring(live).contains("->hide("), "a superseded state does not hide")
        assertTrue(tick.substring(live).contains("->stale("), "a superseded state is retired")
    }

    @Test
    fun `owns is the live gate over an attached view`() {
        val owns = method(SKIP_BUTTON_CLASS, ".method public static owns")
        assertTrue(owns.contains("->current("), "owns does not consult the live state")
        assertTrue(owns.contains("->isAttachedToWindow()Z"), "owns ignores attachment")
        assertFalse(owns.contains("LAST_OWNER"), "owns still reads a stored owner")
    }

    @Test
    fun `the band wrapper carries no stamp`() {
        val source = sponsorSkipSources()[PLAYED_SECTIONS_CLASS]!!
        assertFalse(source.contains(".field public stamp"), "the stamp field survived")
        val attach = method(SEEK_SECTIONS_CLASS, ".method private static attach")
        assertFalse(attach.contains("stamp"), "attach still compares a stamp")
    }

    @Test
    fun `draw adopts the active state's segments`() {
        val draw = method(PLAYED_SECTIONS_CLASS, ".method public draw")
        val live = draw.indexOf("->active(")
        val adopt = draw.indexOf("segments:$SEGMENT_ARRAY")
        assertTrue(live > 0 && adopt > live, "draw no longer adopts the live state's segments")
    }
}
