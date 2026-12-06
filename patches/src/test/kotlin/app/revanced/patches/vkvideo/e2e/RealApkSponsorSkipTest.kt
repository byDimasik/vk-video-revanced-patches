package app.revanced.patches.vkvideo.e2e

import app.revanced.patcher.patch.BytecodePatchContext
import app.revanced.patches.vkvideo.sponsorskip.SEEK_BAR_ID
import app.revanced.patches.vkvideo.sponsorskip.SEEK_BAR_VIEW_ID
import app.revanced.patches.vkvideo.sponsorskip.autoPlayApi
import app.revanced.patches.vkvideo.sponsorskip.resolveAutoPlayApi
import app.revanced.patches.vkvideo.sponsorskip.sponsorSkipSectionListFingerprint
import app.revanced.patches.vkvideo.sponsorskip.SKIP_ENGINE_CLASS
import app.revanced.patches.vkvideo.sponsorskip.SKIP_MAIN_CLASS
import app.revanced.patches.vkvideo.sponsorskip.SKIP_STATE_CLASS
import app.revanced.patches.vkvideo.sponsorskip.sponsorSkipSectionDrawableFingerprint
import app.revanced.patches.vkvideo.sponsorskip.sponsorSkipPatch
import app.revanced.patches.vkvideo.sponsorskip.sponsorSkipReleaseFingerprint
import app.revanced.patches.vkvideo.sponsorskip.sponsorSkipSeekFingerprint
import app.revanced.patches.vkvideo.sponsorskip.sponsorSkipVideoHandoffFingerprint
import app.revanced.patches.vkvideo.sponsorskip.sponsorSkipHolderFingerprint
import app.revanced.patches.vkvideo.sponsorskip.sponsorSkipViewAttachedFingerprint
import app.revanced.patches.vkvideo.sponsorskip.sponsorSkipViewSetupFingerprint
import app.revanced.patches.vkvideo.util.PatchTestUtil.applyPatches
import app.revanced.patches.vkvideo.util.PatchTestUtil.createBytecodeContext
import app.revanced.patches.vkvideo.util.PatchTestUtil.getInstructions
import app.revanced.patches.vkvideo.util.PatchTestUtil.getMethod
import app.revanced.patches.vkvideo.util.PatchTestUtil.initializeCache
import app.revanced.patches.vkvideo.util.PatchTestUtil.matchOrNull
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.opentest4j.AssertionFailedError
import java.io.File
import java.nio.file.Files

class RealApkSponsorSkipTest {

    private fun findApkFile(): File? {
        val candidateDirs = listOf(
            File(".cache"),
            File("/app/.cache"),
            File("../.cache"),
        )
        return candidateDirs.asSequence()
            .filter { it.isDirectory }
            .flatMap { it.listFiles { f -> f.isFile && f.name.matches(Regex("vkvideo-\\d+\\.\\d+(-\\d+)?\\.apk")) }?.asSequence() ?: emptySequence() }
            .maxByOrNull { it.lastModified() }
    }

    @Test
    fun testHooksOnRealApk() {
        val apkFile = findApkFile()
        val isStrictE2e = System.getProperty("vkvideo.e2e") == "true" || System.getenv("VKVIDEO_E2E") == "true"

        if (isStrictE2e) {
            check(apkFile != null && apkFile.exists()) {
                "VK Video target APK snapshot (vkvideo-*.apk) not found in .cache"
            }
        } else {
            assumeTrue(
                apkFile != null && apkFile.exists(),
                "Skipping RealApkSponsorSkipTest: VK Video target APK snapshot not found in .cache",
            )
        }

        val patchedDir = Files.createTempDirectory("patched-sponsorskip-test").toFile().apply { deleteOnExit() }
        val constructor = BytecodePatchContext::class.java.getDeclaredConstructor(File::class.java, File::class.java)
        constructor.isAccessible = true
        val context = constructor.newInstance(apkFile, patchedDir)
        context.initializeCache()
        // The controller interface is resolved by the patch; matching its fingerprints
        // directly here would otherwise depend on another test having run first.
        autoPlayApi = resolveAutoPlayApi(context.classDefs.toList())

        assertNotNull(sponsorSkipVideoHandoffFingerprint.matchOrNull(context), "video handoff not found")
        assertNotNull(sponsorSkipViewAttachedFingerprint.matchOrNull(context), "view attach not found")
        assertNotNull(sponsorSkipViewSetupFingerprint.matchOrNull(context), "view setup not found")
        assertNotNull(sponsorSkipHolderFingerprint.matchOrNull(context), "preview attach not found")
        assertNotNull(sponsorSkipReleaseFingerprint.matchOrNull(context), "release not found")

        val seek = sponsorSkipSeekFingerprint.matchOrNull(context)
        assertNotNull(seek, "seek entry not found")
        assertEquals(1, seek!!.method.implementation!!.instructions.count { it.opcode == Opcode.RETURN_VOID }, "the seek entry gained a return")

        applyPatches(context, sponsorSkipPatch)

        assertHook(sponsorSkipVideoHandoffFingerprint.getMethod(context), "onVideoChanged", 3, 4, at = 1)
        assertHook(sponsorSkipViewAttachedFingerprint.getMethod(context), "onViewAttached", 2, 3)
        assertHook(sponsorSkipViewSetupFingerprint.getMethod(context), "onViewAttached", 1, 2)
        assertHook(sponsorSkipHolderFingerprint.getMethod(context), "onViewAttached", 3, 4)
        assertHook(sponsorSkipReleaseFingerprint.getMethod(context), "onRelease", 2, null)

        // The UserId getter was renamed P0 -> O0 in 1.171 and P0 is now an unrelated `int`
        // getter in 2.0 with the real one renamed to Q0; the engine must call the real one,
        // and every other app reference must still resolve by signature.
        val engine = context.classDefs.first { it.type.startsWith("$SKIP_ENGINE_CLASS") }
        val videoRefs = engine.methods.flatMap { it.implementation?.instructions?.toList().orEmpty() }
            .mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
            .filter { it.definingClass == "Lcom/vk/dto/common/VideoFile;" }
            .map { it.name to it.returnType.toString() }
        assertTrue(
            videoRefs.contains("Q0" to "Lcom/vk/dto/common/id/UserId;"),
            "SkipEngine must call VideoFile.Q0()Lcom/vk/dto/common/id/UserId;, saw $videoRefs",
        )
        assertTrue(videoRefs.none { it.first == "P0" }, "stale VideoFile.P0 reference survived the remap: $videoRefs")
        val checked = context.assertInjectedReferencesResolve()
        assertTrue(checked > 25, "reference sweep must cover the injected engine, only $checked checked")

        // The engine's exit shape is the branch topology the JVM tests pin; a drifted
        // target turns into a count change here, and a remapped signature turns into a
        // sweep miss above.
        val skipMethod = engine.methods.first { it.name == "skip" }
        assertEquals("V", skipMethod.returnType.toString(), "skip changed shape")
        assertEquals(
            listOf(SKIP_STATE_CLASS, "I", "Z"),
            skipMethod.parameterTypes.map { it.toString() },
            "skip parameters changed shape",
        )
        assertEquals(
            2,
            skipMethod.implementation!!.instructions.count { it.opcode == Opcode.RETURN_VOID },
            "skip must keep exactly the two exit paths",
        )
        val evaluateMethod = engine.methods.first { it.name == "evaluate" }
        assertEquals(
            4,
            evaluateMethod.implementation!!.instructions.count { it.opcode == Opcode.RETURN },
            "evaluate must keep exactly the four exit paths",
        )

        val seekInstructions = seek.method.getInstructions()
        val seekAt = seekInstructions.indexOfFirst { it.opcode == Opcode.RETURN_VOID } - 1
        val seekHook = seekInstructions[seekAt] as FiveRegisterInstruction
        assertEquals(Opcode.INVOKE_STATIC, seekHook.opcode, "the seek hook is not before the return")
        assertEquals(3, seekHook.registerC)
        assertEquals(4, seekHook.registerD)
        assertEquals(5, seekHook.registerE)
        assertEquals(Opcode.RETURN_VOID, seekInstructions[seekAt + 1].opcode)
    }

    @Test
    fun testInjectedMainGuardOnRealApk() {
        val apkFile = findApkFile()
        val isStrictE2e = System.getProperty("vkvideo.e2e") == "true" || System.getenv("VKVIDEO_E2E") == "true"

        if (isStrictE2e) {
            check(apkFile != null && apkFile.exists()) {
                "VK Video target APK snapshot (vkvideo-*.apk) not found in .cache"
            }
        } else {
            assumeTrue(
                apkFile != null && apkFile.exists(),
                "Skipping RealApkSponsorSkipTest: VK Video target APK snapshot not found in .cache",
            )
        }

        val patchedDir = Files.createTempDirectory("patched-main-guard-test").toFile().apply { deleteOnExit() }
        val constructor = BytecodePatchContext::class.java.getDeclaredConstructor(File::class.java, File::class.java)
        constructor.isAccessible = true
        val context = constructor.newInstance(apkFile, patchedDir)
        context.initializeCache()
        autoPlayApi = resolveAutoPlayApi(context.classDefs.toList())

        // The guard changes nothing about the hooked bodies except a prepended call,
        // so every exit count must survive.
        val hooked = listOf(
            sponsorSkipVideoHandoffFingerprint.getMethod(context),
            sponsorSkipReleaseFingerprint.getMethod(context),
            sponsorSkipSeekFingerprint.getMethod(context),
            sponsorSkipViewAttachedFingerprint.getMethod(context),
            sponsorSkipViewSetupFingerprint.getMethod(context),
            sponsorSkipHolderFingerprint.getMethod(context),
        )
        val exits = hooked.map { method -> method.getInstructions().count { it.opcode == Opcode.RETURN_VOID } }

        applyPatches(context, sponsorSkipPatch)

        hooked.zip(exits).forEach { (method, expected) ->
            assertEquals(
                expected,
                method.getInstructions().count { it.opcode == Opcode.RETURN_VOID },
                "${method.definingClass}->${method.name}: the hook changed the exit count",
            )
        }

        val engine = context.classDefs.first { it.type == SKIP_ENGINE_CLASS }
        listOf("onVideoChanged", "onRelease", "onSeek").forEach { name ->
            val instructions = engine.methods.first { it.name == name }.implementation!!.instructions.toList()
            val guardAt = instructions.indexOfFirst {
                (it as? ReferenceInstruction)?.reference?.toString() == "$SKIP_ENGINE_CLASS->onMain()Z"
            }
            assertTrue(guardAt >= 0, "$name has no guard")
            assertEquals(Opcode.INVOKE_STATIC, instructions[guardAt].opcode)
            val before = instructions.take(guardAt).mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
                .filterNot { it.name == "log" || it.definingClass == "Ljava/lang/StringBuilder;" }
            assertTrue(before.isEmpty(), "$name calls its body before the guard: $before")
            assertEquals(Opcode.MOVE_RESULT, instructions[guardAt + 1].opcode, "$name does not keep the guard result")
            assertEquals(Opcode.IF_NEZ, instructions[guardAt + 2].opcode, "$name does not branch on off-main")
            assertTrue(
                instructions.any {
                    (it as? ReferenceInstruction)?.reference?.toString()?.let { target ->
                        target == "$SKIP_ENGINE_CLASS->postMain(Ljava/lang/Runnable;)V" || target.contains("->postVideo(")
                    } == true
                },
                "$name does not defer off-main",
            )
        }

        // Framework references cannot be resolved against classDefs (the dex does not
        // ship Landroid/os/*), so they are pinned verbatim against the injected code.
        val mainClass = context.classDefs.firstOrNull { it.type == SKIP_MAIN_CLASS }
        assertNotNull(mainClass, "the dispatch class is not injected")
        assertEquals(
            setOf("<init>", "run"),
            mainClass!!.methods.map { it.name }.toSet(),
            "the dispatch class changed shape",
        )
        val injectedReferences = context.classDefs
            .filter { it.type.startsWith("Lapp/revanced/extension/sponsorskip/Skip") }
            .flatMap { it.methods }
            .flatMap { it.implementation?.instructions?.toList().orEmpty() }
            .mapNotNull { (it as? ReferenceInstruction)?.reference?.toString() }
            .toSet()
        listOf(
            "Landroid/os/Looper;->myLooper()Landroid/os/Looper;",
            "Landroid/os/Looper;->getMainLooper()Landroid/os/Looper;",
            "Landroid/os/Handler;-><init>(Landroid/os/Looper;)V",
            "Landroid/os/Handler;->post(Ljava/lang/Runnable;)Z",
        ).forEach { reference ->
            assertTrue(reference in injectedReferences, "the guard reference $reference did not resolve")
        }

        val checked = context.assertInjectedReferencesResolve()
        assertTrue(checked > 25, "reference sweep must still cover the injected engine, only $checked checked")
    }

    @Test
    fun testSeekbarSurfaceOnRealApk() {
        val apkFile = findApkFile()
        val isStrictE2e = System.getProperty("vkvideo.e2e") == "true" || System.getenv("VKVIDEO_E2E") == "true"

        if (isStrictE2e) {
            check(apkFile != null && apkFile.exists()) {
                "VK Video target APK snapshot (vkvideo-*.apk) not found in .cache"
            }
        } else {
            assumeTrue(
                apkFile != null && apkFile.exists(),
                "Skipping RealApkSponsorSkipTest: VK Video target APK snapshot not found in .cache",
            )
        }

        val patchedDir = Files.createTempDirectory("patched-seekbar-test").toFile().apply { deleteOnExit() }
        val constructor = BytecodePatchContext::class.java.getDeclaredConstructor(File::class.java, File::class.java)
        constructor.isAccessible = true
        val context = constructor.newInstance(apkFile, patchedDir)
        context.initializeCache()

        val bar = context.classDefs.firstOrNull { it.type == "Lone/video/controls/view/seekbar/OneVideoSeekBarView;" }
        assertNotNull(bar, "OneVideoSeekBarView not found")
        assertEquals("Landroid/widget/FrameLayout;", bar!!.superclass, "the bar host is no longer a FrameLayout")

        val composite = context.classDefs.firstOrNull { it.type == "Lone/video/controls/view/seekbar/CompositeSeekBarView;" }
        assertNotNull(composite, "CompositeSeekBarView not found")
        assertEquals("Landroid/widget/FrameLayout;", composite!!.superclass)
        assertNotNull(
            composite.methods.firstOrNull {
                it.name == "getProgressSeekBarView" &&
                    it.returnType == "Lone/video/controls/view/seekbar/ProgressSeekBarView;"
            },
            "getProgressSeekBarView no longer returns the progress bar",
        )

        val seekBar = context.classDefs.firstOrNull { it.type == "Landroidx/appcompat/widget/AppCompatSeekBar;" }
        assertNotNull(seekBar, "AppCompatSeekBar not found")
        val onDraw = seekBar!!.methods.firstOrNull { it.name == "onDraw" }
        assertNotNull(onDraw, "AppCompatSeekBar.onDraw not found")
        assertTrue(
            onDraw!!.accessFlags and AccessFlags.FINAL.value != 0,
            "AppCompatSeekBar.onDraw is no longer final, a subclass override would dispatch",
        )

        java.util.zip.ZipFile(apkFile).use { zip ->
            val entry = zip.getEntry("resources.arsc")
            assertNotNull(entry, "resources.arsc missing")
            val names = zip.getInputStream(entry).readBytes().toString(Charsets.ISO_8859_1)
            assertTrue(names.contains("seek_bar_view"), "id/seek_bar_view is gone from the resource table")
            assertTrue(names.contains("seek_bar"), "id/seek_bar is gone from the resource table")

            val layouts = zip.entries().asSequence()
                .filter { it.name.startsWith("res/layout/") && it.name.endsWith(".xml") }
                .map { zip.getInputStream(it).readBytes() }
                .toList()
            listOf(SEEK_BAR_VIEW_ID, SEEK_BAR_ID).forEach { id ->
                assertTrue(layouts.any { containsId(it, id) }, "id ${Integer.toHexString(id)} is not used by any layout")
            }
            assertEquals(SEEK_BAR_VIEW_ID ushr 16, SEEK_BAR_ID ushr 16, "the two ids drifted to different types")
            assertTrue(SEEK_BAR_VIEW_ID != SEEK_BAR_ID)
        }
    }

    @Test
    fun testSectionHostsOnRealApk() {
        val apkFile = findApkFile()
        val isStrictE2e = System.getProperty("vkvideo.e2e") == "true" || System.getenv("VKVIDEO_E2E") == "true"

        if (isStrictE2e) {
            check(apkFile != null && apkFile.exists()) {
                "VK Video target APK snapshot (vkvideo-*.apk) not found in .cache"
            }
        } else {
            assumeTrue(
                apkFile != null && apkFile.exists(),
                "Skipping RealApkSponsorSkipTest: VK Video target APK snapshot not found in .cache",
            )
        }

        val patchedDir = Files.createTempDirectory("patched-sections-test").toFile().apply { deleteOnExit() }
        val constructor = BytecodePatchContext::class.java.getDeclaredConstructor(File::class.java, File::class.java)
        constructor.isAccessible = true
        val context = constructor.newInstance(apkFile, patchedDir)
        context.initializeCache()

        listOf("Lyr7/c;", "Lis7/c;").forEach { descriptor ->
            val drawable = context.classDefs.firstOrNull { it.type == descriptor }
            assertNotNull(drawable, "the section drawable $descriptor is gone")
            assertEquals("Landroid/graphics/drawable/LayerDrawable;", drawable!!.superclass, "$descriptor is no longer a layer list")
            val ids = drawable.methods
                .first { it.name == "<init>" }
                .implementation!!.instructions
                .filter { it.opcode == Opcode.CONST || it.opcode == Opcode.CONST_HIGH16 }
                .mapNotNull { (it as? com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction)?.narrowLiteral }
            assertTrue(ids.contains(0x1020000), "$descriptor lost layer id 0x1020000")
        }

        val pageDrawable = context.classDefs.firstOrNull { it.type == "Lis7/c;" }
        assertNotNull(pageDrawable, "the page section drawable is gone")
        assertNotNull(
            pageDrawable!!.methods.firstOrNull { it.name == "findDrawableByLayerId" },
            "is7/c no longer overrides findDrawableByLayerId, the id lookup shortcut is back",
        )
        val compositeDrawable = context.classDefs.firstOrNull { it.type == "Lyr7/c;" }
        assertNotNull(compositeDrawable, "the composite section drawable is gone")
        assertTrue(
            compositeDrawable!!.methods.none { it.name == "findDrawableByLayerId" },
            "yr7/c gained a findDrawableByLayerId override",
        )

        listOf("Lis7/c;", "Lyr7/c;").forEach { descriptor ->
            val constructor = context.classDefs.first { it.type == descriptor }.methods.first { it.name == "<init>" }
            val instructions = constructor.implementation!!.instructions.toList()
            assertEquals(
                2,
                instructions.count {
                    it.opcode == Opcode.NEW_INSTANCE &&
                        (it as ReferenceInstruction).reference.toString() == "Landroid/graphics/drawable/ClipDrawable;"
                },
                "$descriptor: the clip layers moved",
            )
            val assigned = layerIds(instructions)
            assertEquals(
                listOf(0 to 0x1020000, 1 to 0x102000f, 2 to 0x102000d),
                assigned,
                "$descriptor: the fill layer is no longer index 2 with id 0x102000d",
            )
        }

        val roundDrawable = context.classDefs.first { it.type == "Lis7/b;" }
        listOf("d" to "Ljava/util/List;", "a" to "F", "b" to "F", "e" to "I", "f" to "F").forEach { (name, type) ->
            assertTrue(
                roundDrawable.fields.any { it.name == name && it.type == type },
                "is7/b lost the reflected field $name:$type",
            )
        }
        val rectDrawable = context.classDefs.first { it.type == "Lyr7/b;" }
        listOf("b" to "Ljava/util/List;", "a" to "F").forEach { (name, type) ->
            assertTrue(rectDrawable.fields.any { it.name == name && it.type == type }, "yr7/b lost the reflected field $name:$type")
        }
        val pair = context.classDefs.first { it.type == "Lkotlin/Pair;" }
        assertTrue(pair.fields.any { it.name == "first" } && pair.fields.any { it.name == "second" }, "kotlin/Pair lost first/second")

        val page = context.classDefs.firstOrNull { it.type == "Lone/video/controls/views/seek/a;" }
        assertNotNull(page, "the page-player seek binder is gone")
        assertTrue(
            page!!.fields.any { it.name == "a" && it.type == "Landroidx/appcompat/widget/AppCompatSeekBar;" },
            "the page-player bar field moved",
        )

        assertNotNull(sponsorSkipSectionDrawableFingerprint.matchOrNull(context), "composite section install not found")
        assertNotNull(sponsorSkipSectionListFingerprint.matchOrNull(context), "page section install not found")

        applyPatches(context, sponsorSkipPatch)

        val composite = sponsorSkipSectionDrawableFingerprint.getMethod(context)
        val compositeInstructions = composite.getInstructions()
        val compositeReturns = compositeInstructions.count { it.opcode == Opcode.RETURN_VOID }
        assertEquals(1, compositeReturns, "the composite setter gained a second return")
        val compositeHook = compositeInstructions.indexOfFirst {
            (it as? ReferenceInstruction)?.reference?.toString()?.contains("/SeekbarSections;->apply") == true
        }
        assertTrue(
            compositeHook > 0 && compositeInstructions[compositeHook + 1].opcode == Opcode.RETURN_VOID,
            "the composite hook is not immediately before the return: hook=$compositeHook size=${compositeInstructions.size} " +
                "seq=${compositeInstructions.map { it.opcode }} full=${compositeInstructions.joinToString(" | ") { ins -> ins.opcode.toString() + ":" + ((ins as? ReferenceInstruction)?.reference?.toString() ?: "") }}",
        )
        assertEquals(Opcode.INVOKE_STATIC, compositeInstructions[compositeHook].opcode)
        val compositeRegisters = compositeInstructions[compositeHook] as FiveRegisterInstruction
        assertEquals(1, compositeRegisters.registerC)
        assertEquals(2, compositeRegisters.registerD)

        val pageMethod = sponsorSkipSectionListFingerprint.getMethod(context)
        val pageInstructions = pageMethod.getInstructions()
        val pageReturns = pageInstructions.count { it.opcode == Opcode.RETURN_VOID }
        assertEquals(2, pageReturns, "the page-player setter changed shape")
        val pageHook = pageInstructions.indexOfFirst {
            (it as? ReferenceInstruction)?.reference?.toString()?.contains("/SeekbarSections;->apply") == true
        }
        assertTrue(pageHook > 0 && pageInstructions[pageHook + 1].opcode == Opcode.RETURN_VOID, "the page-player hook is not immediately before its return")
        assertEquals(Opcode.INVOKE_STATIC, pageInstructions[pageHook].opcode)
        assertEquals(Opcode.MOVE_RESULT_OBJECT, pageInstructions[pageHook - 1].opcode)
        assertEquals(
            "Landroid/widget/ProgressBar;->getProgressDrawable()Landroid/graphics/drawable/Drawable;",
            (pageInstructions[pageHook - 2] as ReferenceInstruction).reference.toString(),
        )
        assertTrue(
            pageInstructions[pageHook - 3].opcode == Opcode.IGET_OBJECT &&
                (pageInstructions[pageHook - 3] as ReferenceInstruction).reference.toString() ==
                "Lone/video/controls/views/seek/a;->a:Landroidx/appcompat/widget/AppCompatSeekBar;",
            "the page hook does not read the bar field",
        )
    }

    /**
     * The tick's surface must come from the field the app itself fills with a View (#116).
     * 2.0 moved the surface from `K` to `J` and re-pointed `K` at a RecyclerView holder;
     * the blind `check-cast` on the `K` referent threw
     * `ClassCastException: il0.b cannot be cast to View` in real browsing.
     */
    @Test
    fun testTickSurfaceReferenceIsAViewOnRealApk() {
        val apkFile = findApkFile()
        val isStrictE2e = System.getProperty("vkvideo.e2e") == "true" || System.getenv("VKVIDEO_E2E") == "true"

        if (isStrictE2e) {
            check(apkFile != null && apkFile.exists()) {
                "VK Video target APK snapshot (vkvideo-*.apk) not found in .cache"
            }
        } else {
            assumeTrue(
                apkFile != null && apkFile.exists(),
                "Skipping RealApkSponsorSkipTest: VK Video target APK snapshot not found in .cache",
            )
        }

        val patchedDir = Files.createTempDirectory("patched-sponsorskip-surface-test").toFile().apply { deleteOnExit() }
        val constructor = BytecodePatchContext::class.java.getDeclaredConstructor(File::class.java, File::class.java)
        constructor.isAccessible = true
        val context = constructor.newInstance(apkFile, patchedDir)
        context.initializeCache()
        autoPlayApi = resolveAutoPlayApi(context.classDefs.toList())

        // Measured before patching: the hook injection grows the frame and shifts the
        // parameter window, so the pre-patch body is the only stable read.
        // Resolve, from the holder hook body, which field it fills from its View-typed
        // parameter (2.0: `J` gets the VideoTextureView, `K` gets the holder).
        val holder = sponsorSkipHolderFingerprint.matchOrNull(context)?.method
            ?: error("the holder hook did not match this APK")
        val parameters = holder.parameterTypes.map { it.toString() }
        val paramWidth = 1 + parameters.sumOf { if (it == "J" || it == "D") 2 else 1 }
        val firstParam = holder.implementation!!.registerCount - paramWidth + 1
        val viewParam = firstParam + parameters.indexOf("Lcom/vk/libvideo/design/view/videotexture/VideoTextureView;")
        assertTrue(viewParam >= firstParam, "the holder hook lost its VideoTextureView parameter: $parameters")

        val holderInstructions = holder.getInstructions()
        val surfaceFields = mutableSetOf<String>()
        holderInstructions.forEachIndexed { index, instruction ->
            val newRef = (instruction as? ReferenceInstruction)?.reference as? MethodReference
            if (newRef?.definingClass != "Ljava/lang/ref/WeakReference;" || newRef.name != "<init>") return@forEachIndexed
            if ((instruction as FiveRegisterInstruction).registerD != viewParam) return@forEachIndexed
            val write = holderInstructions.drop(index + 1).firstOrNull { it.opcode == Opcode.IPUT_OBJECT }
            val field = (write as? ReferenceInstruction)?.reference as? FieldReference ?: return@forEachIndexed
            if (field.definingClass == "Lcom/vk/libvideo/autoplay/VideoAutoPlay;") surfaceFields += field.name
        }
        assertEquals(
            setOf("J"),
            surfaceFields,
            "the holder hook no longer stores the surface view in J",
        )

        applyPatches(context, sponsorSkipPatch)

        val engine = context.classDefs.first { it.type == SKIP_ENGINE_CLASS }
        val surface = engine.methods.firstOrNull { it.name == "surfaceOf" }
            ?: error("the engine has no surfaceOf helper")
        val tick = engine.methods.first { it.name == "tick" }

        // The helper reads that field first; the tick itself must not read a raw field.
        val readFields = surface!!.implementation?.instructions?.toList().orEmpty()
            .filter { it.opcode == Opcode.IGET_OBJECT }
            .mapNotNull { (it as? ReferenceInstruction)?.reference as? FieldReference }
            .filter { it.definingClass == "Lcom/vk/libvideo/autoplay/VideoAutoPlay;" }
            .map { it.name }
        assertEquals("J", readFields.firstOrNull(), "surfaceOf must read the View-bearing field first, saw $readFields")
        val tickVideoFields = tick.implementation?.instructions?.toList().orEmpty()
            .filter { it.opcode == Opcode.IGET_OBJECT }
            .mapNotNull { (it as? ReferenceInstruction)?.reference as? FieldReference }
            .filter { it.definingClass == "Lcom/vk/libvideo/autoplay/VideoAutoPlay;" }
            .map { it.name }
        assertTrue(tickVideoFields.isEmpty(), "tick still reads VideoAutoPlay fields directly: $tickVideoFields")

        // Every View cast in the helper and the tick is instanceof-guarded, so an
        // unexpected referent degrades the patch instead of killing the app.
        assertGuardedViewCast(surface, "surfaceOf")
        assertGuardedViewCast(tick, "tick")
    }

    private fun assertGuardedViewCast(
        method: com.android.tools.smali.dexlib2.iface.Method,
        name: String,
    ) {
        val instructions = method.implementation?.instructions?.toList().orEmpty()
        instructions.forEachIndexed { index, instruction ->
            if (instruction.opcode != Opcode.CHECK_CAST) return@forEachIndexed
            if ((instruction as ReferenceInstruction).reference.toString() != "Landroid/view/View;") return@forEachIndexed
            val register = (instruction as OneRegisterInstruction).registerA
            // Shape: instance-of rX, r<register>, View; if-eqz rX, :past; check-cast r<register>.
            // `if-eqz` is the emitted polarity: instance-of returns 0 on a non-View, so the
            // failed test must branch *past* the cast. Check the resolved target, not just
            // the sign of the offset — a forward branch can still land on the cast itself.
            val branch = instructions.getOrNull(index - 1)
            val test = instructions.getOrNull(index - 2)
            var address = 0
            val addresses = instructions.map { val here = address; address += it.codeUnits; here }
            val target = if (branch != null) {
                addresses[index - 1] + (branch as com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction).codeOffset
            } else {
                null
            }
            val targetIndex = if (target != null) addresses.indexOfFirst { it == target } else -1
            val guarded = branch != null && test != null &&
                branch.opcode == Opcode.IF_EQZ &&
                test.opcode == Opcode.INSTANCE_OF &&
                (test as ReferenceInstruction).reference.toString() == "Landroid/view/View;" &&
                (test as TwoRegisterInstruction).registerB == register &&
                (test as TwoRegisterInstruction).registerA == (branch as OneRegisterInstruction).registerA &&
                targetIndex > index
            assertTrue(guarded, "$name casts r$register to View without a bypassing instance-of guard")
        }
    }

    @Test
    fun testGuardedViewCastShape() {
        val context = createBytecodeContext(
            """
            .class public final LProbe;
            .super Ljava/lang/Object;

            .method public static good(Ljava/lang/Object;)V
                .registers 3
                instance-of v1, p0, Landroid/view/View;
                if-eqz v1, :past
                check-cast p0, Landroid/view/View;
                :past
                return-void
            .end method

            .method public static reversed(Ljava/lang/Object;)V
                .registers 3
                instance-of v1, p0, Landroid/view/View;
                if-nez v1, :past
                check-cast p0, Landroid/view/View;
                :past
                return-void
            .end method

            .method public static ontoCast(Ljava/lang/Object;)V
                .registers 3
                instance-of v1, p0, Landroid/view/View;
                if-eqz v1, :cast
                :cast
                check-cast p0, Landroid/view/View;
                return-void
            .end method
            """,
        )
        val probe = context.classDefs.first { it.type == "LProbe;" }
        fun method(name: String) = probe.methods.first { it.name == name }

        assertGuardedViewCast(method("good"), "good")
        assertThrows(AssertionFailedError::class.java) { assertGuardedViewCast(method("reversed"), "reversed") }
        assertThrows(AssertionFailedError::class.java) { assertGuardedViewCast(method("ontoCast"), "ontoCast") }
    }

    /** `setId(index, id)` pairs of a layer constructor, resolved from the constant loads into their registers. */
    private fun layerIds(instructions: List<com.android.tools.smali.dexlib2.iface.instruction.Instruction>): List<Pair<Int, Int>> {
        val constants = mutableMapOf<Int, Int>()
        val assigned = mutableListOf<Pair<Int, Int>>()
        instructions.forEach { instruction ->
            if (instruction.opcode in setOf(Opcode.CONST, Opcode.CONST_4, Opcode.CONST_16, Opcode.CONST_HIGH16)) {
                val literal = instruction as com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
                constants[(literal as com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction).registerA] = literal.narrowLiteral
            }
            if ((instruction as? ReferenceInstruction)?.reference?.toString()?.endsWith("LayerDrawable;->setId(II)V") != true) return@forEach
            val (indexRegister, idRegister) = when (instruction) {
                is com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction ->
                    instruction.startRegister + 1 to instruction.startRegister + 2
                is FiveRegisterInstruction -> instruction.registerD to instruction.registerE
                else -> error("unexpected setId form")
            }
            assigned += constants.getValue(indexRegister) to constants.getValue(idRegister)
        }
        return assigned
    }

    private fun containsId(bytes: ByteArray, id: Int): Boolean {
        val needle = byteArrayOf(id.toByte(), (id ushr 8).toByte(), (id ushr 16).toByte(), (id ushr 24).toByte())
        return (0..bytes.size - needle.size).any { offset ->
            needle.indices.all { bytes[offset + it] == needle[it] }
        }
    }

    private fun assertHook(
        method: app.revanced.com.android.tools.smali.dexlib2.mutable.MutableMethod,
        target: String,
        receiver: Int,
        argument: Int?,
        at: Int = 0,
    ) {
        val instructions = method.getInstructions()
        val instruction = instructions[at] as ReferenceInstruction
        assertEquals(Opcode.INVOKE_STATIC, instruction.opcode, "first instruction must be the hook")
        val reference = instruction.reference as MethodReference
        assertEquals(SKIP_ENGINE_CLASS, reference.definingClass)
        assertEquals(target, reference.name)
        val registers = instruction as FiveRegisterInstruction
        assertEquals(receiver, registers.registerC)
        if (argument != null) assertEquals(argument, registers.registerD)
    }
}
