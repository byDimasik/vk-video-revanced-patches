package app.revanced.patches.vkvideo.settings

import app.revanced.patches.vkvideo.util.PatchTestUtil.createBytecodeContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * #114: the remap rewrote *every* `Ljava/lang/String;` in an injected class once
 * any ref produced a primitive substitute, so `AdsSettings.getBoolean(String)`
 * and its call sites became `(I)` while the code still passed strings. The
 * substitute has to stay at the position that produced it.
 */
class TypeRemapTest {
    /**
     * The 2.0 holder shape: an int-title ctor `(II...)` and the string-title
     * overload `(Ljava/lang/String;IZ...)` it delegates to. A template written
     * against the int form gets a `Ljava/lang/String;` → `I` substitute for
     * parameter 1.
     */
    private val holder = """
        .class public final Lfixture/menu/Item;
        .super Ljava/lang/Object;

        .method public constructor <init>(IILkotlin/jvm/functions/Function1;Z)V
            .registers 5

            invoke-direct {p0}, Ljava/lang/Object;-><init>()V
            return-void
        .end method

        .method public constructor <init>(Ljava/lang/String;IZLkotlin/jvm/functions/Function1;)V
            .registers 5

            invoke-direct {p0}, Ljava/lang/Object;-><init>()V
            return-void
        .end method
    """.trimIndent()

    private val function = """
        .class public final Lfixture/menu/Fn;
        .super Ljava/lang/Object;
        .implements Lkotlin/jvm/functions/Function1;

        .method public constructor <init>()V
            .registers 1

            invoke-direct {p0}, Ljava/lang/Object;-><init>()V
            return-void
        .end method
    """.trimIndent()

    /** Our own injected class: never resolved against the app, so its types stay literal. */
    private val adsSettings = """
        .class public final Lapp/revanced/extension/vkvideo/AdsSettings;
        .super Ljava/lang/Object;

        .method public static getBoolean(Ljava/lang/String;)Z
            .registers 2

            const/4 v0, 0x1
            return v0
        .end method
    """.trimIndent()

    private val template = """
        .class public final Lapp/revanced/extension/vkvideo/T;
        .super Ljava/lang/Object;

        .method public static addMenuEntry(Ljava/util/List;)V
            .registers 7

            new-instance v1, Lfixture/menu/Item;
            const v2, 0x7f082301
            const-string v3, "ReVanced"
            new-instance v4, Lfixture/menu/Fn;
            invoke-direct {v4}, Lfixture/menu/Fn;-><init>()V
            const/4 v5, 0x1
            invoke-direct {v1, v2, v3, v4, v5}, Lfixture/menu/Item;-><init>(ILjava/lang/String;Lkotlin/jvm/functions/Function1;Z)V
            return-void
        .end method

        .method public static isEnabled()Z
            .registers 2

            const-string v0, "revanced_ads_video"
            invoke-static {v0}, Lapp/revanced/extension/vkvideo/AdsSettings;->getBoolean(Ljava/lang/String;)Z
            move-result v0
            return v0
        .end method
    """.trimIndent()

    @Test
    fun `primitive substitute stays at the ctor position`() {
        val context = createBytecodeContext(holder, function, adsSettings)

        val remapped = remapAppTypes(context, template)

        assertTrue(
            "-><init>(IILkotlin/jvm/functions/Function1;Z)V" in remapped,
            "the title parameter must become int:\n$remapped",
        )
        assertTrue(
            "getBoolean(Ljava/lang/String;)Z" in remapped,
            "getBoolean keeps its string parameter:\n$remapped",
        )
        assertTrue("getBoolean(I)Z" !in remapped, "getBoolean must not become (I):\n$remapped")
        assertTrue("const-string v3, \"ReVanced\"" in remapped, "the title literal survives:\n$remapped")
        assertTrue(
            "isEnabled()Z" in remapped && "move-result v0" in remapped,
            "the rest of the class is untouched:\n$remapped",
        )
    }

    /** A moved class is a type: it still follows its mapping everywhere, not just at refs. */
    @Test
    fun `class descriptor mapping still applies to declarations`() {
        val context = createBytecodeContext(
            // 1.171-era package, and the 2.0 move of the whole package.
            """
            .class public final Lfixture/new/A;
            .super Ljava/lang/Object;
            """.trimIndent(),
            """
            .class public final Lfixture/new/B;
            .super Ljava/lang/Object;

            .method public static make()Lfixture/new/A;
                .registers 1

                const/4 v0, 0x0
                return-object v0
            .end method
            """.trimIndent(),
        )

        val remapped = remapAppTypes(
            context,
            """
            .class public final Lapp/revanced/extension/vkvideo/U;
            .super Ljava/lang/Object;

            .field private final item:Lfixture/old/A;

            .method public static take()V
                .registers 2

                invoke-static {}, Lfixture/old/B;->make()Lfixture/old/A;
                return-void
            .end method
            """.trimIndent(),
        )

        assertEquals(2, Regex("Lfixture/new/A;").findAll(remapped).count(), remapped)
        assertTrue("Lfixture/old/A;" !in remapped, remapped)
    }
}
