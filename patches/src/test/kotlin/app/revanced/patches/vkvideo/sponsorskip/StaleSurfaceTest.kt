package app.revanced.patches.vkvideo.sponsorskip

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * #123: a chip armed from the PREVIOUS video survived a player view recycle (phone unlock,
 * app resume, next video on the recycled surface) and showed up on a chapter-less video.
 *
 * The identity guard (`videoAlive`) compares the state's video with its OWN controller's
 * field. A recycled surface is driven by a NEW controller, but the old state's controller
 * still holds its old VideoFile, so the guard passes; the old state kept resolving the
 * recycled view and re-showing its chip after `put()` had hidden it once. The missing half
 * was ownership: only `onViewAttached` ever handed the surface over, and a recycled item
 * view is re-bound in place, so no attach event fires for the new video.
 */
private object StaleSurface {

    data class Segment(val startMs: Long, val endMs: Long)

    data class View(val attached: Boolean, val id: Int)

    class State(val video: String, val segments: List<Segment>) {
        var attachView: View? = null
        var view: View? = null
        var claim: Long = 0
        var consumed = BooleanArray(segments.size)
    }

    class World {
        var lastOwner: State? = null
        private var seq = 0L

        /** onVideoChanged -> put(): a new build takes a fresh claim and claims the surface. */
        fun build(state: State, surface: View?) {
            state.claim = ++seq
            if (surface == null) return
            state.view = surface
            if (!surface.attached) return
            state.attachView = surface
            lastOwner = state
        }

        /** onViewAttached: carries the state's own claim, a newer owner keeps the surface. */
        fun attach(state: State, surface: View) {
            state.view = surface
            state.attachView = surface
            val owner = lastOwner
            if (owner == null || owner === state) {
                lastOwner = state
                return
            }
            if (owner.attachView === surface && owner.claim > state.claim) return
            lastOwner = state
        }

        fun owns(state: State): Boolean {
            val attach = state.attachView ?: return false
            if (!attach.attached) return false
            if (attach !== state.view) return false
            val owner = lastOwner ?: return true
            if (owner === state) return true
            // A newer claim of this very view wins.
            if (owner.attachView === attach && owner.claim > state.claim) return false
            return true
        }

        /** tick() -> claimFor(): a claim happens before evaluating, newest claim wins. */
        fun tickClaim(state: State): Boolean {
            val view = state.view ?: return false
            if (!view.attached) return false
            val owner = lastOwner
            if (owner != null && owner !== state && owner.attachView === view && owner.claim > state.claim) return false
            state.attachView = view
            lastOwner = state
            return true
        }

        /** evaluate(): a segment enclosing the position renders a chip, none hides. */
        fun chip(state: State, positionMs: Long): Segment? {
            if (!tickClaim(state)) return null
            val hit = state.segments.indexOfFirst { positionMs in it.startMs until it.endMs }
            return if (hit < 0) null else state.segments[hit]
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
    fun `a build on a detached surface does not claim it`() {
        val world = StaleSurface.World()
        val detached = StaleSurface.View(attached = false, id = 43)
        val state = StaleSurface.State("video-a", listOf(StaleSurface.Segment(0, 10_000)))
        world.build(state, detached)
        assertFalse(world.owns(state))
    }

    @Test
    fun `an attach event hands the surface over the same way a build does`() {
        val world = StaleSurface.World()
        val old = StaleSurface.State("video-a", listOf(StaleSurface.Segment(0, 10_000)))
        world.build(old, surface)
        val fresh = StaleSurface.State("video-b", emptyList())
        world.build(fresh, surface)
        world.attach(fresh, surface)
        assertFalse(world.owns(old))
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
        assertEquals(0, world.chip(reopened, 35_000)?.startMs)
        assertEquals(null, world.chip(plain, 35_000), "the chapter-less state still renders")
    }

    // ---- the band cache of a recycled bar ------------------------------------

    private class Wrapper {
        var stamp: Any? = null
        var segments: List<StaleSurface.Segment>? = null

        /** attach(): reuse of a cached wrapper for a bar. */
        fun reuse(liveStateVideo: String?) {
            if (liveStateVideo == null) {
                // STOP recovery: nothing newer to compare against, keep the cache (#89).
                stamp = null
                return
            }
            if (stamp != liveStateVideo) segments = null
            stamp = liveStateVideo
        }
    }

    @Test
    fun `a recycled bar drops the previous video's bands on rebind`() {
        val wrapper = Wrapper()
        wrapper.segments = listOf(StaleSurface.Segment(1_000, 2_000))
        wrapper.stamp = "video-a"

        wrapper.reuse("video-b")
        assertEquals(null, wrapper.segments, "the previous video's bands survived the recycle")
    }

    @Test
    fun `a resume of the same video keeps the bands`() {
        val wrapper = Wrapper()
        wrapper.segments = listOf(StaleSurface.Segment(1_000, 2_000))
        wrapper.stamp = "video-a"

        wrapper.reuse("video-a")
        assertEquals(1, wrapper.segments?.size, "the bands of the same video were dropped")
    }

    @Test
    fun `a resume with no live state keeps the bands`() {
        val wrapper = Wrapper()
        wrapper.segments = listOf(StaleSurface.Segment(1_000, 2_000))
        wrapper.stamp = "video-a"

        wrapper.reuse(null)
        assertEquals(1, wrapper.segments?.size, "the STOP recovery cache was dropped")
    }

    // ---- the emitted smali must carry these rules ------------------------------

    private fun method(descriptor: String, prefix: String): String =
        sponsorSkipSources()[descriptor]!!.substringAfter(prefix).substringBefore(".end method")

    @Test
    fun `put claims the surface for the build it just stored`() {
        val put = method(SKIP_ENGINE_CLASS, ".method private static put")
        val attach = put.indexOf("attachView:Landroid/view/View;")
        assertTrue(attach > 0, "put no longer claims an attach view")
        assertTrue(put.contains("LAST_OWNER:$SKIP_STATE_CLASS"), "put does not publish itself as the owner")
        val guard = put.indexOf("->isAttachedToWindow()Z")
        assertTrue(guard in 0 until attach, "put claims a detached view")
        assertTrue(
            Regex("""if-eqz v\d+, :\w+""").containsMatchIn(put.substring(guard)),
            "an attached guard no longer branches away",
        )
    }

    @Test
    fun `the wrapper is invalidated when the live state names another video`() {
        val attach = method(SEEK_SECTIONS_CLASS, ".method private static attach")
        val live = attach.indexOf("->active(")
        val clear = attach.indexOf("->clearCache(")
        assertTrue(live > 0, "attach no longer reads the live state")
        assertTrue(clear > live, "attach reuses the wrapper without checking its video")
        assertTrue(attach.contains("stamp:Ljava/lang/Object;"), "attach does not compare the stamp")
    }

    @Test
    fun `draw stamps the state's video on the cache it fills`() {
        val draw = method(PLAYED_SECTIONS_CLASS, ".method public draw")
        val adopt = draw.indexOf("segments:$SEGMENT_ARRAY")
        val stamp = draw.indexOf("stamp:Ljava/lang/Object;")
        assertTrue(stamp > adopt, "the cache is filled without recording its video")
    }

    @Test
    fun `the wrapper declares the stamp and the cache drop`() {
        val source = sponsorSkipSources()[PLAYED_SECTIONS_CLASS]!!
        assertTrue(source.contains(".field public stamp:Ljava/lang/Object;"), "the stamp must be readable across classes")
        val clear = source.substringAfter(".method public clearCache").substringBefore(".end method")
                assertTrue(clear.contains("iput-object v0, p0, $PLAYED_SECTIONS_CLASS->segments:$SEGMENT_ARRAY"))
        assertTrue(clear.contains("iput-wide v1, p0, $PLAYED_SECTIONS_CLASS->duration:J"))
    }
}
