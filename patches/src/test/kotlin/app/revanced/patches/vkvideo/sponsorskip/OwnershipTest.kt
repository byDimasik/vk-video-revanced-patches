package app.revanced.patches.vkvideo.sponsorskip

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Reference copy of the injected `SkipButton.owns` selection (#99). Several state
 * builds can reach the same surface through the global LAST_VIEW fallback (rotation,
 * lock/unlock rebuild, preload hand-off). Only the state the surface was actually
 * attached to may render it, and a newer attach on the same view wins.
 */
private object Ownership {
    data class View(val attached: Boolean, val id: Int)

    data class State(var attachView: View?, var view: View?, var claim: Long = 0)

    class World {
        var lastOwner: State? = null
        private var seq = 0L

        private fun nextClaim() = ++seq

        /** onVideoChanged -> put(): a hand-off takes a fresh claim and claims an attached view. */
        fun build(state: State, view: View) {
            state.view = view
            state.claim = nextClaim()
            if (!view.attached) return
            state.attachView = view
            lastOwner = state
        }

        /** onViewAttached: carries the state's own claim; a newer owner keeps the surface. */
        fun attach(state: State, view: View) {
            state.attachView = view
            state.view = view
            val owner = lastOwner
            if (owner == null || owner === state) {
                lastOwner = state
                return
            }
            if (owner.attachView === view && owner.claim > state.claim) return
            lastOwner = state
        }

        fun owns(state: State): Boolean {
            val attach = state.attachView ?: return false
            if (!attach.attached) return false
            if (attach !== state.view) return false
            // Same view, but a newer claim owns it → yield.
            val owner = lastOwner ?: return true
            if (owner === state) return true
            if (owner.attachView === attach && owner.claim > state.claim) return false
            return true
        }

        /** tick() -> claimFor(): an older owner never keeps the surface from a newer claim. */
        fun tickClaim(state: State): Boolean {
            val view = state.view ?: return false
            if (!view.attached) return false
            val owner = lastOwner
            if (owner != null && owner !== state && owner.attachView === view && owner.claim > state.claim) {
                return false
            }
            state.attachView = view
            lastOwner = state
            return true
        }
    }
}

class OwnershipTest {

    private val surface = Ownership.View(attached = true, id = 1)

    @Test
    fun `a state with no attach (preload, hook burst) never owns the surface`() {
        val world = Ownership.World()
        val preload = Ownership.State(null, surface)
        assertFalse(world.owns(preload))
    }

    @Test
    fun `the state attached to the surface owns it`() {
        val world = Ownership.World()
        val live = Ownership.State(null, null)
        world.attach(live, surface)
        assertTrue(world.owns(live))
    }

    @Test
    fun `a state resolving a surface it was not attached to does not own it`() {
        val world = Ownership.World()
        val stale = Ownership.State(null, null)
        world.attach(stale, surface)
        // The tick probe overwrote the view with a different surface (old orientation).
        stale.view = Ownership.View(attached = true, id = 2)
        assertFalse(world.owns(stale))
    }

    @Test
    fun `a detached attach view does not own`() {
        val world = Ownership.World()
        val live = Ownership.State(null, null)
        world.attach(live, surface)
        val detached = Ownership.View(attached = false, id = 1)
        live.attachView = detached
        live.view = detached
        assertFalse(world.owns(live))
    }

    @Test
    fun `a newer attach on the same view takes ownership from the old state`() {
        val world = Ownership.World()
        val old = Ownership.State(null, null)
        val fresh = Ownership.State(null, null)
        world.build(old, surface)
        assertTrue(world.owns(old))
        world.build(fresh, surface)
        world.attach(fresh, surface)
        assertTrue(world.owns(fresh))
        assertFalse(world.owns(old), "the older state still claims the surface")
    }

    @Test
    fun `a newer owner on another view leaves the older owner alone`() {
        val world = Ownership.World()
        val page = Ownership.State(null, null)
        val mini = Ownership.State(null, null)
        world.build(page, surface)
        world.build(mini, Ownership.View(attached = true, id = 2))
        assertTrue(world.owns(page), "a different surface took the page's own view")
    }

    @Test
    fun `a stopped owner hands ownership back to the older state`() {
        val world = Ownership.World()
        val old = Ownership.State(null, null)
        val fresh = Ownership.State(null, null)
        world.build(old, surface)
        world.build(fresh, surface)
        world.attach(fresh, surface)
        // stop() nulls attachView; the older state (same attached view) may render again.
        fresh.attachView = null
        assertTrue(world.owns(old))
    }

    @Test
    fun `a late attach of an older state does not steal the recycled surface back`() {
        val world = Ownership.World()
        val old = Ownership.State(null, null)
        val fresh = Ownership.State(null, null)
        world.build(old, surface)
        // Next video on the recycled view: fresh build takes the surface.
        world.build(fresh, surface)
        // The old controller attaches the same recycled view AFTER the hand-off — the
        // sequence that made 2 of 3 legit re-opens arm no chip (#124).
        world.attach(old, surface)
        assertTrue(world.owns(fresh), "the newer claim lost the surface to the older state")
        assertFalse(world.owns(old))
    }

    @Test
    fun `the tick reclaims the surface from an older owner`() {
        val world = Ownership.World()
        val old = Ownership.State(null, null)
        val fresh = Ownership.State(null, null)
        world.build(old, surface)
        world.build(fresh, surface)
        world.attach(old, surface)
        // Even with the stale state wrongly published, the fresh tick takes it back.
        assertTrue(world.tickClaim(fresh))
        assertTrue(world.owns(fresh))
    }

    @Test
    fun `a dead owner never blocks the tick claim`() {
        val world = Ownership.World()
        val dead = Ownership.State(null, null)
        val fresh = Ownership.State(null, null)
        world.build(dead, surface)
        world.build(fresh, surface)
        world.lastOwner = dead
        dead.attachView = null // stop()
        assertTrue(world.tickClaim(fresh))
        assertTrue(world.owns(fresh))
    }

    @Test
    fun `tick gates rendering on own claim, before evaluate`() {
        val engine = sponsorSkipSources()[SKIP_ENGINE_CLASS]!!
        val tick = engine.substringAfter(".method public static tick").substringBefore(".end method")
        assertTrue(tick.contains("->claimFor("), "tick does not claim the surface before rendering")
        val gate = tick.indexOf("->claimFor(")
        val after = tick.substring(gate)
        assertTrue(Regex("""if-eqz v\d+, :\w+""").containsMatchIn(after), "a non-owner does not branch away")
        assertTrue(tick.indexOf("->evaluate(") > gate, "evaluate runs before the ownership gate")
    }

    @Test
    fun `show lifts the chip above elevated siblings and re-orders it last`() {
        val button = sponsorSkipSources()[SKIP_BUTTON_CLASS]!!
        val show = button.substringAfter(".method public static show").substringBefore(".end method")
        val add = show.indexOf("->addView(")
        assertTrue(add > 0)
        val lift = show.substring(add)
        assertTrue(lift.contains("->bringToFront()V"), "the chip is not brought to front")
        assertTrue(lift.contains("->setTranslationZ(F)V"), "the chip does not out-rank sibling elevation")
    }

    @Test
    fun `a resume redraw re-derives the label from the position`() {
        val engine = sponsorSkipSources()[SKIP_ENGINE_CLASS]!!
        val redraw = engine.substringAfter(".method public static redraw").substringBefore(".end method")
        assertTrue(redraw.contains("->indexAt("), "redraw still trusts lastIndex")
        assertTrue(redraw.contains("->show("), "redraw does not re-parent through show")
        assertFalse(redraw.contains("->place("), "redraw only re-places and cannot re-parent")
    }

    @Test
    fun `a resume redraw hides while no live position exists`() {
        val engine = sponsorSkipSources()[SKIP_ENGINE_CLASS]!!
        val redraw = engine.substringAfter(".method public static redraw").substringBefore(".end method")
        val derived = redraw.indexOf("->indexAt(")
        val show = redraw.indexOf("->show(")
        val hide = redraw.indexOf("hide(", derived)
        assertTrue(derived > 0, "redraw lost the position derivation")
        assertTrue(hide > derived && hide < show, "the no-live-index pad does not hide before show")
    }

    @Test
    fun `the click falls back to the remembered position`() {
        val engine = sponsorSkipSources()[SKIP_ENGINE_CLASS]!!
        val skip = engine.substringAfter(".method public static skip").substringBefore(".end method")
        assertTrue(skip.contains("lastPosMs:J"), "skip has no position fallback")
        // The old guard returned unconditionally on -1.
        assertFalse(
            Regex("""cmp-long v\d+, v\d+, v\d+\s+if-eqz v\d+, :return""").containsMatchIn(skip),
            "skip still bails on a -1 position",
        )
    }

    @Test
    fun `place falls back to the surface when no bar is live`() {
        val button = sponsorSkipSources()[SKIP_BUTTON_CLASS]!!
        val place = button.substringAfter(".method public static place").substringBefore(".end method")
        val anchor = place.indexOf("->anchorOf(")
        assertTrue(anchor > 0)
        assertTrue(place.substring(anchor).contains(":have_anchor"), "anchorOf null returns instead of falling back")
    }

    @Test
    fun `the resume rebuild teaches the new state the attach view`() {
        val engine = sponsorSkipSources()[SKIP_ENGINE_CLASS]!!
        val attach = engine.substringAfter(".method public static onViewAttached").substringBefore(".end method")
        val rebuild = attach.substringAfter(":rebuild")
        assertTrue(rebuild.contains("->stateOf("), "the rebuilt state is not resolved")
        assertTrue(rebuild.contains("attachView:Landroid/view/View;"), "the rebuilt state never learns the view")
    }

    @Test
    fun `a hand-off hides the previous chip`() {
        val engine = sponsorSkipSources()[SKIP_ENGINE_CLASS]!!
        val put = engine.substringAfter(".method private static put").substringBefore(".end method")
        assertTrue(put.contains("ACTIVE:$SKIP_STATE_CLASS"), "put does not read the previous active state")
        assertTrue(put.contains("->hide("), "put leaves the previous chip standing")
    }

    @Test
    fun `a stopped state hides its own chip`() {
        val engine = sponsorSkipSources()[SKIP_ENGINE_CLASS]!!
        val stop = engine.substringAfter(".method private static stop").substringBefore(".end method")
        val hide = stop.indexOf("->hide(")
        assertTrue(hide > 0, "stop does not hide the chip")
        assertTrue(hide < stop.indexOf("->postMain("), "stop hides only in the deferred removal")
    }

    @Test
    fun `a late redraw on a non-owner stays hidden`() {
        val engine = sponsorSkipSources()[SKIP_ENGINE_CLASS]!!
        val redraw = engine.substringAfter(".method public static redraw").substringBefore(".end method")
        val own = redraw.indexOf("->owns(")
        assertTrue(own > 0, "redraw does not consult ownership")
        assertTrue(redraw.substring(own).contains("->hide("), "a non-owner redraw does not hide")
    }

    // ---- #103 identity invalidataion ---------------------------------------
    private object Identity {
        /** Reference copy of pairAlive: identity, null-tolerant. */
        fun alive(field: Any?, video: Any?): Boolean = field == null || video == null || field === video

        /** Reference copy of stale(): drop the entry only while it still points at this state. */
        class World {
            val map = HashMap<Any, Any>()
            var active: Any? = null
            val stopped = mutableListOf<Any>()

            fun kill(state: Any, controller: Any) {
                if (map[controller] === state) map.remove(controller)
                if (active === state) active = null
                stopped += state
            }
        }
    }

    @Test
    fun `the same video handed over again reads alive`() {
        val video = Any()
        assertTrue(Identity.alive(video, video), "the same identity reads dead")
        assertFalse(Identity.alive(video, Any()), "a different identity reads alive")
        assertTrue(Identity.alive(null, video), "a null field cannot be judged and must read alive")
    }

    @Test
    fun `pairAlive compares identity and tolerates nulls on every side`() {
        val engine = sponsorSkipSources()[SKIP_ENGINE_CLASS]!!
        val pair = engine.substringAfter(".method private static pairAlive").substringBefore(".end method")
        assertTrue(pair.contains("if-eq v0, p1, :yes"), "a matching identity does not read alive")
        assertEquals(
            3,
            Regex("""if-eqz [vp]\d+, :yes""").findAll(pair).count(),
            "a null video, controller or field no longer reads alive",
        )
        val tick = engine.substringAfter(".method public static tick").substringBefore(".end method")
        assertTrue(tick.contains("if-nez v2, :same_video"), "an alive identity does not stay on the same-video path")
    }

    @Test
    fun `a kill drops the entry only while it still points at the state`() {
        val world = Identity.World()
        val controller = Any()
        val old = Any()
        val fresh = Any()
        world.map[controller] = old
        world.active = old
        world.kill(old, controller)
        assertFalse(world.map.containsKey(controller), "the killed state kept the entry")
        assertTrue(world.active == null, "the killed state stayed active")
        assertTrue(world.stopped.contains(old), "the killed state was not stopped")
        // A newer build for the same controller owns the entry now.
        world.map[controller] = fresh
        world.kill(old, controller)
        assertTrue(world.map[controller] === fresh, "a kill by the old state removed the newer build")
    }

    @Test
    fun `handing the same video to rememberVideo keeps the remembered entry`() {
        val engine = sponsorSkipSources()[SKIP_ENGINE_CLASS]!!
        val remember = engine.substringAfter(".method private static rememberVideo").substringBefore(".end method")
        val probe = remember.indexOf("invoke-virtual {v0, p0}, Ljava/util/WeakHashMap;->get(Ljava/lang/Object;)")
        assertTrue(probe > 0, "rememberVideo no longer probes the existing entry")
        // if-eq is "equal": an identical identity leaves the entry alone, anything else
        // (first insert, replacement) falls through into the write.
        assertTrue(remember.contains("if-eq v1, p1, :skip"), "the same identity is not skipped")
        val write = remember.indexOf("->put(")
        assertTrue(write > probe, "the write is not behind the identity probe")
        assertTrue(write < remember.lastIndexOf(":skip"), "the write is not on the fall-through path")
    }

    @Test
    fun `rememberVideo writes the first insert and a replacement, not a repeat`() {
        val map = HashMap<Any, Any>()
        val controller = Any()
        val first = Any()
        val replacement = Any()
        rememberVideo(map, controller, first)
        assertTrue(map[controller] === first, "the first insert was not stored")
        rememberVideo(map, controller, replacement)
        assertTrue(map[controller] === replacement, "a replaced video was not stored")
        val previous = map[controller]
        rememberVideo(map, controller, previous)
        assertTrue(map[controller] === previous, "a repeated identity lost the entry")
    }

    /** Reference copy of rememberVideo: skip only an identical identity. */
    private fun rememberVideo(map: HashMap<Any, Any>, controller: Any, video: Any?) {
        if (video == null) return
        if (map[controller] === video) return
        map[controller] = video
    }

    // ---- #105 settle gate across position discontinuities --------------------
    /** The descriptor constants end in `;`, so a following `;` doubles it. */
    private fun smali(text: String): String = text.replace(";;", ";")

    private object Settle {
        const val TOL = 1500L
        const val BUDGET = 6

        /** Reference copy of the gate: a settle end plus a bounded hold budget. */
        class State {
            var settleEndMs = TOL
            var settleTicks = 0

            /** The host seek hook: arm at the target, then evaluate. */
            fun seek(target: Long, segments: List<LongRange>): Int {
                settleEndMs = target + TOL
                settleTicks = 0
                return index(target, segments)
            }

            /**
             * evaluate()/indexAt() shape: the gate reads the RAW position (-1 = unavailable)
             * and holds while it is inside it; only a trusted raw position may fall back to
             * the remembered one.
             */
            fun index(raw: Long, segments: List<LongRange>, lastPos: Long = raw): Int {
                // Only an armed end holds anything; a disarmed (0) gate passes straight
                // through, so a transient -1 falls back instead of hiding an idle chip.
                if (settleEndMs != 0L) {
                    if (raw >= settleEndMs) {
                        settleEndMs = 0
                        settleTicks = 0
                    } else {
                        settleTicks++
                        if (settleTicks >= BUDGET) {
                            // A paused player never advances: the budget disarms the gate.
                            settleEndMs = 0
                        } else {
                            return -1
                        }
                    }
                }
                val pos = if (raw == -1L) lastPos else raw
                return segments.indexOfFirst { pos + 750 >= it.first && pos - 750 < it.last }
            }
        }
    }

    // segment[0] spans the first 20s ("Важнейшая новость"), segment[1] starts at 40s.
    private val settleSegments = listOf(0L..20_000L, 40_000L..70_000L)

    @Test
    fun `a resume flash at clock zero never renders the first segment chip`() {
        val state = Settle.State()
        // The player reports 0 before seeking to the 40s resume point: no chip.
        assertEquals(-1, state.index(0L, settleSegments), "segment[0] rendered at the pre-seek zero")
        // The real resume position arrives: the second segment is shown, not the first.
        assertEquals(1, state.index(40_000L, settleSegments), "the resume position did not clear the gate")
    }

    @Test
    fun `an autoskip seek holds the chip until the seek target lands`() {
        val state = Settle.State()
        // Trusted playback inside segment[0].
        assertEquals(0, state.index(12_000L, settleSegments), "the first segment is not rendered before any seek")
        // Autoskip seeks out; the player lags at an old/zero position.
        assertEquals(-1, state.seek(60_000L, settleSegments), "the seek target already rendered")
        assertEquals(-1, state.index(0L, settleSegments), "the post-seek zero rendered segment[0]")
        assertEquals(-1, state.index(0L, settleSegments), "the lagging zero rendered again")
        // Only a position past the target + tolerance may render.
        assertEquals(-1, state.index(60_000L, settleSegments), "the exact target already rendered")
        assertEquals(1, state.index(61_600L, settleSegments), "a passed target does not render again")
    }

    @Test
    fun `a genuine playback start from zero shows the chip after the window`() {
        val state = Settle.State()
        var index = -1
        for (pos in 0L..2_000L step 250L) {
            index = state.index(pos, settleSegments)
            if (index >= 0) break
        }
        assertEquals(0, index, "the first segment chip never appears on a normal start")
    }

    @Test
    fun `a paused player past the budget is not hidden forever`() {
        val state = Settle.State()
        var index = -1
        repeat(8) { index = state.index(0L, settleSegments) }
        assertEquals(0, index, "a paused zero position never expires the gate")
    }

    @Test
    fun `steady trusted playback is never gated`() {
        val state = Settle.State()
        assertEquals(1, state.index(45_000L, settleSegments), "a steady position was held")
        assertEquals(1, state.index(45_250L, settleSegments), "a steady continuation was held")
    }

    @Test
    fun `the state carries the gate and the constructor arms it`() {
        val state = sponsorSkipSources()[SKIP_STATE_CLASS]!!
        assertTrue(state.contains(".field public settleEndMs:J"), "the settle end is gone")
        assertTrue(state.contains(".field public settleTicks:I"), "the settle budget is gone")
        val ctor = state.substringAfter(".method public constructor <init>").substringBefore(".end method")
        assertTrue(
            Regex("""const-wide/16 p1, 1500\s+iput-wide p1, p0, """ + Regex.escape(SKIP_STATE_CLASS) + """->settleEndMs:J""")
                .containsMatchIn(ctor),
            "a fresh state no longer starts gated",
        )
    }

    @Test
    fun `an unavailable position cannot render through the stale fallback`() {
        val state = Settle.State()
        // The player is trusted at 15s, then reports -1 while lastPos is still 15s.
        assertEquals(0, state.index(15_000L, settleSegments), "the initial position is not rendered")
        // Raw -1 inside a re-armed gate must hold even though the fallback would match.
        state.seek(15_000L, settleSegments)
        assertEquals(-1, state.index(-1L, settleSegments, lastPos = 15_000L), "a -1 raw position rendered")
        // A trusted raw position opens the gate; raw -1 then resolves through lastPos.
        assertEquals(0, state.index(16_600L, settleSegments, lastPos = 15_000L), "the resolved position is not rendered")
        assertEquals(0, state.index(-1L, settleSegments, lastPos = 15_000L), "raw -1 hid an idle gate instead of falling back")
    }

    @Test
    fun `only a backward jump past the tolerance arms the gate`() {
        // Truth table of the tick() discontinuity check: raw vs lastPos at 1500ms tolerance.
        fun arms(raw: Long, last: Long) = raw != last && raw + 1500 < last
        assertTrue(arms(0, 40_000), "a resume-zero jump must arm")
        assertTrue(arms(38_000, 40_000), "a scrub past the tolerance must arm")
        assertFalse(arms(40_000, 40_000), "an equal report must not re-arm")
        assertFalse(arms(42_000, 40_000), "a forward report must not arm")
        assertFalse(arms(39_900, 40_000), "a within-tolerance report must not arm")
        assertFalse(arms(0, 0), "a zero/zero report must not arm")
    }

    @Test
    fun `the gate runs before the lastPos fallback`() {
        val engine = sponsorSkipSources()[SKIP_ENGINE_CLASS]!!
        val evaluate = engine.substringAfter(".method private static evaluate").substringBefore(".end method")
        assertTrue(evaluate.indexOf("->settleEndMs:J") < evaluate.indexOf("->lastPosMs:J"), "evaluate gates after the fallback")
        val button = sponsorSkipSources()[SKIP_BUTTON_CLASS]!!
        val indexAt = button.substringAfter(".method public static indexAt").substringBefore(".end method")
        assertTrue(indexAt.indexOf("->settleEndMs:J") < indexAt.indexOf("->lastPosMs:J"), "indexAt gates after the fallback")
    }

    @Test
    fun `every host seek arms the gate at its target`() {
        val engine = sponsorSkipSources()[SKIP_ENGINE_CLASS]!!
        val onSeek = engine.substringAfter(".method public static onSeek").substringBefore(".end method")
        val castAt = onSeek.indexOf(smali("check-cast v4, $SKIP_STATE_CLASS;"))
        assertTrue(castAt > 0, "onSeek no longer walks the states")
        val armAt = onSeek.indexOf("->settleEndMs:J", castAt)
        assertTrue(armAt > castAt, "the seek does not arm the gate")
        assertTrue(onSeek.substring(castAt, armAt).contains("add-long v0, v7, v0"), "the gate is not armed at the target")
    }

    @Test
    fun `evaluate and indexAt hide while the gate holds`() {
        val engine = sponsorSkipSources()[SKIP_ENGINE_CLASS]!!
        val evaluate = engine.substringAfter(".method private static evaluate").substringBefore(".end method")
        val gate = evaluate.indexOf("->settleEndMs:J")
        assertTrue(gate > 0, "evaluate ignores the gate")
        assertTrue(evaluate.substring(gate).substringBefore("->segments:").contains(":hidden"), "an unsettled evaluate does not hide")
        val button = sponsorSkipSources()[SKIP_BUTTON_CLASS]!!
        val indexAt = button.substringAfter(".method public static indexAt").substringBefore(".end method")
        assertTrue(indexAt.indexOf("->settleEndMs:J") > 0, "indexAt ignores the gate")
    }

    @Test
    fun `a backward jump past the tolerance arms the gate`() {
        val tick = sponsorSkipSources()[SKIP_ENGINE_CLASS]!!
            .substringAfter(".method public static tick").substringBefore(".end method")
        val jump = tick.indexOf("add-long v10, v3, v10")
        assertTrue(jump > 0, "tick no longer forms position + tolerance")
        assertTrue(tick.substring(jump).startsWith("add-long v10, v3, v10"), "unexpected jump arithmetic")
        assertTrue(tick.contains("iput-wide v10, v14, " + SKIP_STATE_CLASS + "->settleEndMs:J"), "a backward jump does not arm")
        assertTrue(Regex("""if-gez v\d+, :jumped""").containsMatchIn(tick.substring(jump)), "the arm is not behind a forward/equal skip")
    }
}
