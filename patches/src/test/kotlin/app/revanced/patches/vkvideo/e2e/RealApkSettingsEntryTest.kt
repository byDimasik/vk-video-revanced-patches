package app.revanced.patches.vkvideo.e2e

import app.revanced.patcher.patch.BytecodePatchContext
import app.revanced.patches.vkvideo.settings.ADS_SETTINGS_CLASS
import app.revanced.patches.vkvideo.settings.profileMenuItemsFingerprint
import app.revanced.patches.vkvideo.settings.revancedSettingsPatch
import app.revanced.patches.vkvideo.settings.signOutRowFingerprint
import app.revanced.patches.vkvideo.util.PatchTestUtil.applyPatches
import app.revanced.patches.vkvideo.util.PatchTestUtil.getInstructions
import app.revanced.patches.vkvideo.util.PatchTestUtil.getMethod
import app.revanced.patches.vkvideo.util.PatchTestUtil.initializeCache
import app.revanced.patches.vkvideo.util.PatchTestUtil.resetFingerprintMatches
import app.revanced.patches.vkvideo.util.PatchTestUtil.matchOrNull
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.io.File
import java.nio.file.Files

class RealApkSettingsEntryTest {

    companion object {
        @JvmStatic
        fun baselines(): List<Baseline> = Baselines.present("RealApkSettingsEntryTest")
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("baselines")
    fun testSettingsEntryOnRealApk(baseline: Baseline) {
        val realApk = baseline.file
        resetFingerprintMatches()
        val patchedDir = Files.createTempDirectory("patched-settings-test").toFile().apply { deleteOnExit() }

        val constructor = BytecodePatchContext::class.java.getDeclaredConstructor(File::class.java, File::class.java)
        constructor.isAccessible = true
        val context = constructor.newInstance(realApk, patchedDir)
        context.initializeCache()

        assertNotNull(profileMenuItemsFingerprint.matchOrNull(context))
        assertNotNull(signOutRowFingerprint.matchOrNull(context))

        applyPatches(context, revancedSettingsPatch)

        // The entry must be prepended to the Sign-out row builder (rendering directly
        // above Sign out / Login), using that method's own list parameter register.
        val signOutMethod = signOutRowFingerprint.getMethod(context)
        val instructions = signOutMethod.getInstructions()
        val addMenuEntry = instructions[0] as ReferenceInstruction
        assertEquals(Opcode.INVOKE_STATIC, addMenuEntry.opcode)
        val addMenuEntryReference = addMenuEntry.reference as MethodReference
        assertEquals(ADS_SETTINGS_CLASS, addMenuEntryReference.definingClass)
        assertEquals("addMenuEntry", addMenuEntryReference.name)
        assertEquals(listOf("Ljava/util/List;"), addMenuEntryReference.parameterTypes.map { it.toString() })

        val listRegister = signOutMethod.implementation!!.registerCount - 1
        assertEquals(listRegister, (instructions[0] as FiveRegisterInstruction).registerC)
        assertTrue(
            instructions.drop(1).any { instruction ->
                instruction.opcode == Opcode.INVOKE_VIRTUAL &&
                    (instruction as ReferenceInstruction).reference.let { it is MethodReference && it.name == "add" }
            },
            "matched Sign-out builder must still append its own rows",
        )

        assertTrue(context.classDefs.any { it.type == ADS_SETTINGS_CLASS })
        assertTrue(context.classDefs.any { it.type == "Lcom/vk/video/screens/profile/ProfileMenuFragment;" })

        // #114: the menu-item ctor's title argument must match the app's real signature.
        // 2.0 declares an int-title `(II...)` form and the string-title overload; the
        // injected row passes the literal "ReVanced", so it must call the overload with
        // the String first — an int-title signature with a string argument is rejected
        // by the ART verifier at class load (VerifyError, whole class unusable).
        val entry = context.classDefs.first { it.type == ADS_SETTINGS_CLASS }
            .methods.first { it.name == "addMenuEntry" }
            .implementation!!.instructions.toList()
        val itemCtorIndex = entry.indexOfFirst {
            ((it as? ReferenceInstruction)?.reference as? MethodReference)
                ?.let { ref -> ref.name == "<init>" && ref.parameterTypes.size == 4 } == true
        }
        val itemCtor = (entry[itemCtorIndex] as ReferenceInstruction).reference as MethodReference
        assertEquals(
            BaselinePins.menuEntryCtor(baseline),
            itemCtor.parameterTypes.map { it.toString() },
        )
        assertTrue(
            context.classDefs.first { it.type == itemCtor.definingClass }
                .methods.any { it.name == "<init>" && it.parameterTypes.toList() == itemCtor.parameterTypes.toList() },
            "the expected ctor must exist on the item class",
        )

        // Descriptor alone is not enough: the operands must sit in the slots the
        // constructor declares, or ART rejects the class (VerifyError). The title
        // literal has to feed the String parameter — whichever index that is.
        val titleRegister = entry.indexOfFirst { instruction ->
            instruction.opcode == Opcode.CONST_STRING &&
                (instruction as com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction)
                    .reference.toString() == "ReVanced"
        }
        assertTrue(titleRegister >= 0, "the injected row lost its title literal")
        val titleSlot = titleRegister.let {
            (entry[it] as com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction).registerA
        }
        val invoke = entry[itemCtorIndex] as FiveRegisterInstruction
        // registerC is the receiver; parameter i is operand i+1.
        val operands = listOf(invoke.registerC, invoke.registerD, invoke.registerE, invoke.registerF, invoke.registerG)
        val stringIndex = itemCtor.parameterTypes.indexOf("Ljava/lang/String;")
        assertTrue(stringIndex >= 0, "the title ctor must take a String")
        assertEquals(titleSlot, operands[stringIndex + 1], "the title literal must feed the String parameter")
    }
}
