package app.revanced.patches.vkvideo.sponsorskip

import app.revanced.com.android.tools.smali.dexlib2.mutable.MutableMethod
import app.revanced.patcher.extensions.addInstruction
import app.revanced.patcher.extensions.addInstructions
import app.revanced.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.Opcode
import app.revanced.patches.vkvideo.settings.parameterWidth

val sponsorSkipPatch = bytecodePatch(
    name = "SponsorSkip",
    description = "Detects sponsor, self-promo and intro segments in a video's official episodes and " +
        "skips them automatically or offers a skip button, per category.",
) {
    compatibleWith("com.vk.vkvideo")

    apply {
        LebedevRules.verify()
        val api = resolveAutoPlayApi(classDefs.toList()).also { autoPlayApi = it }
        injectSponsorSkipClasses(this, api)

        // After the host's own `iput-object` of the video into the controller field: the
        // hook and the engine read that field as the truth, so it must already hold the
        // hand-off's video when the hook runs (#103).
        sponsorSkipVideoHandoffFingerprint.method.insertCall(
            "$SKIP_ENGINE_CLASS->onVideoChanged(${api.controller}$VIDEO_FILE_TYPE)V",
            index = 1,
        )
        sponsorSkipViewAttachedFingerprint.method.insertCall(
            "$SKIP_ENGINE_CLASS->onViewAttached(${api.controller}Landroid/view/View;)V",
        )
        sponsorSkipViewSetupFingerprint.method.insertCall(
            "$SKIP_ENGINE_CLASS->onViewAttached(${api.controller}Landroid/view/View;)V",
        )
        sponsorSkipHolderFingerprint.method.insertCall(
            "$SKIP_ENGINE_CLASS->onViewAttached(${api.controller}Landroid/view/View;)V",
            width = 2,
        )
        sponsorSkipReleaseFingerprint.method.insertCall(
            "$SKIP_ENGINE_CLASS->onRelease(${api.controller})V",
        )
        sponsorSkipSeekFingerprint.method.insertBeforeReturns(
            "invoke-static {v3, v4, v5}, $SKIP_ENGINE_CLASS->onSeek(Ljava/lang/Object;J)V",
        )
        sponsorSkipSectionDrawableFingerprint.method.insertBeforeReturns(
            "invoke-static {p0, p1}, $SEEK_SECTIONS_CLASS->apply(Landroid/view/View;Landroid/graphics/drawable/Drawable;)V",
        )
        sponsorSkipSectionListFingerprint.method.insertBeforeReturns(
            // The install argument pair is the PLAYING video's own timeline: the length
            // and the episode boundary list (#120 resume). It runs ahead of the bar field
            // read, so the drawable apply stays three instructions from the return.
            "invoke-static {p1, p2}, $SKIP_ENGINE_CLASS->onSections(ILjava/util/ArrayList;)V",
            "iget-object v0, p0, Lone/video/controls/views/seek/a;->a:Landroidx/appcompat/widget/AppCompatSeekBar;",
            "invoke-virtual {v0}, Landroid/widget/ProgressBar;->getProgressDrawable()Landroid/graphics/drawable/Drawable;",
            "move-result-object v1",
            "invoke-static {v0, v1}, $SEEK_SECTIONS_CLASS->apply(Landroid/view/View;Landroid/graphics/drawable/Drawable;)V",
        )
    }
}

/**
 * Inserts [instructions] before every `RETURN_VOID` of this method. The bodies are
 * post-body at that point, so they may clobber locals; the frame stays as is.
 */
private fun MutableMethod.insertBeforeReturns(vararg instructions: String) {
    val returns = implementation!!.instructions.filter { it.opcode == Opcode.RETURN_VOID }
    check(returns.isNotEmpty()) { "${definingClass}->$name has no return" }
    val block = instructions.joinToString("\n")
    returns.forEach { addInstructions(implementation!!.instructions.indexOf(it), block) }
}

/**
 * Inserts a static call that forwards every incoming argument (receiver
 * included) of this method at [index]. The insert adds no registers, so the
 * parameter window of the original body stays where it is.
 */
private fun MutableMethod.insertCall(target: String, width: Int? = null, index: Int = 0) {
    val count = width ?: parameterWidth(this)
    val first = implementation!!.registerCount - parameterWidth(this)
    check(first + count <= 16) { "${definingClass}->$name: parameter window does not fit a 4-bit invoke" }
    val registers = (0 until count).joinToString(", ") { "v${first + it}" }
    addInstruction(index, "invoke-static {$registers}, $target")
}
