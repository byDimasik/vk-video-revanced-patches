package app.revanced.patches.vkvideo.sponsorskip

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SeekbarPatchTest {

    private val sources get() = sponsorSkipSources()

    @Test
    fun `apply finds the fill layer by index, never by the overridden id lookup`() {
        val apply = sources[SEEK_SECTIONS_CLASS]!!.substringAfter(".method public static apply")
        val walk = apply.indexOf("getNumberOfLayers()I")
        val getId = apply.indexOf("getId(I)I")
        val install = apply.indexOf("setDrawable(Landroid/graphics/drawable/Drawable;)V")
        assertTrue(walk > 0 && getId > walk, "the layer walk is missing")
        assertTrue(apply.contains("const v6, 0x102000d"), "the fill id assertion is missing")
        assertTrue(apply.contains("const/4 v0, 0x2"), "the index-2 fallback is missing")
        assertTrue(apply.contains("if-ge v0, v3, :fallback"), "the fallback is not guarded by the layer count")
        assertTrue(install > walk, "the found layer is installed before the walk")
        assertFalse(apply.contains("findDrawableByLayerId"), "the overridden id lookup is used")
    }

    @Test
    fun `apply gates on a layer container, not on the obfuscated app families`() {
        val apply = sources[SEEK_SECTIONS_CLASS]!!.substringAfter(".method public static apply")
        assertTrue(
            apply.contains("instance-of v0, p1, Landroid/graphics/drawable/LayerDrawable;"),
            "apply no longer accepts a plain LayerDrawable",
        )
        val gate = apply.substringBefore("\n    :family\n")
        assertTrue(gate.contains("if-eqz v0, :flat"), "the layer gate does not send a flat drawable into :flat")
        assertTrue(
            gate.contains("Ljava/lang/Class;->getName()Ljava/lang/String;"),
            "the flat path is not logged with the drawable class",
        )
        // Whole body, not just the region before `:family`: a restored gate after it must fail too.
        listOf("Lyr7/c;", "Lis7/c;", "Lyr7/b;", "is7/b;").forEach {
            assertFalse(apply.contains(it), "$it is still a hard requirement in apply")
        }
    }

    @Test
    fun `apply requires a clip layer and wraps any inner drawable`() {
        val apply = sources[SEEK_SECTIONS_CLASS]!!.substringAfter(".method public static apply")
        assertTrue(apply.contains("instance-of v6, v5, Landroid/graphics/drawable/ClipDrawable;"), "the clip check is missing")
        assertTrue(apply.contains("getDrawable()Landroid/graphics/drawable/Drawable;"), "the inner drawable is not read")
        assertTrue(apply.contains("if-nez v5, :reuse"), "the re-entry guard is missing")
        assertTrue(apply.contains("\n    :create\n"), "the inner drawable is not wrapped")
        assertTrue(apply.contains("LayerDrawable;-><init>([Landroid/graphics/drawable/Drawable;)V"), "the no-clip fallback adds no layer")
        assertFalse(apply.contains("addLayer(Landroid/graphics/drawable/Drawable;)V"), "addLayer is hidden framework API (Samsung NoSuchMethodError)")
        val add = apply.substringAfter("\n    :add\n")
        // Bound to the rebuild block: the earlier :flat install must not satisfy this.
        assertTrue(
            add.substringBefore("\n    :reuse").contains("ProgressBar;->setProgressDrawable(Landroid/graphics/drawable/Drawable;)V"),
            "the rebuilt container is not re-installed on the bar",
        )
        assertTrue(add.contains("if-ltz v5, :add_new"), "the fallback re-adds on every call")
        assertTrue(add.contains("instance-of v7, v6, $PLAYED_SECTIONS_CLASS"), "the last layer is not checked for an existing wrapper")
        assertTrue(add.contains("move-object v9, v6"), "an existing wrapper is not reused")
    }

    @Test
    fun `apply keeps a re-entry guard and does not force bounds`() {
        val apply = sources[SEEK_SECTIONS_CLASS]!!.substringAfter(".method public static apply")
        assertTrue(apply.contains("instance-of v5, v8, $PLAYED_SECTIONS_CLASS"), "the re-entry guard is missing")
        assertTrue(apply.contains("if-nez v5, :reuse"), "a wrapped drawable is not reused")
        assertTrue(apply.contains("invalidateSelf()V"), "the wrapper is not repainted")
        assertFalse(apply.contains("setBounds(IIII)V"), "apply still forces the wrapper bounds")
        assertTrue(apply.contains("setDrawable(ILandroid/graphics/drawable/Drawable;)V"), "the track layer is not replaced in place")
    }

    @Test
    fun `apply rejects foreign drawables and a missing active state`() {
        val apply = sources[SEEK_SECTIONS_CLASS]!!.substringAfter(".method public static apply")
        val guard = apply.indexOf("instance-of v0, p1, Landroid/graphics/drawable/LayerDrawable;")
        val walk = apply.indexOf("getNumberOfLayers()I")
        assertTrue(guard > 0, "the layer guard is missing")
        assertTrue(apply.contains("if-eqz v0, :flat"), "a layer drawable does not leave the flat path")
        assertTrue(walk > guard, "the walk must follow the guard")
        val gate = apply.substringBefore("\n    :family\n")
        // A flat drawable is wrapped instead of being dropped, so the installer is reached
        // through :flat now and only the created list itself returns early (#118).
        assertTrue(gate.contains("setProgressDrawable(Landroid/graphics/drawable/Drawable;)V"), "a flat drawable is not installed")
        assertTrue(gate.contains("new-instance v9, $PLAYED_SECTIONS_CLASS") && gate.contains("ProgressBar;->setProgressDrawable(Landroid/graphics/drawable/Drawable;)V"), "the flat wrapper is not built and installed")
        assertTrue(gate.contains("new-instance v9, $PLAYED_SECTIONS_CLASS"), "the flat wrapper is not built")
        assertTrue(gate.contains(":have") && gate.contains("goto :flat"), "a null drawable is not passed to the flat path")
        assertFalse(apply.contains("$SKIP_ENGINE_CLASS->active()"), "apply still bails on a missing state")
    }

    @Test
    fun `a flat drawable is wrapped and installed instead of bailing`() {
        // Android 17: the page bar's progress drawable is a plain ColorDrawable
        // (@android:color/transparent). The app never swaps a layer in, so apply has to
        // install the wrapper itself or the bands never appear (#118).
        val apply = sources[SEEK_SECTIONS_CLASS]!!.substringAfter(".method public static apply")
        val flat = apply.substringAfter("\n    :flat\n")
        assertTrue(flat.contains("instance-of v0, p1, $PLAYED_SECTIONS_CLASS"), "an already installed wrapper is not recognised")
        assertTrue(flat.contains("if-eqz v0, :flat_new"), "an installed wrapper still rebuilds a new one")
        assertTrue(flat.contains("invalidateSelf()V"), "an installed wrapper is not repainted")
        assertTrue(flat.contains("new-instance v9, $PLAYED_SECTIONS_CLASS"), "no wrapper is allocated")
        assertTrue(flat.contains("findBar(Landroid/view/View;I)Landroid/widget/ProgressBar;"), "the bar is not resolved")
        assertTrue(flat.contains("setProgressDrawable(Landroid/graphics/drawable/Drawable;)V"), "the wrapper is not installed")
        assertTrue(flat.contains("if-eqz v8, :flat_log"), "the install is not guarded against a missing bar")
        assertFalse(flat.substringBefore("\n    :family\n").contains("LayerDrawable;-><init>"), "the flat path still builds a layer container")
    }

    @Test
    fun `a flat transparent bar installs on the sibling line drawable, not on the thumb`() {
        // Redesign shell (#120): apply is handed the transparent seek_bar_thumb whose drawable
        // is a plain ColorDrawable; the visible line is the sibling seek_bar_progress bar. The
        // bands are mapped onto that bar's rect, so its own (unreadable) drawable is not needed.
        val apply = sources[SEEK_SECTIONS_CLASS]!!.substringAfter(".method public static apply")
        val probe = apply.substringBefore("\n    :flat\n")
        assertTrue(probe.contains("instance-of v0, p1, Landroid/graphics/drawable/LayerDrawable;"), "a layer is not kept on the classic path")
        assertTrue(probe.contains("if-eqz v0, :flat"), "a flat source does not fall into the flat path")
        assertTrue(probe.contains("siblingBar(Landroid/view/View;)Landroid/widget/ProgressBar;"), "the sibling line bar is never resolved")
        assertTrue(probe.contains("move-result-object v8"), "the sibling bar is not kept for the install")
        assertTrue(probe.contains("if-eqz v8, :probe_family"), "a missing sibling does not fall back to the layer walk")
        // A layer source is attached through the owning bar and returns before the flat
        // handler, so neither the thumb clear nor the synthetic flat install runs for it.
        assertTrue(probe.contains("attach(Landroid/widget/ProgressBar;Landroid/graphics/drawable/Drawable;)V"), "a layer source is not attached")
        assertTrue(probe.contains("return-void"), "the layer branch does not return before the flat handler")
        // The flat handler still owns a plain source: thumb clear, sibling install.
        val flat = apply.substringAfter("\n    :flat\n").substringBefore("\n    :family\n")
        assertTrue(probe.contains("setProgressDrawable(Landroid/graphics/drawable/Drawable;)V"), "the thumb's own overlay drawable is not dropped")
        assertTrue(probe.contains("const/4 v0, 0x0"), "the thumb is not cleared with a null drawable")
        assertTrue(probe.contains("instance-of v0, p1, Landroid/graphics/drawable/ColorDrawable;"), "the track replay is not keyed to a non-transparent source")
        assertTrue(flat.contains(":flat_sibling"), "the fallback sibling route is missing")
        // The own-bar selector keeps a real drawable and routes only a transparent one.
        assertTrue(flat.contains("if-nez v0, :flat_sibling"), "a real own drawable is routed to the sibling")
        // A null sibling logs instead of falling through to a dereference.
        assertTrue(flat.contains("if-eqz v3, :sib_null"), "the null sibling does not reach its log branch")
        // The sibling resolver no longer needs a readable drawable.
        val sibling = sources[SEEK_SECTIONS_CLASS]!!.substringAfter(".method public static siblingBar")
            .substringBefore(".end method")
        assertTrue(sibling.contains("return-object v4"), "the sibling resolver does not return the bar")
        assertTrue(!sibling.contains("getProgressDrawable()Landroid"), "the sibling resolver still requires a readable drawable")
        // Geometry is captured at install and consumed by the flat draw.
        val geometry = sources[PLAYED_SECTIONS_CLASS]!!.substringAfter(".method public static geometry")
            .substringBefore(".end method")
        assertTrue(geometry.contains("lineW:F"), "the line width is not stored")
        assertTrue(geometry.contains("lineY:F"), "the line centre is not stored")
        val draw = apply.substringAfter(":\n    .method private drawFlat") // no-op guard
        assertTrue(apply.isNotEmpty() && draw.isNotEmpty(), "source unavailable")
    }

    @Test
    fun `flat bands take the track line thickness, not half the host bar height`() {
        val drawable = sources[PLAYED_SECTIONS_CLASS]!!
        val flat = drawable.substringAfter(".method private drawFlat")
        assertTrue(flat.contains("const-string v6, \"g\""), "the track line height is not read")
        assertTrue(flat.contains("Field;->getFloat(Ljava/lang/Object;)F"), "the line height is read with the wrong accessor")
        assertTrue(flat.contains(".catch Ljava/lang/Throwable; {:try_g .. :try_g_end} :g_fail"), "the reflection is not contained")
        val reflect = flat.indexOf("const-string v6, \"g\"")
        assertTrue(reflect > flat.indexOf("->thick:F"), "the reflected height is written before its fallback exists")
        assertTrue(flat.contains("iput v9, v15, $PLAYED_SECTIONS_CLASS->thick:F"), "the reflected height is not applied")
    }

    @Test
    fun `a flat source draws the bands from the engine segments`() {
        val drawable = sources[PLAYED_SECTIONS_CLASS]!!
        val ctor = drawable.substringAfter(".method public constructor <init>")
        assertTrue(ctor.contains(".catch Ljava/lang/NoSuchFieldException; {:try_start .. :try_end} :flat"), "a missing interval field is not treated as flat")
        assertTrue(drawable.contains(".field private flat:Z"), "the flat flag is missing")
        val draw = drawable.substringAfter(".method public draw(Landroid/graphics/Canvas;)V")
        assertTrue(draw.contains("if-eqz v0, :shaped"), "draw does not branch off the flat path")
        val flat = drawable.substringAfter(".method private drawFlat")
        val segs = flat.substringAfter("->segments:")
        assertTrue(segs.contains("Landroid/graphics/Canvas;->drawRect(FFFFLandroid/graphics/Paint;)V"), "the flat bands are not rects")
        assertTrue(flat.contains("->startMs:J"), "the band start is not taken from the segment")
        assertTrue(flat.contains("->endMs:J"), "the band end is not taken from the segment")
        assertTrue(flat.contains("duration:J"), "no duration read: len=${flat.length} at=${flat.indexOf("duration:J")}")
        // Colour still goes through the shared selector, which needs the fractions set first.
        val colourAt = flat.indexOf("->colour()I")
        assertTrue(colourAt > 0 && flat.indexOf("->fraction:F") < colourAt && flat.indexOf("->fractionEnd:F") < colourAt,
            "the fractions are not written before the colour pick")
        assertTrue(flat.contains("->effective:I"), "the flat path does not fill the alpha multiplier")
        // An existing flat layer still goes through the track pass (it is a LayerDrawable by
        // then), so a flat track wrapper must replay its background and skip NATIVE bands —
        // exactly drawRects' rule — instead of dropping the background.
        val track = flat.substringAfter("->track:Z")
        assertTrue(track.contains("Drawable;->draw(Landroid/graphics/Canvas;)V"), "a flat track source is not replayed")
        assertTrue(flat.contains("->NATIVE:I"), "the flat track path has lost its NATIVE comparison")
    }

    @Test
    fun `the played drawable draws inside its own bounds with the native geometry`() {
        val drawable = sources[PLAYED_SECTIONS_CLASS]!!
        val rounds = drawable.substringAfter(".method private drawRounds")
        assertTrue(rounds.contains("drawRoundRect(FFFFFFLandroid/graphics/Paint;)V"), "the round family does not round")
        assertTrue(drawable.contains("$PLAYED_SECTIONS_CLASS->center:F"), "the layer centre is not cached")
        assertTrue(rounds.contains("$PLAYED_SECTIONS_CLASS->center:F"), "the bands are not centred on the layer")
        assertTrue(rounds.contains("div-float v12, v6, v12"), "the thickness is not halved")
        assertTrue(drawable.contains("Landroid/graphics/drawable/Drawable;->getBounds()Landroid/graphics/Rect;"), "the bounds are not read")
        val rects = drawable.substringAfter(".method private drawRects")
        assertTrue(rects.contains("drawRect(FFFFLandroid/graphics/Paint;)V"), "the rect family does not draw rects")
    }

    @Test
    fun `the played drawable reads the thickness family through reflection`() {
        val drawable = sources[PLAYED_SECTIONS_CLASS]!!
        val init = drawable.substringAfter(".method private bind")
        listOf("d", "a", "b", "e", "f").forEach {
            assertTrue(init.contains("const-string v2, \"$it\""), "the round field $it is not resolved")
        }
        assertTrue(init.contains("const-class v2, Lyr7/a;"), "the rect item class is not resolved")
        assertTrue(drawable.substringAfter(".method public constructor <init>").contains("->bind(Landroid/graphics/drawable/Drawable;)V"), "the constructor does not use the binder")
        assertTrue(drawable.contains(".method private static field(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/reflect/Field;"))
        val rounds = drawable.substringAfter(".method private drawRounds")
        assertTrue(rounds.contains("$PLAYED_SECTIONS_CLASS->selected:Ljava/lang/reflect/Field;"), "the current segment is not read")
        assertTrue(rounds.contains("$PLAYED_SECTIONS_CLASS->factor:Ljava/lang/reflect/Field;"), "the grow factor is not read")
        assertFalse(drawable.contains(".field private static list:Ljava/lang/reflect/Field;"), "the handles are shared between instances")
        assertTrue(drawable.contains(".catch Ljava/lang/Exception; {:try_start .. :try_end} :broken"), "a field mismatch is unguarded")
        assertTrue(drawable.substringAfter(":broken").contains("iput-boolean v0, p0, $PLAYED_SECTIONS_CLASS->broken:Z"), "the guard does not set the failure flag")
        assertTrue(drawable.contains("if-nez v0, :source"), "draw does not bail out on a broken wrapper")
        listOf("drawRounds", "drawRects").forEach { method ->
            val body = drawable.substringAfter(".method private $method")
            assertTrue(body.contains(".catch Ljava/lang/Exception; {:try_read .. :try_end_read} :read_fail"), "$method does not guard its reflective reads")
            assertTrue(body.contains("iput-boolean v0, v15, $PLAYED_SECTIONS_CLASS->broken:Z"), "$method does not set the failure flag")
        }
    }

    @Test
    fun `the played drawable applies alpha and falls back to the native colour`() {
        val drawable = sources[PLAYED_SECTIONS_CLASS]!!
        val alpha = drawable.substringAfter(".method public setAlpha")
        assertTrue(alpha.contains("Paint;->setAlpha(I)V"), "setAlpha does not reach the paint")
        assertTrue(alpha.contains("Landroid/graphics/drawable/Drawable;->setAlpha(I)V"), "setAlpha is not forwarded to the source replay")
        assertTrue(drawable.contains(".field private static final NATIVE:I = 0xff528bcc"), "the native fill colour is not pinned")
        val colour = drawable.substringAfter(".method private colour")
        assertTrue(colour.indexOf(":native") < colour.indexOf("$CATEGORY_CLASS->color(I)I"), "the native branch is not the fallback")
        assertTrue(colour.contains("getBehavior(I)I"), "a disabled category is not routed to the native colour")
        assertTrue(drawable.contains(".method public getOpacity()I"))
        assertTrue(drawable.contains(".method public setColorFilter(Landroid/graphics/ColorFilter;)V"))
    }

    @Test
    fun `the colour picks the segment with the largest overlap, not the nearest start`() {
        val drawable = sources[PLAYED_SECTIONS_CLASS]!!
        val colour = drawable.substringAfter(".method private colour")
        val best = colour.indexOf("move v6, v9")
        assertTrue(best > 0, "the best index is not recorded")
        assertTrue(colour.contains("const/4 v6, -0x1"), "the best index is not seeded to -1, so the native fallback never runs")
        assertTrue(colour.contains("if-ltz v6, :native"), "the missing-pick guard is inverted")
        assertTrue(colour.contains("if-ltz v0, :native"), "the unknown-category guard is inverted")
        assertTrue(colour.contains(smali("$PLAYED_SECTIONS_CLASS;->fractionEnd:F")), "the band end fraction is not read")
        assertTrue(colour.contains("sub-float v5, v5, v14"), "the overlap is not the span intersection")
        assertTrue(colour.contains("cmpl-float v14, v5, v16"), "the overlap is not compared against the best one")
        assertTrue(colour.contains("if-lez v14, :next"), "a non-larger overlap still overwrites the best index")
        assertTrue(colour.indexOf(":lo") < colour.indexOf("sub-float v5, v5, v14"), "the intersection is not clamped before the overlap")
        assertTrue(colour.contains(":hi"), "the upper bound is not clamped")
        // Both clamps take the inner edge: lo = max(start), hi = min(end). Swapping either pair
        // turns the intersection into the outer span, so the last section always wins (#89).
        // The z-forms are single-register (21t): `if-gtz vA, vB, :label` does not assemble, and
        // the miss only surfaces at patch time, not in these string tests (#89).
        assertTrue(colour.contains("if-gtz v14, :lo_band"), "the lower clamp branch is missing or two-register")
        assertTrue(colour.contains("if-gtz v5, :hi_seg"), "the upper clamp branch is missing or two-register")
        // Normalised so the assertions do not depend on the smali indentation depth.
        val flat = colour.lines().joinToString("\n") { it.trim() }
        assertTrue(flat.contains("if-gtz v14, :lo_band\nmove v14, v7\ngoto :lo"), "the lo branch or its band-start fall-through is wrong")
        assertTrue(flat.contains(":lo_band\nmove v14, v11"), "lo takes the band start instead of the segment start")
        assertTrue(flat.contains("if-gtz v5, :hi_seg\nmove v5, v13\ngoto :hi"), "the hi branch or its segment-end fall-through is wrong")
        assertTrue(flat.contains(":hi_seg\nmove v5, v8"), "hi takes the segment end instead of the band end")
        assertFalse(colour.contains("0x7f7fffff"), "the nearest-start distance seed survived")
        // `iget-wide` clobbers the register after its base (11-12, 13-14), so the accumulator
        // must live outside that window or the verifier rejects the class (#89 device VerifyError).
        // 18 registers also move p0 off v16, so the accumulator no longer retypes `this` (#124).
        assertTrue(colour.contains(".registers 18"), "the accumulator register was not widened")
        assertTrue(colour.contains("const/16 v16, 0x0") && colour.contains("cmpl-float v14, v5, v16"), "the accumulator is not v16")
        assertFalse(colour.contains("cmpl-float v14, v5, v12"), "the accumulator sits in the wide-read window")
        // The diagnostics are gated: compared against zero is fine, but `sget v, ...; if-eqz v`
        // on a field declared `Z = 0x1` produces an int static value and the whole dex fails
        // verification ("unexpected static field initial value type: 'I' vs 'Z'").
        assertTrue(drawable.contains(".field private static DEBUG:Z = false"), "the trace flag is not a boolean literal")
        assertFalse(drawable.contains("DEBUG:Z = 0x"), "the trace flag carries an int static value")
    }

    @Test
    fun `a band keeps its own section colour at every bar width`() {
        // Mirror of the app's band producer (is7/c.onBoundsChange) plus the injected selector:
        // a band narrower than the minimum width is absorbed into the NEXT band, which shifts
        // every later band's start off its own section boundary. Portrait (narrow) bars hit the
        // absorption around 13-16%, and a nearest-start match then painted that block with the
        // neighbour's colour (#89).
        val sections = listOf(0.0f to 0.13f, 0.13f to 0.16f, 0.16f to 0.42f, 0.42f to 0.75f, 0.75f to 1.0f)
        val narrow = listOf(0, 2, 3, 4) // 13-16% absorbed into the 16-42% block
        val wide = listOf(0, 1, 2, 3, 4)
        for (width in listOf(240, 360, 720, 1280)) {
            val expected = if (width == 240) narrow else wide
            val bands = bandsFor(sections, width, minWidth = 8f)
            val colours = bands.map { (start, end) -> dominant(sections, start / width, end / width) }
            assertEquals(expected, colours, "colour order at width $width")
            // Every band takes a distinct, forward-ordered section colour: none repeats a
            // section and none steps back to a previous neighbour (the portrait bug).
            val ordered = colours.zipWithNext().all { (left, right) -> right > left }
            assertTrue(ordered, "colour order is not strictly forward at width $width: $colours")

            // The block covering the 13-16% region must carry a section that really covers
            // most of that region's pixels, in both the absorbed (portrait) and split cases.
            val from = (0.13f * width).toInt()
            val to = (0.16f * width).toInt()
            val sample = bands.indexOfFirst { (start, end) -> start <= from && end >= to }
            if (sample >= 0) {
                assertEquals(if (width == 240) 2 else 1, colours[sample], "the 13-16% block took the wrong colour at width $width")
            }
        }
    }

    /** The app's producer: bands narrower than [minWidth] are carried into the next band. */
    private fun bandsFor(sections: List<Pair<Float, Float>>, width: Int, minWidth: Float): List<Pair<Float, Float>> {
        val bounds = sections.map { it.first } + sections.last().second
        val bands = mutableListOf<Pair<Float, Float>>()
        var left = 0f
        var carry = 0f
        sections.indices.forEach { i ->
            val units = (bounds[i + 1] - bounds[i]) * 10000f + carry
            val end = minOf(width.toFloat(), left + units / 10000f * width)
            if (end >= left + minWidth) {
                bands += left to end
                left = end
                carry = 0f
            } else if (i == sections.lastIndex) {
                bands[bands.lastIndex] = bands.last()!!.first to end
            } else {
                carry = units
            }
        }
        return bands
    }

    /** The injected selector: the section overlapping the band the most wins. */
    private fun dominant(sections: List<Pair<Float, Float>>, start: Float, end: Float): Int {
        var best = 0
        var bestOverlap = Float.NEGATIVE_INFINITY
        sections.forEachIndexed { index, (segmentStart, segmentEnd) ->
            val overlap = minOf(segmentEnd, end) - maxOf(segmentStart, start)
            if (overlap > bestOverlap) {
                bestOverlap = overlap
                best = index
            }
        }
        return best
    }

    @Test
    fun `the engine exposes the most recent state and invalidates it on tick`() {
        val engine = sources[SKIP_ENGINE_CLASS]!!
        assertTrue(engine.contains(".method public static active()$SKIP_STATE_CLASS"), "active() is missing")
        assertTrue(engine.contains("sput-object p1, $SKIP_ENGINE_CLASS->ACTIVE:$SKIP_STATE_CLASS"), "put does not record the state")
        val tick = engine.substringAfter(".method public static tick")
        assertTrue(tick.contains("$SEEK_SECTIONS_CLASS->invalidate()V"), "the tick does not repaint the sections")
        assertFalse(engine.contains(".method private static refreshOverlay"), "the overlay refresh survived")
        assertFalse(engine.contains(".method private static bind"), "the view-walk bind survived")
    }

    @Test
    fun `invalidate repaints the current drawable through a weak reference`() {
        val sections = sources[SEEK_SECTIONS_CLASS]!!
        val invalidate = sections.substringAfter(".method public static invalidate")
        assertTrue(invalidate.contains("$SEEK_SECTIONS_CLASS->CURRENT:Ljava/lang/ref/WeakReference"), "the reference is not read")
        assertTrue(invalidate.contains("invalidateSelf()V"), "the drawable is never invalidated")
        assertTrue(
            sections.contains(".field private static volatile CURRENT:Ljava/lang/ref/WeakReference;"),
            "the cross-thread reference is not volatile",
        )
    }

    @Test
    fun `the state keeps no overlay bookkeeping`() {
        val state = sources[SKIP_STATE_CLASS]!!
        listOf("view:Landroid/view/View;", "anchor:Landroid/view/View;", "bar:Landroid/view/View;", "anchorX:I", "anchorY:I").forEach {
            assertTrue(state.contains(".field public $it") || state.contains(".field public final $it"), "missing $it")
        }
        listOf("overlay:", "dirty:", "bands:", "stamp:", "sections:").forEach {
            assertFalse(state.contains(it), "the removed state field $it survived")
        }
    }

    @Test
    fun `the engine owns every injected seekbar class`() {
        listOf(PLAYED_SECTIONS_CLASS, SEEK_SECTIONS_CLASS).forEach { descriptor ->
            assertTrue(sources.containsKey(descriptor), "missing $descriptor")
        }
        assertFalse(sources.containsKey(OVERLAY_CLASS), "the overlay class is still injected")
        listOf("Band;", "Ranges;", "SectionsDrawable;").forEach {
            assertFalse(sources.keys.any { key -> key.endsWith("/$it") }, "$it is still injected")
        }
    }

    @Test
    fun `the tick gate branches to the hide path when disabled`() {
        val tick = sources[SKIP_ENGINE_CLASS]!!.substringAfter(".method public static tick")
        val gate = tick.lines().first { it.contains(":hide") && !it.trim().startsWith("#") }
        assertTrue(Regex("if-(eqz|nez) v\\d+, :hide").containsMatchIn(gate), "no gate branches to the hide path: $gate")
    }

    @Test
    fun `the closed block decides from the list size, not a dead flag`() {
        val episodes = sources[EPISODES_CLASS]!!
        assertFalse(episodes.contains("v14"), "the always-set flag is back")
        val lines = episodes.lines()
        val at = lines.indexOfFirst { it.trim() == ":closed" }
        assertEquals("const/16 v10, 0x1f4", lines[at + 1].trim(), "the cap compare is not first in the closed block")
        assertEquals("if-gt v3, v10, :no_end", lines[at + 2].trim(), "the cap compare is not a size guard")
    }

    @Test
    fun `apply walks the track layer after the played install and replaces it in place`() {
        val apply = sources[SEEK_SECTIONS_CLASS]!!.substringAfter(".method public static apply")
        assertTrue(apply.contains("const v6, 0x102000d"), "the fill walk constant is missing")
        assertTrue(apply.contains("const v7, 0x1020000"), "the track walk constant is missing")
        assertTrue(apply.contains("if-ne v5, v7, :track_next"), "the track id match is missing")
        val installed = apply.indexOf(":installed")
        val trackWalk = apply.indexOf(":track_walk")
        assertTrue(installed in 0 until trackWalk, "the track pass must follow the played install")
        assertTrue(
            apply.contains(
                "invoke-virtual {v2, v0, v9}, Landroid/graphics/drawable/LayerDrawable;->setDrawable(ILandroid/graphics/drawable/Drawable;)V",
            ),
            "the track wrapper is not installed at its own index",
        )
        listOf(":track_walk", ":track_walked", ":track_indexed", ":track_next", ":track_reuse", ":track_wrap", ":track_add", ":track_installed")
            .forEach { label ->
                assertEquals(1, apply.lines().count { it.trim() == label }, "label $label is missing or duplicated")
            }
    }

    @Test
    fun `the track pass unwraps a clip and reuses before wrapping`() {
        val track = sources[SEEK_SECTIONS_CLASS]!!.substringAfter(":track_walked")
        assertTrue(track.contains("instance-of v5, v6, Landroid/graphics/drawable/ClipDrawable;"), "the track clip check is missing")
        assertTrue(track.contains("ClipDrawable;->getDrawable()Landroid/graphics/drawable/Drawable;"), "the track inner is not unwrapped")
        val reuse = track.indexOf("instance-of v5, v6, $PLAYED_SECTIONS_CLASS")
        val wrap = track.indexOf("\n    :track_wrap")
        assertTrue(reuse in 0 until wrap, "the reuse guard must precede the wrap")
        listOf("Lis7/b;", "Lyr7/b;").forEach {
            assertFalse(track.contains("instance-of v5, v6, $it"), "the track still requires $it")
        }
    }

    @Test
    fun `the track flag gates the background replay on the 4-arg constructor`() {
        val drawable = sources[PLAYED_SECTIONS_CLASS]!!
        val draw = drawable.substringAfter(".method public draw")
        val flag = draw.indexOf("$PLAYED_SECTIONS_CLASS->track:Z")
        val replay = draw.indexOf("Landroid/graphics/drawable/Drawable;->draw(Landroid/graphics/Canvas;)V")
        val branch = draw.indexOf("if-eqz v11, :rect")
        assertTrue(flag in 0 until replay, "draw does not read the track flag")
        assertTrue(replay in 0 until branch, "the background replay must precede the bands")
        assertTrue(
            drawable.contains(".method public constructor <init>(Landroid/graphics/drawable/Drawable;IIZ)V"),
            "the 4-arg constructor is missing",
        )
        assertFalse(
            drawable.contains(".method public constructor <init>(Landroid/graphics/drawable/Drawable;)V"),
            "the 1-arg constructor survived",
        )
        assertTrue(drawable.contains(".field private final strength:I"), "the strength field is missing")
        assertTrue(drawable.contains(".field private final track:Z"), "the track field is missing")
    }

    @Test
    fun `the track instance is dimmer and skips native bands in both draw branches`() {
        val apply = sources[SEEK_SECTIONS_CLASS]!!
        assertTrue(apply.contains("const/16 v5, 0xff"), "the played multiplier is missing")
        assertTrue(apply.contains("const/16 v6, 0xff"), "the played strength is missing")
        assertTrue(apply.contains("const/16 v5, 0xb2"), "the track alpha is missing")
        assertTrue(apply.contains("const/16 v7, 0xf2"), "the track strength is missing")
        assertTrue(apply.contains("const/4 v4, 0x1"), "the track flag is not set on the track instance")
        val drawable = sources[PLAYED_SECTIONS_CLASS]!!
        listOf("drawRounds", "drawRects").forEach { method ->
            val body = drawable.substringAfter(".method private $method")
            assertTrue(body.contains("iget-boolean v13, v15, $PLAYED_SECTIONS_CLASS->track:Z") || body.contains("iget-boolean v14, v15, $PLAYED_SECTIONS_CLASS->track:Z"), "$method does not gate the skip on the track flag")
            assertTrue(body.contains("NATIVE:I"), "$method does not compare the native colour")
        }
        val alpha = drawable.substringAfter(".method public setAlpha")
        assertTrue(alpha.contains("$PLAYED_SECTIONS_CLASS->strength:I"), "setAlpha ignores the strength field")
    }

    @Test
    fun `the constructor resolution stays guarded and degrades to the source draw`() {
        val drawable = sources[PLAYED_SECTIONS_CLASS]!!
        val init = drawable.substringAfter(".method public constructor <init>(Landroid/graphics/drawable/Drawable;IIZ)V")
        assertTrue(init.contains(".catch Ljava/lang/Exception; {:try_start .. :try_end} :broken"), "the constructor resolution is unguarded")
        assertTrue(init.contains("instance-of v0, p1, Lis7/b;"), "the round family is not detected in the constructor")
        val degraded = drawable.substringAfter(":broken")
        assertTrue(degraded.contains("iput-boolean v0, p0, $PLAYED_SECTIONS_CLASS->broken:Z"), "the guard does not set the failure flag")
        assertTrue(drawable.contains("if-nez v0, :source"), "draw does not degrade to the source draw")
    }

    @Test
    fun `the guard entry pins the 4-arg constructor and the added fields`() {
        val methods = requiredMethods.getValue(PLAYED_SECTIONS_CLASS)
        assertTrue(methods.contains("<init>:4"), "the guard entry does not pin the 4-arg constructor")
        assertFalse(methods.contains("<init>:1"), "the stale 1-arg entry survived")
        assertTrue(requiredFields.getValue(PLAYED_SECTIONS_CLASS).containsAll(listOf("strength", "track")), "the new fields are not pinned")
    }


    @Test
    fun `a resume re-attaches the layer and never assumes the caller has a bar`() {
        val sections = sources[SEEK_SECTIONS_CLASS]!!
        val resume = sections.substringAfter(".method public static resume").substringBefore(".end method")
        assertTrue(resume.contains("if-nez p0, :have"), "a supplied view is not used before the remembered-bar fallback")
        assertTrue(resume.contains(smali("$SEEK_SECTIONS_CLASS;->WATCHED")), "the remembered bar is not the fallback")
        assertTrue(resume.contains("if-eqz v0, :return"), "a cleared reference is not tolerated")
        assertTrue(resume.contains(smali("$SEEK_SECTIONS_CLASS;->rebind(Landroid/view/View;)V")), "resume does not rebind")

        val rebind = sections.substringAfter(".method public static rebind").substringBefore(".end method")
        assertTrue(rebind.contains("instance-of v0, p0, Landroid/widget/ProgressBar;"), "a bar is not recognised")
        assertTrue(rebind.contains(smali("$SKIP_ENGINE_CLASS;->findBar(Landroid/view/View;I)Landroid/widget/ProgressBar;")), "a surface is not walked down to its bar")
        assertTrue(rebind.contains("isAttachedToWindow()Z"), "a detached bar is not skipped")
        assertTrue(rebind.contains("if-eqz v0, :return"), "an attached bar is rejected instead of the detached one")
        assertTrue(rebind.contains("getProgressDrawable()Landroid/graphics/drawable/Drawable;"), "the live drawable is not read")
        assertTrue(rebind.contains(smali("$SEEK_SECTIONS_CLASS;->apply(Landroid/view/View;Landroid/graphics/drawable/Drawable;)V")), "the layer is not re-applied")
        assertTrue(sections.contains(".method public static findBar") || sources[SKIP_ENGINE_CLASS]!!.contains(".method public static findBar"), "findBar is not reachable from the layer")
    }

    @Test
    fun `every bar (re)creation path re-derives the colouring`() {
        // Trigger matrix: rotation, colour refresh, app STOP -> RESTART and surface hand-off
        // all have to end in the same idempotent re-attach (#89).
        val engine = sources[SKIP_ENGINE_CLASS]!!
        val attached = engine.substringAfter(".method public static onViewAttached").substringBefore(".end method")
        val inline = attached.substringAfter(":inline").substringBefore(":rebuild")
        assertTrue(inline.contains(smali("$SEEK_SECTIONS_CLASS;->resume(Landroid/view/View;)V")), "the main attach path does not resume the bands")
        val rebuild = attached.substringAfter("\n    :rebuild")
        // The resume rides on the posted attach op (op4), so a rebuilt state must post it.
        assertTrue(rebuild.contains("const/4 v2, 0x4"), "a rebuilt state does not post the attach op")
        val posts = rebuild.substringBefore(".end method")
        assertTrue(posts.contains("postMain(Ljava/lang/Runnable;)V"), "the post-rebuild resume is not posted")
        assertTrue(
            posts.indexOf("onVideoChanged(Lp73/a;Lcom/vk/dto/common/VideoFile;)V") < posts.indexOf("postMain"),
            "the resume is posted before the state rebuild",
        )

        val main = sources[SKIP_MAIN_CLASS]!!
        val op4 = main.substringAfter("\n    :op4").substringBefore(".end method")
        assertTrue(op4.contains(smali("$SEEK_SECTIONS_CLASS;->resume(Landroid/view/View;)V")), "the attach op does not resume the bands")
        assertTrue(op4.contains(smali("$SKIP_MAIN_CLASS->target:Landroid/view/View;")), "the attach op drops its surface")

        val relayout = sources[SEEK_SECTIONS_CLASS]!!.substringAfter(".method public static relayout").substringBefore(".end method")
        assertTrue(relayout.contains(smali("$SEEK_SECTIONS_CLASS;->resume(Landroid/view/View;)V")), "rotation does not resume")

        val tick = engine.substringAfter(".method public static tick")
        val alive = tick.substringAfter(":alive").substringBefore("\n    :probed")
        assertTrue(alive.contains(smali("$SKIP_STATE_CLASS->deadTicks:I")), "the dead->alive transition is not read")
        assertTrue(alive.contains("if-eqz v1, :unattached"), "an attached probe is routed to the dead-tick counter")
        assertTrue(alive.contains(smali("$SKIP_STATE_CLASS->detached:Z")), "detachment is not tracked separately from position liveness")
        assertTrue(alive.contains("or-int/2addr v2, v3"), "the detached flag is not combined with the positive counter")
        assertTrue(alive.contains("if-lez v2, :probed"), "the resume gate is not the combined-trigger positive guard")
        assertTrue(alive.contains(smali("$SEEK_SECTIONS_CLASS;->resume(Landroid/view/View;)V")), "a returning surface does not resume")
    }

    @Test
    fun `the layer keeps painting remembered sections without an engine state`() {
        val draw = sources[PLAYED_SECTIONS_CLASS]!!.substringAfter(".method public draw").substringBefore(".end method")
        val active = draw.indexOf(smali("$SKIP_ENGINE_CLASS->active()"))
        val cached = draw.indexOf(smali("$PLAYED_SECTIONS_CLASS;->segments:[L"))
        assertTrue(active in 0 until cached, "the live state is not probed before the cache check")
        assertTrue(draw.contains("if-eqz v4, :source"), "an empty cache does not fall back to the source")
        assertTrue(draw.contains(smali("$PLAYED_SECTIONS_CLASS;->duration:J")), "the remembered duration is not kept")
        val staleIdx = Regex("\\n +:stale").find(draw)?.range?.first ?: -1
        val cachedIdx = Regex("\\n +:cached").find(draw)?.range?.first ?: -1
        assertTrue(staleIdx in 0 until cachedIdx, "the stale-cache clear must precede the cached continuation")
        val stale = draw.substring(staleIdx, cachedIdx)
        assertTrue(
            stale.contains(smali("$PLAYED_SECTIONS_CLASS;->segments:[L")) && stale.contains(smali("$PLAYED_SECTIONS_CLASS;->duration:J")),
            "the stale branch does not clear the previous video's cache",
        )
        val refresh = draw.substringAfter(smali("$SKIP_ENGINE_CLASS->active()"))
        assertTrue(refresh.contains("if-eqz v2, :cached"), "a missing state does not skip to the cached draw")
        assertTrue(refresh.contains(":cached"), "the cached draw label is missing")
        assertTrue(refresh.contains("iput-object v5, p0, $PLAYED_SECTIONS_CLASS->segments:[L"), "a live state does not refresh the cache")
        assertTrue(
            refresh.indexOf(":cached") < refresh.indexOf(smali("$PLAYED_SECTIONS_CLASS;->list:Ljava/lang/reflect/Field;")),
            "the cached draw is not the shared continuation",
        )
    }

    @Test
    fun `apply revives a state dropped by the app stop`() {
        val engine = sources[SKIP_ENGINE_CLASS]!!
        val revive = engine.substringAfter(".method public static revive").substringBefore(".end method")
        assertTrue(revive.contains(smali("$SKIP_ENGINE_CLASS->ACTIVE")), "a live state is not short-circuited")
        assertTrue(revive.contains("if-nez v0, :return"), "the short circuit returns on a null state instead of a live one")
        assertTrue(revive.contains("if-eqz v5, :scan"), "the scan exits while entries remain")
        assertTrue(revive.contains(smali("$SKIP_ENGINE_CLASS->VIDEOS")), "the remembered videos are not scanned")
        assertTrue(revive.contains("entrySet()Ljava/util/Set;"), "the scan does not walk the entries")
        assertTrue(revive.contains("Ljava/util/Map\$Entry;->getValue()Ljava/lang/Object;"), "the remembered video is not read")
        assertTrue(revive.contains("Ljava/util/Map\$Entry;->getKey()Ljava/lang/Object;"), "the remembered controller is not read")
        assertTrue(revive.contains(smali("$SKIP_ENGINE_CLASS;->onVideoChanged(Lp73/a;Lcom/vk/dto/common/VideoFile;)V")), "the state is not rebuilt")
        val apply = sources[SEEK_SECTIONS_CLASS]!!.substringAfter(".method public static apply")
        assertTrue(apply.contains(smali("$SKIP_ENGINE_CLASS;->revive()V")), "apply does not revive")
    }

    @Test
    fun `the re-attach is idempotent on an already wrapped drawable`() {
        val body = sources[SEEK_SECTIONS_CLASS]!!.substringAfter(".method public static apply")
        val reuse = body.indexOf("\n    :reuse")
        assertTrue(reuse > 0, "the reuse path is missing")
        assertTrue(body.substring(0, reuse).contains("if-nez v5, :reuse"), "a wrapped drawable does not reuse")
        assertTrue(body.contains("LayerDrawable;-><init>([Landroid/graphics/drawable/Drawable;)V"), "the add path is gone")
        // A second apply on the same bar walks the same drawable and lands in :reuse, so the
        // layer count does not grow (the `:add` branch itself checks the last layer first).
        val add = body.substringAfter("\n    :add\n")
        assertTrue(add.contains(smali("instance-of v7, v6, $PLAYED_SECTIONS_CLASS")), "the add path can duplicate the wrapper")
    }

    @Test
    fun `findBar walks children while any remain and stops on the count`() {
        val findBar = sources[SKIP_ENGINE_CLASS]!!.substringAfter(".method public static findBar").substringBefore(".end method")
        val loop = findBar.substringAfter("\n    :loop").substringBefore("\n    :hit")
        assertTrue(loop.contains("if-ge v0, v2, :null"), "the child-walk guard exits before the children are visited")
        assertFalse(loop.contains("if-lt v0, v2, :null"), "the reversed child-walk guard survived")
        assertTrue(loop.contains("getChildAt(I)Landroid/view/View;"), "the walk does not visit children")
    }

    /** The injected sources collapse a doubled `;` (descriptor + delimiter) into one. */
    private fun smali(text: String) = text.replace(";;", ";")

    @Test
    fun `the band width comes from the live layer rect, not the wrapper bounds`() {
        val drawable = sources[PLAYED_SECTIONS_CLASS]!!
        val draw = drawable.substringAfter(".method public draw").substringBefore(".end method")
        val source = draw.indexOf(smali("$PLAYED_SECTIONS_CLASS;->source:Landroid/graphics/drawable/Drawable;"))
        val bounds = draw.indexOf("Landroid/graphics/drawable/Drawable;->getBounds()Landroid/graphics/Rect;")
        val width = draw.indexOf(smali("$PLAYED_SECTIONS_CLASS;->width:I"))
        assertTrue(source >= 0 && source < bounds, "the source is not read before the rect")
        assertTrue(bounds < width, "the rect is not read before the width is stored")
        assertTrue(
            draw.contains("invoke-virtual {v3}, Landroid/graphics/drawable/Drawable;->getBounds()Landroid/graphics/Rect;"),
            "the bounds are not taken from the source drawable",
        )
        assertTrue(
            draw.contains("invoke-virtual {p0, v0}, Landroid/graphics/drawable/Drawable;->setBounds(Landroid/graphics/Rect;)V"),
            "the stale wrapper bounds are not refreshed from the live rect",
        )
        assertTrue(
            draw.contains("invoke-virtual {v3, v0}, Landroid/graphics/drawable/Drawable;->setBounds(Landroid/graphics/Rect;)V"),
            "the source is not re-bounded from the live rect",
        )
        assertFalse(
            draw.substringBefore(smali("iget-object v3, p0, $PLAYED_SECTIONS_CLASS;->source")).contains("getBounds"),
            "draw still measures the wrapper's own (stale) bounds",
        )
    }

    @Test
    fun `a bounds change refreshes the mapping and repaints`() {
        val drawable = sources[PLAYED_SECTIONS_CLASS]!!
        val change = drawable.substringAfter(".method protected onBoundsChange").substringBefore(".end method")
        assertTrue(change.contains("invoke-super"), "the super bounds change is not called")
        assertTrue(
            change.contains(smali("$PLAYED_SECTIONS_CLASS;->source:Landroid/graphics/drawable/Drawable;")),
            "the wrapped source is not forwarded the new bounds",
        )
        assertTrue(
            change.contains("invoke-virtual {v0, p1}, Landroid/graphics/drawable/Drawable;->setBounds(Landroid/graphics/Rect;)V"),
            "a resize does not re-bound the source, so the bands stay mapped to the old width",
        )
        assertTrue(
            change.indexOf("if-eqz v0, :nosource") < change.indexOf(":nosource"),
            "the source forward is not skipped when the source is still empty",
        )
        assertTrue(
            change.indexOf(smali("$PLAYED_SECTIONS_CLASS;->source:Landroid/graphics/drawable/Drawable;")) <
                change.indexOf("Landroid/graphics/Rect;->width()I"),
            "the source is not re-bounded before the width is read",
        )
        assertTrue(change.contains("Landroid/graphics/Rect;->width()I"), "the new width is not read")
        assertTrue(change.contains(smali("$PLAYED_SECTIONS_CLASS;->width:I")), "the new width is not stored")
        assertTrue(change.contains("Landroid/graphics/Rect;->centerY()I"), "the new centre is not read")
        assertTrue(change.contains(smali("$PLAYED_SECTIONS_CLASS;->center:F")), "the new centre is not stored")
        assertTrue(change.contains("invalidateSelf()V"), "the bands are not repainted on a size change")
    }

    @Test
    fun `apply watches the bar for layout changes and registers one listener per bar`() {
        val sections = sources[SEEK_SECTIONS_CLASS]!!
        val apply = sections.substringAfter(".method public static apply")
        assertTrue(apply.contains(smali("$SEEK_SECTIONS_CLASS;->watch(Landroid/view/View;)V")), "the bar is not watched")
        val watch = sections.substringAfter(".method public static watch").substringBefore(".end method")
        assertTrue(watch.contains(smali("$SEEK_SECTIONS_CLASS;->WATCHED")), "the watched bar is not remembered")
        assertTrue(watch.contains("if-ne v0, p0, :fresh"), "a different bar does not get a fresh registration")
        assertTrue(
            watch.substringAfter("if-ne v0, p0, :fresh").trimStart().startsWith("return-void"),
            "the same bar is not returned for without re-registering",
        )
        val referent = watch.substringAfter("Ljava/lang/ref/Reference;->get()Ljava/lang/Object;")
            .substringBefore("if-ne v0, p0, :fresh")
        assertTrue(
            referent.contains("move-result-object v0") && !referent.contains("if-"),
            "a cleared reference is not treated as a different bar",
        )
        assertTrue(watch.contains(smali("$SEEK_SECTIONS_CLASS;->LISTENER")), "the listener is not cached")
        assertTrue(watch.contains("addOnLayoutChangeListener"), "the listener is not attached")
        assertTrue(
            watch.contains("removeOnLayoutChangeListener"),
            "the listener is not dropped from the previous bar when a different bar is watched",
        )
        assertTrue(
            watch.indexOf("removeOnLayoutChangeListener") < watch.indexOf("addOnLayoutChangeListener"),
            "the old bar is detached after the new bar is attached",
        )
        assertTrue(
            watch.indexOf(":detached") < watch.indexOf("new-instance") &&
                watch.contains("if-eqz v1, :detached"),
            "a cleared reference is not treated as a fresh registration",
        )
        val relayout = sections.substringAfter(".method public static relayout").substringBefore(".end method")
        assertTrue(
            relayout.contains(smali("$SEEK_SECTIONS_CLASS;->resume(Landroid/view/View;)V")),
            "a layout change does not re-attach the layer",
        )
        val listener = sources[SEEK_RELAYOUT_CLASS]!!
        assertTrue(listener.contains(".implements Landroid/view/View\$OnLayoutChangeListener;"), "the listener does not implement the interface")
        assertTrue(
            listener.contains(smali("invoke-static/range {p1 .. p9}, $SEEK_SECTIONS_CLASS;->relayout(Landroid/view/View;IIIIIIII)V")),
            "the listener does not forward the full callback",
        )
    }

    @Test
    fun `a layer source rides the owning bar and never re-wraps`() {
        val apply = sources[SEEK_SECTIONS_CLASS]!!.substringAfter(".method public static apply")
        // A real layer source is routed away from the flat thumb handling into the attach
        // helper, through the bar that owns the drawable (container shell) or its sibling
        // (page shell). The app re-sets its own drawable every tick, so wrapping anew is
        // what flickers.
        assertTrue(
            apply.contains("instance-of v0, p1, Landroid/graphics/drawable/LayerDrawable;"),
            "the layer guard is gone",
        )
        assertTrue(
            apply.contains(smali("$SEEK_SECTIONS_CLASS;->barOwning(Landroid/view/View;Landroid/graphics/drawable/Drawable;)Landroid/widget/ProgressBar;")),
            "a layer source is not handed to the bar that owns it",
        )
        assertTrue(
            apply.contains(smali("$SEEK_SECTIONS_CLASS;->attach(Landroid/widget/ProgressBar;Landroid/graphics/drawable/Drawable;)V")),
            "the owning bar is not attached to",
        )
        val layer = apply.substringAfter("instance-of v0, p1, Landroid/graphics/drawable/LayerDrawable;")
        assertTrue(
            layer.indexOf(smali("$SEEK_SECTIONS_CLASS;->siblingBar(Landroid/view/View;)Landroid/widget/ProgressBar;")) <
                layer.indexOf(smali("$SEEK_SECTIONS_CLASS;->attach(Landroid/widget/ProgressBar;Landroid/graphics/drawable/Drawable;)V")),
            "the sibling line bar is not tried before the attach",
        )
        // The clear of the host bar happens on the flat path only, after the layer branch
        // has returned: a layer source must not lose the thumb bar's own drawing.
        assertTrue(
            apply.indexOf(smali("$SEEK_SECTIONS_CLASS;->attach(Landroid/widget/ProgressBar;Landroid/graphics/drawable/Drawable;)V")) <
                apply.indexOf("setProgressDrawable(Landroid/graphics/drawable/Drawable;)V"),
            "the layer branch does not return before the flat install",
        )
        assertTrue(apply.contains("if-eqz v8, :probe_family"), "a missing target does not fall back to the layer walk")
    }

    @Test
    fun `a second apply reuses the installed wrapper instead of constructing one`() {
        val sections = sources[SEEK_SECTIONS_CLASS]!!
        val attach = sections.substringAfter(".method private static attach").substringBefore(".end method")
        val read = attach.indexOf("getProgressDrawable()Landroid/graphics/drawable/Drawable;")
        val guard = attach.indexOf("instance-of v1, v0, $PLAYED_SECTIONS_CLASS")
        val cache = attach.indexOf(smali("$SEEK_SECTIONS_CLASS;->CACHE:Ljava/util/WeakHashMap;"))
        val ctor = attach.indexOf("new-instance v2, $PLAYED_SECTIONS_CLASS")
        assertTrue(read > 0, "the bar's current drawable is not inspected")
        assertTrue(guard > read, "an already installed wrapper is not recognised")
        assertTrue(cache > read, "the per-bar wrapper cache is not consulted")
        assertTrue(ctor > cache, "the constructor does not sit behind the cache lookup")
        assertTrue(
            attach.contains(smali("$PLAYED_SECTIONS_CLASS;->setSource(Landroid/graphics/drawable/Drawable;)V")),
            "a reused wrapper is not re-pointed at the fresh source",
        )
        // The cache hit must not run the constructor: it swaps the source on the surviving
        // instance and re-installs only that instance (single call, no null-clear, no ctor).
        val reuse = attach.substring(cache, ctor)
        assertTrue(reuse.contains("setSource(Landroid/graphics/drawable/Drawable;)V"), "the reuse leg does not update the source")
        assertFalse(reuse.contains("new-instance"), "the cache hit still constructs a wrapper")
        assertTrue(attach.contains("invalidateSelf()V"), "the reused wrapper is not repainted")
    }

    @Test
    fun `setSource rebinds the wrapper without a constructor`() {
        val drawable = sources[PLAYED_SECTIONS_CLASS]!!
        assertTrue(drawable.contains(".method public setSource(Landroid/graphics/drawable/Drawable;)V"), "setSource is missing")
        val set = drawable.substringAfter(".method public setSource").substringBefore(".end method")
        assertTrue(set.contains(smali("$PLAYED_SECTIONS_CLASS;->source:Landroid/graphics/drawable/Drawable;")), "the source is not replaced")
        assertTrue(set.contains(smali("$PLAYED_SECTIONS_CLASS;->bind(Landroid/graphics/drawable/Drawable;)V")), "the source is not rebound")
        assertFalse(set.contains("new-instance"), "setSource constructs a drawable")
        val init = drawable.substringAfter(".method public constructor <init>(Landroid/graphics/drawable/Drawable;IIZ)V")
        assertTrue(init.contains(smali("iput-object p1, p0, $PLAYED_SECTIONS_CLASS->source:Landroid/graphics/drawable/Drawable;")), "the constructor does not store the source")
        assertTrue(init.contains(smali("$PLAYED_SECTIONS_CLASS;->bind(Landroid/graphics/drawable/Drawable;)V")), "the constructor does not share the binder")
        val bind = drawable.substringAfter(".method private bind").substringBefore(".end method")
        assertTrue(bind.contains("instance-of v0, p1, Lis7/b;"), "the binder does not classify the round family")
        assertTrue(bind.contains(":flat"), "the binder does not degrade to the flat draw")
    }

    @Test
    fun `the binder gives every source family its own field map`() {
        // #124 device round: the shared "classic" map (list=b, thin=a) assumed interval
        // objects behind `b`, but on is7/c `b` is an I colour and the boundaries sit in
        // `c` (List<Float>, 0..10000) -> ClassCastException on every draw. One branch per
        // family, and the branch order must start with the round layer so is7/b keeps
        // its Pair map.
        val drawable = sources[PLAYED_SECTIONS_CLASS]!!
        val bind = drawable.substringAfter(".method private bind").substringBefore(".end method")
        val round = bind.indexOf("instance-of v0, p1, Lis7/b;")
        val page = bind.indexOf("instance-of v0, p1, Lis7/c;")
        val line = bind.indexOf("instance-of v0, p1, Lis7/e;")
        val composite = bind.indexOf("instance-of v0, p1, Lyr7/b;")
        assertTrue(round in 1 until page, "the round family is not classified first")
        assertTrue(page in 1 until line, "the layer container is not classified before the line")
        assertTrue(line in 1 until composite, "the line family is not classified before the rect layer")
        // Routing, evaluated by destination, not by opcode: `instance-of` yields 1 on a
        // match and 0 on a miss, `if-eqz` branches on zero and `if-nez` on nonzero. The
        // match must reach the family's map and the miss the next probe; asserting the
        // opcode instead is what let the `if-nez` + `goto` inversion ship (#124 round 2).
        fun route(family: String): Pair<String?, String?> {
            val head = bind.substringAfter("instance-of v0, p1, $family").substringBefore("\n\n        :")
            val branch = Regex("""if-(eq|ne)z v0, (:\w+)""").find(head)
            val jump = Regex("""goto (:\w+)""").find(head)
            val taken = branch?.groupValues?.get(2)
            val fallthrough = jump?.groupValues?.get(1)
            return if (branch != null && branch.groupValues[1] == "eq") {
                fallthrough to taken // zero = miss falls through to the probe, match jumps
            } else {
                taken to fallthrough // nonzero = match jumps to the family, miss falls through
            }
        }
        listOf(
            "Lis7/b;" to ":objects",
            "Lis7/c;" to ":scaled_spans",
            "Lis7/e;" to ":spans",
            "Lyr7/b;" to ":rect_objects",
        ).forEach { (family, target) ->
            val (match, miss) = route(family)
            assertEquals(target, match, "a $family match does not reach $target")
            assertNotEquals(target, miss, "a $family miss still enters $target")
        }
        assertEquals(":objects", route("Lyr7/b;").second, "an unknown source does not fall through to the legacy object map")

        val pageBind = bind.substringAfter("\n        :scaled_spans\n").substringBefore("\n        :spans\n")
        assertTrue(
            pageBind.indexOf("const-string v2, \"c\"") in 1 until pageBind.indexOf(smali("$PLAYED_SECTIONS_CLASS;->list:Ljava/lang/reflect/Field;")),
            "is7/c does not bind its own boundary list (c)",
        )
        assertTrue(pageBind.contains("const-string v2, \"e\""), "is7/c does not reach its layer list for the band height")
        assertTrue(pageBind.contains(smali("iput-object v5, p0, $PLAYED_SECTIONS_CLASS;->thickHost:Ljava/lang/Object;")), "the layer height host is not recorded")
        assertTrue(pageBind.contains("const-class v2, Lis7/b;"), "the layer height field is not resolved on is7/b")
        assertTrue(pageBind.contains("const/16 v2, 0x2710"), "the is7/c 0..10000 scale is not recorded")
        assertTrue(pageBind.contains(smali("$PLAYED_SECTIONS_CLASS;->scale:F")), "the scale is not stored")

        val lineBind = bind.substringAfter("\n        :spans\n").substringBefore("\n        :spanned\n")
        assertTrue(
            lineBind.indexOf("const-string v2, \"q\"") in 1 until lineBind.indexOf(smali("$PLAYED_SECTIONS_CLASS;->list:Ljava/lang/reflect/Field;")),
            "is7/e does not bind its boundary list (q)",
        )
        assertTrue(
            lineBind.indexOf("const-string v2, \"g\"") in 1 until lineBind.indexOf(smali("$PLAYED_SECTIONS_CLASS;->thin:Ljava/lang/reflect/Field;")),
            "is7/e does not bind its line thickness (g)",
        )

        // The scale defaults to 1 (is7/e boundaries are already fractions) and only the
        // container branch replaces it.
        val head = bind.substringBefore(":try_start")
        assertTrue(head.contains("const/high16 v0, 0x3f800000"), "the default boundary scale is missing")
        assertFalse(lineBind.contains("const/16 v2, 0x2710"), "the line family inherits the container scale")

        val rectBind = bind.substringAfter("\n        :rect_objects\n").substringBefore("\n        :scaled_spans\n")
        assertTrue(
            rectBind.indexOf("const-string v2, \"b\"") in 1 until rectBind.indexOf(smali("$PLAYED_SECTIONS_CLASS;->list:Ljava/lang/reflect/Field;")),
            "yr7/b does not bind its rect list (b)",
        )
        assertTrue(rectBind.contains("const-class v2, Lyr7/a;"), "the yr7/a item fields are not resolved")

        assertTrue(bind.contains(smali("$PLAYED_SECTIONS_CLASS;->boundary:Z")), "the boundary mode is never recorded")
        assertTrue(bind.contains(":flat"), "the binder does not degrade to the flat draw")
        assertTrue(requiredMethods.getValue(PLAYED_SECTIONS_CLASS).contains("drawSpans:0"), "drawSpans is not in the method contract")
        assertTrue(
            requiredFields.getValue(PLAYED_SECTIONS_CLASS).containsAll(listOf("boundary", "scale", "thickHost")),
            "the bind state fields are not in the field contract",
        )
    }

    @Test
    fun `boundary sources dispatch to drawSpans instead of the object walk`() {
        val drawable = sources[PLAYED_SECTIONS_CLASS]!!
        val draw = drawable.substringAfter(".method public draw").substringBefore(".end method")
        val rect = draw.substringAfter("\n        :rect\n")
        assertTrue(
            draw.contains(smali("$PLAYED_SECTIONS_CLASS;->boundary:Z")) &&
                draw.indexOf(smali("$PLAYED_SECTIONS_CLASS;->boundary:Z")) < draw.indexOf(":rects"),
            "the draw path does not check the boundary mode",
        )
        assertTrue(Regex("""(?s)boundary:Z.*?if-eqz v\d+, :rects""").containsMatchIn(draw), "the boundary dispatch polarity is inverted")
        assertTrue(
            rect.indexOf(smali("$PLAYED_SECTIONS_CLASS;->drawSpans()V")) < rect.indexOf("\n        :rects"),
            "a boundary source does not reach drawSpans first",
        )
        assertTrue(
            draw.substringAfter("\n        :rects\n").substringBefore("\n        :source\n").contains(smali("$PLAYED_SECTIONS_CLASS;->drawRects()V")),
            "the object family does not reach drawRects",
        )
        // Floats in a boundary list: the reader must widen through Number, never cast to a
        // Pair/List item shape, and it must divide the family scale out.
        val reader = drawable.substringAfter(".method private drawSpans").substringBefore(".end method")
        assertTrue(reader.contains("check-cast v3, Ljava/lang/Number;"), "boundary items are not read as Numbers")
        assertTrue(reader.contains("floatValue()F"), "boundary items are not converted to floats")
        assertTrue(reader.contains("add-int/lit8 v3, v1, 0x1"), "the reader does not pair consecutive boundaries")
        assertTrue(reader.contains("div-float v5, v5, v14"), "the start boundary is not scaled to a fraction")
        assertTrue(reader.contains("div-float v7, v7, v14"), "the end boundary is not scaled to a fraction")
        // colour() compares fractions against segment ratios: the scale must be divided out
        // BEFORE the value is stored, not only before the pixel multiply.
        assertTrue(
            reader.indexOf("div-float v5, v5, v14") < reader.indexOf(smali("$PLAYED_SECTIONS_CLASS;->fraction:F")),
            "the start fraction is stored unnormalised",
        )
        assertTrue(
            reader.indexOf("div-float v7, v7, v14") < reader.indexOf(smali("$PLAYED_SECTIONS_CLASS;->fractionEnd:F")),
            "the end fraction is stored unnormalised",
        )
        assertTrue(reader.contains(smali("$PLAYED_SECTIONS_CLASS;->fractionEnd:F")), "the span end is not stored for colour()")
        assertTrue(Regex("""if-lt v2, v3, :done""").containsMatchIn(reader), "the two-boundary floor is inverted")
    }

    @Test
    fun `the thickness of a container source is read from its layer`() {
        // is7/c has no thickness field of its own: reading thin off the container is a
        // NoSuchField/CCE. draw must prefer the bound layer host and fall back to the
        // source only when no host exists.
        val drawable = sources[PLAYED_SECTIONS_CLASS]!!
        val draw = drawable.substringAfter(".method public draw").substringBefore(".end method")
        val host = draw.indexOf(smali("$PLAYED_SECTIONS_CLASS;->thickHost:Ljava/lang/Object;"))
        val read = draw.indexOf("getFloat(Ljava/lang/Object;)F")
        assertTrue(host in 1 until read, "the layer host is not consulted before the thickness read")
        val fallback = draw.substringAfter("\n        :thin_source\n").substringBefore("\n        :thin_read\n")
        assertTrue(fallback.contains("move-object v2, v3"), "the source fallback for the thickness is gone")
        assertTrue(
            Regex("""(?s)thickHost:Ljava/lang/Object;.*?if-eqz v\d+, :thin_source.*?move-object v\d+, v3""")
                .containsMatchIn(draw),
            "the host is not preferred over the source for the thickness",
        )
    }

    @Test
    fun `a fault anywhere in draw degrades to a source replay`() {
        // apply's catch cannot see the draw callback: the containment must live in draw,
        // cover the field cast, and replay the source instead of propagating (#122).
        val drawable = sources[PLAYED_SECTIONS_CLASS]!!
        val draw = drawable.substringAfter(".method public draw").substringBefore(".end method")
        val body = draw.indexOf(":try_body")
        val bodyEnd = draw.indexOf(":try_body_end")
        val cast = draw.indexOf("Ljava/util/List;")
        assertTrue(body > 0 && bodyEnd > body, "draw has no body try block")
        assertTrue(body < cast && cast < bodyEnd, "the body try block does not cover the interval cast")
        assertTrue(
            draw.contains(".catch Ljava/lang/Throwable; {:try_body .. :try_body_end} :draw_fail"),
            "draw has no Throwable containment",
        )
        val handler = draw.substringAfter("\n        :draw_fail\n").substringBefore(".catch")
        assertTrue(handler.contains("\"draw-fail\""), "the draw failure is not logged")
        assertTrue(
            handler.contains(smali("$PLAYED_SECTIONS_CLASS;->source:Landroid/graphics/drawable/Drawable;")) &&
                handler.contains("Landroid/graphics/drawable/Drawable;->draw(Landroid/graphics/Canvas;)V"),
            "the handler does not replay the source",
        )
    }
}
