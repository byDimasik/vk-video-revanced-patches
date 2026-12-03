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

    data class State(var attachView: View?, var view: View?)

    class World {
        var lastOwner: State? = null

        fun attach(state: State, view: View) {
            state.attachView = view
            state.view = view
            lastOwner = state
        }

        fun owns(state: State): Boolean {
            val attach = state.attachView ?: return false
            if (!attach.attached) return false
            if (attach !== state.view) return false
            // Same view, but a newer owner attached it first in time → yield.
            val owner = lastOwner ?: return true
            if (owner === state) return true
            if (owner.attachView === attach) return false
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
        world.attach(old, surface)
        assertTrue(world.owns(old))
        world.attach(fresh, surface)
        assertTrue(world.owns(fresh))
        assertFalse(world.owns(old), "the older state still claims the surface")
    }

    @Test
    fun `a stopped owner hands ownership back to the older state`() {
        val world = Ownership.World()
        val old = Ownership.State(null, null)
        val fresh = Ownership.State(null, null)
        world.attach(old, surface)
        world.attach(fresh, surface)
        // stop() nulls attachView; the older state (same attached view) may render again.
        fresh.attachView = null
        assertTrue(world.owns(old))
    }

    @Test
    fun `tick gates rendering on owns, before evaluate`() {
        val engine = sponsorSkipSources()[SKIP_ENGINE_CLASS]!!
        val tick = engine.substringAfter(".method public static tick").substringBefore(".end method")
        assertTrue(tick.contains("->owns("), "tick does not consult ownership")
        val gate = tick.indexOf("->owns(")
        val after = tick.substring(gate)
        assertTrue(Regex("""if-nez v\d+, :\w+""").containsMatchIn(after), "a non-owner does not branch away")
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
}
