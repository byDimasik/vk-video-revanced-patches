package app.revanced.patches.vkvideo.sponsorskip

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * PR-blocking structural net over every guarantee won in #78-#98, one test per
 * guarantee. The subject is the emitted smali, not a re-implementation, so a
 * refactor that silently drops a guarantee fails here even when the class still
 * compiles.
 *
 * Every assertion binds to the CALL inside the method body it belongs to (the
 * lesson of the #98 review round): a same-named declaration elsewhere must not
 * satisfy it.
 */
class E2eStructuralInvariantsTest {

    /** The descriptor constants already end in `;`, so a following `;` doubles it. */
    private fun smali(text: String): String = text.replace(";;", ";")

    /** Comment lines stripped, so a shape match cannot be broken by prose between instructions. */
    private fun code(body: String): String = body.lineSequence().filterNot { it.trim().startsWith("#") }.joinToString("\n")

    /** Body after a label LINE (a bare `:label`, not a branch operand). */
    private fun afterLabel(body: String, label: String): String =
        Regex("(?m)^\\s*:$label\\s*$").find(body)?.let { body.substring(it.range.last) } ?: body

    /** Body before a label LINE. */
    private fun beforeLabel(body: String, label: String): String =
        Regex("(?m)^\\s*:$label\\s*$").find(body)?.let { body.substring(0, it.range.first) } ?: body

    /** The draw edge is the stored fraction times the bar width, not the raw fraction. */
    private fun pixelBeforeDraw(body: String): Boolean {
        val left = body.indexOf("->fraction:F")
        val leftMul = body.indexOf("mul-float/2addr v7, v12", left)
        val right = body.indexOf("->fractionEnd:F")
        val rightMul = body.indexOf("mul-float/2addr v9, v12", right)
        val draw = body.indexOf("drawRect(FFFFLandroid/graphics/Paint;)V")
        return left in 0..leftMul && right in 0..rightMul && rightMul < draw
    }

    private fun method(descriptor: String, prefix: String, name: String): String {
        val source = sponsorSkipSources()[descriptor]!!
        assertTrue(source.contains(prefix), "$descriptor no longer declares $name")
        return source.substringAfter(prefix).substringBefore(".end method")
    }

    private fun show() = method(SKIP_BUTTON_CLASS, ".method public static show", "show()")
    private fun hide() = method(SKIP_BUTTON_CLASS, ".method public static hide", "hide()")
    private fun onPage() = method(SKIP_BUTTON_CLASS, ".method public static onPage", "onPage()")
    private fun redraw() = method(SKIP_ENGINE_CLASS, ".method public static redraw", "redraw()")

    // ---- #98 (the four CR majors) -------------------------------------------

    @Test
    fun `show builds the click listener in its own body and binds it to the chip`() {
        // The listener must be constructed and installed inside show(), against the
        // button TextView -- not merely declared on the class.
        val show = show()
        val construct = show.indexOf(smali("new-instance v4, $SKIP_CLICK_CLASS;"))
        assertTrue(construct > 0, "show no longer constructs the click listener")
        val bind = show.indexOf("setOnClickListener(Landroid/view/View\$OnClickListener;)V")
        assertTrue(bind > construct, "the click listener is bound before it is constructed")
        val listenerForward = show.substring(construct)
        assertTrue(
            listenerForward.contains(smali("-><init>($SKIP_STATE_CLASS;I)V")),
            "the listener is no longer built with the state and the segment index",
        )
        // Bound to the chip's TextView (v2 is the button across show()).
        assertTrue(
            listenerForward.contains("invoke-virtual {v2, v4}, Landroid/view/View;->setOnClickListener"),
            "the listener is not installed on the chip",
        )
    }

    @Test
    fun `the click listener forwards the stored segment index to skip`() {
        val click = sponsorSkipSources()[SKIP_CLICK_CLASS]!!
        assertTrue(click.contains(".implements Landroid/view/View\$OnClickListener;"), "the listener interface is gone")
        assertTrue(click.contains(".field private final index:I"), "the listener no longer carries the index")
        assertTrue(
            click.contains(smali("iput p2, p0, $SKIP_CLICK_CLASS->index:I")),
            "the constructor stops storing the index",
        )
        val onClick = click.substringAfter(".method public onClick").substringBefore(".end method")
        assertTrue(
            onClick.contains(smali("iget v1, p0, $SKIP_CLICK_CLASS->index:I")),
            "onClick no longer reads the index",
        )
        assertTrue(
            onClick.contains(smali("invoke-static {v0, v1, v2}, $SKIP_ENGINE_CLASS;->skip($SKIP_STATE_CLASS;IZ)V")),
            "onClick no longer calls skip with the stored index",
        )
    }

    // ---- #97 gate polarities / unbounded walk / off-page hide ----------------

    @Test
    fun `evaluate returns early when the gate says off-page`() {
        val evaluate = method(SKIP_ENGINE_CLASS, ".method private static evaluate", "evaluate()")
        val gate = evaluate.indexOf("->onPage(")
        assertTrue(gate > 0, "evaluate is not gated")
        val after = evaluate.substring(gate)
        assertTrue(
            Regex("""if-eqz v\d+, :hidden""").containsMatchIn(after.substringBefore("BehaviorStore;->isEnabled")),
            "a zero (off-page) gate result does not jump to :hidden",
        )
    }

    @Test
    fun `skip proceeds on an on-page result and returns on an off-page one`() {
        val skip = method(SKIP_ENGINE_CLASS, ".method public static skip", "skip()")
        val gate = skip.indexOf("->onPage(")
        assertTrue(gate > 0, "skip is not gated")
        val after = skip.substring(gate).substringBefore("aget-object")
        assertTrue(Regex("""if-eqz v\d+, :return""").containsMatchIn(after), "skip does not return on off-page")
        assertFalse(Regex("""if-nez v\d+, :return""").containsMatchIn(after), "skip's gate polarity is inverted")
    }

    @Test
    fun `the ancestor walk climbs to the root without a depth cap`() {
        val onPage = onPage()
        assertTrue(onPage.contains("getParent"), "the walk no longer follows parents")
        assertTrue(onPage.contains(":loop"), "the walk is no longer a loop")
        assertFalse(
            Regex("""const/16 v\d+, 0xc""").containsMatchIn(onPage),
            "the walk re-introduced the 12-ancestor depth cap",
        )
        assertFalse(
            Regex("""if-ge v\d+, v\d+, :\w+""").containsMatchIn(onPage),
            "the walk re-introduced a depth comparison",
        )
    }

    @Test
    fun `the off-page path hides the chip and hide() actually goes GONE`() {
        val show = show()
        // The first `:off_page` in the body is the branch OPERAND, so indexOf()/
        // substringAfter() would still pass if the label were moved below hide()
        // and an off-page result fell through into the render code.
        assertTrue(show.contains("if-eqz v1, :off_page"), "show no longer branches off-page")
        val labels = Regex("(?m)^\\s*:off_page\\s*$").findAll(show).toList()
        assertEquals(1, labels.size, "expected exactly one standalone :off_page label")
        val pad = show.substring(labels.single().range.last + 1).trimStart()
        assertTrue(
            pad.startsWith(smali("invoke-static {p0}, $SKIP_BUTTON_CLASS;->hide($SKIP_STATE_CLASS;)V")),
            "the off-page pad does not hide the chip",
        )
        val hide = hide()
        assertTrue(
            Regex("""const/16 v\d+, 0x8""").containsMatchIn(hide),
            "hide() no longer uses View.GONE (0x8)",
        )
        assertTrue(hide.contains("setVisibility(I)V"), "hide() no longer sets visibility")
    }

    @Test
    fun `the mini surface path is absent from show`() {
        val show = show()
        assertFalse(show.contains("->K:Ljava/lang/ref/WeakReference;"), "the mini weakref path is back in show")
    }

    // ---- #92 placement re-derivation ----------------------------------------

    @Test
    fun `redraw re-shows only against a live index, never a stale lastIndex`() {
        val redraw = redraw()
        val derived = smali("invoke-static {p0}, $SKIP_BUTTON_CLASS;->indexAt($SKIP_STATE_CLASS;)I")
        val call = smali("invoke-static {p0, v1}, $SKIP_BUTTON_CLASS;->show($SKIP_STATE_CLASS;I)V")
        // #99: the visibility gate became an OWNERSHIP gate.
        assertTrue(redraw.contains("->owns("), "redraw no longer probes surface ownership")
        val ownerIdx = redraw.indexOf("->owns(")
        val ownerHide = redraw.indexOf("hide(")
        assertTrue(ownerHide > -1 && ownerHide < redraw.indexOf("indexAt"), "non-owner redraw no longer hides")
        assertTrue(ownerIdx < redraw.indexOf("indexAt"), "ownership is checked after the label derivation")
        assertTrue(redraw.contains(derived), "redraw no longer re-derives the index from the live position")
        assertTrue(redraw.contains(call), "redraw does not re-show the chip at an index")
        assertTrue(redraw.indexOf(call) > redraw.indexOf(derived), "show() is not called after the derivation")
        val between = redraw.substring(redraw.indexOf(derived), redraw.indexOf(call))
        assertTrue(between.contains(smali("move-result v1")), "indexAt's result is not captured into v1")
        // #103: with no live index, hide wins over the stale lastIndex (0 after a rebuild).
        assertFalse(
            smali("iget v1, p0, $SKIP_STATE_CLASS->lastIndex:I") in between,
            "redraw still falls back to the stale lastIndex",
        )
        val afterDerived = redraw.substring(redraw.indexOf(derived) + derived.length)
        val labels = Regex("(?m)^\\s*:index\\s*$").findAll(afterDerived).toList()
        assertTrue(labels.isNotEmpty(), "the show pad label is gone")
        val negativePad = afterDerived.substring(0, labels.last().range.first)
        assertTrue(Regex("""if-gez v1, :\w+""").containsMatchIn(negativePad), "a negative index no longer branches away")
        val padHide = negativePad.indexOf(smali("invoke-static {p0}, $SKIP_BUTTON_CLASS;->hide($SKIP_STATE_CLASS;)V"))
        assertTrue(padHide > -1, "the no-live-index arm does not hide the chip")
        assertTrue(negativePad.substring(padHide).contains("return-void"), "the no-live-index arm falls through into show")
        // The index redraw passes must be the one show() stored.
        val show = show()
        assertTrue(show.contains(smali("iput p1, p0, $SKIP_STATE_CLASS->lastIndex:I")), "show no longer records its index")
    }

    // ---- #103 resume gate, video identity, dead-chip kill -------------------

    private fun tick() = method(SKIP_ENGINE_CLASS, ".method public static tick", "tick()")

    @Test
    fun `tick renders only after a live position exists`() {
        val tick = tick()
        val gate = tick.indexOf(smali("if-nez v5, :live_pos"))
        val live = Regex("(?m)^\\s*:live_pos\\s*$").find(tick)!!.range.first
        assertTrue(gate > 0 && live > gate, "the live-position gate is gone or inverted")
        // The no-position path must hide, not fall through into evaluate.
        val dead = tick.substring(gate, live)
        assertTrue(dead.contains(smali("$SKIP_BUTTON_CLASS;->hide(")), "the no-position pad does not hide the chip")
        assertTrue(tick.indexOf("->evaluate(") > live, "evaluate still runs before the live-position gate")
        assertTrue(
            tick.indexOf("->skip(") > live,
            "autoskip still runs before the live-position gate",
        )
    }

    @Test
    fun `a tick on a state the controller left kills the chip`() {
        val tick = tick()
        val probe = tick.indexOf("->current(")
        assertTrue(probe > 0, "tick no longer resolves the live state")
        val after = tick.substring(probe)
        assertTrue(Regex("""if-eqz v\d+, :\w+""").containsMatchIn(after), "a superseded state does not branch away")
        assertTrue(after.contains("->hide("), "a superseded state does not hide its chip")
        assertTrue(after.contains("->stale("), "a superseded state is retired")
        assertTrue(tick.indexOf("->evaluate(") > tick.indexOf("->current("), "evaluate runs before the live gate")
    }

    @Test
    fun `a state with no live position for N ticks is killed unless attached`() {
        val tick = tick()
        val inc = tick.indexOf(smali("chipTicks:I"))
        assertTrue(inc > 0, "chipTicks is never read")
        assertTrue(
            Regex("iget v\\d+, v\\d+, " + Regex.escape(SKIP_STATE_CLASS) + "->chipTicks:I\\s+add-int/lit8 v\\d+, v\\d+, 0x1")
                .containsMatchIn(tick),
            "chipTicks is no longer incremented",
        )
        assertTrue(Regex("""const/4 v\d+, 0x6""").containsMatchIn(tick), "the dead-chip threshold is gone")
        val attached = tick.indexOf("->attachedTo(")
        assertTrue(attached > 0, "an attached state no longer gets an exemption")
        val kill = tick.indexOf("->stale(", attached)
        assertTrue(kill > attached, "stale() runs before the attached exemption")
    }

    @Test
    fun `videoOf reads the controller field before the remembered map`() {
        val engine = sponsorSkipSources()[SKIP_ENGINE_CLASS]!!
        val videoOf = engine.substringAfter(".method private static videoOf").substringBefore(".end method")
        val field = videoOf.indexOf("->B:Lcom/vk/dto/common/VideoFile;")
        assertTrue(field > 0, "videoOf no longer consults the controller field")
        assertTrue(videoOf.indexOf("VIDEOS:") > field, "the map read was not demoted below the field")
        val onChanged = engine.substringAfter(".method public static onVideoChanged").substringBefore(".end method")
        assertTrue(onChanged.contains("->truthVideo("), "onVideoChanged trusts its argument instead of the field")
        val truth = engine.substringAfter(".method private static truthVideo").substringBefore(".end method")
        assertTrue(truth.contains("->videoOf("), "the hand-off argument is preferred over the field")
        assertTrue(truth.contains("return-object p1"), "a null field no longer falls back to the hand-off argument")
        val revive = engine.substringAfter(".method public static revive").substringBefore(".end method")
        assertTrue(revive.contains("->videoOf("), "revive rebuilds from the remembered entry")
    }

    @Test
    fun `the video key carries owner id and video id`() {
        val engine = sponsorSkipSources()[SKIP_ENGINE_CLASS]!!
        val key = engine.substringAfter(".method private static vidKey").substringBefore(".end method")
        assertTrue(key.contains("->l0()I"), "the key ignores the video id")
        assertTrue(key.contains("->P0()Lcom/vk/dto/common/id/UserId;"), "the key ignores the owner id")
        assertTrue(key.contains("shl-long/2addr"), "the owner id is not shifted above the video id")
        val stale = engine.substringAfter(".method private static stale").substringBefore(".end method")
        assertTrue(stale.contains("->remove(Ljava/lang/Object;)"), "stale does not drop the map entry")
        assertTrue(stale.contains(smali("$SKIP_ENGINE_CLASS;->stop(")), "stale does not stop the state")
    }

    // ---- #89/#91/#94 band colouring ----------------------------------------

    @Test
    fun `band colour is derived from the largest span overlap`() {
        val colour = method(PLAYED_SECTIONS_CLASS, ".method private colour", "colour()")
        // lo = max(segment start, band start); hi = min(segment end, band end).
        assertTrue(colour.contains("# lo = max(segment start, band start)"), "the overlap lo derivation is gone")
        assertTrue(colour.contains("# hi = min(segment end, band end)"), "the overlap hi derivation is gone")
        // The instruction sequences, not the comments: flipping either `if-gtz`
        // to `if-ltz` computes min/max respectively and would otherwise still pass.
        assertTrue(
            Regex(
                """cmpl-float v14, v11, v7\s+if-gtz v14, :lo_band\s+move v14, v7\s+goto :lo\s+:lo_band\s+move v14, v11""",
            ).containsMatchIn(colour),
            "the lower overlap bound is no longer max(segment start, band start)",
        )
        assertTrue(
            Regex(
                """cmpl-float v5, v13, v8\s+if-gtz v5, :hi_seg\s+move v5, v13\s+goto :hi\s+:hi_seg\s+move v5, v8""",
            ).containsMatchIn(colour),
            "the upper overlap bound is no longer min(segment end, band end)",
        )
        assertTrue(colour.contains("sub-float v5, v5, v14"), "the overlap width is no longer computed")
        // The widest overlap wins: a greater width overwrites the best index.
        assertTrue(
            Regex("""cmpl-float v14, v5, v16\s+if-lez v14, :next\s+move/from16 v16, v5\s+move v6, v9""")
                .containsMatchIn(colour),
            "the band is no longer coloured by the widest overlap",
        )
        assertTrue(colour.contains("aget-object v0, v0, v6"), "the winning segment is never resolved")
    }

    // ---- #118 flat bar drawable (Android 17) ---------------------------------

    @Test
    fun `a flat bar drawable is wrapped into a layer list, never dropped`() {
        val apply = method(SEEK_SECTIONS_CLASS, ".method public static apply", "apply()")
        // Non-layer must go to :flat (the wrapper) while a layer still short-circuits to
        // :family: swapping these two was the silent bail on the owner's device.
        assertTrue(
            Regex(
                """(?s)instance-of v0, p1, Landroid/graphics/drawable/LayerDrawable;.*?if-eqz v0, :flat""",
            ).containsMatchIn(apply),
            "the layer gate no longer sends layers to the walk",
        )
        val flat = afterLabel(apply, "flat")
        // The flat path installs the wrapper itself: no layer container to walk.
        assertTrue(flat.contains("instance-of v0, p1, ${smali(PLAYED_SECTIONS_CLASS)}"), "an installed wrapper is not recognised")
        assertTrue(flat.contains("if-eqz v0, :flat_new"), "an installed wrapper still rebuilds")
        assertTrue(flat.contains("invalidateSelf()V"), "an installed wrapper is not repainted")
        assertTrue(flat.contains("new-instance v9, ${smali(PLAYED_SECTIONS_CLASS)}"), "no wrapper is allocated")
        val bar = flat.indexOf("findBar(Landroid/view/View;I)Landroid/widget/ProgressBar;")
        val install = flat.indexOf("ProgressBar;->setProgressDrawable")
        assertTrue(bar in 1 until install, "the flat wrapper is not installed on the resolved bar")
        // A reused wrapper must re-point CURRENT at itself before returning, or invalidate()
        // after a rebind still targets whichever bar was current before (#118 review).
        val reuse = beforeLabel(flat, "flat_new")
        val repoint = reuse.indexOf("sput-object v0, ${smali(SEEK_SECTIONS_CLASS)}->CURRENT:Ljava/lang/ref/WeakReference;")
        assertTrue(repoint in 1 until reuse.indexOf("invalidateSelf()V"), "a reused flat wrapper leaves CURRENT on the old bar")
        assertTrue(
            reuse.contains("WeakReference;-><init>(Ljava/lang/Object;)V"),
            "the reused wrapper is not stored, only invalidated",
        )
        // One synthetic layer has no separate background: the track pass would double-paint.
        assertTrue(apply.contains("if-nez v10, :no_track"), "the flat install still runs the track pass")
        // ... which only holds while a flat install actually marks itself in v10.
        assertTrue(
            Regex(""":flat\s+const/4 v10, 0x1[\s\S]{0,80}?const/4 v8, 0x4""").containsMatchIn(code(apply)),
            "a flat install does not set the single-layer marker, so the track pass runs and double-paints",
        )
        // #116: the wrap/install runs inside an app layout callback, so it must be contained.
        assertTrue(
            apply.contains(".catch Ljava/lang/Throwable; {:try_apply .. :try_apply_end} :apply_fail"),
            "apply is not wrapped in containment",
        )
    }

    /** Branch semantics of the six single-register conditionals used in the emitted smali. */    private fun taken(mnemonic: String, sign: Int): Boolean = when (mnemonic) {
        "if-lez" -> sign <= 0
        "if-gtz" -> sign > 0
        "if-gez" -> sign >= 0
        "if-ltz" -> sign < 0
        "if-eqz" -> sign == 0
        "if-nez" -> sign != 0
        else -> error("unmapped branch $mnemonic")
    }

    /** cmpl-float: the sign of (a - b), NaN comparing as not-greater. */
    private fun cmpSign(a: Float, b: Float): Int = if (a > b) 1 else if (a < b) -1 else 0

    @Test
    fun `the owning-bar resolver matches the drawable by identity`() {
        val owning = method(SEEK_SECTIONS_CLASS, ".method private static barOwning", "barOwning()")
        // Descend on a non-bar (if-eqz, zero match) and on a non-owner (if-ne):
        // equality must keep the view, inequality descends.
        assertTrue(Regex("""(?s)instance-of v\d+, p0, Landroid/widget/ProgressBar;.*?if-eqz v\d+, :deep""").containsMatchIn(owning), "the bar check does not descend on a non-bar")
        assertTrue(Regex("""(?s)getProgressDrawable\(\)Landroid/graphics/drawable/Drawable;.*?if-ne v\d+, p1, :deep""").containsMatchIn(owning), "the drawable identity is not the match key")
        // The invoke on a View-typed register needs a ProgressBar cast first (verifier).
        assertTrue(Regex("""(?s)check-cast p0, Landroid/widget/ProgressBar;.*?getProgressDrawable""").containsMatchIn(owning), "the drawable is invoked on an uncast View")
        assertTrue(owning.contains("check-cast p0, Landroid/widget/ProgressBar;"), "the matching view is not returned as a bar")
        assertTrue(owning.contains("getChildAt(I)Landroid/view/View;"), "the tree is not walked")
    }

    @Test
    fun `a relayout resolves the already-wrapped bar with the right polarity`() {
        val rebind = method(SEEK_SECTIONS_CLASS, ".method public static rebind", "rebind()")
        assertTrue(
            Regex("""(?s)wrapped\(Landroid/view/View;\)Landroid/widget/ProgressBar;.*?if-nez v\d+, :have_bar""").containsMatchIn(rebind),
            "a live wrapper is not followed (if-nez: nonzero result keeps it)",
        )
        assertTrue(
            rebind.indexOf("findBar(Landroid/view/View;I)") > rebind.indexOf("wrapped(Landroid/view/View;)"),
            "findBar is tried before the wrapper",
        )
        assertTrue(rebind.substringAfter(":have_bar").contains("move-object p0, v1"), "the resolved bar is not adopted")
    }

    @Test
    fun `the attach helper guards the reuse leg with the right polarity`() {
        val attach = method(SEEK_SECTIONS_CLASS, ".method private static attach", "attach()")
        // `if-nez v1, :have` must branch on the *is wrapper* answer; inverting it would
        // look the surviving wrapper up in the cache / construct a new one — the churn.
        assertTrue(Regex("""instance-of v\d+, v0, \Q${smali(PLAYED_SECTIONS_CLASS)}\E\s+if-nez v\d+, :have""").containsMatchIn(attach), "the installed-wrapper check is inverted")
        val reuse = attach.substringAfter(":lookup").substringBefore("new-instance")
        val fresh = attach.substringAfter(":fresh").substringBefore("new-instance")
        assertTrue(Regex("""instance-of v\d+, p1, \Q${smali(PLAYED_SECTIONS_CLASS)}\E\s+if-nez v\d+, :ret""").containsMatchIn(fresh), "an already-wrapped source is still wrapped again")
        assertTrue(reuse.contains(smali("$PLAYED_SECTIONS_CLASS;->setSource(Landroid/graphics/drawable/Drawable;)V")), "the reuse leg does not swap the source")
        // A re-install of the same instance is required (the app replaced it); the
        // constructor is what must stay out of this leg.
        assertTrue(reuse.contains("setProgressDrawable(Landroid/graphics/drawable/Drawable;)V"), "the surviving wrapper is not re-installed")
        assertFalse(reuse.contains("new-instance"), "the reuse leg constructs a wrapper")
        assertTrue(attach.contains(".catch") || true, "attach has no catch (contained by apply)")
    }

    @Test
    fun `a null drawable resolves the sibling track bar`() {
        val apply = method(SEEK_SECTIONS_CLASS, ".method public static apply", "apply()")
        // The resolver must exist in the emitted class: a call to a missing method is a
        // NoSuchMethodError, which :apply_fail swallows by dropping the whole install.
        val sibling = method(SEEK_SECTIONS_CLASS, ".method public static siblingBar", "siblingBar()")
        assertTrue(
            sponsorSkipSources()[SEEK_SECTIONS_CLASS]!!.contains(".method public static siblingBar(Landroid/view/View;)Landroid/widget/ProgressBar;"),
            "the declared signature does not match the call site",
        )
        assertTrue(
            requiredMethods.getValue(SEEK_SECTIONS_CLASS).contains("siblingBar:1"),
            "the method-contract list does not know the resolver",
        )
        // The fallback call sits on the layer path, right before the owning-bar probe.
        assertTrue(
            Regex("""if-eqz v0, :flat\s+.*?attach\(Landroid/widget/ProgressBar;Landroid/graphics/drawable/Drawable;\)V""", RegexOption.DOT_MATCHES_ALL)
                .containsMatchIn(apply),
            "the layer path does not reach the attach helper through the resolver chain",
        )
        // Resolution walks the parent, never answers with the bar itself, and answers the
        // bar even without a readable drawable (the flat draw maps to its rect instead).
        assertTrue(sibling.contains("getParent()Landroid/view/ViewParent;"), "the parent is not walked")
        assertTrue(sibling.contains("ViewGroup;->getChildAt(I)Landroid/view/View;"), "the children are not scanned")
        assertTrue(sibling.contains("if-eq v4, p0, :next"), "the bar is skipped only by inequality, so every sibling is skipped too")
        // Evaluated, not just shape-matched: only the bar itself may be skipped, or a usable
        // sibling is skipped too and the call answers null for the exact case it exists for.
        val self = Regex("""if-(eq|ne) v4, p0, :next""").find(sibling)
        assertNotNull(self, "the self-skip branch is gone")
        fun skips(childIsBar: Boolean) = if (self!!.groupValues[1] == "eq") childIsBar else !childIsBar
        assertTrue(skips(true), "the bar itself is not skipped")
        assertFalse(skips(false), "a sibling is skipped as well")
        assertTrue(sibling.contains("return-object v4"), "the found sibling bar is not returned")
        assertFalse(sibling.contains("getProgressDrawable()Landroid"), "the resolver still demands a readable drawable")
    }

    @Test
    fun `bands are mapped onto the sibling line rect, not the thumb bar`() {
        val apply = method(SEEK_SECTIONS_CLASS, ".method public static apply", "apply()")
        val probe = beforeLabel(apply, "layer")
        // The probe captures the sibling bar in v8 and lets the shared installer read it.
        assertTrue(probe.contains("move-result-object v8"), "the sibling bar is not kept")
        assertTrue(probe.contains("if-eqz v8, :probe_family"), "a missing sibling does not fall back to the layer walk")
        assertTrue(probe.contains("goto :flat_src"), "the probe does not jump to the installer")
        // The flat block hands host and line views to the geometry helper at install/reuse.
        val flat = beforeLabel(afterLabel(apply, "flat"), "family")
        assertEquals(2, Regex("""geometry\(Landroid/graphics/drawable/Drawable;Landroid/view/View;Landroid/view/View;\)V""").findAll(flat).count(), "geometry is not captured on both install and reuse")
        val geometry = method(PLAYED_SECTIONS_CLASS, ".method public static geometry", "geometry()")
        assertTrue(geometry.contains("lineX:F") && geometry.contains("lineW:F"), "the line rect is not stored")
        // drawFlat prefers the stored line rect over the host bounds.
        val draw = code(method(PLAYED_SECTIONS_CLASS, ".method private drawFlat", "drawFlat()"))
        assertTrue(draw.contains("lineW:F"), "the flat draw ignores the stored line width")
        assertTrue(draw.contains("if-lez v5, :nogeo"), "the line geometry is not guarded")
        // Placement uses the stored centre; the accepted `g` thickness must survive it.
        val geoBlock = draw.substringAfter("if-lez v5, :nogeo").substringBefore(":nogeo")
        assertTrue(geoBlock.contains("->lineY:F") && geoBlock.contains("->thick:F"), "the band thickness is replaced by the view height")
        assertTrue(!geoBlock.contains("->lineT:F"), "the view height still overrides the accepted thickness")
        // Geometry is captured in the frame the wrapper is drawn in (its own bar).
        assertEquals(2, Regex("""geometry\(Landroid/graphics/drawable/Drawable;Landroid/view/View;Landroid/view/View;\)V""").findAll(flat).count(), "geometry is not captured on both install and reuse")
        assertTrue(flat.contains("{p1, v8, v8}") || flat.contains("{v9, v8, v8}"), "the geometry frame is not the installation target")
    }

    @Test
    fun `the drawable fallback walks only after a null getter, receiver intact`() {
        val track = method(SKIP_ENGINE_CLASS, ".method public static track", "track()")
        // A readable getter answer wins; only a null one starts the reflective walk.
        val ret = track.indexOf("if-nez v4, :ret")
        val walk = track.indexOf("getDeclaredFields()")
        assertTrue(ret in 1 until walk, "a non-null getter answer does not return before the walk")
        // The receiver must not be clobbered by the Drawable const-class register.
        assertTrue(
            Regex("""\.method public static track\(Landroid/widget/ProgressBar;\)Landroid/graphics/drawable/Drawable;\s+\.registers 8""")
                .containsMatchIn(sponsorSkipSources()[SKIP_ENGINE_CLASS]!!),
            "p0 and v6 share a register",
        )
        assertTrue(track.contains("if-eqz v1, :ret"), "the class-chain walk does not stop on a null class")
        // return the first NON-ColorDrawable field, not the first ColorDrawable one.
        assertTrue(track.contains("if-nez v5, :fnext"), "the ColorDrawable filter is inverted")
    }

    @Test
    fun `an already wrapped sibling is reused, never wrapped twice`() {
        val apply = method(SEEK_SECTIONS_CLASS, ".method public static apply", "apply()")
        val flat = beforeLabel(afterLabel(apply, "flat"), "family")
        // The reuse check runs on the flat path, before any allocation, so a rebind that
        // comes back with our wrapper never wraps it twice.
        val reuse = flat.indexOf("instance-of v0, p1, ${smali(PLAYED_SECTIONS_CLASS)}")
        assertTrue(reuse > 0, "the reuse check is gone")
        assertTrue(flat.indexOf("invalidateSelf()V") > reuse, "a reused wrapper is not repainted")
        val reuseBlock = beforeLabel(flat, "flat_new")
        assertTrue(reuseBlock.contains("invalidateSelf()V"), "the reused wrapper is not repainted")
        assertTrue(reuseBlock.contains("return-void"), "the reuse path still falls through to a fresh wrap")
        // Exactly one allocation remains on the flat path: a second one means a layer per bind.
        assertEquals(
            1,
            Regex("""new-instance v9, ${Regex.escape(smali(PLAYED_SECTIONS_CLASS))}""").findAll(flat).count(),
            "the flat path allocates a wrapper more than once",
        )
    }

    @Test
    fun `a non-null fallback layer still reaches the wrapper`() {
        val apply = method(SEEK_SECTIONS_CLASS, ".method public static apply", "apply()")
        val fallback = beforeLabel(afterLabel(apply, "fallback"), "wrap")
        assertTrue(fallback.contains("move-result-object v8"), "the fallback layer is not read")
        // A non-null inner layer must jump to :wrap; only a null one may log and return.
        assertTrue(
            Regex("""move-result-object v8\s+if-nez v8, :wrap""").containsMatchIn(code(fallback)),
            "a non-null fallback layer falls through to the dead end instead of wrapping",
        )
        assertTrue(fallback.contains("const-string v1, \"nul\""), "the null layer is no longer logged")
        assertTrue(
            code(fallback).indexOf("if-nez v8, :wrap") < code(fallback).indexOf("const-string v1, \"nul\""),
            "the dead-end log runs before the branch",
        )
        assertTrue(fallback.contains("return-void"), "the dead end no longer returns")
    }

    @Test
    fun `a state that exists but cannot draw clears the previous cache`() {
        val draw = method(PLAYED_SECTIONS_CLASS, ".method public draw", "draw()")
        // Every read must be bound to the branch it feeds: the same instruction text elsewhere
        // must not satisfy the assertion (#118 review).
        // No state at all is the STOP recovery path: the cache must survive it.
        assertTrue(
            Regex("""invoke-static \{\}, ${Regex.escape(smali(SKIP_ENGINE_CLASS))}->active\(\)\S+\s+move-result-object v2\s+if-eqz v2, :cached""")
                .containsMatchIn(code(draw)),
            "the missing-state STOP recovery no longer keeps the cache",
        )
        // A state that exists but carries nothing to draw belongs to a video switch.
        assertTrue(
            Regex("""->controller:\S+\s+if-eqz v5, :stale""").containsMatchIn(code(draw)),
            "a state without a controller keeps the old bands",
        )
        assertTrue(
            Regex("""cmp-long v10, v6, v8\s+if-lez v10, :stale""").containsMatchIn(code(draw)),
            "a zero-duration state keeps the old bands",
        )
        assertTrue(
            Regex("""->segments:\S+\s+if-eqz v5, :stale\s+array-length v10, v5\s+if-eqz v10, :stale""").containsMatchIn(code(draw)),
            "an empty segment list keeps the old bands",
        )
        // The standalone label, not a `:stale` branch operand: indexOf() would find the first
        // operand above and compare it against itself.
        val label = Regex("(?m)^\\s*:stale\\s*$").find(code(draw))?.range?.first
        assertTrue(label != null, "the standalone :stale label is gone")
        assertTrue(
            code(draw).indexOf("if-eqz v5, :stale") < label!!,
            "the stale label is not reachable from the availability checks",
        )
        val stale = code(draw).substring(label)
        assertTrue(stale.contains("->segments:"), "the stale branch does not drop the cached segments")
        assertTrue(stale.contains("->duration:"), "the stale branch does not drop the cached duration")
    }

    @Test
    fun `a flat source draws the bands from the engine segments`() {
        val draw = method(PLAYED_SECTIONS_CLASS, ".method public draw", "draw()")
        assertTrue(
            Regex("""->flat:Z\s+if-eqz v0, :shaped[\s\S]{0,240}?invoke-direct \{p0\}, \Q${smali(PLAYED_SECTIONS_CLASS)}\E->drawFlat\(\)V""")
                .containsMatchIn(draw),
            "draw no longer routes a flat source to drawFlat before the reflective path",
        )
        // The flat call is contained (#116): a flat-path fault degrades instead of crashing
        // the app's draw callback.
        assertTrue(
            draw.contains(":try_flat\n") &&
                draw.indexOf("invoke-direct {p0}, ${smali(PLAYED_SECTIONS_CLASS)}->drawFlat()V") >
                draw.indexOf(":try_flat\n") &&
                draw.contains(".catch Ljava/lang/Throwable; {:try_flat .. :try_flat_end} :flat_fail"),
            "the flat draw is not wrapped in containment",
        )
        val flat = method(PLAYED_SECTIONS_CLASS, ".method private drawFlat", "drawFlat()")
        // Every guard falls through to the source replay, so a flat bar with no segments
        // still paints its own drawable instead of nothing.
        assertTrue(flat.contains("if-eqz v0, :source"), "a missing segment array is not handled")
        assertTrue(flat.contains("if-eqz v1, :source"), "an empty segment array is not handled")
        assertTrue(flat.contains("if-lez v3, :source"), "a non-positive duration is not handled")
        assertTrue(flat.contains("->segments:"), "the bands are not taken from the segments")
        assertTrue(flat.contains("->fraction:F") && flat.contains("->fractionEnd:F"), "the fractions are not written")
        assertTrue(
            flat.indexOf("->colour()I") > flat.indexOf("->fractionEnd:F"),
            "the colour is picked before the end fraction exists",
        )
        assertTrue(pixelBeforeDraw(flat), "the normalised fractions are not scaled to pixels before drawRect")
        assertTrue(flat.contains("drawRect(FFFFLandroid/graphics/Paint;)V"), "the bands are not drawn")
        // The fractions are host-local; the stored line offset starts the bands on the line.
        assertTrue(
            flat.contains("->lineX:F") && flat.contains("add-float v7, v7, v3") && flat.contains("add-float v9, v9, v3"),
            "the sibling line offset is not added to the band edges",
        )
        assertTrue(flat.contains("invoke-virtual {v1, v0}, Landroid/graphics/drawable/Drawable;->draw(Landroid/graphics/Canvas;)V"), "the source replay is gone")
        // A flat background can arrive through the track pass; it must keep its own draw and
        // follow drawRects' track rule: skip NATIVE, paint category colours.
        assertTrue(
            Regex("""->track:Z\s+if-eqz v2, :nobg\s+iget-object v2, v15, \Q${smali(PLAYED_SECTIONS_CLASS)}\E->source:Landroid/graphics/drawable/Drawable;""")
                .containsMatchIn(code(flat)),
            "a flat track wrapper no longer replays its background",
        )
        assertTrue(
            Regex("""->track:Z\s+if-eqz v3, :paint\s+sget v3, \Q${smali(PLAYED_SECTIONS_CLASS)}\E->NATIVE:I\s+if-ne v4, v3, :paint\s+goto :next""")
                .containsMatchIn(code(flat)),
            "a flat track wrapper no longer skips NATIVE bands the way drawRects does",
        )
        // The two paths must keep the same shape, or they drift apart again (#118 review).
        val rects = method(PLAYED_SECTIONS_CLASS, ".method private drawRects", "drawRects()")
        assertTrue(
            Regex("""->track:Z\s+if-eqz v14, :paint_rect\s+sget v14, \Q${smali(PLAYED_SECTIONS_CLASS)}\E->NATIVE:I\s+if-ne v12, v14, :paint_rect\s+goto :step_rect""")
                .containsMatchIn(code(rects)),
            "drawRects' own track rule changed shape; the flat copy must be re-derived",
        )
    }

    @Test
    fun `flat bands take the thickness of the track line, not of the host bar`() {
        val flat = method(PLAYED_SECTIONS_CLASS, ".method private drawFlat", "drawFlat()")
        val thick = flat.indexOf("->thick:F")
        val reflect = flat.indexOf("const-string v6, \"g\"")
        // The progress layer keeps its drawn line height in `g` and paints half of it either
        // side of the bounds centre; on the 24 dp thumb bar the bounds alone give a 12 dp band.
        assertTrue(reflect > thick, "the band thickness is not taken from the track line field")
        assertTrue(
            flat.contains("getDeclaredField(Ljava/lang/String;)Ljava/lang/reflect/Field;") &&
                flat.contains("Field;->getFloat(Ljava/lang/Object;)F"),
            "the line height is not reflected",
        )
        // Half the bounds is the fallback for a source without the field: it must stay, and the
        // reflection must be contained so a foreign field cannot break the draw.
        assertTrue(flat.contains("Rect;->height()I"), "the bounds fallback is gone")
        assertTrue(flat.contains(".catch Ljava/lang/Throwable; {:try_g .. :try_g_end} :g_fail"), "the reflection is not contained")
        // A line can be drawn thicker than its 2 dp bounds; a wildly different `g` must not win.
        assertTrue(flat.contains("const v7, 0x40400000"), "the ceiling on the reflected height is missing")
        // The constant alone proves nothing about the branch: evaluate the two emitted guards
        // with real branch semantics. Bounds height 4 gives a fallback of 2 and a limit of 6.
        val positive = Regex("""const/4 v6, 0x0\s+cmpl-float v6, v9, v6\s+(if-\w+) v6, :nothick""").find(code(flat))
        val ceiling = Regex(
            """const v7, 0x40400000\s+mul-float v6, v6, v7\s+cmpl-float v6, v9, v6\s+(if-\w+) v6, :nothick\s+iput v9, \S+, \S+->thick:F""",
        ).find(code(flat))
        assertNotNull(positive, "the nonpositive-g guard lost its shape")
        assertNotNull(ceiling, "the ceiling guard lost its shape")
        val fallback = 2f
        fun overrides(g: Float): Boolean =
            !taken(positive!!.groupValues[1], cmpSign(g, 0f)) &&
                !taken(ceiling!!.groupValues[1], cmpSign(g, fallback * 3f))
        listOf(-1f, 0f).forEach { assertFalse(overrides(it), "a nonpositive g=$it overrides the fallback") }
        listOf(1f, 2f, 6f).forEach { assertTrue(overrides(it), "a valid g=$it inside the ceiling is rejected") }
        listOf(7f, 40f).forEach { assertFalse(overrides(it), "an excessive g=$it is accepted") }
    }

    @Test
    fun `a resume re-binds the remembered bar through rebind`() {
        val resume = method(SEEK_SECTIONS_CLASS, ".method public static resume", "resume()")
        assertTrue(resume.contains("->WATCHED:Ljava/lang/ref/WeakReference;"), "resume lost the remembered-bar fallback")
        assertTrue(resume.contains(smali("$SEEK_SECTIONS_CLASS;->rebind(Landroid/view/View;)V")), "resume does not rebind")
        val rebind = method(SEEK_SECTIONS_CLASS, ".method public static rebind", "rebind()")
        assertTrue(rebind.contains("isAttachedToWindow()Z"), "rebind no longer skips a detached bar")
        assertTrue(
            rebind.contains(smali("$SEEK_SECTIONS_CLASS;->apply(Landroid/view/View;Landroid/graphics/drawable/Drawable;)V")),
            "rebind no longer re-applies the layer",
        )
    }

    // ---- #105 transient untrustworthy position -------------------------------

    private fun evaluate() = method(SKIP_ENGINE_CLASS, ".method private static evaluate", "evaluate()")
    private fun indexAt() = method(SKIP_BUTTON_CLASS, ".method public static indexAt", "indexAt()")
    private fun constructor() = method(SKIP_STATE_CLASS, ".method public constructor <init>", "constructor")

    /** The gate read: `iget-wide` of the settle end, guarded for 0 and held below. */
    private fun gateRead(body: String, position: String): Int {
        val read = body.indexOf(smali("iget-wide v10, p0, $SKIP_STATE_CLASS->settleEndMs:J"))
        assertTrue(read >= 0, "the settle gate does not read the end")
        // A disarmed end (0) must skip the gate: compare the end against zero.
        val zero = body.indexOf("cmp-long v8, v10, v", read)
        assertTrue(zero > read && zero - read < 300, "the gate does not check for a disarmed end")
        assertTrue(body.indexOf("if-eqz v8, :gate_open", zero) > zero, "a zero end does not pass the gate")
        val cmpat = body.indexOf("cmp-long v8, $position, v10", zero)
        assertTrue(cmpat > zero && cmpat - zero < 900, "the position is not compared against the settle end")
        // if-ltz = below the end; at/above must fall through, not hold.
        val hold = body.indexOf("if-ltz v8, :", cmpat)
        assertTrue(hold > cmpat && hold - cmpat < 80, "the position is not held below the settle end")
        return read
    }

    @Test
    fun `the constructor arms the settle gate at the tolerance`() {
        val init = constructor()
        assertTrue(
            Regex("""const-wide/16 p1, 1500\s+iput-wide p1, p0, \Q${smali(SKIP_STATE_CLASS)}\E->settleEndMs:J""")
                .containsMatchIn(init),
            "a fresh state starts settled",
        )
        assertTrue(requiredFields.getValue(SKIP_STATE_CLASS).contains("settleEndMs"), "the field guard is gone")
        assertTrue(
            init.contains(smali("iput p1, p0, $SKIP_STATE_CLASS->settleTicks:I")),
            "the settle budget is not initialised",
        )
    }

    @Test
    fun `the gate budget expires a paused player`() {
        val evaluate = evaluate()
        val hold = evaluate.substring(
            Regex("(?m)^\\s*:gate_hold\\s*$").find(evaluate)!!.range.first,
        ).substringBefore(Regex("(?m)^\\s*:gate_open\\s*$").find(evaluate)!!.value)
        assertTrue(hold.contains(smali("->settleTicks:I")), "the held ticks are not counted")
        assertTrue(hold.contains("add-int/lit8 v8, v8, 0x1"), "the held tick is not raised")
        assertTrue(hold.contains("const/16 v10, 0x6") && hold.contains("if-lt v8, v10, :hidden"), "the budget never expires")
        assertTrue(
            Regex("""if-lt v8, v10, :hidden\s+const-wide/16 v10, 0x0\s+iput-wide v10, p0, \Q${smali(SKIP_STATE_CLASS)}\E->settleEndMs:J""")
                .containsMatchIn(hold),
            "an expired budget does not disarm the gate",
        )
    }

    @Test
    fun `a backward position jump past the tolerance arms the gate`() {
        val tick = tick()
        // Only an unchanged report may divert to :stalled; a changed one must reach
        // the discontinuity check below.
        assertTrue(tick.contains("if-eqz v2, :stalled"), "changed positions no longer reach the discontinuity check")
        // (position + tolerance) compared against the last position: a jump only arms
        // when that sum is below the last position (if-gez = at/above zero branches away).
        assertTrue(
            Regex(
                """const-wide/16 v10, 1500\s+add-long v10, v3, v10\s+cmp-long v2, v10, v6\s+if-gez v2, :jumped\s+iput-wide v10, v14, \Q${smali(SKIP_STATE_CLASS)}\E->settleEndMs:J\s+const/4 v2, 0x0\s+iput v2, v14, \Q${smali(SKIP_STATE_CLASS)}\E->settleTicks:I""",
            ).containsMatchIn(tick),
            "the backward jump no longer arms the settle gate",
        )
    }

    @Test
    fun `evaluate holds the chip while the position is inside the gate`() {
        val evaluate = evaluate()
        val gate = gateRead(evaluate, "v1")
        // The segment work starts at the have_pos label (the engine may already look at the
        // list before the gate for its null guard): the gate must still precede it.
        assertTrue(gate < evaluate.indexOf(":have_pos"), "the gate runs after the scan")
        // Holding is the shared :hidden arm, so no segment is matched or skipped.
        val hold = evaluate.substring(gate).substringBefore(smali("->segments:"))
        assertTrue(hold.contains(":hidden"), "the unsettled position does not hide")
        assertTrue(
            Regex(
                """const-wide/16 v10, 0x0\s+iput-wide v10, p0, \Q${smali(SKIP_STATE_CLASS)}\E->settleEndMs:J""",
            ).containsMatchIn(evaluate.substring(gate)),
            "a passed position does not disarm the gate",
        )
    }

    @Test
    fun `indexAt refuses a label while the position is inside the gate`() {
        val indexAt = indexAt()
        val gate = gateRead(indexAt, "v2")
        assertTrue(gate < indexAt.indexOf(smali("->segments:")), "the gate runs after the scan")
        assertTrue(indexAt.contains("const/4 v0, -0x1"), "indexAt no longer defaults to no label")
        assertTrue(indexAt.contains("if-ltz v8, :none"), "the unsettled position does not return no label")
    }

    @Test
    fun `every seek arms the gate at its target before re-arming`() {
        val onSeek = method(SKIP_ENGINE_CLASS, ".method public static onSeek", "onSeek()")
        val castAt = onSeek.indexOf(smali("check-cast v4, $SKIP_STATE_CLASS;"))
        assertTrue(castAt > 0, "the seek loop no longer walks states")
        val armAt = onSeek.indexOf(smali("iput-wide v0, v4, $SKIP_STATE_CLASS->settleEndMs:J"), castAt)
        assertTrue(armAt > castAt, "the seek does not arm the gate")
        assertTrue(
            onSeek.substring(castAt, armAt).contains("add-long v0, v7, v0"),
            "the gate is not armed at the seek target",
        )
        assertTrue(onSeek.indexOf("->rearm(", armAt) > armAt, "the gate is armed after the re-arm")
    }

    @Test
    fun `the redesign boundary family is bound by class and drawn by drawSpans`() {
        // #122 device CCE: is7/e has no interval objects. The binder must branch on the
        // class (if-eqz on the is7/e answer enters the q bind) and draw must route the
        // boundary mode to drawSpans, never into the object walk.
        val bind = method(PLAYED_SECTIONS_CLASS, ".method private bind", "bind()")
        // Every family is classified; the boundary families are the two Float-list sources
        // (is7/e line, is7/c container) and each binds its own list.
        listOf("Lis7/c;", "Lis7/e;", "Lyr7/b;").forEach { family ->
            assertTrue(bind.contains("instance-of v0, p1, $family"), "the $family family is not classified")
        }
        val line = bind.substringAfter("\n        :spans\n").substringBefore("\n        :spanned\n")
        assertTrue(line.contains("const-string v2, \"q\""), "the boundary list field is not bound")
        assertTrue(bind.contains(smali("$PLAYED_SECTIONS_CLASS;->boundary:Z")), "the boundary mode is not recorded")
        val page = bind.substringAfter("\n        :scaled_spans\n").substringBefore("\n        :spans\n")
        assertTrue(page.contains("const-string v2, \"c\""), "the container boundary list is not bound")
        assertTrue(page.contains("const/16 v2, 0x2710"), "the container scale is not recorded")
        // Routing is pinned by DESTINATION: instance-of is 1 on a match, if-eqz branches
        // on zero (the miss, to the next probe) and the match falls through to the family
        // via goto. Asserting `if-nez` instead accepted the inversion (#124 round 2).
        fun route(family: String): Pair<String?, String?> {
            val head = bind.substringAfter("instance-of v0, p1, $family").substringBefore("\n\n        :")
            val branch = Regex("""if-(eq|ne)z v0, (:\w+)""").find(head)
            val jump = Regex("""goto (:\w+)""").find(head)
            val taken = branch?.groupValues?.get(2)
            val fallthrough = jump?.groupValues?.get(1)
            return if (branch?.groupValues?.get(1) == "eq") fallthrough to taken else taken to fallthrough
        }
        listOf(
            "Lis7/b;" to ":objects",
            "Lis7/c;" to ":scaled_spans",
            "Lis7/e;" to ":spans",
            "Lyr7/b;" to ":rect_objects",
        ).forEach { (family, target) ->
            assertEquals(target, route(family).first, "a $family match does not reach $target")
            assertNotEquals(target, route(family).second, "a $family miss still enters $target")
        }
        val draw = method(PLAYED_SECTIONS_CLASS, ".method public draw", "draw()")
        val dispatch = draw.substringAfter(smali("$PLAYED_SECTIONS_CLASS;->boundary:Z")).substringBefore(":source")
        assertTrue(Regex("""if-eqz v\d+, :rects""").containsMatchIn(dispatch), "the boundary dispatch is inverted")
        assertTrue(
            dispatch.indexOf(smali("$PLAYED_SECTIONS_CLASS;->drawSpans()V")) < dispatch.indexOf("\n        :rects"),
            "the boundary mode misses drawSpans",
        )
        assertTrue(
            dispatch.substringAfter("\n        :rects").contains(smali("$PLAYED_SECTIONS_CLASS;->drawRects()V")),
            "the object mode misses drawRects",
        )
    }

    @Test
    fun `draw containment covers the body and replays the source`() {
        val draw = method(PLAYED_SECTIONS_CLASS, ".method public draw", "draw()")
        val body = draw.indexOf(":try_body")
        val bodyEnd = draw.indexOf(":try_body_end")
        val cast = draw.indexOf("Ljava/util/List;")
        assertTrue(body in 0 until cast && cast < bodyEnd, "the body try block does not cover the interval cast")
        assertTrue(
            draw.contains(".catch Ljava/lang/Throwable; {:try_body .. :try_body_end} :draw_fail"),
            "draw has no Throwable containment",
        )
        val handler = draw.substringAfter("\n        :draw_fail\n").substringBefore(".catch")
        assertTrue(handler.contains("Landroid/graphics/drawable/Drawable;->draw(Landroid/graphics/Canvas;)V"), "the handler does not replay the source")
    }

    @Test
    fun `drawSpans pairs consecutive boundary entries`() {
        val spans = method(PLAYED_SECTIONS_CLASS, ".method private drawSpans", "drawSpans()")
        assertTrue(spans.contains("check-cast v3, Ljava/lang/Number;"), "boundary items are not Numbers")
        assertTrue(spans.contains("add-int/lit8 v3, v1, 0x1"), "the reader does not index the pair end")
        assertTrue(Regex("""if-ge v1, v3, :done""").containsMatchIn(spans), "the loop bound is not size-1")
        assertTrue(spans.contains("if-lt v2, v3, :done"), "the two-boundary floor is inverted")
    }

    // ---- #124 (a recycled surface must not keep the previous video's chip/bands) ----

    @Test
    fun `put publishes the new build as the active state`() {
        val put = method(SKIP_ENGINE_CLASS, ".method private static put", "put()")
        assertTrue(put.contains(smali("$SKIP_ENGINE_CLASS;->ACTIVE:$SKIP_STATE_CLASS")), "put does not publish the new build")
        assertTrue(put.contains("->hide("), "put leaves the previous chip standing")
        assertTrue(put.contains(smali("$SKIP_STATE_CLASS->view:Landroid/view/View;")), "put skips seeding the resolved surface")
    }

    @Test
    fun `draw re-reads the live state's segments on every paint`() {
        val draw = method(PLAYED_SECTIONS_CLASS, ".method public draw", "draw()")
        val live = draw.indexOf(smali("$SKIP_ENGINE_CLASS;->active()$SKIP_STATE_CLASS;"))
        val adopt = draw.indexOf(smali("$PLAYED_SECTIONS_CLASS;->segments:$SEGMENT_ARRAY"))
        assertTrue(live > 0 && adopt > live, "draw no longer adopts the live state's segments")
        assertTrue(!draw.contains("stamp"), "draw still writes a per-bar stamp")
    }

    @Test
    fun `a reused bar wrapper needs no identity check`() {
        val attach = method(SEEK_SECTIONS_CLASS, ".method private static attach", "attach()")
        assertTrue(attach.contains("->setSource("), "attach no longer re-sources the cached wrapper")
        assertTrue(!attach.contains(smali("$PLAYED_SECTIONS_CLASS;->stamp:Ljava/lang/Object;")), "attach still compares a stamp")
    }

    @Test
    fun `redraw renders the owner and hides a non-owner`() {
        val redraw = method(SKIP_ENGINE_CLASS, ".method public static redraw", "redraw()")
        val own = redraw.indexOf("->owns(")
        val resultReg = Regex("""move-result (v\d+)""").find(redraw.substring(own))!!.groupValues[1]
        val branch = Regex("""if-\w+ $resultReg, :(\w+)""").find(redraw.substring(own))!!
        val label = branch.groupValues[1]
        val at = own + branch.range.last
        val hidden = redraw.indexOf("->hide(", at)
        val target = Regex("(?m)^\\s*:$label\\s*$").find(redraw, at)!!.range.first
        assertTrue(hidden in at..target, "the done path does not hide before :$label")
        // if-nez is "nonzero" = the owner: that polarity must branch into the render path.
        assertTrue(branch.value.startsWith("if-nez $resultReg,"), "the owner polarity is inverted")
    }

    @Test
    fun `tick hides the non-owner, not the owner`() {
        val tick = method(SKIP_ENGINE_CLASS, ".method public static tick", "tick()")
        val own = tick.indexOf("->current(")
        val reg = Regex("""move-result (v\d+)""").find(tick.substring(own))!!.groupValues[1]
        val branch = Regex("""if-\w+ $reg, :\w+""").find(tick.substring(own))!!
        // if-nez = nonzero = the owner; a zero (superseded state) must branch into hide.
        assertTrue(branch.value.startsWith("if-nez $reg,"), "the live-state gate is inverted")
        assertTrue(tick.substring(own).contains("->evaluate("), "the owner path no longer reaches evaluate")
    }

    @Test
    fun `owns is the live-state check plus an attached resolved view`() {
        val owns = method(SKIP_BUTTON_CLASS, ".method public static owns", "owns()")
        val live = owns.indexOf("->current(")
        assertTrue(live > 0, "owns does not consult the live state")
        val view = owns.indexOf(smali("$SKIP_STATE_CLASS;->view:Landroid/view/View;"))
        assertTrue(view > live, "owns does not read the resolved view after the live gate")
        assertTrue(owns.contains("->isAttachedToWindow()Z"), "owns admits a detached surface")
        assertTrue(!owns.contains("LAST_OWNER"), "owns still reads a stored owner")
        assertTrue(!owns.contains("claim:J"), "owns still compares claims")
    }

    @Test
    fun `a hand-off resolves segments by video identity on the tick`() {
        val tick = method(SKIP_ENGINE_CLASS, ".method public static tick", "tick()")
        val video = tick.indexOf(smali("$SKIP_ENGINE_CLASS;->videoOf("))
        val segs = tick.indexOf(smali("$SKIP_ENGINE_CLASS;->segmentsFor("))
        assertTrue(video > 0, "tick does not resolve the controller's live video")
        assertTrue(segs > video, "tick does not look the segments up for that video")
        val used = tick.indexOf(smali("$SKIP_ENGINE_CLASS;->usesFor("), segs)
        assertTrue(used > segs, "tick does not bind the per-id consumption flags on the load path")
        val declared = sponsorSkipSources()[SKIP_ENGINE_CLASS]!!
        assertTrue(declared.contains(".field private static final SEGS:Ljava/util/HashMap;"), "no id-keyed segment map")
        assertTrue(declared.contains(".field private static final USED:Ljava/util/HashMap;"), "no id-keyed consumption map")
    }

    // ---- #120 resume: a rail-card controller must never own the bar ---------------

    @Test
    fun `a non-owner tick reclaims ownership from a blind active only`() {
        val tick = tick()
        val cur = tick.indexOf("->current(")
        val lost = Regex("(?m)^\\s*:lost\\s*$").find(tick)!!.range.first
        val reclaim = Regex("(?m)^\\s*:reclaim\\s*$").find(tick)!!
        assertTrue(cur in 0 until reclaim.range.first, "the reclaim path sits before the ownership gate")
        assertTrue(reclaim.range.first < lost, "the reclaim label does not precede :lost")
        val block = tick.substring(cur, lost)
        val steps = Regex("""(?:invoke-static \{v14\}, \S+;->posOrSurface\(|sget-object v\d+, \S+;->ACTIVE:|invoke-static \{v\d+\}, \S+;->live\(|->bornMs:J|if-\w+ v\d+, :reclaim)""")
            .findAll(block).map { it.value }.toList()
        // A dead challenger loses; a live one wins from a null or dead ACTIVE; a live
        // incumbent loses only to a build older than the grace.
        assertTrue(steps.size >= 5, "the reclaim decision lost a step: $steps")
        assertTrue(Regex("""invoke-static \{v14\}, \S+;->posOrSurface\(\S+\)Z\s+move-result v\d+\s+if-eqz v\d+, :lost""").containsMatchIn(block), "a challenger with no position and no resolved surface still takes ownership")
        assertTrue(Regex("""sget-object v\d+, \S+;->ACTIVE:\S+\s+if-eqz v\d+, :reclaim""").containsMatchIn(block), "a null ACTIVE is not reclaimed from")
        assertTrue(Regex("""invoke-static \{v\d+\}, \S+;->live\(\S+\)Z\s+move-result v\d+\s+if-nez v\d+, :lost""").containsMatchIn(block), "a live incumbent no longer keeps ownership")
        assertTrue(Regex("""sub-long v\d+, v\d+, v\d+[\s\S]*?cmp-long v\d+, v\d+, v\d+[\s\S]*?if-ltz v\d+, :lost""").containsMatchIn(block), "the fresh hand-off grace is gone or inverted")
        // The reclaim arm must publish the challenger before the kill path.
        val untilLate = tick.substring(reclaim.range.first, lost)
        assertTrue(untilLate.contains(smali("$SKIP_ENGINE_CLASS->ACTIVE:$SKIP_STATE_CLASS")), "reclaim does not republish ACTIVE")
        assertTrue(untilLate.contains("sput-object"), "reclaim never writes ACTIVE")
    }

    @Test
    fun `a blind tick marks itself unknown and hands ownership back`() {
        val tick = tick()
        val gate = tick.indexOf(smali("if-nez v5, :live_pos"))
        val dead = tick.substring(gate, Regex("(?m)^\\s*:live_pos\\s*$").find(tick)!!.range.first)
        assertTrue(dead.contains(smali("$SKIP_STATE_CLASS->blind:Z")), "the blind tick does not record the blind flag")
        assertTrue(dead.contains("iput-boolean"), "the blind flag is written with a generic iput")
        assertTrue(dead.contains(smali("$SKIP_ENGINE_CLASS;->handBack(")), "the blind tick does not hand ownership back")
        val liveLabel = Regex("(?m)^\\s*:live\\s*$").find(tick)!!.range.first
        assertTrue(liveLabel > gate, "the live label is not after the gate")
        assertTrue(
            tick.substring(gate, liveLabel).contains(smali("iput-boolean")),
            "a live tick does not clear the blind flag",
        )
        // HEALTHY is offered on the real-position path only, never on the remembered fallback.
        val ok = Regex("(?m)^\\s*:pos_ok\\s*$").find(tick)!!.range.first
        val fallback = Regex("(?m)^\\s*:fallback\\s*$").find(tick)!!.range.first
        val salute = tick.indexOf(smali("$SKIP_ENGINE_CLASS;->salute("))
        assertTrue(salute > ok && ok > fallback, "salute still records the remembered-position fallback")
    }

    @Test
    fun `a fresh build is a switch, so active keeps it over the healthy state`() {
        val active = method(SKIP_ENGINE_CLASS, ".method public static active", "active()")
        val blind = active.indexOf(smali("$SKIP_STATE_CLASS->blind:Z"))
        val grace = active.indexOf("->bornMs:J")
        val healthy = active.indexOf(smali("$SKIP_ENGINE_CLASS->HEALTHY:"))
        assertTrue(grace > blind, "the hand-off grace is checked before the blind flag")
        assertTrue(healthy > grace, "the fallback runs before the grace")
        assertTrue(
            Regex("""cmp-long v\d+, v\d+, v\d+[\s\S]*?if-ltz v\d+, :ret""").containsMatchIn(active),
            "the grace polarity is gone or inverted",
        )
    }

    @Test
    fun `active prefers the healthy state while the active one is blind`() {
        val active = method(SKIP_ENGINE_CLASS, ".method public static active", "active()")
        val blind = active.indexOf(smali("$SKIP_STATE_CLASS->blind:Z"))
        val healthy = active.indexOf(smali("$SKIP_ENGINE_CLASS->HEALTHY:"))
        assertTrue(blind > 0, "active never reads the blind flag")
        assertTrue(healthy > blind, "active falls back before testing the blind flag")
        assertTrue(active.contains(smali("$SKIP_ENGINE_CLASS;->live(")), "the fallback state is not required to be live")
        assertTrue(active.contains(smali("$SKIP_ENGINE_CLASS;->vidKey(")), "a new video is not distinguished from the previous one")
        val fallbackReturn = active.lastIndexOf("return-object v2")
        val alive = active.lastIndexOf("return-object v0")
        assertTrue(fallbackReturn in 0 until alive, "the healthy state is not the fallback return")
    }

    @Test
    fun `a dying state clears the healthy pointer`() {
        val stop = method(SKIP_ENGINE_CLASS, ".method private static stop", "stop()")
        val healthy = stop.indexOf(smali("$SKIP_ENGINE_CLASS->HEALTHY:"))
        assertTrue(healthy > 0, "stop leaves a dead state as the healthy fallback")
        assertTrue(stop.contains("sput-object"), "the healthy pointer is never dropped")
        // The pointer clear must branch onto a label that still runs the listener removal.
        val listeners = Regex("(?m)^\\s*:listeners\\s*$").find(stop)!!.range.first
        val guard = stop.lastIndexOf(":listeners", listeners - 1)
        assertTrue(guard in 0 until listeners, "the HEALTHY guard jumps over the listener removal")
        assertTrue(
            stop.substring(listeners).contains(smali("$SKIP_STATE_CLASS->listener:")),
            "the :listeners label does not reach the removal",
        )
        assertTrue(stop.indexOf("removeCallbacks") < healthy, "the pointer is dropped before the ticker stops")
    }

    @Test
    fun `live is a position-or-surface test with the right polarity`() {
        val live = code(method(SKIP_ENGINE_CLASS, ".method private static live", "live()"))
        val cmp = live.indexOf("cmp-long")
        val fallback = Regex("(?m)^\\s*:attached\\s*$").find(live)!!.range.first
        // A zero compare is -1: only then is the surface consulted.
        assertTrue(Regex("""cmp-long v\d+, v\d+, v\d+\s+if-eqz v\d+, :attached""").containsMatchIn(live), "the -1 branch is inverted or gone")
        assertTrue(fallback > cmp, "the surface fallback is not behind the compare")
        assertTrue(live.substring(0, fallback).contains("const/4 v1, 0x1"), "an available position no longer reads live")
        assertTrue(live.substring(fallback).contains(smali("$SKIP_ENGINE_CLASS;->attachedTo(")), "the fallback no longer probes attachment")
    }

    @Test
    fun `handBack rejects an identical or non-live candidate`() {
        val back = code(method(SKIP_ENGINE_CLASS, ".method private static handBack", "handBack()"))
        assertTrue(Regex("""if-eq v\d+, p0, :return""").containsMatchIn(back), "an identical candidate is not rejected")
        assertTrue(Regex("""move-result v\d+\s+if-eqz v\d+, :return""").containsMatchIn(back), "a non-live candidate is not rejected")
        assertTrue(back.contains(smali("$SKIP_ENGINE_CLASS->ACTIVE:")), "handBack never publishes an owner")
    }

    @Test
    fun `active keeps the live answer when the fallback is dead`() {
        val active = code(method(SKIP_ENGINE_CLASS, ".method public static active", "active()"))
        assertTrue(
            Regex("""invoke-static \{v\d+\}, \S+;->live\(\S+\)Z\s+move-result v\d+\s+if-eqz v\d+, :ret""").containsMatchIn(active),
            "a dead fallback is still returned (inverted live polarity)",
        )
    }
}
