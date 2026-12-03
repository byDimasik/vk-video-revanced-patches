package app.revanced.patches.vkvideo.sponsorskip

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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
    fun `redraw re-shows with the last stored index, not segments zero`() {
        val redraw = redraw()
        // #99: the label index may be re-derived from the player's live position
        // (indexAt) with lastIndex as the fallback - that is STRICTER than reusing
        // the stored index. What must never return is a constant segments[0]:
        // v1 must be produced by indexAt's move-result or an iget of lastIndex,
        // and show() must be called with that v1.
        val derived = smali("invoke-static {p0}, $SKIP_BUTTON_CLASS;->indexAt($SKIP_STATE_CLASS;)I")
        val moved = smali("move-result v1")
        val read = smali("iget v1, p0, $SKIP_STATE_CLASS->lastIndex:I")
        val call = smali("invoke-static {p0, v1}, $SKIP_BUTTON_CLASS;->show($SKIP_STATE_CLASS;I)V")
        // #99: the visibility probe became an OWNERSHIP probe - a late redraw on a
        // state that no longer owns the surface must hide, not resurrect its chip.
        assertTrue(redraw.contains("->owns("), "redraw no longer probes surface ownership")
        val ownerIdx = redraw.indexOf("->owns(")
        val hideIdx = redraw.indexOf("hide(")
        assertTrue(hideIdx > -1 && hideIdx < redraw.indexOf("indexAt"), "non-owner redraw no longer hides")
        assertTrue(redraw.contains(derived), "redraw no longer re-derives the index from the live position")
        assertTrue(redraw.contains(read), "redraw no longer falls back to lastIndex (iget)")
        assertTrue(redraw.contains(call), "redraw does not re-show the chip at an index")
        val callAt = redraw.indexOf(call)
        val derivedAt = redraw.indexOf(derived)
        assertTrue(callAt > derivedAt, "show() is not called after the index derivation")
        val between = redraw.substring(derivedAt, callAt)
        assertTrue(between.contains(moved), "indexAt's result is not captured into v1")
        assertTrue(
            between.contains(read),
            "the lastIndex fallback read is gone from between derivation and show()",
        )
        assertTrue(
            Regex("const/4 v1, 0x0").containsMatchIn(between).not(),
            "redraw hard-codes segment 0 into v1",
        )
        // The index redraw passes must be the one show() stored.
        val show = show()
        assertTrue(show.contains(smali("iput p1, p0, $SKIP_STATE_CLASS->lastIndex:I")), "show no longer records its index")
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
}
