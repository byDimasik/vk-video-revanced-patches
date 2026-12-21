package app.revanced.patches.vkvideo.integrity

import app.revanced.patcher.patch.resourcePatch

/**
 * The app's `libvkcore.so` verifies the APK signing certificate from a `JNI_OnLoad`
 * thread and exits the process on a mismatch, which is a silent crash-loop for anyone
 * installing a patched APK with the stock library (ReVanced Manager installs).
 */
val bypassIntegrityCheckPatch = resourcePatch(
    name = "Bypass integrity check",
    description = "Disables the library tamper check that exits the app when the APK has been re-signed.",
) {
    compatibleWith("com.vk.vkvideo")

    apply {
        var present = 0
        var neutralized = 0
        for (abi in SUPPORTED_ABIS) {
            val file = get("lib/$abi/libvkcore.so", true)
            if (!file.isFile) {
                // A split base carries its libraries in the ABI split instead.
                println("libvkcore.so ($abi): not in this APK, leaving it to the ABI split")
                continue
            }
            present++
            val result = TamperGuard.neutralizeArm64(file.readBytes())
            if (result == null) {
                println("libvkcore.so ($abi): no guarded _exit call found, left unchanged")
                continue
            }
            file.writeBytes(result.bytes)
            neutralized++
            println(
                "libvkcore.so ($abi): check disabled at " +
                    result.prologueAddresses.joinToString { "0x%x".format(it) } +
                    " (guards: " + result.guardAddresses.joinToString { "0x%x".format(it) } + ")",
            )
        }
        check(present == 0 || neutralized > 0) { "libvkcore.so is present but could not be neutralized" }
    }
}

private val SUPPORTED_ABIS = listOf("arm64-v8a")
