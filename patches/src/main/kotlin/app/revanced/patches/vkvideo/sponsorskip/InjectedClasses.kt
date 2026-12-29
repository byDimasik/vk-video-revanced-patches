package app.revanced.patches.vkvideo.sponsorskip

import app.revanced.patcher.patch.BytecodePatchContext
import app.revanced.patches.vkvideo.settings.assertAssignable
import app.revanced.patches.vkvideo.settings.compileExtensionClass

internal const val SPONSOR_SKIP_PACKAGE = "Lapp/revanced/extension/sponsorskip/"

internal const val CATEGORY_CLASS = "${SPONSOR_SKIP_PACKAGE}Category;"
internal const val SEGMENT_CLASS = "${SPONSOR_SKIP_PACKAGE}Segment;"
internal const val SEGMENT_ARRAY = "[$SEGMENT_CLASS"
internal const val SEGMENT_ORDER_CLASS = "${SPONSOR_SKIP_PACKAGE}SegmentOrder;"
internal const val EPISODES_CLASS = "${SPONSOR_SKIP_PACKAGE}Episodes;"
internal const val RULES_CLASS = "${SPONSOR_SKIP_PACKAGE}Rules;"
internal const val BEHAVIOR_CLASS = "${SPONSOR_SKIP_PACKAGE}Behavior;"
internal const val BEHAVIOR_STORE_CLASS = "${SPONSOR_SKIP_PACKAGE}BehaviorStore;"
internal const val SKIP_ENGINE_CLASS = "${SPONSOR_SKIP_PACKAGE}SkipEngine;"
internal const val SKIP_STATE_CLASS = "${SPONSOR_SKIP_PACKAGE}SkipEngine\$State;"
internal const val SKIP_TICK_CLASS = "${SPONSOR_SKIP_PACKAGE}SkipEngine\$Tick;"
internal const val SKIP_MAIN_CLASS = "${SPONSOR_SKIP_PACKAGE}SkipEngine\$Main;"
internal const val SKIP_BUTTON_CLASS = "${SPONSOR_SKIP_PACKAGE}SkipButton;"
internal const val SKIP_CLICK_CLASS = "${SPONSOR_SKIP_PACKAGE}SkipButton\$Click;"
internal const val SKIP_LAYOUT_CLASS = "${SPONSOR_SKIP_PACKAGE}SkipButton\$Layout;"
internal const val OVERLAY_CLASS = "${SPONSOR_SKIP_PACKAGE}SeekbarOverlay;"
internal const val PLAYED_SECTIONS_CLASS = "${SPONSOR_SKIP_PACKAGE}PlayedSections;"
internal const val SEEK_SECTIONS_CLASS = "${SPONSOR_SKIP_PACKAGE}SeekbarSections;"
internal const val SEEK_RELAYOUT_CLASS = "${SPONSOR_SKIP_PACKAGE}SeekbarSections${'$'}Relayout;"

/** The `OneVideoSeekBarView` id from `one_video_simple_controls_view.xml`. */
internal const val SEEK_BAR_VIEW_ID = 0x7f0b2289

/** The plain `AppCompatSeekBar` inside `VideoSeekViewOld`, used by the page player. */
internal const val SEEK_BAR_ID = 0x7f0b2282

/* Issue #97 page gate. The full player and the mini chip share ONE container tree, so the
 * page is told apart from the mini by the mini's own overlay view (absent when expanded), and
 * from feed previews by the list (`recycler`) the card sits in. Ids from the 2.0 resource
 * table (`minimizableMotionLayout`, `playerContainer`, `miniPlayerView`, `recycler`). */

/** `minimizableMotionLayout` — the player/mini motion host. */
internal const val MINIMIZABLE_ID = 0x7f0b184a

/** `playerContainer` — the player surface container inside that host. */
internal const val PLAYER_CONTAINER_ID = 0x7f0b1d63

/** `miniPlayerView` — the collapsed chip overlay; only present while the player is minimized. */
internal const val MINI_PLAYER_ID = 0x7f0b1841

/** `recycler` — any vertical video list (feed cards, similar videos, clips). */
internal const val LIST_RECYCLER_ID = 0x7f0b20c8

private const val PREF_FILE = "sponsorskip_settings"
private const val KEY_ENABLED = "sponsorskip_enabled"

/** Forces one behavior for every category when >= 0; -1 reads the store. */
private const val AUTO_SKIP_OVERRIDE = -1

/** Density-independent button margin, in dp, from the player surface corner. */
private const val BUTTON_MARGIN_DP = 16

/** Minimum inset, in dp, keeping the button off the surface edge. */
private const val BUTTON_PAD_DP = 8

/**
 * Position jump tolerance, in ms, for the settle gate. A report closer than this
 * to playback is trusted; the gate itself waits for the position to move this far
 * past the discontinuity before the chip may render again.
 */
internal const val SETTLE_TOLERANCE_MS = 0x5dc

/**
 * Injects the SponsorSkip extension classes into the app dex.
 *
 * Same contract as the settings injector: an existing descriptor is skipped, but
 * a stale generation missing methods is rejected instead of silently kept.
 */
internal fun injectSponsorSkipClasses(context: BytecodePatchContext, api: AutoPlayApi) {
    val injected = mutableListOf<com.android.tools.smali.dexlib2.iface.ClassDef>()
    sponsorSkipSources(api).forEach { (descriptor, source) ->
        val existing = context.classDefs.firstOrNull { it.type == descriptor }
        if (existing != null) {
            val missing = requiredMethods[descriptor].orEmpty().filter { required ->
                val (name, params) = required.split(':')
                existing.methods.none { it.name == name && it.parameterTypes.size == params.toInt() }
            }
            val missingFields = requiredFields[descriptor].orEmpty().filter { name ->
                existing.fields.none { it.name == name }
            }
            check(missing.isEmpty() && missingFields.isEmpty()) {
                "Stale injected class $descriptor is missing methods $missing, fields $missingFields; " +
                    "re-patch from the stock APK"
            }
            return@forEach
        }
        compileExtensionClass(context, descriptor, source).also {
            context.classDefs.add(it)
            injected += it
        }
    }
    assertAssignable(context, injected)
}

/** The controller the 1.171 bundle was built against; the default keeps pure-string tests stable. */
internal val LEGACY_AUTO_PLAY_API = AutoPlayApi("Lp73/a;", "s")

/** The injected class sources, keyed by descriptor; exposed for structural tests. */
internal fun sponsorSkipSources(api: AutoPlayApi = LEGACY_AUTO_PLAY_API): Map<String, String> = linkedMapOf(
    CATEGORY_CLASS to categorySmali(),
    SEGMENT_CLASS to segmentSmali(),
    SEGMENT_ORDER_CLASS to segmentOrderSmali(),
    EPISODES_CLASS to episodesSmali(),
    RULES_CLASS to rulesSmali(),
    BEHAVIOR_CLASS to behaviorSmali(),
    BEHAVIOR_STORE_CLASS to behaviorStoreSmali(),
    SKIP_STATE_CLASS to skipStateSmali(),
    SKIP_TICK_CLASS to skipTickSmali(),
    SKIP_ENGINE_CLASS to skipEngineSmali(),
    SKIP_MAIN_CLASS to skipMainSmali(),
    SKIP_BUTTON_CLASS to skipButtonSmali(),
    SKIP_CLICK_CLASS to skipClickSmali(),
    SKIP_LAYOUT_CLASS to skipLayoutSmali(),
    PLAYED_SECTIONS_CLASS to playedSectionsSmali(),
    SEEK_SECTIONS_CLASS to seekbarSectionsSmali(),
    SEEK_RELAYOUT_CLASS to seekRelayoutSmali(),
).mapValues { (_, source) ->
    source
        .replace("Lp73/a;->s(J)V", "${api.controller}->${api.seekMethod}(J)V")
        .replace("Lp73/a", api.controller)
        .replace(";;", ";")
}

internal val requiredMethods = mapOf(
    CATEGORY_CLASS to listOf("color:1", "name:1", "label:1"),
    SEGMENT_CLASS to listOf("<init>:4"),
    SEGMENT_ORDER_CLASS to listOf("compare:2"),
    EPISODES_CLASS to listOf("read:2"),
    RULES_CLASS to listOf("classify:5"),
    BEHAVIOR_CLASS to listOf("parse:2", "literal:1"),
    BEHAVIOR_STORE_CLASS to listOf("isEnabled:0", "getBehavior:1", "key:1", "setEnabled:1", "setBehavior:2"),
    SKIP_STATE_CLASS to listOf("<init>:5"),
    SKIP_TICK_CLASS to listOf("<init>:1", "run:0"),
    SKIP_ENGINE_CLASS to listOf(
        "onVideoChanged:2", "onViewAttached:2", "onRelease:1", "tick:1", "onSeek:2", "skip:3",
        "rememberView:2", "viewOf:1", "redraw:1", "stateOf:1", "put:2", "clear:1", "stop:1", "active:0", "rearm:2",
        "rememberVideo:2", "videoOf:1", "truthVideo:2", "postVideo:2", "rememberBar:1", "findBar:2", "track:1", "revive:0", "onMain:0", "mainHandler:0", "postMain:1", "trace:2", "log:1", "logInt:2",
        "attachedTo:1", "stale:2", "surfaceOf:1", "current:1", "vidKey:1", "segmentsFor:1", "usesFor:1",
        "sectScale:1", "sectClassify:0",
        "live:1", "healthy:0", "handBack:1", "salute:1",
    ),
    SKIP_MAIN_CLASS to listOf("<init>:5", "run:0"),
    SKIP_BUTTON_CLASS to listOf("show:2", "hide:1", "dp:2", "minWidth:2", "place:1", "textColor:0", "anchorOf:1", "follow:1", "onPage:1", "owns:1", "indexAt:1", "dbg:4"),
    SKIP_CLICK_CLASS to listOf("<init>:2", "onClick:1"),
    SKIP_LAYOUT_CLASS to listOf("<init>:1", "onLayoutChange:9", "watch:4"),
    PLAYED_SECTIONS_CLASS to listOf("<init>:4", "draw:1", "drawSpans:0", "num:2", "setAlpha:1", "setColorFilter:1", "getOpacity:0", "onBoundsChange:1", "setSource:1", "bind:1", "clearCache:0"),
    SEEK_SECTIONS_CLASS to listOf("apply:2", "invalidate:0", "relayout:9", "resume:1", "rebind:1", "siblingBar:1", "barOwning:2", "attach:2", "wrapped:1"),
    SEEK_RELAYOUT_CLASS to listOf("<init>:0", "onLayoutChange:9"),
)

/** Added fields that a stale generation of the class can miss; methods alone do not catch them. */
internal val requiredFields = mapOf(
    SKIP_ENGINE_CLASS to listOf("MAIN", "VIDEOS", "BAR", "SEGS", "USED", "EMPTY", "HEALTHY"),
    SEEK_SECTIONS_CLASS to listOf("CACHE"),
    SKIP_MAIN_CLASS to listOf("op", "state", "controller", "video", "target", "pos"),
    SKIP_STATE_CLASS to listOf(
        "view", "button", "listener", "listenerView", "buttonView", "listenerContainer",
        "anchor", "bar", "anchorX", "anchorY", "lastIndex",
        "lastToastMs", "lastPosMs", "settleEndMs", "settleTicks", "stallTicks", "frozen",
        "lastChangeMs", "emptyUntil", "loadTried", "deadTicks", "chipTicks", "detached", "seenPos", "video",
        "blind", "bornMs",
    ),
    PLAYED_SECTIONS_CLASS to listOf("strength", "track", "fractionEnd", "boundary", "scale", "thickHost"),
)

private fun categorySmali(): String = """
    .class public final $CATEGORY_CLASS
    .super Ljava/lang/Object;

    .field public static final SPONSOR:I = 0x0
    .field public static final SELFPROMO:I = 0x1
    .field public static final INTRO:I = 0x2
    .field public static final OUTRO:I = 0x3
    .field public static final COUNT:I = 0x4

    .method public static colors()[I
        .registers 1

        const/4 v0, 0x4
        new-array v0, v0, [I
        fill-array-data v0, :colors
        return-object v0

        :colors
        .array-data 4
            ${Category.COLORS[0]}
            ${Category.COLORS[1]}
            ${Category.COLORS[2]}
            ${Category.COLORS[3]}
        .end array-data
    .end method

    .method public static color(I)I
        .registers 3

        invoke-static {}, $CATEGORY_CLASS->colors()[I
        move-result-object v0
        if-gez p0, :non_negative
        const/4 p0, 0x0
        :non_negative
        array-length v1, v0
        if-lt p0, v1, :in_range
        const/4 p0, 0x0
        :in_range
        aget v0, v0, p0
        return v0
    .end method

    .method public static name(I)Ljava/lang/String;
        .registers 1

        packed-switch p0, :table
        const-string v0, "unknown"
        return-object v0

        :sponsor
        const-string v0, "sponsor"
        return-object v0

        :selfpromo
        const-string v0, "selfpromo"
        return-object v0

        :intro
        const-string v0, "intro"
        return-object v0

        :outro
        const-string v0, "outro"
        return-object v0

        :table
        .packed-switch 0x0
            :sponsor
            :selfpromo
            :intro
            :outro
        .end packed-switch
    .end method

    .method public static label(I)Ljava/lang/String;
        .registers 1

        packed-switch p0, :table
        const-string v0, "unknown"
        return-object v0

        :sponsor
        const-string v0, "Спонсор"
        return-object v0

        :selfpromo
        const-string v0, "Самореклама"
        return-object v0

        :intro
        const-string v0, "Интро"
        return-object v0

        :outro
        const-string v0, "Аутро"
        return-object v0

        :table
        .packed-switch 0x0
            :sponsor
            :selfpromo
            :intro
            :outro
        .end packed-switch
    .end method
""".trimIndent()

private fun segmentSmali(): String = """
    .class public final $SEGMENT_CLASS
    .super Ljava/lang/Object;

    .field public final startMs:J
    .field public endMs:J
    .field public final name:Ljava/lang/String;
    .field public category:I

    .method public constructor <init>(JJLjava/lang/String;I)V
        .registers 7

        invoke-direct {p0}, Ljava/lang/Object;-><init>()V
        iput-wide p1, p0, $SEGMENT_CLASS->startMs:J
        iput-wide p3, p0, $SEGMENT_CLASS->endMs:J
        iput-object p5, p0, $SEGMENT_CLASS->name:Ljava/lang/String;
        iput p6, p0, $SEGMENT_CLASS->category:I
        return-void
    .end method
""".trimIndent()

private fun segmentOrderSmali(): String = """
    .class public final $SEGMENT_ORDER_CLASS
    .super Ljava/lang/Object;
    .implements Ljava/util/Comparator;

    .method public constructor <init>()V
        .registers 1

        invoke-direct {p0}, Ljava/lang/Object;-><init>()V
        return-void
    .end method

    .method public compare(Ljava/lang/Object;Ljava/lang/Object;)I
        .registers 6
        .param p1, "left"
        .param p2, "right"

        check-cast p1, $SEGMENT_CLASS
        check-cast p2, $SEGMENT_CLASS
        iget-wide v0, p1, $SEGMENT_CLASS->startMs:J
        iget-wide v2, p2, $SEGMENT_CLASS->startMs:J
        cmp-long v4, v0, v2
        if-ltz v4, :less
        if-gtz v4, :greater
        const/4 v0, 0x0
        return v0

        :less
        const/4 v0, -0x1
        return v0

        :greater
        const/4 v0, 0x1
        return v0
    .end method
""".trimIndent()

private fun episodesSmali(): String = """
    .class public final $EPISODES_CLASS
    .super Ljava/lang/Object;

    .method public static read(Lcom/vk/dto/common/VideoFile;J)$SEGMENT_ARRAY
        .registers 18
        .param p0, "videoFile"
        .param p1, "durationMs"

        if-eqz p0, :empty
        invoke-interface {p0}, Lcom/vk/dto/common/VideoFile;->k3()Ljava/util/List;
        move-result-object v0
        if-eqz v0, :empty
        invoke-interface {v0}, Ljava/util/List;->isEmpty()Z
        move-result v1
        if-nez v1, :empty

        new-instance v2, Ljava/util/ArrayList;
        invoke-direct {v2}, Ljava/util/ArrayList;-><init>()V
        const/4 v3, 0x0

        :loop
        invoke-interface {v0}, Ljava/util/List;->size()I
        move-result v4
        if-ge v3, v4, :build
        invoke-virtual {v2}, Ljava/util/ArrayList;->size()I
        move-result v4
        const/16 v5, 0x1f5
        if-ge v4, v5, :build

        invoke-interface {v0, v3}, Ljava/util/List;->get(I)Ljava/lang/Object;
        move-result-object v4
        if-eqz v4, :advance
        check-cast v4, Lcom/vk/dto/common/VideoEpisode;
        iget v5, v4, Lcom/vk/dto/common/VideoEpisode;->a:I
        if-ltz v5, :advance
        iget-object v6, v4, Lcom/vk/dto/common/VideoEpisode;->b:Ljava/lang/String;
        if-eqz v6, :advance
        invoke-virtual {v6}, Ljava/lang/String;->trim()Ljava/lang/String;
        move-result-object v6
        invoke-virtual {v6}, Ljava/lang/String;->length()I
        move-result v7
        if-eqz v7, :advance
        int-to-long v8, v5
        const-wide/16 v10, 0x3e8
        mul-long/2addr v8, v10
        cmp-long v7, v8, p1
        if-gez v7, :advance

        new-instance v7, $SEGMENT_CLASS
        const-wide/16 v10, 0x0
        move-object v12, v6
        const/4 v13, -0x1
        invoke-direct/range {v7 .. v13}, $SEGMENT_CLASS-><init>(JJLjava/lang/String;I)V
        invoke-virtual {v2, v7}, Ljava/util/ArrayList;->add(Ljava/lang/Object;)Z

        :advance
        add-int/lit8 v3, v3, 0x1
        goto :loop

        :build
        invoke-virtual {v2}, Ljava/util/ArrayList;->size()I
        move-result v3
        if-eqz v3, :empty
        new-instance v13, $SEGMENT_ORDER_CLASS
        invoke-direct {v13}, $SEGMENT_ORDER_CLASS-><init>()V
        invoke-static {v2, v13}, Ljava/util/Collections;->sort(Ljava/util/List;Ljava/util/Comparator;)V

        const/16 v10, 0x1f4
        move v13, v3
        if-lt v3, v10, :sized
        move v13, v10

        :sized
        new-array v4, v13, $SEGMENT_ARRAY
        const/4 v5, 0x0
        const/4 v6, 0x0
        const-wide/16 v7, -0x1

        :close
        if-ge v6, v3, :closed
        invoke-virtual {v2, v6}, Ljava/util/ArrayList;->get(I)Ljava/lang/Object;
        move-result-object v9
        check-cast v9, $SEGMENT_CLASS
        iget-wide v10, v9, $SEGMENT_CLASS->startMs:J
        cmp-long v12, v10, v7
        if-nez v12, :append
        add-int/lit8 v12, v5, -0x1
        aput-object v9, v4, v12
        goto :next

        :append
        if-eqz v5, :store
        add-int/lit8 v12, v5, -0x1
        aget-object v12, v4, v12
        iput-wide v10, v12, $SEGMENT_CLASS->endMs:J

        :store
        move-wide v7, v10
        if-ge v5, v13, :next
        aput-object v9, v4, v5
        add-int/lit8 v5, v5, 0x1

        :next
        add-int/lit8 v6, v6, 0x1
        goto :close

        :closed
        const/16 v10, 0x1f4
        if-gt v3, v10, :no_end
        move-wide/from16 v8, p1
        add-int/lit8 v6, v5, -0x1
        aget-object v6, v4, v6
        iput-wide v8, v6, $SEGMENT_CLASS->endMs:J

        :no_end
        if-eq v5, v13, :done
        new-array v6, v5, $SEGMENT_ARRAY
        const/4 v7, 0x0
        invoke-static {v4, v7, v6, v7, v5}, Ljava/lang/System;->arraycopy(Ljava/lang/Object;ILjava/lang/Object;II)V
        return-object v6

        :done
        return-object v4

        :empty
        const/4 v0, 0x0
        new-array v1, v0, $SEGMENT_ARRAY
        return-object v1
    .end method
""".trimIndent()

private fun rulesSmali(): String = """
    .class public final $RULES_CLASS
    .super Ljava/lang/Object;

    .field public static final OWNER_ID:J = ${LebedevRules.OWNER_ID}L
    .field public static final POSITIONAL_MAX_MS:J = ${LebedevRules.POSITIONAL_MAX_MS}L

    .method public static classify(JLjava/lang/String;IJJ)I
        .registers 14
        .param p2, "name"

        const-wide/32 v0, ${LebedevRules.OWNER_ID}
        cmp-long v2, p0, v0
        if-eqz v2, :ours
        const/4 v0, -0x1
        return v0

        :ours
        if-eqz p2, :positional
        invoke-virtual {p2}, Ljava/lang/String;->trim()Ljava/lang/String;
        move-result-object p2
${exactMatches()}
        const-string v0, "${LebedevRules.SPONSOR_PREFIX}"
        invoke-virtual {p2, v0}, Ljava/lang/String;->startsWith(Ljava/lang/String;)Z
        move-result v0
        if-nez v0, :sponsor

        :positional
        if-nez p3, :unmatched
        const-wide/32 v0, ${LebedevRules.POSITIONAL_MAX_MS}
        sub-long v2, p6, p4
        cmp-long v4, v2, v0
        if-gez v4, :unmatched
        const-wide/16 v0, 0x0
        cmp-long v2, p4, v0
        if-eqz v2, :sponsor

        :unmatched
        const/4 v0, -0x1
        return v0

        :sponsor
        const/4 v0, 0x0
        return v0

        :selfpromo
        const/4 v0, 0x1
        return v0

        :intro
        const/4 v0, 0x2
        return v0

        :outro
        const/4 v0, 0x3
        return v0
    .end method
""".trimIndent()

private fun exactMatches(): String = LebedevRules.EXACT.entries.joinToString("\n") { (name, category) ->
    val label = when (category) {
        Category.SELFPROMO -> "selfpromo"
        Category.INTRO -> "intro"
        Category.OUTRO -> "outro"
        else -> "sponsor"
    }
    """
        const-string v0, "$name"
        invoke-virtual {p2, v0}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
        move-result v0
        if-nez v0, :$label
    """
}.trimEnd()

private fun behaviorSmali(): String = """
    .class public final $BEHAVIOR_CLASS
    .super Ljava/lang/Object;

    .field public static final SKIP_AUTOMATICALLY:I = 0x0
    .field public static final SHOW_SKIP_BUTTON:I = 0x1
    .field public static final DISABLED:I = 0x2

    .method public static parse(Ljava/lang/String;I)I
        .registers 3
        .param p0, "value"
        .param p1, "fallback"

        if-eqz p0, :fallback
        const-string v0, "SKIP_AUTOMATICALLY"
        invoke-virtual {p0, v0}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
        move-result v0
        if-nez v0, :skip
        const-string v0, "SHOW_SKIP_BUTTON"
        invoke-virtual {p0, v0}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
        move-result v0
        if-nez v0, :button
        const-string v0, "DISABLED"
        invoke-virtual {p0, v0}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
        move-result v0
        if-nez v0, :disabled

        :fallback
        return p1

        :skip
        const/4 v0, 0x0
        return v0

        :button
        const/4 v0, 0x1
        return v0

        :disabled
        const/4 v0, 0x2
        return v0
    .end method

    .method public static literal(I)Ljava/lang/String;
        .registers 2

        packed-switch p0, :table
        const-string v0, "SHOW_SKIP_BUTTON"
        return-object v0

        :skip
        const-string v0, "SKIP_AUTOMATICALLY"
        return-object v0

        :button
        const-string v0, "SHOW_SKIP_BUTTON"
        return-object v0

        :disabled
        const-string v0, "DISABLED"
        return-object v0

        :table
        .packed-switch 0x0
            :skip
            :button
            :disabled
        .end packed-switch
    .end method
""".trimIndent()

private fun behaviorStoreSmali(): String = """
    .class public final $BEHAVIOR_STORE_CLASS
    .super Ljava/lang/Object;

    .field public static final KEY_ENABLED:Ljava/lang/String; = "$KEY_ENABLED"
    .field public static final KEY_SPONSOR:Ljava/lang/String; = "${PREF_FILE}_behavior_sponsor"
    .field public static final KEY_SELFPROMO:Ljava/lang/String; = "${PREF_FILE}_behavior_selfpromo"
    .field public static final KEY_INTRO:Ljava/lang/String; = "${PREF_FILE}_behavior_intro"
    .field public static final KEY_OUTRO:Ljava/lang/String; = "${PREF_FILE}_behavior_outro"

    .method private static prefs()Landroid/content/SharedPreferences;
        .registers 2

        const-string v0, "$PREF_FILE"
        invoke-static {v0}, Lcom/vk/core/preference/Preference;->f(Ljava/lang/String;)Landroid/content/SharedPreferences;
        move-result-object v1
        return-object v1
    .end method

    .method public static isEnabled()Z
        .registers 4

        invoke-static {}, $BEHAVIOR_STORE_CLASS->prefs()Landroid/content/SharedPreferences;
        move-result-object v0
        const-string v1, "$KEY_ENABLED"
        invoke-interface {v0, v1}, Landroid/content/SharedPreferences;->contains(Ljava/lang/String;)Z
        move-result v2
        if-eqz v2, :default
        const/4 v2, 0x0
        invoke-interface {v0, v1, v2}, Landroid/content/SharedPreferences;->getBoolean(Ljava/lang/String;Z)Z
        move-result v0
        return v0

        :default
        const/4 v0, 0x1
        return v0
    .end method

    .method public static key(I)Ljava/lang/String;
        .registers 1

        packed-switch p0, :table
        sget-object v0, $BEHAVIOR_STORE_CLASS->KEY_SPONSOR:Ljava/lang/String;
        return-object v0

        :sponsor
        sget-object v0, $BEHAVIOR_STORE_CLASS->KEY_SPONSOR:Ljava/lang/String;
        return-object v0

        :selfpromo
        sget-object v0, $BEHAVIOR_STORE_CLASS->KEY_SELFPROMO:Ljava/lang/String;
        return-object v0

        :intro
        sget-object v0, $BEHAVIOR_STORE_CLASS->KEY_INTRO:Ljava/lang/String;
        return-object v0

        :outro
        sget-object v0, $BEHAVIOR_STORE_CLASS->KEY_OUTRO:Ljava/lang/String;
        return-object v0

        :table
        .packed-switch 0x0
            :sponsor
            :selfpromo
            :intro
            :outro
        .end packed-switch
    .end method

    .method public static getBehavior(I)I
        .registers 5

        const/4 v3, $AUTO_SKIP_OVERRIDE
        if-gez v3, :forced
        invoke-static {p0}, $BEHAVIOR_STORE_CLASS->key(I)Ljava/lang/String;
        move-result-object v0
        invoke-static {}, $BEHAVIOR_STORE_CLASS->prefs()Landroid/content/SharedPreferences;
        move-result-object v1
        const/4 v2, 0x0
        invoke-interface {v1, v0, v2}, Landroid/content/SharedPreferences;->getString(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;
        move-result-object v0
        const/4 v1, 0x1
        invoke-static {v0, v1}, $BEHAVIOR_CLASS;->parse(Ljava/lang/String;I)I
        move-result v0
        return v0

        :forced
        return v3
    .end method

    .method public static setEnabled(Z)V
        .registers 4
        .param p0, "enabled"

        invoke-static {}, $BEHAVIOR_STORE_CLASS->prefs()Landroid/content/SharedPreferences;
        move-result-object v0
        invoke-interface {v0}, Landroid/content/SharedPreferences;->edit()Landroid/content/SharedPreferences${'$'}Editor;
        move-result-object v0
        const-string v1, "$KEY_ENABLED"
        invoke-interface {v0, v1, p0}, Landroid/content/SharedPreferences${'$'}Editor;->putBoolean(Ljava/lang/String;Z)Landroid/content/SharedPreferences${'$'}Editor;
        move-result-object v0
        invoke-interface {v0}, Landroid/content/SharedPreferences${'$'}Editor;->apply()V
        return-void
    .end method

    .method public static setBehavior(ILjava/lang/String;)V
        .registers 6
        .param p0, "category"
        .param p1, "behavior"

        invoke-static {p0}, $BEHAVIOR_STORE_CLASS->key(I)Ljava/lang/String;
        move-result-object v0
        invoke-static {}, $BEHAVIOR_STORE_CLASS->prefs()Landroid/content/SharedPreferences;
        move-result-object v1
        invoke-interface {v1}, Landroid/content/SharedPreferences;->edit()Landroid/content/SharedPreferences${'$'}Editor;
        move-result-object v1
        invoke-interface {v1, v0, p1}, Landroid/content/SharedPreferences${'$'}Editor;->putString(Ljava/lang/String;Ljava/lang/String;)Landroid/content/SharedPreferences${'$'}Editor;
        move-result-object v0
        invoke-interface {v0}, Landroid/content/SharedPreferences${'$'}Editor;->apply()V
        return-void
    .end method
""".trimIndent()

private fun skipStateSmali(): String = """
    .class public final $SKIP_STATE_CLASS
    .super Ljava/lang/Object;

    .field public final controller:Lp73/a;
    .field public segments:$SEGMENT_ARRAY
    .field public consumed:[Z
    .field public final handler:Landroid/os/Handler;
    .field public tick:Ljava/lang/Runnable;
    .field public button:Landroid/widget/TextView;
    .field public view:Landroid/view/View;
    .field public listener:Landroid/view/View${'$'}OnLayoutChangeListener;
    .field public listenerView:Landroid/view/View;
    .field public buttonView:Landroid/view/View;
    .field public listenerContainer:Landroid/view/View;
    .field public anchor:Landroid/view/View;
    .field public bar:Landroid/view/View;
    .field public anchorX:I
    .field public anchorY:I
    .field public lastIndex:I
    .field public lastToastMs:J
    .field public lastPosMs:J
    .field public settleEndMs:J
    .field public settleTicks:I
    .field public lastChangeMs:J
    .field public emptyUntil:J
    # Whether this state ever attempted a segment read: the emptyUntil deadline bounds
    # retries, but the FIRST attempt must run even when the tick is late (#124 round 2).
    .field public loadTried:Z
    .field public stallTicks:I
    .field public deadTicks:I
    .field public chipTicks:I
    .field public detached:Z
    .field public frozen:Z
    .field public seenPos:Z
    # Built-at clock: a state only yields ACTIVE once it is old enough that a position
    # report from its own controller is overdue (a fresh hand-off of a real video).
    .field public bornMs:J
    # Last tick had neither a position nor an attached surface: a blind state cannot
    # render, and must not strip a healthy binding (#120 resume).
    .field public blind:Z
    # The controller's live video, refreshed by every tick; never an identity anchor.
    .field public video:Lcom/vk/dto/common/VideoFile;
    # The app's own section install contradicted the video object: the state renders on
    # the installed timeline instead (#120 resume).
    .field public sect:Z
    .field public sectMax:I
    # Consecutive ticks without a controller position. The run, not one tick, is the
    # blind signal: a bar fallback still answers for the first few (#120).
    .field public noPos:I
    # The last fallback fraction read off the bar and how many ticks it has not moved.
    # A fraction that stands still is a neighbour bar's, not the played fill (#120).
    .field public fbPos:J
    .field public fbSame:I

    .method public constructor <init>(Lp73/a;$SEGMENT_ARRAY[ZLandroid/os/Handler;Ljava/lang/Runnable;)V
        .registers 8

        invoke-direct {p0}, Ljava/lang/Object;-><init>()V
        iput-object p1, p0, $SKIP_STATE_CLASS->controller:Lp73/a;
        invoke-static {}, Landroid/os/SystemClock;->elapsedRealtime()J
        move-result-wide v0
        iput-wide v0, p0, $SKIP_STATE_CLASS->bornMs:J
        iput-object p2, p0, $SKIP_STATE_CLASS->segments:$SEGMENT_ARRAY
        iput-object p3, p0, $SKIP_STATE_CLASS->consumed:[Z
        iput-object p4, p0, $SKIP_STATE_CLASS->handler:Landroid/os/Handler;
        iput-object p5, p0, $SKIP_STATE_CLASS->tick:Ljava/lang/Runnable;
        const-wide/16 p1, 0x0
        iput-wide p1, p0, $SKIP_STATE_CLASS->lastToastMs:J
        iput-wide p1, p0, $SKIP_STATE_CLASS->lastPosMs:J
        iput-wide p1, p0, $SKIP_STATE_CLASS->lastChangeMs:J
        iput-wide p1, p0, $SKIP_STATE_CLASS->emptyUntil:J
        const-wide/16 p1, $SETTLE_TOLERANCE_MS
        iput-wide p1, p0, $SKIP_STATE_CLASS->settleEndMs:J
        const/4 p1, 0x0
        iput p1, p0, $SKIP_STATE_CLASS->settleTicks:I
        iput p1, p0, $SKIP_STATE_CLASS->stallTicks:I
        iput p1, p0, $SKIP_STATE_CLASS->deadTicks:I
        iput p1, p0, $SKIP_STATE_CLASS->chipTicks:I
        iput-boolean p1, p0, $SKIP_STATE_CLASS->detached:Z
        iput-boolean p1, p0, $SKIP_STATE_CLASS->frozen:Z
        iput-boolean p1, p0, $SKIP_STATE_CLASS->seenPos:Z
        iput-boolean p1, p0, $SKIP_STATE_CLASS->blind:Z
        iput-boolean p1, p0, $SKIP_STATE_CLASS->sect:Z
        iput p1, p0, $SKIP_STATE_CLASS->sectMax:I
        iput p1, p0, $SKIP_STATE_CLASS->noPos:I
        const-wide/16 p1, 0x0
        iput-wide p1, p0, $SKIP_STATE_CLASS->fbPos:J
        const/4 p1, 0x0
        iput p1, p0, $SKIP_STATE_CLASS->fbSame:I
        return-void
    .end method
""".trimIndent()

private fun skipTickSmali(): String = """
    .class public final $SKIP_TICK_CLASS
    .super Ljava/lang/Object;
    .implements Ljava/lang/Runnable;

    .field private final state:$SKIP_STATE_CLASS;

    .method public constructor <init>($SKIP_STATE_CLASS;)V
        .registers 2

        invoke-direct {p0}, Ljava/lang/Object;-><init>()V
        iput-object p1, p0, $SKIP_TICK_CLASS->state:$SKIP_STATE_CLASS;
        return-void
    .end method

    .method public run()V
        # p0 is the only register with .registers 1; the state read would land in it (#124).
        .registers 2

        iget-object v0, p0, $SKIP_TICK_CLASS->state:$SKIP_STATE_CLASS;
        invoke-static {v0}, $SKIP_ENGINE_CLASS->tick($SKIP_STATE_CLASS;)V
        return-void
    .end method
""".trimIndent()

/**
 * The hop off a teardown stack: every guarded entry that was reached off the main
 * looper is re-entered from here, and `op` 3 is the deferred removal itself.
 */
private fun skipMainSmali(): String = """
    .class public final $SKIP_MAIN_CLASS
    .super Ljava/lang/Object;
    .implements Ljava/lang/Runnable;

    .field private final op:I
    .field private final state:$SKIP_STATE_CLASS;
    .field private final controller:Lp73/a;
    .field private final video:Lcom/vk/dto/common/VideoFile;
    .field private final target:Landroid/view/View;
    # Seek target carried across the main-thread hop; 0 for every other op.
    .field private pos:J

    .method public constructor <init>(I$SKIP_STATE_CLASS;Lp73/a;Lcom/vk/dto/common/VideoFile;Landroid/view/View;)V
        .registers 6

        invoke-direct {p0}, Ljava/lang/Object;-><init>()V
        iput v1, p0, $SKIP_MAIN_CLASS->op:I
        iput-object v2, p0, $SKIP_MAIN_CLASS->state:$SKIP_STATE_CLASS;
        iput-object v3, p0, $SKIP_MAIN_CLASS->controller:Lp73/a;
        iput-object v4, p0, $SKIP_MAIN_CLASS->video:Lcom/vk/dto/common/VideoFile;
        iput-object v5, p0, $SKIP_MAIN_CLASS->target:Landroid/view/View;
        return-void
    .end method

    .method public run()V
        .registers 6

        iget v0, p0, $SKIP_MAIN_CLASS->op:I
        if-eqz v0, :op0
        const/4 v1, 0x1
        if-eq v0, v1, :op1
        const/4 v1, 0x2
        if-eq v0, v1, :op2
        const/4 v1, 0x4
        if-eq v0, v1, :op4
        iget-object v1, p0, $SKIP_MAIN_CLASS->state:$SKIP_STATE_CLASS;
        if-eqz v1, :return
        iget-object v2, v1, $SKIP_STATE_CLASS->button:Landroid/widget/TextView;
        if-eqz v2, :return
        iget-object v3, p0, $SKIP_MAIN_CLASS->target:Landroid/view/View;
        if-ne v2, v3, :return
        const-string v0, "remove"
        invoke-static {v0, v3}, $SKIP_ENGINE_CLASS->trace(Ljava/lang/String;Landroid/view/View;)V
        invoke-virtual {v3}, Landroid/view/View;->getParent()Landroid/view/ViewParent;
        move-result-object v0
        if-eqz v0, :nulls
        check-cast v0, Landroid/view/ViewGroup;
        invoke-virtual {v0, v3}, Landroid/view/ViewGroup;->removeView(Landroid/view/View;)V

        :nulls
        const/4 v0, 0x0
        iput-object v0, v1, $SKIP_STATE_CLASS->button:Landroid/widget/TextView;
        iput-object v0, v1, $SKIP_STATE_CLASS->view:Landroid/view/View;

        :return
        return-void

        :op0
        iget-object v1, p0, $SKIP_MAIN_CLASS->controller:Lp73/a;
        iget-object v2, p0, $SKIP_MAIN_CLASS->video:Lcom/vk/dto/common/VideoFile;
        invoke-static {v1, v2}, $SKIP_ENGINE_CLASS->onVideoChanged(Lp73/a;Lcom/vk/dto/common/VideoFile;)V
        return-void

        :op1
        iget-object v1, p0, $SKIP_MAIN_CLASS->controller:Lp73/a;
        invoke-static {v1}, $SKIP_ENGINE_CLASS->onRelease(Lp73/a;)V
        return-void

        :op2
        const/4 v1, 0x0
        iget-wide v2, p0, $SKIP_MAIN_CLASS->pos:J
        invoke-static {v1, v2, v3}, $SKIP_ENGINE_CLASS->onSeek(Ljava/lang/Object;J)V
        return-void

        :op4
        iget-object v1, p0, $SKIP_MAIN_CLASS->state:$SKIP_STATE_CLASS;
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->redraw($SKIP_STATE_CLASS;)V
        iget-object v1, p0, $SKIP_MAIN_CLASS->target:Landroid/view/View;
        invoke-static {v1}, $SEEK_SECTIONS_CLASS;->resume(Landroid/view/View;)V
        return-void
    .end method
""".trimIndent()

/**
 * `onVideoChanged` guards a null video: `D(VideoFile)` has several invoking bodies —
 * the autoplay and catalog delegates, the compose lazy delegate, the live view and
 * `gg1/v` — none of which is audited for null. The off-main deferral is checked before
 * that null test, so the null path's `clear` (and the `stop` behind it) also runs on
 * the main thread; the null check itself sits on the main-thread side, ahead of any
 * `getDuration()` dereference.
 */
private fun skipEngineSmali(): String = """
    .class public final $SKIP_ENGINE_CLASS
    .super Ljava/lang/Object;

    .field private static final MAP:Ljava/util/WeakHashMap;
    .field private static final VIEWS:Ljava/util/WeakHashMap;
    .field private static final VIDEOS:Ljava/util/WeakHashMap;
    .field private static volatile BAR:Ljava/lang/ref/WeakReference;
    .field private static final MAIN:Landroid/os/Handler;
    .field private static volatile LAST_VIEW:Landroid/view/View;
    .field private static ACTIVE:$SKIP_STATE_CLASS;
    # The last state that ticked with a live position and segments to draw: a blind ACTIVE
    # (a rail-card controller after HOME, gp=-1 katt=0) yields to it, so an unknown tick
    # can never strip a healthy binding or its bands (#120 resume).
    .field private static volatile HEALTHY:Ljava/lang/ref/WeakReference;
    # Segments are keyed by video identity (owner id + video id), not held by a state
    # or a surface: every tick resolves its controller's live video and looks the
    # segments up, so nothing stale can survive a video change or a recycled view.
    .field private static final SEGS:Ljava/util/HashMap;
    .field private static final USED:Ljava/util/HashMap;
    # The app's own section install: the length and the episode boundaries of the video
    # actually on the bar. It survives the post-unlock controller desync, where the
    # controller's video object is a preloaded neighbour's (#120 resume).
    .field private static volatile SECT_MAX:I
    .field private static volatile SECT_AT:J
    .field private static volatile SECT_GEN:I
    # The unit the current install arrived in: 0 unknown, 1 already ms, 2 seconds and
    # scaled. This host's bar counts seconds while every other engine position is ms.
    .field private static volatile SECT_UNIT:I
    .field private static volatile SECT_SEGS:$SEGMENT_ARRAY
    .field private static volatile SECT_UID:Ljava/lang/Long;
    .field private static final SECT_USED:Ljava/util/HashMap;
    .field public static final EMPTY:$SEGMENT_ARRAY

    .method static constructor <clinit>()V
        .registers 2

        new-instance v0, Landroid/os/Handler;
        invoke-static {}, Landroid/os/Looper;->getMainLooper()Landroid/os/Looper;
        move-result-object v1
        invoke-direct {v0, v1}, Landroid/os/Handler;-><init>(Landroid/os/Looper;)V
        sput-object v0, $SKIP_ENGINE_CLASS->MAIN:Landroid/os/Handler;
        new-instance v0, Ljava/util/WeakHashMap;
        invoke-direct {v0}, Ljava/util/WeakHashMap;-><init>()V
        sput-object v0, $SKIP_ENGINE_CLASS->MAP:Ljava/util/WeakHashMap;
        new-instance v0, Ljava/util/WeakHashMap;
        invoke-direct {v0}, Ljava/util/WeakHashMap;-><init>()V
        sput-object v0, $SKIP_ENGINE_CLASS->VIEWS:Ljava/util/WeakHashMap;
        new-instance v0, Ljava/util/WeakHashMap;
        invoke-direct {v0}, Ljava/util/WeakHashMap;-><init>()V
        sput-object v0, $SKIP_ENGINE_CLASS->VIDEOS:Ljava/util/WeakHashMap;
        new-instance v0, Ljava/util/HashMap;
        invoke-direct {v0}, Ljava/util/HashMap;-><init>()V
        sput-object v0, $SKIP_ENGINE_CLASS->SEGS:Ljava/util/HashMap;
        new-instance v0, Ljava/util/HashMap;
        invoke-direct {v0}, Ljava/util/HashMap;-><init>()V
        sput-object v0, $SKIP_ENGINE_CLASS->USED:Ljava/util/HashMap;
        new-instance v0, Ljava/util/HashMap;
        invoke-direct {v0}, Ljava/util/HashMap;-><init>()V
        sput-object v0, $SKIP_ENGINE_CLASS->SECT_USED:Ljava/util/HashMap;
        const/4 v0, 0x0
        new-array v0, v0, [$SEGMENT_CLASS
        sput-object v0, $SKIP_ENGINE_CLASS->EMPTY:$SEGMENT_ARRAY
        sput-object v0, $SKIP_ENGINE_CLASS->SECT_SEGS:$SEGMENT_ARRAY
        return-void
    .end method

    .method public static active()$SKIP_STATE_CLASS;
        .registers 8

        sget-object v0, $SKIP_ENGINE_CLASS->ACTIVE:$SKIP_STATE_CLASS;
        if-eqz v0, :ret
        # A blind ACTIVE cannot draw: keep painting the healthy state's bands instead of
        # clearing them for an empty rail-card state (#120 resume).
        iget-boolean v1, v0, $SKIP_STATE_CLASS->blind:Z
        if-eqz v1, :ret
        # A build younger than the hand-off grace is a video SWITCH, not a resume: it owns
        # the frame even before its first position report, so the old video's bands cannot
        # be painted over the new one.
        invoke-static {}, Landroid/os/SystemClock;->elapsedRealtime()J
        move-result-wide v5
        iget-wide v3, v0, $SKIP_STATE_CLASS->bornMs:J
        sub-long v5, v5, v3
        const-wide/16 v3, 0x5dc
        cmp-long v1, v5, v3
        # if-ltz = age < grace (a negative age-minus-grace): a young build keeps the frame.
        if-ltz v1, :ret
        sget-object v1, $SKIP_ENGINE_CLASS->HEALTHY:Ljava/lang/ref/WeakReference;
        if-eqz v1, :ret
        invoke-virtual {v1}, Ljava/lang/ref/WeakReference;->get()Ljava/lang/Object;
        move-result-object v2
        check-cast v2, $SKIP_STATE_CLASS;
        if-eqz v2, :ret
        invoke-static {v2}, $SKIP_ENGINE_CLASS;->live($SKIP_STATE_CLASS;)Z
        move-result v3
        # if-eqz = the fallback is not live: keep the live state's answer.
        if-eqz v3, :ret
        # A new video really playing must not be masked by the previous one's bands.
        iget-object v3, v2, $SKIP_STATE_CLASS->video:Lcom/vk/dto/common/VideoFile;
        iget-object v4, v0, $SKIP_STATE_CLASS->video:Lcom/vk/dto/common/VideoFile;
        if-eqz v3, :video
        if-eqz v4, :video
        invoke-static {v3}, $SKIP_ENGINE_CLASS;->vidKey(Lcom/vk/dto/common/VideoFile;)J
        move-result-wide v5
        invoke-static {v4}, $SKIP_ENGINE_CLASS;->vidKey(Lcom/vk/dto/common/VideoFile;)J
        move-result-wide v3
        cmp-long v1, v5, v3
        if-nez v1, :ret

        :video
        return-object v2

        :ret
        return-object v0
    .end method

    # The last state known to render (live position + segments to draw), or null.
    .method private static healthy()$SKIP_STATE_CLASS;
        .registers 2

        sget-object v0, $SKIP_ENGINE_CLASS->HEALTHY:Ljava/lang/ref/WeakReference;
        if-eqz v0, :no
        invoke-virtual {v0}, Ljava/lang/ref/WeakReference;->get()Ljava/lang/Object;
        move-result-object v1
        check-cast v1, $SKIP_STATE_CLASS;
        return-object v1

        :no
        const/4 v1, 0x0
        return-object v1
    .end method

    # Remembers a state that can render, for the blind-yield path and active().
    .method private static salute($SKIP_STATE_CLASS;)V
        .registers 3

        if-eqz p0, :return
        iget-object v0, p0, $SKIP_STATE_CLASS->segments:$SEGMENT_ARRAY;
        if-eqz v0, :return
        array-length v1, v0
        if-eqz v1, :return
        new-instance v0, Ljava/lang/ref/WeakReference;
        invoke-direct {v0, p0}, Ljava/lang/ref/WeakReference;-><init>(Ljava/lang/Object;)V
        sput-object v0, $SKIP_ENGINE_CLASS->HEALTHY:Ljava/lang/ref/WeakReference;

        :return
        return-void
    .end method

    # A blind ACTIVE hands ownership back to the healthy state the moment it can: the
    # resume case must not wait for the healthy state's own next tick.
    .method private static handBack($SKIP_STATE_CLASS;)V
        .registers 3

        invoke-static {}, $SKIP_ENGINE_CLASS;->healthy()$SKIP_STATE_CLASS;
        move-result-object v0
        if-eqz v0, :return
        # if-eq = the same state (nothing to hand over to).
        if-eq v0, p0, :return
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->live($SKIP_STATE_CLASS;)Z
        move-result v1
        # if-eqz = the healthy state is not live (a stale candidate is no fallback).
        if-eqz v1, :return
        sput-object v0, $SKIP_ENGINE_CLASS->ACTIVE:$SKIP_STATE_CLASS;

        :return
        return-void
    .end method

    # A live position is real playback; an attached surface alone is a player that has
    # not reported yet. A rail card after HOME is neither (gp=-1, no surface).
    .method private static live($SKIP_STATE_CLASS;)Z
        .registers 8

        if-eqz p0, :no
        iget-object v0, p0, $SKIP_STATE_CLASS->controller:Lp73/a;
        if-eqz v0, :no
        invoke-interface {v0}, Lp73/a;->getPosition()J
        move-result-wide v1
        const-wide/16 v3, -0x1
        cmp-long v1, v1, v3
        # A zero compare IS minus one: an unavailable position falls back to the surface;
        # a real position is live on its own (if-eqz = the zero).
        if-eqz v1, :attached
        const/4 v1, 0x1
        return v1

        :attached
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->attachedTo(Lp73/a;)Z
        move-result v1
        return v1

        :no
        const/4 v1, 0x0
        return v1
    .end method

    # Ownership gate for a CHALLENGER: a real position, or a surface this very state
    # resolved and that is attached. The remembered-view map alone would let a preloaded
    # feed card (a hook burst after a wake) claim the player's frame via a neighbour's
    # stale surface (#120 resume).
    .method private static posOrSurface($SKIP_STATE_CLASS;)Z
        # p0 lives in v7: the -1 constant is a wide pair and must not clobber it.
        .registers 8

        if-eqz p0, :no
        iget-object v0, p0, $SKIP_STATE_CLASS->controller:Lp73/a;
        if-eqz v0, :no
        invoke-interface {v0}, Lp73/a;->getPosition()J
        move-result-wide v2
        const-wide/16 v4, -0x1
        cmp-long v1, v2, v4
        # A zero compare IS minus one: an unavailable position falls back to the surface.
        if-eqz v1, :surface
        const/4 v1, 0x1
        return v1

        :surface
        iget-object v0, p0, $SKIP_STATE_CLASS->view:Landroid/view/View;
        if-eqz v0, :no
        invoke-virtual {v0}, Landroid/view/View;->isAttachedToWindow()Z
        move-result v1
        return v1

        :no
        const/4 v1, 0x0
        return v1
    .end method

    # Resume path: an app STOP drops the state (onRelease -> clear), but the video file and
    # its episodes are still remembered. Rebuilding from that remembered video is what makes
    # the band layer refill on return instead of staying empty (#89).
    .method public static revive()V
        .registers 7

        sget-object v0, $SKIP_ENGINE_CLASS->ACTIVE:$SKIP_STATE_CLASS;
        # A live state means nothing to revive; the rebuild runs exactly when the app STOP
        # has already dropped it (onRelease -> clear nulls ACTIVE) (#89).
        if-nez v0, :return
        # Snapshot the entries under the lock and iterate the SNAPSHOT outside it:
        # a live WeakHashMap iterator can observe a GC-expunged entry between hasNext()
        # and next() and throw NoSuchElementException from nextEntry — which crashed
        # every fresh video open (#95). The on_main values() loop uses the same
        # snapshot pattern.
        sget-object v1, $SKIP_ENGINE_CLASS->VIDEOS:Ljava/util/WeakHashMap;
        monitor-enter v1
        invoke-virtual {v1}, Ljava/util/WeakHashMap;->entrySet()Ljava/util/Set;
        move-result-object v0
        new-instance v2, Ljava/util/ArrayList;
        invoke-direct {v2, v0}, Ljava/util/ArrayList;-><init>(Ljava/util/Collection;)V
        monitor-exit v1
        # Seed both candidates: on an empty snapshot :scan is reached without the
        # loop ever running, and ART fails verification on read-before-write.
        const/4 v4, 0x0
        const/4 v6, 0x0

        invoke-virtual {v2}, Ljava/util/ArrayList;->iterator()Ljava/util/Iterator;
        move-result-object v3

        :loop
        invoke-interface {v3}, Ljava/util/Iterator;->hasNext()Z
        move-result v5
        if-eqz v5, :scan
        invoke-interface {v3}, Ljava/util/Iterator;->next()Ljava/lang/Object;
        move-result-object v0
        check-cast v0, Ljava/util/Map${'$'}Entry;
        invoke-interface {v0}, Ljava/util/Map${'$'}Entry;->getKey()Ljava/lang/Object;
        move-result-object v4
        check-cast v4, Lp73/a;
        invoke-interface {v0}, Ljava/util/Map${'$'}Entry;->getValue()Ljava/lang/Object;
        move-result-object v6
        check-cast v6, Lcom/vk/dto/common/VideoFile;
        goto :loop

        :scan
        if-eqz v4, :return
        # The remembered entry can be a video behind; the controller's own field decides
        # which video this resume belongs to (#103).
        invoke-static {v4}, $SKIP_ENGINE_CLASS;->videoOf(Lp73/a;)Lcom/vk/dto/common/VideoFile;
        move-result-object v6
        if-eqz v6, :return
        const-string v0, "revive"
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        invoke-static {v4, v6}, $SKIP_ENGINE_CLASS;->onVideoChanged(Lp73/a;Lcom/vk/dto/common/VideoFile;)V

        :return
        return-void
    .end method

    .method public static dbgState($SKIP_STATE_CLASS;)V
        .registers 9
        .param p0, "state"

        if-eqz p0, :return
        new-instance v0, Ljava/lang/StringBuilder;
        const-string v1, "t id="
        invoke-direct {v0, v1}, Ljava/lang/StringBuilder;-><init>(Ljava/lang/String;)V
        invoke-virtual {p0}, Ljava/lang/Object;->hashCode()I
        move-result v1
        invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(I)Ljava/lang/StringBuilder;
        iget-object v2, p0, $SKIP_STATE_CLASS->controller:Lp73/a;
        invoke-virtual {v2}, Ljava/lang/Object;->hashCode()I
        move-result v1
        const-string v3, " c="
        invoke-virtual {v0, v3}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(I)Ljava/lang/StringBuilder;
        const-string v3, " d="
        invoke-virtual {v0, v3}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        invoke-interface {v2}, Lp73/a;->getDuration()J
        move-result-wide v4
        invoke-virtual {v0, v4, v5}, Ljava/lang/StringBuilder;->append(J)Ljava/lang/StringBuilder;
        const-string v3, " gp="
        invoke-virtual {v0, v3}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        invoke-interface {v2}, Lp73/a;->getPosition()J
        move-result-wide v4
        invoke-virtual {v0, v4, v5}, Ljava/lang/StringBuilder;->append(J)Ljava/lang/StringBuilder;
        const-string v3, " vd="
        invoke-virtual {v0, v3}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        iget-object v3, p0, $SKIP_STATE_CLASS->video:Lcom/vk/dto/common/VideoFile;
        if-eqz v3, :nodur
        invoke-interface {v3}, Lcom/vk/dto/common/VideoFile;->getDuration()I
        move-result v4
        int-to-long v4, v4
        goto :dur
        :nodur
        const-wide/16 v4, -0x1

        :dur
        invoke-virtual {v0, v4, v5}, Ljava/lang/StringBuilder;->append(J)Ljava/lang/StringBuilder;
        const-string v3, " katt="
        invoke-virtual {v0, v3}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        instance-of v3, v2, Lcom/vk/libvideo/autoplay/VideoAutoPlay;
        if-eqz v3, :nok
        invoke-static {v2}, $SKIP_ENGINE_CLASS;->surfaceOf(Lp73/a;)Landroid/view/View;
        move-result-object v2
        if-eqz v2, :nok
        invoke-virtual {v2}, Landroid/view/View;->isAttachedToWindow()Z
        move-result v3
        const-string v4, "1 "
        goto :katto
        :nok
        const-string v4, "0 "
        const/4 v3, 0x0

        :katto
        invoke-virtual {v0, v4}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        invoke-virtual {v0, v3}, Ljava/lang/StringBuilder;->append(I)Ljava/lang/StringBuilder;
        invoke-virtual {v0}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;
        move-result-object v0
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V

        :return
        return-void
    .end method

    # TEMP: identity of a value, or a null marker.
    .method public static objlog(Ljava/lang/Object;)V
        .registers 3

        # if-nez = a value is present: the hash path; null falls into the marker.
        if-nez p0, :have
        const-string v0, "obj null"
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        return-void

        :have
        invoke-virtual {p0}, Ljava/lang/Object;->hashCode()I
        move-result v1
        const-string v0, "obj h"
        invoke-static {v0, v1}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        return-void
    .end method

    .method public static log(Ljava/lang/String;)V
        .registers 2
        .param p0, "message"

        const-string v0, "SponsorSkip"
        invoke-static {v0, p0}, Landroid/util/Log;->d(Ljava/lang/String;Ljava/lang/String;)I
        return-void
    .end method

    .method public static logInt(Ljava/lang/String;I)V
        .registers 3

        new-instance v0, Ljava/lang/StringBuilder;
        invoke-direct {v0}, Ljava/lang/StringBuilder;-><init>()V
        invoke-virtual {v0, p0}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        const-string v1, "="
        invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        invoke-virtual {v0, p1}, Ljava/lang/StringBuilder;->append(I)Ljava/lang/StringBuilder;
        invoke-virtual {v0}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;
        move-result-object v1
        const-string v0, "SponsorSkip"
        invoke-static {v0, v1}, Landroid/util/Log;->d(Ljava/lang/String;Ljava/lang/String;)I
        return-void
    .end method

    .method private static mainHandler()Landroid/os/Handler;
        .registers 1

        sget-object v0, $SKIP_ENGINE_CLASS->MAIN:Landroid/os/Handler;
        return-object v0
    .end method

    .method public static onMain()Z
        .registers 2

        invoke-static {}, Landroid/os/Looper;->myLooper()Landroid/os/Looper;
        move-result-object v0
        invoke-static {}, Landroid/os/Looper;->getMainLooper()Landroid/os/Looper;
        move-result-object v1
        if-eq v0, v1, :same
        const/4 v0, 0x0
        return v0

        :same
        const/4 v0, 0x1
        return v0
    .end method

    .method private static postVideo(Lp73/a;Lcom/vk/dto/common/VideoFile;)V
        .registers 6

        new-instance v0, $SKIP_MAIN_CLASS;
        const/4 v1, 0x0
        const/4 v2, 0x0
        move-object v3, p0
        move-object v4, p1
        const/4 v5, 0x0
        invoke-direct/range {v0 .. v5}, $SKIP_MAIN_CLASS;-><init>(I$SKIP_STATE_CLASS;Lp73/a;Lcom/vk/dto/common/VideoFile;Landroid/view/View;)V
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->postMain(Ljava/lang/Runnable;)V
        return-void
    .end method

    .method private static postMain(Ljava/lang/Runnable;)V
        .registers 2

        sget-object v0, $SKIP_ENGINE_CLASS->MAIN:Landroid/os/Handler;
        if-eqz v0, :return
        invoke-virtual {v0, p0}, Landroid/os/Handler;->post(Ljava/lang/Runnable;)Z

        :return
        return-void
    .end method

    .method public static trace(Ljava/lang/String;Landroid/view/View;)V
        .registers 6

        const-string v0, " t="
        invoke-virtual {p0, v0}, Ljava/lang/String;->concat(Ljava/lang/String;)Ljava/lang/String;
        move-result-object v0
        invoke-static {}, Ljava/lang/Thread;->currentThread()Ljava/lang/Thread;
        move-result-object v1
        invoke-virtual {v1}, Ljava/lang/Thread;->getName()Ljava/lang/String;
        move-result-object v1
        invoke-virtual {v0, v1}, Ljava/lang/String;->concat(Ljava/lang/String;)Ljava/lang/String;
        move-result-object v0
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        if-eqz p1, :return
        invoke-virtual {p1}, Landroid/view/View;->getParent()Landroid/view/ViewParent;
        move-result-object v1
        if-eqz v1, :return
        check-cast v1, Landroid/view/ViewGroup;
        invoke-virtual {v1}, Landroid/view/ViewGroup;->isInLayout()Z
        move-result v2
        if-eqz v2, :flat
        const-string v2, "|inLayout=1"
        goto :emit

        :flat
        const-string v2, "|inLayout=0"

        :emit
        invoke-virtual {v0, v2}, Ljava/lang/String;->concat(Ljava/lang/String;)Ljava/lang/String;
        move-result-object v0
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V

        :return
        return-void
    .end method

    .method public static onVideoChanged(Lp73/a;Lcom/vk/dto/common/VideoFile;)V
        .registers 16
        .param p0, "controller"
        .param p1, "videoFile"

        move-object/from16 v0, p0
        move-object/from16 v1, p1
        const-string v10, "hook"
        invoke-static {v10}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        if-eqz v0, :v0null
        invoke-static {}, $SKIP_ENGINE_CLASS;->onMain()Z
        move-result v10
        if-nez v10, :on_main
        invoke-static {v0, v1}, $SKIP_ENGINE_CLASS;->postVideo(Lp73/a;Lcom/vk/dto/common/VideoFile;)V
        return-void

        :on_main
        # The field the hand-off just wrote is the truth: the hook runs after that write.
        # The hand-off argument is only the fallback for a field nulled in between (#103).
        invoke-static {v0, v1}, $SKIP_ENGINE_CLASS;->truthVideo(Lp73/a;Lcom/vk/dto/common/VideoFile;)Lcom/vk/dto/common/VideoFile;
        move-result-object v1
        if-eqz v1, :v1null
        invoke-static {}, $BEHAVIOR_STORE_CLASS;->isEnabled()Z
        move-result v2
        new-instance v10, Ljava/lang/StringBuilder;
        const-string v11, "isEnabled="
        invoke-direct {v10, v11}, Ljava/lang/StringBuilder;-><init>(Ljava/lang/String;)V
        invoke-virtual {v10, v2}, Ljava/lang/StringBuilder;->append(I)Ljava/lang/StringBuilder;
        invoke-virtual {v10}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;
        move-result-object v10
        invoke-static {v10}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        const-string v10, "enabled"
        invoke-static {v10}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        # Segments are not built here: every tick resolves them from the controller's
        # live video id. This state starts empty and fills on its first tick.
        new-instance v2, Landroid/os/Handler;
        invoke-static {}, Landroid/os/Looper;->getMainLooper()Landroid/os/Looper;
        move-result-object v3
        invoke-direct {v2, v3}, Landroid/os/Handler;-><init>(Landroid/os/Looper;)V
        const/4 v3, 0x0
        new-array v3, v3, [Z
        new-instance v10, $SKIP_STATE_CLASS;
        move-object v11, v0
        sget-object v12, $SKIP_ENGINE_CLASS->EMPTY:$SEGMENT_ARRAY
        move-object v13, v3
        move-object v14, v2
        const/4 v15, 0x0
        invoke-direct/range {v10 .. v15}, $SKIP_STATE_CLASS;-><init>(Lp73/a;$SEGMENT_ARRAY[ZLandroid/os/Handler;Ljava/lang/Runnable;)V
        # The state must remember the very instance the field holds: the identity check
        # compares against that field, and the hook argument can be a different instance
        # of the same video (#103). Re-read at the write site because v1/v9 are consumed
        # as a long pair by the classify range invoke.
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->videoOf(Lp73/a;)Lcom/vk/dto/common/VideoFile;
        move-result-object v9
        # The field can already be gone again (a release racing the hook): the hand-off
        # argument is then the only video this state has, and a state without one can
        # never load its segments (#120 resume).
        if-nez v9, :seed_video
        move-object v9, v1

        :seed_video
        iput-object v9, v10, $SKIP_STATE_CLASS->video:Lcom/vk/dto/common/VideoFile;
        invoke-static {v0, v9}, $SKIP_ENGINE_CLASS;->rememberVideo(Lp73/a;Lcom/vk/dto/common/VideoFile;)V
        invoke-static {}, Landroid/os/SystemClock;->elapsedRealtime()J
        move-result-wide v6
        const-wide/16 v8, 0xfa0
        add-long/2addr v6, v8
        iput-wide v6, v10, $SKIP_STATE_CLASS->emptyUntil:J
        new-instance v11, $SKIP_TICK_CLASS;
        invoke-direct {v11, v10}, $SKIP_TICK_CLASS;-><init>($SKIP_STATE_CLASS;)V
        iput-object v11, v10, $SKIP_STATE_CLASS->tick:Ljava/lang/Runnable;
        check-cast v0, Lcom/vk/libvideo/autoplay/VideoAutoPlay;
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->surfaceOf(Lp73/a;)Landroid/view/View;
        move-result-object v12
        if-eqz v12, :attached
        invoke-static {v0, v12}, $SKIP_ENGINE_CLASS;->rememberView(Lp73/a;Landroid/view/View;)V

        :attached
        invoke-static {v0, v10}, $SKIP_ENGINE_CLASS;->put(Lp73/a;$SKIP_STATE_CLASS;)V
        const-wide/16 v4, 0xfa
        invoke-virtual {v2, v11, v4, v5}, Landroid/os/Handler;->postDelayed(Ljava/lang/Runnable;J)Z
        return-void

        :v0null
        const-string v10, "v0null"
        invoke-static {v10}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        goto :return

        :v1null
        const-string v10, "v1null"
        invoke-static {v10}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        goto :clear

        :clear
        const-string v10, "clear"
        invoke-static {v10}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->clear(Lp73/a;)V

        :return
        const-string v10, "return"
        invoke-static {v10}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        return-void
    .end method

    .method public static onViewAttached(Lp73/a;Landroid/view/View;)V
        .registers 14
        .param p0, "controller"
        .param p1, "view"

        if-eqz p0, :return
        if-eqz p1, :return
        invoke-static {p0}, $SKIP_ENGINE_CLASS;->stateOf(Lp73/a;)$SKIP_STATE_CLASS;
        move-result-object v0
        invoke-static {p0, p1}, $SKIP_ENGINE_CLASS;->rememberView(Lp73/a;Landroid/view/View;)V
        if-eqz v0, :rebuild
        # No owner to publish: the next tick recomputes ownership from the ACTIVE
        # controller. The attach only records the surface and folds now.
        iput-object p1, v0, $SKIP_STATE_CLASS->view:Landroid/view/View;
        # The attach event is the fold trigger: re-parent and re-measure right here,
        # not on the next 250ms tick, so a mini hand-off cannot lose the race to the
        # stale surface the previous tick remembered.
        invoke-static {}, $SKIP_ENGINE_CLASS;->onMain()Z
        move-result v1
        if-nez v1, :inline
        new-instance v1, $SKIP_MAIN_CLASS;
        const/4 v2, 0x4
        move-object v3, v0
        const/4 v4, 0x0
        const/4 v5, 0x0
        move-object v6, p1
        invoke-direct/range {v1 .. v6}, $SKIP_MAIN_CLASS;-><init>(I$SKIP_STATE_CLASS;Lp73/a;Lcom/vk/dto/common/VideoFile;Landroid/view/View;)V
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->postMain(Ljava/lang/Runnable;)V
        return-void

        :inline
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->redraw($SKIP_STATE_CLASS;)V
        # The attach event is also the band trigger: the bar the app just handed over may
        # never see a section event, so the colouring is re-derived from the remembered
        # sections here (#89).
        invoke-static {p1}, $SEEK_SECTIONS_CLASS;->resume(Landroid/view/View;)V
        return-void

        # A resume re-attaches the view without announcing the video again; rebuild
        # the state so a released-and-resumed player keeps its engine.
        :rebuild
        invoke-static {p0}, $SKIP_ENGINE_CLASS;->videoOf(Lp73/a;)Lcom/vk/dto/common/VideoFile;
        move-result-object v0
        if-eqz v0, :return
        invoke-static {p0, v0}, $SKIP_ENGINE_CLASS;->onVideoChanged(Lp73/a;Lcom/vk/dto/common/VideoFile;)V
        # The rebuilt state has to learn this attach view too, or it could never own the
        # surface and the chip would stay parked after a lock/unlock resume (#99).
        invoke-static {p0}, $SKIP_ENGINE_CLASS;->stateOf(Lp73/a;)$SKIP_STATE_CLASS;
        move-result-object v0
        if-eqz v0, :rebuild_post
        iput-object p1, v0, $SKIP_STATE_CLASS->view:Landroid/view/View;

        :rebuild_post
        new-instance v1, $SKIP_MAIN_CLASS;
        const/4 v2, 0x4
        const/4 v3, 0x0
        const/4 v4, 0x0
        const/4 v5, 0x0
        move-object v6, p1
        invoke-direct/range {v1 .. v6}, $SKIP_MAIN_CLASS;-><init>(I$SKIP_STATE_CLASS;Lp73/a;Lcom/vk/dto/common/VideoFile;Landroid/view/View;)V
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->postMain(Ljava/lang/Runnable;)V

        :return
        return-void
    .end method

    # An attached-surface change while the button is up: re-run the whole show path
    # (parent, size, placement) against the surface that just attached.
    .method public static redraw($SKIP_STATE_CLASS;)V
        .registers 4
        .param p0, "state"

        if-eqz p0, :return
        # A late redraw on a state that no longer owns the surface must not resurrect its
        # chip over the owner's (#99).
        invoke-static {p0}, $SKIP_BUTTON_CLASS;->owns($SKIP_STATE_CLASS;)Z
        move-result v2
        # if-nez is "nonzero", i.e. the owner: it renders, a non-owner falls through to the
        # hide. `if-eqz` here reversed the gate and hid exactly the owning state (#124).
        if-nez v2, :owner
        invoke-static {p0}, $SKIP_BUTTON_CLASS;->hide($SKIP_STATE_CLASS;)V
        return-void

        :owner
        # A disabled feature must not show a chip on a late attach: evaluate() also checks
        # this, but only on the next tick.
        invoke-static {}, $BEHAVIOR_STORE_CLASS;->isEnabled()Z
        move-result v1
        if-nez v1, :enabled
        invoke-static {p0}, $SKIP_BUTTON_CLASS;->hide($SKIP_STATE_CLASS;)V
        return-void

        :enabled
        # Re-derive the label from the PLAYER's current position, not from lastIndex: a
        # resume (lock/unlock) rebuilds the state with lastIndex 0 and the first segment
        # text would flash until the next tick repositioned it (#99). Without a live
        # position at all, hide beats the stale lastIndex (#103).
        invoke-static {p0}, $SKIP_BUTTON_CLASS;->indexAt($SKIP_STATE_CLASS;)I
        move-result v1
        # if-gez branches when the index is zero or above; a -1 must fall through into
        # the hide below.
        if-gez v1, :index
        invoke-static {p0}, $SKIP_BUTTON_CLASS;->hide($SKIP_STATE_CLASS;)V
        return-void

        :index
        # show() also re-parents: a surface that moved to another window (fullscreen
        # dialog) leaves a visible button on the old content view, dead to touch (#99).
        invoke-static {p0, v1}, $SKIP_BUTTON_CLASS;->show($SKIP_STATE_CLASS;I)V

        :return
        return-void
    .end method

    .method private static rememberVideo(Lp73/a;Lcom/vk/dto/common/VideoFile;)V
        .registers 4

        if-eqz p0, :return
        if-eqz p1, :return
        sget-object v0, $SKIP_ENGINE_CLASS->VIDEOS:Ljava/util/WeakHashMap;
        monitor-enter v0
        # The same video handed over again (resume, re-attach) keeps the entry; only a
        # different identity is worth a write (#103).
        invoke-virtual {v0, p0}, Ljava/util/WeakHashMap;->get(Ljava/lang/Object;)Ljava/lang/Object;
        move-result-object v1
        check-cast v1, Lcom/vk/dto/common/VideoFile;
        # if-eq is "equal": only an identical identity leaves the existing entry alone.
        if-eq v1, p1, :skip
        invoke-virtual {v0, p0, p1}, Ljava/util/WeakHashMap;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;

        :skip
        monitor-exit v0

        :return
        return-void
    .end method

    .method public static rememberBar(Landroid/view/View;)V
        .registers 4

        if-eqz p0, :return
        new-instance v1, Ljava/lang/ref/WeakReference;
        invoke-direct {v1, p0}, Ljava/lang/ref/WeakReference;-><init>(Ljava/lang/Object;)V
        sput-object v1, $SKIP_ENGINE_CLASS->BAR:Ljava/lang/ref/WeakReference;
        const-string v0, "bar set"
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V

        :return
        return-void
    .end method

    # ProgressBar.getProgressDrawable() can return null after a programmatic setProgressDrawable on
    # an AppCompatSeekBar (Samsung keeps the real drawable out of that getter). Fall back to reading
    # every Drawable-typed field along the class chain and take the first non-ColorDrawable one.
    .method public static track(Landroid/widget/ProgressBar;)Landroid/graphics/drawable/Drawable;
        .registers 8

        invoke-virtual {p0}, Landroid/widget/ProgressBar;->getProgressDrawable()Landroid/graphics/drawable/Drawable;
        move-result-object v4
        # A readable drawable is the answer; only a hidden one needs the field walk.
        if-nez v4, :ret
        invoke-virtual {p0}, Ljava/lang/Object;->getClass()Ljava/lang/Class;
        move-result-object v1

        :loop
        if-eqz v1, :ret
        :try_f
        invoke-virtual {v1}, Ljava/lang/Class;->getDeclaredFields()[Ljava/lang/reflect/Field;
        move-result-object v2
        if-eqz v2, :ret
        const/4 v3, 0x0

        :floop
        array-length v5, v2
        if-ge v3, v5, :fdone
        aget-object v0, v2, v3
        if-eqz v0, :fnext
        invoke-virtual {v0}, Ljava/lang/reflect/Field;->getType()Ljava/lang/Class;
        move-result-object v5
        const-class v6, Landroid/graphics/drawable/Drawable;
        if-ne v5, v6, :fnext
        const/4 v5, 0x1
        invoke-virtual {v0, v5}, Ljava/lang/reflect/Field;->setAccessible(Z)V
        invoke-virtual {v0, p0}, Ljava/lang/reflect/Field;->get(Ljava/lang/Object;)Ljava/lang/Object;
        move-result-object v0
        check-cast v0, Landroid/graphics/drawable/Drawable;
        if-eqz v0, :fnext
        instance-of v5, v0, Landroid/graphics/drawable/ColorDrawable;
        if-nez v5, :fnext
        return-object v0

        :fnext
        add-int/lit8 v3, v3, 0x1
        goto :floop

        :fdone
        :try_f_end

        :fail_f
        invoke-virtual {v1}, Ljava/lang/Class;->getSuperclass()Ljava/lang/Class;
        move-result-object v1
        goto :loop

        :ret
        return-object v4

        .catch Ljava/lang/Throwable; {:try_f .. :try_f_end} :fail_f
    .end method

    # The composite seek view wraps the real bar; walk down to the ProgressBar.
    .method public static findBar(Landroid/view/View;I)Landroid/widget/ProgressBar;
        .registers 6

        if-eqz p0, :null
        instance-of v0, p0, Landroid/widget/ProgressBar;
        if-nez v0, :hit
        if-lez p1, :null
        instance-of v0, p0, Landroid/view/ViewGroup;
        if-eqz v0, :null
        check-cast p0, Landroid/view/ViewGroup;
        const/4 v0, 0x0
        add-int/lit8 v1, p1, -0x1

        :loop
        invoke-virtual {p0}, Landroid/view/ViewGroup;->getChildCount()I
        move-result v2
        # Exit only when the index is exhausted; `if-lt` bailed out on the first child
        # (0 < count -> :null) and never visited anything (#89, CR round 2).
        if-ge v0, v2, :null
        invoke-virtual {p0, v0}, Landroid/view/ViewGroup;->getChildAt(I)Landroid/view/View;
        move-result-object v2
        invoke-static {v2, v1}, $SKIP_ENGINE_CLASS;->findBar(Landroid/view/View;I)Landroid/widget/ProgressBar;
        move-result-object v3
        if-eqz v3, :next
        return-object v3

        :next
        add-int/lit8 v0, v0, 0x1
        goto :loop

        :hit
        check-cast p0, Landroid/widget/ProgressBar;
        return-object p0

        :null
        const/4 v0, 0x0
        return-object v0
    .end method

    .method private static videoOf(Lp73/a;)Lcom/vk/dto/common/VideoFile;
        .registers 4

        if-eqz p0, :null
        # The controller field is the truth: it is written by the very hand-off the hook
        # sits on. The remembered entry can be one video behind after a switch the hook
        # missed, and rebuilding from it would resurrect the previous video's segments
        # on the new one (#103).
        check-cast p0, Lcom/vk/libvideo/autoplay/VideoAutoPlay;
        iget-object v1, p0, Lcom/vk/libvideo/autoplay/VideoAutoPlay;->B:Lcom/vk/dto/common/VideoFile;
        if-eqz v1, :from_map
        return-object v1

        :from_map
        sget-object v0, $SKIP_ENGINE_CLASS->VIDEOS:Ljava/util/WeakHashMap;
        monitor-enter v0
        invoke-virtual {v0, p0}, Ljava/util/WeakHashMap;->get(Ljava/lang/Object;)Ljava/lang/Object;
        move-result-object v1
        check-cast v1, Lcom/vk/dto/common/VideoFile;
        monitor-exit v0
        return-object v1

        :null
        const/4 v1, 0x0
        return-object v1
    .end method

    # The video the main-thread rebuild must use: the controller field (the hand-off writes
    # it before the hook runs), falling back to the hand-off argument when the field reads
    # null — a release racing the posted run must not clear a video we were handed (#103).
    .method private static truthVideo(Lp73/a;Lcom/vk/dto/common/VideoFile;)Lcom/vk/dto/common/VideoFile;
        .registers 3

        invoke-static {p0}, $SKIP_ENGINE_CLASS;->videoOf(Lp73/a;)Lcom/vk/dto/common/VideoFile;
        move-result-object v0
        if-nez v0, :return
        return-object v0

        :return
        return-object p1
    .end method

    # Identity of a video: owner id in the high half, video id in the low half. The
    # pair survives a fresh VideoFile instance for the same video; the instance
    # identity does not.
    .method private static vidKey(Lcom/vk/dto/common/VideoFile;)J
        .registers 8

        const-wide/16 v0, 0x0
        if-eqz p0, :return
        invoke-interface {p0}, Lcom/vk/dto/common/VideoFile;->l0()I
        move-result v2
        int-to-long v2, v2
        # 0xffffffff is the int -1 to smali and const-wide/16 sign-extends it, so the
        # AND would clear nothing: spell the 64-bit mask out, `.L` included.
        const-wide v4, 0x00000000ffffffffL
        and-long/2addr v2, v4
        invoke-interface {p0}, Lcom/vk/dto/common/VideoFile;->P0()Lcom/vk/dto/common/id/UserId;
        move-result-object v4
        if-eqz v4, :no_owner
        invoke-virtual {v4}, Lcom/vk/dto/common/id/UserId;->c()J
        move-result-wide v4
        const/16 v6, 0x20
        shl-long/2addr v4, v6
        or-long/2addr v2, v4

        :no_owner
        move-wide v0, v2

        :return
        return-wide v0
    .end method

    # The segments of [video], built once per video identity and cached by key. An
    # empty read is not cached, so the next tick retries until the episodes arrive.
    .method private static segmentsFor(Lcom/vk/dto/common/VideoFile;)$SEGMENT_ARRAY
        .registers 16
        .param p0, "video"

        if-eqz p0, :empty
        invoke-static {p0}, $SKIP_ENGINE_CLASS;->vidKey(Lcom/vk/dto/common/VideoFile;)J
        move-result-wide v0
        new-instance v2, Ljava/lang/Long;
        invoke-direct {v2, v0, v1}, Ljava/lang/Long;-><init>(J)V
        sget-object v3, $SKIP_ENGINE_CLASS->SEGS:Ljava/util/HashMap;
        monitor-enter v3
        invoke-virtual {v3, v2}, Ljava/util/HashMap;->get(Ljava/lang/Object;)Ljava/lang/Object;
        move-result-object v4
        check-cast v4, $SEGMENT_ARRAY
        monitor-exit v3
        if-nez v4, :return_hit

        invoke-interface {p0}, Lcom/vk/dto/common/VideoFile;->getDuration()I
        move-result v4
        int-to-long v4, v4
        const-wide/16 v6, 0x3e8
        mul-long/2addr v4, v6
        invoke-static {p0, v4, v5}, $EPISODES_CLASS;->read(Lcom/vk/dto/common/VideoFile;J)$SEGMENT_ARRAY
        move-result-object v5
        array-length v6, v5
        if-eqz v6, :empty

        const/4 v7, 0x0
        invoke-interface {p0}, Lcom/vk/dto/common/VideoFile;->P0()Lcom/vk/dto/common/id/UserId;
        move-result-object v4
        if-eqz v4, :no_owner
        invoke-virtual {v4}, Lcom/vk/dto/common/id/UserId;->c()J
        move-result-wide v8
        goto :owner_ok

        :no_owner
        const-wide/16 v8, 0x0

        :owner_ok
        const/4 v11, 0x0

        :classify
        if-ge v11, v6, :classified
        aget-object v2, v5, v11
        iget-object v10, v2, $SEGMENT_CLASS->name:Ljava/lang/String;
        iget-wide v12, v2, $SEGMENT_CLASS->startMs:J
        iget-wide v14, v2, $SEGMENT_CLASS->endMs:J
        invoke-static/range {v8 .. v15}, $RULES_CLASS;->classify(JLjava/lang/String;IJJ)I
        move-result v4
        if-ltz v4, :next
        iput v4, v2, $SEGMENT_CLASS->category:I
        add-int/lit8 v7, v7, 0x1

        :next
        add-int/lit8 v11, v11, 0x1
        goto :classify

        :classified
        if-eqz v7, :empty
        new-array v4, v6, [Z
        sget-object v2, $SKIP_ENGINE_CLASS->SEGS:Ljava/util/HashMap;
        monitor-enter v2
        # v0:v1 still holds the key from the top: p0 (v15) is the high half of the
        # classification's endMs long by now and cannot be passed as the video reference.
        new-instance v3, Ljava/lang/Long;
        invoke-direct {v3, v0, v1}, Ljava/lang/Long;-><init>(J)V
        invoke-virtual {v2, v3, v5}, Ljava/util/HashMap;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
        sget-object v0, $SKIP_ENGINE_CLASS->USED:Ljava/util/HashMap;
        invoke-virtual {v0, v3, v4}, Ljava/util/HashMap;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
        monitor-exit v2
        return-object v5

        :return_hit
        return-object v4

        :empty
        sget-object v0, $SKIP_ENGINE_CLASS->EMPTY:$SEGMENT_ARRAY
        return-object v0
    .end method

    # The section install: the length of the video on the bar and its episode boundaries
    # (`qr7/g`: start in `a`, chapter text in `b`). Every open, seek and chapter change
    # re-installs, so this layer is always the PLAYING video, even while the controller's
    # video object is a neighbour's preload (#120 resume). The same filter, order and
    # closing rules as `Episodes.read` apply, and the categories are resolved here so a
    # tick only references the result.
    .method public static onSections(ILjava/util/ArrayList;)V
        .registers 16

        invoke-static {}, Landroid/os/SystemClock;->elapsedRealtime()J
        move-result-wide v0
        sput-wide v0, $SKIP_ENGINE_CLASS->SECT_AT:J
        sput p0, $SKIP_ENGINE_CLASS->SECT_MAX:I
        const/4 v0, 0x0
        sput v0, $SKIP_ENGINE_CLASS->SECT_UNIT:I
        sget v0, $SKIP_ENGINE_CLASS->SECT_GEN:I
        add-int/lit8 v0, v0, 0x1
        sput v0, $SKIP_ENGINE_CLASS->SECT_GEN:I
        # The flag key is the generation, so a new install starts unconsumed.
        neg-int v0, v0
        add-int/lit8 v0, v0, -0x1
        int-to-long v0, v0
        new-instance v5, Ljava/lang/Long;
        invoke-direct {v5, v0, v1}, Ljava/lang/Long;-><init>(J)V
        sput-object v5, $SKIP_ENGINE_CLASS->SECT_UID:Ljava/lang/Long;
        sget-object v6, $SKIP_ENGINE_CLASS->EMPTY:$SEGMENT_ARRAY
        sput-object v6, $SKIP_ENGINE_CLASS->SECT_SEGS:$SEGMENT_ARRAY
        const/4 v0, 0x0
        if-eqz p1, :log
        if-lez p0, :log
        invoke-virtual {p1}, Ljava/util/ArrayList;->size()I
        move-result v0
        if-eqz v0, :log

        new-instance v4, Ljava/util/ArrayList;
        invoke-direct {v4}, Ljava/util/ArrayList;-><init>()V
        int-to-long v2, p0
        const/4 v1, 0x0

        :loop
        if-ge v1, v0, :build
        invoke-virtual {p1, v1}, Ljava/util/ArrayList;->get(I)Ljava/lang/Object;
        move-result-object v13
        if-eqz v13, :advance
        check-cast v13, Lqr7/g;
        iget-object v12, v13, Lqr7/g;->b:Ljava/lang/String;
        if-eqz v12, :advance
        invoke-virtual {v12}, Ljava/lang/String;->trim()Ljava/lang/String;
        move-result-object v12
        invoke-virtual {v12}, Ljava/lang/String;->length()I
        move-result v5
        if-eqz v5, :advance
        iget-wide v6, v13, Lqr7/g;->a:J
        # A wide pair is not an int: compare, then branch on the result.
        const-wide/16 v10, 0x0
        cmp-long v5, v6, v10
        # if-ltz is "below zero": a negative start is dropped.
        if-ltz v5, :advance
        cmp-long v5, v6, v2
        # if-gez = at or past the length: dropped.
        if-gez v5, :advance
        const-wide/16 v8, 0x0
        move-object v10, v12
        const/4 v11, -0x1
        new-instance v5, $SEGMENT_CLASS
        invoke-direct/range {v5 .. v11}, $SEGMENT_CLASS-><init>(JJLjava/lang/String;I)V
        invoke-virtual {v4, v5}, Ljava/util/ArrayList;->add(Ljava/lang/Object;)Z

        :advance
        add-int/lit8 v1, v1, 0x1
        goto :loop

        :build
        invoke-virtual {v4}, Ljava/util/ArrayList;->size()I
        move-result v0
        if-eqz v0, :log
        const/16 v5, 0x1f4
        # if-le = at or below the cap: the count stays.
        if-le v0, v5, :sized
        move v0, v5

        :sized
        new-array v3, v0, [$SEGMENT_CLASS
        const/4 v1, 0x0

        :copy
        if-ge v1, v0, :closing
        invoke-virtual {v4, v1}, Ljava/util/ArrayList;->get(I)Ljava/lang/Object;
        move-result-object v5
        check-cast v5, $SEGMENT_CLASS;
        aput-object v5, v3, v1
        add-int/lit8 v1, v1, 0x1
        goto :copy

        # Every segment ends at the next start; the last one runs to the length.
        :closing
        const/4 v1, 0x0

        :ends
        add-int/lit8 v5, v1, 0x1
        if-ge v5, v0, :last
        aget-object v6, v3, v1
        aget-object v5, v3, v5
        iget-wide v8, v5, $SEGMENT_CLASS->startMs:J
        iput-wide v8, v6, $SEGMENT_CLASS->endMs:J
        add-int/lit8 v1, v1, 0x1
        goto :ends

        :last
        int-to-long v8, p0
        add-int/lit8 v1, v0, -0x1
        aget-object v6, v3, v1
        iput-wide v8, v6, $SEGMENT_CLASS->endMs:J
        const/4 v1, 0x0

        :classify
        if-ge v1, v0, :store
        aget-object v6, v3, v1
        sget-wide v4, $RULES_CLASS->OWNER_ID:J
        iget-object v6, v6, $SEGMENT_CLASS->name:Ljava/lang/String;
        move v7, v1
        aget-object v8, v3, v1
        iget-wide v8, v8, $SEGMENT_CLASS->startMs:J
        aget-object v10, v3, v1
        iget-wide v10, v10, $SEGMENT_CLASS->endMs:J
        invoke-static/range {v4 .. v11}, $RULES_CLASS;->classify(JLjava/lang/String;IJJ)I
        move-result v5
        aget-object v6, v3, v1
        iput v5, v6, $SEGMENT_CLASS->category:I
        add-int/lit8 v1, v1, 0x1
        goto :classify

        :store
        sput-object v3, $SKIP_ENGINE_CLASS->SECT_SEGS:$SEGMENT_ARRAY
        new-array v1, v0, [Z
        sget-object v5, $SKIP_ENGINE_CLASS->SECT_UID:Ljava/lang/Long;
        sget-object v6, $SKIP_ENGINE_CLASS->SECT_USED:Ljava/util/HashMap;
        monitor-enter v6
        invoke-virtual {v6, v5, v1}, Ljava/util/HashMap;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
        monitor-exit v6

        :log
        const-string v1, "sect"
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        const-string v1, "sect n"
        invoke-static {v1, v0}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        const-string v1, "sect max"
        invoke-static {v1, p0}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        return-void
    .end method

    # The installed section timeline, if it is still the current one. A section install
    # announces the video the bar is on, so an installed length the state's video object
    # denies (or a state with no segments at all) proves the object is a neighbour's
    # preload; the state then renders and evaluates on the installed timeline (#120).
    .method private static sect($SKIP_STATE_CLASS;Lcom/vk/dto/common/VideoFile;)Z
        .registers 14

        if-eqz p0, :no
        sget-object v4, $SKIP_ENGINE_CLASS->SECT_SEGS:$SEGMENT_ARRAY
        if-eqz v4, :no
        array-length v5, v4
        if-eqz v5, :no
        # Already on the installed timeline: keep it for as long as it is installed,
        # whatever its age — an install does not repeat while the same video plays. An
        # undecided unit skips the shortcut so the scale can still run.
        sget v5, $SKIP_ENGINE_CLASS->SECT_UNIT:I
        if-eqz v5, :keep_done
        iget-object v5, p0, $SKIP_STATE_CLASS->segments:$SEGMENT_ARRAY
        if-ne v4, v5, :ok

        :keep_done
        sget v4, $SKIP_ENGINE_CLASS->SECT_MAX:I
        if-lez v4, :no
        # The install belongs to the video on the bar by construction (the hook sits on the
        # bar's own install), so the state's video OBJECT may be a neighbour's preload and
        # its owner cannot decide: freshness and an agreeing length do (#120 resume).
        # The install arrives in the seek bar's unit (seconds on this host) while every
        # engine position is ms: normalise once or no chapter can ever match (#120).
        invoke-static {p1}, $SKIP_ENGINE_CLASS;->sectScale(Lcom/vk/dto/common/VideoFile;)V
        # Contradiction: the state has no segments, or its video length disagrees with
        # the installed timeline by more than two seconds.
        iget-object v5, p0, $SKIP_STATE_CLASS->segments:$SEGMENT_ARRAY
        if-eqz v5, :ok
        array-length v5, v5
        if-eqz v5, :ok
        if-eqz p1, :ok
        invoke-interface {p1}, Lcom/vk/dto/common/VideoFile;->getDuration()I
        move-result v5
        int-to-long v6, v5
        const-wide/16 v8, 0x3e8
        mul-long/2addr v6, v8
        sget v5, $SKIP_ENGINE_CLASS->SECT_MAX:I
        int-to-long v8, v5
        sub-long v6, v6, v8
        const-wide/16 v8, 0x0
        cmp-long v5, v6, v8
        if-ltz v5, :abs
        goto :cmp

        :abs
        neg-long v6, v6

        :cmp
        const-wide/16 v8, 0x7d0
        cmp-long v5, v6, v8
        # if-lez = the timeline and the object agree: the same video, so the install is
        # adopted whatever its age (an install does not repeat while it plays).
        if-lez v5, :ok
        # A contradiction is only trusted from a fresh install: an old one may belong to
        # a previous video.
        invoke-static {}, Landroid/os/SystemClock;->elapsedRealtime()J
        move-result-wide v0
        sget-wide v2, $SKIP_ENGINE_CLASS->SECT_AT:J
        sub-long v0, v0, v2
        const-wide/32 v2, 0xea60
        cmp-long v4, v0, v2
        # if-lez = within the minute window: a fresh install may override the object.
        if-lez v4, :ok
        goto :no

        :ok
        sget-object v4, $SKIP_ENGINE_CLASS->SECT_SEGS:$SEGMENT_ARRAY
        iput-object v4, p0, $SKIP_STATE_CLASS->segments:$SEGMENT_ARRAY
        invoke-static {}, $SKIP_ENGINE_CLASS;->sectUses()[Z
        move-result-object v4
        iput-object v4, p0, $SKIP_STATE_CLASS->consumed:[Z
        sget v4, $SKIP_ENGINE_CLASS->SECT_MAX:I
        iput v4, p0, $SKIP_STATE_CLASS->sectMax:I
        const/4 v4, 0x1
        iput-boolean v4, p0, $SKIP_STATE_CLASS->sect:Z
        return v4

        :no
        const/4 v4, 0x0
        return v4
    .end method

    # Scales the installed timeline to ms, once, anchored to the video duration in ms:
    # the length only matches the duration raw when the install already is ms, and after
    # a x1000 when it is seconds. Ambiguous pairs stay untouched and are retried.
    .method private static sectScale(Lcom/vk/dto/common/VideoFile;)V
        .registers 16

        sget v0, $SKIP_ENGINE_CLASS->SECT_UNIT:I
        const-string v3, "sc u"
        invoke-static {v3, v0}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        # if-nez = a unit is already known.
        if-nez v0, :return
        if-eqz p0, :return
        sget v0, $SKIP_ENGINE_CLASS->SECT_MAX:I
        if-lez v0, :return
        invoke-interface {p0}, Lcom/vk/dto/common/VideoFile;->getDuration()I
        move-result v1
        if-lez v1, :return
        # VideoFile duration is seconds, every engine length is ms (the object path in
        # segmentsFor multiplies it the same way): anchor in ms.
        const/16 v3, 0x3e8
        mul-int/2addr v1, v3
        const-string v3, "sc d"
        invoke-static {v3, v1}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        # v1 = duration ms, v0 = installed length, both compared with the 2 s tolerance.
        sub-int v2, v1, v0
        invoke-static {v2}, Ljava/lang/Math;->abs(I)I
        move-result v2
        const/16 v3, 0x7d0
        # if-le = within tolerance: the install already is ms.
        if-le v2, v3, :ms
        const/16 v3, 0x3e8
        mul-int/2addr v0, v3
        sub-int v2, v1, v0
        invoke-static {v2}, Ljava/lang/Math;->abs(I)I
        move-result v2
        const/16 v3, 0x7d0
        # if-le = a x1000 matches: the install is in seconds.
        if-le v2, v3, :secs
        # Neither anchor matches (a neighbour's duration contested the install): a
        # chaptered video shorter than 100 s in ms is implausible, so a raw length below
        # 100000 ms is seconds and anything above is ms. Re-read the raw length, the
        # anchors have already overwritten the register with a scaled value.
        sget v0, $SKIP_ENGINE_CLASS->SECT_MAX:I
        const v3, 0x186a0
        if-lt v0, v3, :secs
        goto :ms

        :ms
        const-string v3, "sc ms"
        invoke-static {v3}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        const/4 v0, 0x1
        sput v0, $SKIP_ENGINE_CLASS->SECT_UNIT:I
        # The install was classified before the unit was known: redo it in ms (the
        # positional intro rule compares against a millisecond 90 s limit).
        invoke-static {}, $SKIP_ENGINE_CLASS;->sectClassify()V
        return-void

        :secs
        const-string v3, "sc secs"
        invoke-static {v3}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        const/4 v0, 0x2
        sput v0, $SKIP_ENGINE_CLASS->SECT_UNIT:I
        sget v0, $SKIP_ENGINE_CLASS->SECT_MAX:I
        const/16 v2, 0x3e8
        mul-int/2addr v0, v2
        sput v0, $SKIP_ENGINE_CLASS->SECT_MAX:I
        sget-object v0, $SKIP_ENGINE_CLASS->SECT_SEGS:$SEGMENT_ARRAY
        if-eqz v0, :return
        # The boundary fields are final: the scaled copy is rebuilt, never written into.
        array-length v1, v0
        new-array v3, v1, [$SEGMENT_CLASS
        const/4 v2, 0x0
        # The scale constant lives in its own pair, outside every object register.
        const-wide/16 v6, 0x3e8

        :scale
        if-ge v2, v1, :done
        aget-object v4, v0, v2
        if-eqz v4, :next
        new-instance v8, $SEGMENT_CLASS
        iget-wide v9, v4, $SEGMENT_CLASS->startMs:J
        mul-long/2addr v9, v6
        iget-wide v11, v4, $SEGMENT_CLASS->endMs:J
        mul-long/2addr v11, v6
        iget-object v13, v4, $SEGMENT_CLASS->name:Ljava/lang/String;
        iget v14, v4, $SEGMENT_CLASS->category:I
        invoke-direct/range {v8 .. v14}, $SEGMENT_CLASS-><init>(JJLjava/lang/String;I)V
        aput-object v8, v3, v2

        :next
        add-int/lit8 v2, v2, 0x1
        goto :scale

        :done
        sput-object v3, $SKIP_ENGINE_CLASS->SECT_SEGS:$SEGMENT_ARRAY
        # The install was classified in seconds: redo it on the scaled copy.
        invoke-static {}, $SKIP_ENGINE_CLASS;->sectClassify()V

        :return
        return-void
    .end method

    # Classifies every boundary of the current install in ms. Runs once per install after
    # the unit is known: `onSections` classifies before that and the positional intro rule
    # (an unrecognised first chapter of at least 90 s is not sponsor) compares ms.
    .method private static sectClassify()V
        .registers 12

        sget-object v0, $SKIP_ENGINE_CLASS->SECT_SEGS:$SEGMENT_ARRAY
        if-eqz v0, :return
        array-length v1, v0
        const/4 v2, 0x0

        :loop
        if-ge v2, v1, :return
        aget-object v3, v0, v2
        if-eqz v3, :next
        sget-wide v4, $RULES_CLASS->OWNER_ID:J
        iget-object v6, v3, $SEGMENT_CLASS->name:Ljava/lang/String;
        move v7, v2
        iget-wide v8, v3, $SEGMENT_CLASS->startMs:J
        iget-wide v10, v3, $SEGMENT_CLASS->endMs:J
        invoke-static/range {v4 .. v11}, $RULES_CLASS;->classify(JLjava/lang/String;IJJ)I
        move-result v4
        iput v4, v3, $SEGMENT_CLASS->category:I

        :next
        add-int/lit8 v2, v2, 0x1
        goto :loop

        :return
        return-void
    .end method

    # The consumption flags of the current install: a new install resets them, so a
    # chip already taken on this timeline cannot be taken twice (#89 semantics kept).
    # Re-sizes the consumption flags to the list the state now carries.
    .method private static heal($SKIP_STATE_CLASS;)V
        .registers 6

        if-eqz p0, :return
        iget-object v0, p0, $SKIP_STATE_CLASS->segments:$SEGMENT_ARRAY
        if-eqz v0, :return
        # if-ltz is "below": an empty list has nothing to size against.
        array-length v1, v0
        new-array v2, v1, [Z
        iget-object v3, p0, $SKIP_STATE_CLASS->consumed:[Z
        if-eqz v3, :store
        array-length v4, v3
        if-eq v1, v4, :store
        return-void

        :store
        iput-object v2, p0, $SKIP_STATE_CLASS->consumed:[Z

        :return
        return-void
    .end method

    .method private static sectUses()[Z
        .registers 6

        sget-object v0, $SKIP_ENGINE_CLASS->SECT_UID:Ljava/lang/Long;
        if-eqz v0, :fresh
        sget-object v1, $SKIP_ENGINE_CLASS->SECT_USED:Ljava/util/HashMap;
        monitor-enter v1
        invoke-virtual {v1, v0}, Ljava/util/HashMap;->get(Ljava/lang/Object;)Ljava/lang/Object;
        move-result-object v2
        check-cast v2, [Z
        if-eqz v2, :store
        monitor-exit v1
        return-object v2

        :store
        const/4 v2, 0x0
        new-array v2, v2, [Z
        invoke-virtual {v1, v0, v2}, Ljava/util/HashMap;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
        monitor-exit v1
        return-object v2

        :fresh
        const/4 v2, 0x0
        new-array v2, v2, [Z
        return-object v2
    .end method

    # The consumption flags of [video], created empty on first use and shared by every
    # build for that video identity.
    .method private static usesFor(Lcom/vk/dto/common/VideoFile;)[Z
        .registers 8
        .param p0, "video"

        if-eqz p0, :fresh
        invoke-static {p0}, $SKIP_ENGINE_CLASS;->vidKey(Lcom/vk/dto/common/VideoFile;)J
        move-result-wide v0
        new-instance v2, Ljava/lang/Long;
        invoke-direct {v2, v0, v1}, Ljava/lang/Long;-><init>(J)V
        sget-object v3, $SKIP_ENGINE_CLASS->USED:Ljava/util/HashMap;
        monitor-enter v3
        invoke-virtual {v3, v2}, Ljava/util/HashMap;->get(Ljava/lang/Object;)Ljava/lang/Object;
        move-result-object v4
        check-cast v4, [Z
        if-nez v4, :store
        invoke-static {p0}, $SKIP_ENGINE_CLASS;->segmentsFor(Lcom/vk/dto/common/VideoFile;)$SEGMENT_ARRAY
        move-result-object v5
        array-length v5, v5
        new-array v4, v5, [Z
        invoke-virtual {v3, v2, v4}, Ljava/util/HashMap;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;

        :store
        monitor-exit v3
        return-object v4

        :fresh
        const/4 v0, 0x0
        new-array v0, v0, [Z
        return-object v0
    .end method

    # Live ownership: the state whose controller is the ACTIVE one renders. No stored
    # owner, no claims — recomputed on every call.
    .method public static current($SKIP_STATE_CLASS;)Z
        .registers 4
        .param p0, "state"

        if-eqz p0, :no
        sget-object v0, $SKIP_ENGINE_CLASS->ACTIVE:$SKIP_STATE_CLASS;
        if-eqz v0, :no
        iget-object v1, v0, $SKIP_STATE_CLASS->controller:Lp73/a;
        iget-object v2, p0, $SKIP_STATE_CLASS->controller:Lp73/a;
        if-ne v1, v2, :no
        const/4 v0, 0x1
        return v0

        :no
        const/4 v0, 0x0
        return v0
    .end method

    # Whether the view remembered for [controller] is attached (revive prefers that entry).
    .method private static attachedTo(Lp73/a;)Z
        .registers 4

        if-eqz p0, :no
        sget-object v0, $SKIP_ENGINE_CLASS->VIEWS:Ljava/util/WeakHashMap;
        monitor-enter v0
        invoke-virtual {v0, p0}, Ljava/util/WeakHashMap;->get(Ljava/lang/Object;)Ljava/lang/Object;
        move-result-object v1
        check-cast v1, Landroid/view/View;
        monitor-exit v0
        if-eqz v1, :no
        invoke-virtual {v1}, Landroid/view/View;->isAttachedToWindow()Z
        move-result v1
        return v1

        :no
        const/4 v0, 0x0
        return v0
    .end method

    # Drop a state that can no longer render: remove its MAP entry only while the map
    # still points at IT (a newer build for the same controller must survive), release
    # ACTIVE if it is this state, and stop it (hide + detach). Used when the controller
    # has moved on to another video (#103).
    .method private static stale($SKIP_STATE_CLASS;Lp73/a;)V
        .registers 4

        if-eqz p0, :return
        sget-object v0, $SKIP_ENGINE_CLASS->MAP:Ljava/util/WeakHashMap;
        monitor-enter v0
        invoke-virtual {v0, p1}, Ljava/util/WeakHashMap;->get(Ljava/lang/Object;)Ljava/lang/Object;
        move-result-object v1
        if-ne v1, p0, :skip
        invoke-virtual {v0, p1}, Ljava/util/WeakHashMap;->remove(Ljava/lang/Object;)Ljava/lang/Object;

        :skip
        monitor-exit v0
        sget-object v1, $SKIP_ENGINE_CLASS->ACTIVE:$SKIP_STATE_CLASS;
        if-ne v1, p0, :stop
        const/4 v1, 0x0
        sput-object v1, $SKIP_ENGINE_CLASS->ACTIVE:$SKIP_STATE_CLASS;

        :stop
        invoke-static {p0}, $SKIP_ENGINE_CLASS;->stop($SKIP_STATE_CLASS;)V

        :return
        return-void
    .end method

    .method private static rememberView(Lp73/a;Landroid/view/View;)V
        .registers 4

        if-eqz p0, :return
        if-eqz p1, :return
        sget-object v0, $SKIP_ENGINE_CLASS->VIEWS:Ljava/util/WeakHashMap;
        monitor-enter v0
        invoke-virtual {v0, p0, p1}, Ljava/util/WeakHashMap;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
        monitor-exit v0
        sput-object p1, $SKIP_ENGINE_CLASS->LAST_VIEW:Landroid/view/View;

        :return
        return-void
    .end method

    # Resolution order: the state's current view, the controller's remembered attach
    # view, then the global last view. A view that is no longer attached to a window
    # never wins a live one: the player hands out a new view on every surface swap
    # (mini fold, page switch), and a detached leftover keeps its stale measured size.
    .method public static viewOf($SKIP_STATE_CLASS;)Landroid/view/View;
        .registers 5

        if-eqz p0, :null
        iget-object v0, p0, $SKIP_STATE_CLASS->view:Landroid/view/View;
        if-eqz v0, :map
        invoke-virtual {v0}, Landroid/view/View;->isAttachedToWindow()Z
        move-result v3
        if-eqz v3, :map
        return-object v0

        :map
        iget-object v1, p0, $SKIP_STATE_CLASS->controller:Lp73/a;
        if-eqz v1, :last
        sget-object v2, $SKIP_ENGINE_CLASS->VIEWS:Ljava/util/WeakHashMap;
        monitor-enter v2
        invoke-virtual {v2, v1}, Ljava/util/WeakHashMap;->get(Ljava/lang/Object;)Ljava/lang/Object;
        move-result-object v0
        check-cast v0, Landroid/view/View;
        monitor-exit v2
        if-eqz v0, :last
        invoke-virtual {v0}, Landroid/view/View;->isAttachedToWindow()Z
        move-result v3
        if-eqz v3, :last
        return-object v0

        :last
        sget-object v0, $SKIP_ENGINE_CLASS->LAST_VIEW:Landroid/view/View;
        return-object v0

        :null
        const/4 v0, 0x0
        return-object v0
    .end method

    .method public static onRelease(Lp73/a;)V
        .registers 7
        .param p0, "controller"

        invoke-static {}, $SKIP_ENGINE_CLASS;->onMain()Z
        move-result v0
        if-nez v0, :on_main
        new-instance v0, $SKIP_MAIN_CLASS;
        const/4 v1, 0x1
        const/4 v2, 0x0
        move-object v3, p0
        const/4 v4, 0x0
        const/4 v5, 0x0
        invoke-direct/range {v0 .. v5}, $SKIP_MAIN_CLASS;-><init>(I$SKIP_STATE_CLASS;Lp73/a;Lcom/vk/dto/common/VideoFile;Landroid/view/View;)V
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->postMain(Ljava/lang/Runnable;)V
        return-void

        :on_main
        invoke-static {p0}, $SKIP_ENGINE_CLASS;->clear(Lp73/a;)V
        return-void
    .end method

    .method private static rearm($SKIP_STATE_CLASS;J)V
        .registers 11
        .param p0, "state"
        .param p1, "position"

        if-eqz p0, :return
        iget-object v0, p0, $SKIP_STATE_CLASS->segments:$SEGMENT_ARRAY
        iget-object v1, p0, $SKIP_STATE_CLASS->consumed:[Z
        array-length v2, v0
        const/4 v3, 0x0

        :loop
        if-ge v3, v2, :return
        aget-object v4, v0, v3
        iget-wide v5, v4, $SEGMENT_CLASS->startMs:J
        cmp-long v7, p1, v5
        if-ltz v7, :next                # position < startMs → outside
        iget-wide v5, v4, $SEGMENT_CLASS->endMs:J
        cmp-long v7, p1, v5
        if-gez v7, :next                # position >= endMs → outside
        const/4 v4, 0x0
        aput-boolean v4, v1, v3

        :next
        add-int/lit8 v3, v3, 0x1
        goto :loop

        :return
        return-void
    .end method

    # The controller's player surface. 2.0 keeps the surface in J and the RecyclerView
    # holder in K (1.x kept the surface itself in K, so an unguarded K read now throws
    # `il0.b cannot be cast to View`, issue #116). Accept a View from either field, or
    # the holder's itemView; an unexpected referent reads as "no surface", never a crash.
    .method public static surfaceOf(Lp73/a;)Landroid/view/View;
        .registers 4

        if-eqz p0, :none
        instance-of v0, p0, Lcom/vk/libvideo/autoplay/VideoAutoPlay;
        if-eqz v0, :none
        check-cast p0, Lcom/vk/libvideo/autoplay/VideoAutoPlay;
        iget-object v0, p0, Lcom/vk/libvideo/autoplay/VideoAutoPlay;->J:Ljava/lang/ref/WeakReference;
        if-eqz v0, :k
        invoke-virtual {v0}, Ljava/lang/ref/Reference;->get()Ljava/lang/Object;
        move-result-object v0
        instance-of v1, v0, Landroid/view/View;
        if-eqz v1, :k
        check-cast v0, Landroid/view/View;
        return-object v0

        :k
        iget-object v0, p0, Lcom/vk/libvideo/autoplay/VideoAutoPlay;->K:Ljava/lang/ref/WeakReference;
        if-eqz v0, :none
        invoke-virtual {v0}, Ljava/lang/ref/Reference;->get()Ljava/lang/Object;
        move-result-object v0
        instance-of v1, v0, Landroid/view/View;
        if-eqz v1, :holder
        check-cast v0, Landroid/view/View;
        return-object v0

        :holder
        instance-of v1, v0, Landroidx/recyclerview/widget/RecyclerView${'$'}c0;
        if-eqz v1, :none
        check-cast v0, Landroidx/recyclerview/widget/RecyclerView${'$'}c0;
        iget-object v0, v0, Landroidx/recyclerview/widget/RecyclerView${'$'}c0;->a:Landroid/view/View;
        return-object v0

        :none
        const/4 v0, 0x0
        return-object v0
    .end method

    .method public static tick($SKIP_STATE_CLASS;)V
        .registers 20
        .param p0, "state"

        move-object/from16 v14, p0
        if-eqz v14, :return
        iget-object v0, v14, $SKIP_STATE_CLASS->controller:Lp73/a;
        if-eqz v0, :return
        instance-of v1, v0, Lcom/vk/libvideo/autoplay/VideoAutoPlay;
        if-eqz v1, :return
        check-cast v0, Lcom/vk/libvideo/autoplay/VideoAutoPlay;
        # Live ownership, recomputed every tick: only the state whose controller is
        # the ACTIVE one renders. Any other state was superseded by a hand-off — its
        # controller keeps its own old video forever, so nothing but this compare can
        # retire it. Hide once and die; a fresh video builds a fresh state.
        invoke-static {v14}, $SKIP_ENGINE_CLASS;->current($SKIP_STATE_CLASS;)Z
        move-result v2
        if-nez v2, :owned
        # Not the active state, but it may still be the real player: a blind ACTIVE (its last
        # tick had neither a position nor an attached surface — a rail-card controller after
        # HOME, gp=-1 katt=0) yields to any live challenger, so ownership comes back to the
        # playing video instead of dying on the card's empty state (#120 resume). A live
        # incumbent keeps it, which is what makes a fresh hand-off win its own transition.
        # A dead challenger never takes ownership: if-eqz = the live() zero. A challenger
        # must hold a position or a surface it resolved itself, so a preloaded neighbour
        # state cannot claim the frame through a remembered surface (#120 resume).
        invoke-static {v14}, $SKIP_ENGINE_CLASS;->posOrSurface($SKIP_STATE_CLASS;)Z
        move-result v2
        if-eqz v2, :lost
        sget-object v1, $SKIP_ENGINE_CLASS->ACTIVE:$SKIP_STATE_CLASS;
        if-eqz v1, :reclaim
        # A live incumbent keeps it: if-nez = the live() nonzero.
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->live($SKIP_STATE_CLASS;)Z
        move-result v2
        if-nez v2, :lost
        # An incumbent with nothing to draw must never hold the frame against a
        # challenger that has segments: a resume leaves the broken (segment-less) state
        # ACTIVE while the rebuilt player state has the list (#120 resume).
        # A POPULATED incumbent keeps the grace path; an empty (or null) one falls to the
        # challenger check below. if-eqz = the list is absent (jump to the challenger);
        # if-nez after the length = the list is populated (jump to grace); an empty list
        # is the fall-through into :inc_none.
        iget-object v3, v1, $SKIP_STATE_CLASS->segments:$SEGMENT_ARRAY
        if-eqz v3, :inc_none
        array-length v3, v3
        if-nez v3, :grace

        :inc_none
        iget-object v3, v14, $SKIP_STATE_CLASS->segments:$SEGMENT_ARRAY
        if-eqz v3, :lost
        array-length v3, v3
        if-eqz v3, :lost
        goto :reclaim

        # Grace for a fresh hand-off: a state built a moment ago has not had its first
        # position report yet, so an older live leftover must not dethrone it.
        :grace
        invoke-static {}, Landroid/os/SystemClock;->elapsedRealtime()J
        move-result-wide v3
        iget-wide v5, v1, $SKIP_STATE_CLASS->bornMs:J
        sub-long v3, v3, v5
        const-wide/16 v5, 0x5dc
        cmp-long v1, v3, v5
        # if-ltz = age < the 1.5 s grace: a young incumbent keeps ownership.
        if-ltz v1, :lost

        :reclaim
        sput-object v14, $SKIP_ENGINE_CLASS->ACTIVE:$SKIP_STATE_CLASS;
        goto :owned

        :lost
        invoke-static {v14}, $SKIP_BUTTON_CLASS;->hide($SKIP_STATE_CLASS;)V
        # stale(), not stop(): it also drops the MAP entry, so a superseded state cannot be
        # resurrected by a later onSeek walk over the map.
        invoke-static {v14, v0}, $SKIP_ENGINE_CLASS;->stale($SKIP_STATE_CLASS;Lp73/a;)V
        return-void

        :owned
        invoke-static {}, Landroid/os/SystemClock;->elapsedRealtime()J
        move-result-wide v8

        # Segments follow the controller's live video id. The read retries until the
        # episodes arrive, or until the hand-off's grace deadline passes.
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->videoOf(Lp73/a;)Lcom/vk/dto/common/VideoFile;
        move-result-object v1
        # A controller without a video (a released or re-built player after a wake) still
        # has the state's own video: without this fallback the state can never load and
        # hides forever (#120 resume).
        if-nez v1, :have_video
        iget-object v1, v14, $SKIP_STATE_CLASS->video:Lcom/vk/dto/common/VideoFile;
        if-eqz v1, :no_video

        :have_video
        # A hand-off publishes the new video off the main thread, so a tick can observe it
        # before the state is rebuilt. Without this compare the old video's non-empty
        # segments survive and the flags are sized for the new (possibly empty) list, which
        # evaluate then indexes out of bounds.
        iget-object v3, v14, $SKIP_STATE_CLASS->video:Lcom/vk/dto/common/VideoFile;
        if-eqz v3, :set_video
        invoke-static {v3}, $SKIP_ENGINE_CLASS;->vidKey(Lcom/vk/dto/common/VideoFile;)J
        move-result-wide v2
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->vidKey(Lcom/vk/dto/common/VideoFile;)J
        move-result-wide v4
        cmp-long v6, v2, v4
        if-eqz v6, :set_video
        const/4 v2, 0x0
        iput-object v2, v14, $SKIP_STATE_CLASS->segments:$SEGMENT_ARRAY
        const/4 v2, 0x0
        iput-boolean v2, v14, $SKIP_STATE_CLASS->loadTried:Z

        :set_video
        iput-object v1, v14, $SKIP_STATE_CLASS->video:Lcom/vk/dto/common/VideoFile;
        # The installed timeline outranks a video object an install contradicts; it also
        # carries the position scale the object cannot supply after a wake (#120).
        const/4 v2, 0x0
        iput-boolean v2, v14, $SKIP_STATE_CLASS->sect:Z
        iput v2, v14, $SKIP_STATE_CLASS->sectMax:I
        invoke-static {v14, v1}, $SKIP_ENGINE_CLASS;->sect($SKIP_STATE_CLASS;Lcom/vk/dto/common/VideoFile;)Z
        move-result v2
        # if-nez = the section timeline answered: no segment load from the video object.
        if-nez v2, :sect_used
        iget-object v2, v14, $SKIP_STATE_CLASS->segments:$SEGMENT_ARRAY
        # A missing list loads right away; the deadline is a retry bound, not a delay.
        if-eqz v2, :load
        array-length v2, v2
        if-nez v2, :loaded
        # The deadline bounds RETRIES only: an as-yet-unattempted read always runs, even when
        # the first tick lands after emptyUntil (a blocked main looper).
        iget-boolean v2, v14, $SKIP_STATE_CLASS->loadTried:Z
        if-eqz v2, :load
        iget-wide v2, v14, $SKIP_STATE_CLASS->emptyUntil:J
        cmp-long v4, v8, v2
        # Within the retry window keep retrying; past it, settle for what arrived.
        if-lez v4, :load

        :loaded
        # A state still on the installed timeline keeps that install's own flags; the
        # video object's flag array is sized for ITS segment list and would misalign.
        sget-object v2, $SKIP_ENGINE_CLASS->SECT_SEGS:$SEGMENT_ARRAY
        iget-object v4, v14, $SKIP_STATE_CLASS->segments:$SEGMENT_ARRAY
        if-eq v2, v4, :loaded_sect
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->usesFor(Lcom/vk/dto/common/VideoFile;)[Z
        move-result-object v2
        goto :loaded_done

        :loaded_sect
        invoke-static {}, $SKIP_ENGINE_CLASS;->sectUses()[Z
        move-result-object v2

        :loaded_done
        iput-object v2, v14, $SKIP_STATE_CLASS->consumed:[Z
        goto :no_reload

        :load
        const/4 v2, 0x1
        iput-boolean v2, v14, $SKIP_STATE_CLASS->loadTried:Z
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->segmentsFor(Lcom/vk/dto/common/VideoFile;)$SEGMENT_ARRAY
        move-result-object v2
        array-length v4, v2
        const-string v5, "load n"
        invoke-static {v5, v4}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        # TEMP: where the list starts.
        if-eqz v4, :no_first
        const/4 v5, 0x0
        aget-object v5, v2, v5
        iget-wide v4, v5, $SEGMENT_CLASS->startMs:J
        long-to-int v4, v4
        const-string v5, "load first"
        invoke-static {v5, v4}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        :no_first
        iput-object v2, v14, $SKIP_STATE_CLASS->segments:$SEGMENT_ARRAY
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->usesFor(Lcom/vk/dto/common/VideoFile;)[Z
        move-result-object v2
        iput-object v2, v14, $SKIP_STATE_CLASS->consumed:[Z
        # A seek landing before this first load must not be lost to the restored flags:
        # re-arm against the live position (the remembered one while it is unavailable).
        invoke-interface {v0}, Lp73/a;->getPosition()J
        move-result-wide v2
        const-wide/16 v4, -0x1
        cmp-long v6, v2, v4
        # A zero compare is "minus one": fall back to the retained discontinuity target,
        # which is the seek that landed before this load (onSeek armed it), then to the
        # remembered position. Only a live report is used as is.
        if-eqz v6, :rearm_fallback
        goto :rearm_ok

        :rearm_fallback
        iget-wide v2, v14, $SKIP_STATE_CLASS->settleEndMs:J
        const-wide/16 v4, 0x0
        cmp-long v6, v2, v4
        if-eqz v6, :rearm_last
        const-wide/16 v4, $SETTLE_TOLERANCE_MS
        sub-long/2addr v2, v4
        goto :rearm_ok

        :rearm_last
        iget-wide v2, v14, $SKIP_STATE_CLASS->lastPosMs:J

        :rearm_ok
        invoke-static {v14, v2, v3}, $SKIP_ENGINE_CLASS;->rearm($SKIP_STATE_CLASS;J)V
        goto :no_reload

        :no_video
        invoke-static {v14}, $SKIP_BUTTON_CLASS;->hide($SKIP_STATE_CLASS;)V
        goto :no_reload

        :sect_used
        # A first load (from either source) re-arms against the timeline instead of the
        # restored flags, so a seek that landed before it is not lost.
        iget-boolean v2, v14, $SKIP_STATE_CLASS->loadTried:Z
        if-eqz v2, :no_reload
        const/4 v2, 0x1
        iput-boolean v2, v14, $SKIP_STATE_CLASS->loadTried:Z
        iget-wide v2, v14, $SKIP_STATE_CLASS->lastPosMs:J
        invoke-static {v14, v2, v3}, $SKIP_ENGINE_CLASS;->rearm($SKIP_STATE_CLASS;J)V
        goto :no_reload

        # Alive probe: the player's surface, then the remembered surface, then the
        # button itself (a handoff detaches the surface while the button survives).
        :no_reload
        const/4 v1, 0x0
        # TEMP: the segment count the ticking state carries.
        iget-object v2, v14, $SKIP_STATE_CLASS->segments:$SEGMENT_ARRAY
        if-eqz v2, :nr_ok
        array-length v2, v2
        goto :nr_log
        :nr_ok
        const/4 v2, 0x0
        :nr_log
        const-string v3, "segs"
        invoke-static {v3, v2}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        invoke-virtual {v14}, Ljava/lang/Object;->hashCode()I
        move-result v11
        const-string v12, "segs st"
        invoke-static {v12, v11}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->surfaceOf(Lp73/a;)Landroid/view/View;
        move-result-object v2
        if-eqz v2, :no_k
        iput-object v2, v14, $SKIP_STATE_CLASS->view:Landroid/view/View;
        invoke-virtual {v2}, Landroid/view/View;->isAttachedToWindow()Z
        move-result v1

        :no_k
        if-eqz v1, :alive
        iget-object v2, v14, $SKIP_STATE_CLASS->view:Landroid/view/View;
        if-eqz v2, :probe_last
        invoke-virtual {v2}, Landroid/view/View;->isAttachedToWindow()Z
        move-result v1
        if-eqz v1, :alive

        :probe_last
        if-nez v1, :probe_button
        sget-object v2, $SKIP_ENGINE_CLASS->LAST_VIEW:Landroid/view/View;
        if-eqz v2, :probe_button
        invoke-virtual {v2}, Landroid/view/View;->isAttachedToWindow()Z
        move-result v1
        if-nez v1, :probe_button
        iput-object v2, v14, $SKIP_STATE_CLASS->view:Landroid/view/View;
        goto :alive

        :probe_button
        iget-object v2, v14, $SKIP_STATE_CLASS->button:Landroid/widget/TextView;
        if-eqz v2, :alive
        invoke-virtual {v2}, Landroid/view/View;->isAttachedToWindow()Z
        move-result v1

        :alive
        # Attached = alive: only a probe that found NO attached view counts a dead tick;
        # an attached surface is the resume trigger (#89).
        if-eqz v1, :unattached
        # Coming back from a dead/unattached window is a resume: re-attach the band layer
        # from the remembered sections, the same as an attach event would (#89). The trigger
        # is the detached flag OR the saved deadTicks counter: a usable position resets the
        # counter (button liveness outranks the probe) but must not consume the resume
        # trigger, so detachment is tracked in state the position handling never touches
        # (#89, CR round 2).
        iget-boolean v2, v14, $SKIP_STATE_CLASS->detached:Z
        iget v3, v14, $SKIP_STATE_CLASS->deadTicks:I
        or-int/2addr v2, v3
        const/4 v3, 0x0
        iput-boolean v3, v14, $SKIP_STATE_CLASS->detached:Z
        iput v3, v14, $SKIP_STATE_CLASS->deadTicks:I
        if-lez v2, :probed
        iget-object v3, v14, $SKIP_STATE_CLASS->view:Landroid/view/View;
        invoke-static {v3}, $SEEK_SECTIONS_CLASS;->resume(Landroid/view/View;)V
        goto :probed

        :unattached
        const/4 v2, 0x1
        iput-boolean v2, v14, $SKIP_STATE_CLASS->detached:Z
        iget v2, v14, $SKIP_STATE_CLASS->deadTicks:I
        add-int/lit8 v2, v2, 0x1
        iput v2, v14, $SKIP_STATE_CLASS->deadTicks:I

        :probed
        invoke-static {}, $SEEK_SECTIONS_CLASS;->invalidate()V

        # A `-1` position is "not available yet", not "player dead": fall back to the
        # remembered position, and to the timeline start before the first one.
        invoke-interface {v0}, Lp73/a;->getPosition()J
        move-result-wide v3
        const-wide/16 v6, -0x1
        cmp-long v2, v3, v6
        if-nez v2, :pos_real
        # The run of unavailable reports, not the single tick, is the blind signal: the
        # fallback below answers for the first few ticks and then lies (#120 resume).
        iget v2, v14, $SKIP_STATE_CLASS->noPos:I
        add-int/lit8 v2, v2, 0x1
        iput v2, v14, $SKIP_STATE_CLASS->noPos:I
        # The player instance can outlive its binding and report -1 forever; the seek
        # bar the app itself drives still carries the position as a fraction.
        # The bar lookup root is the state's own surface, else the last attached view;
        # it must not be written back to state.view, or a preload would look attached.
        iget-object v1, v14, $SKIP_STATE_CLASS->view:Landroid/view/View;
        if-eqz v1, :fb_root
        goto :fb_find

        :fb_root
        sget-object v1, $SKIP_ENGINE_CLASS->LAST_VIEW:Landroid/view/View;

        :fb_find
        if-eqz v1, :fb_nobar
        invoke-virtual {v1}, Landroid/view/View;->getRootView()Landroid/view/View;
        move-result-object v1
        if-eqz v1, :fb_nobar
        const v6, 0x${SEEK_BAR_VIEW_ID.toString(16)}
        invoke-virtual {v1, v6}, Landroid/view/View;->findViewById(I)Landroid/view/View;
        move-result-object v2
        if-nez v2, :fb_have
        const v6, 0x${SEEK_BAR_ID.toString(16)}
        invoke-virtual {v1, v6}, Landroid/view/View;->findViewById(I)Landroid/view/View;
        move-result-object v2
        if-eqz v2, :fb_nobar

        :fb_have
        const/4 v6, 0x3
        invoke-static {v2, v6}, $SKIP_ENGINE_CLASS;->findBar(Landroid/view/View;I)Landroid/widget/ProgressBar;
        move-result-object v1
        if-eqz v1, :fb_nobar
        :fb_resolved
        check-cast v1, Landroid/widget/ProgressBar;
        invoke-virtual {v1}, Landroid/widget/ProgressBar;->getMax()I
        move-result v2
        if-lez v2, :fb_nomax
        # A section timeline supplies the length itself; when the bar's own max agrees
        # with it the progress already IS the position, so no scaling is needed.
        iget v6, v14, $SKIP_STATE_CLASS->sectMax:I
        if-lez v6, :fb_dto_dur
        sub-int v10, v2, v6
        invoke-static {v10}, Ljava/lang/Math;->abs(I)I
        move-result v10
        const/16 v11, 0x7d0
        # if-gt = the bar disagrees with the timeline: scale by the timeline length.
        if-gt v10, v11, :fb_scale
        invoke-virtual {v1}, Landroid/widget/ProgressBar;->getProgress()I
        move-result v10
        int-to-long v3, v10
        goto :fb_ok

        :fb_scale
        int-to-long v6, v6
        goto :fb_mul

        :fb_dto_dur
        iget-object v6, v14, $SKIP_STATE_CLASS->video:Lcom/vk/dto/common/VideoFile;
        if-eqz v6, :fb_novideo
        invoke-interface {v6}, Lcom/vk/dto/common/VideoFile;->getDuration()I
        move-result v6
        if-lez v6, :fb_nodur
        int-to-long v6, v6
        const-wide/16 v10, 0x3e8
        mul-long/2addr v6, v10

        :fb_mul
        invoke-virtual {v1}, Landroid/widget/ProgressBar;->getProgress()I
        move-result v10
        int-to-long v10, v10
        mul-long v12, v10, v6
        int-to-long v6, v2
        div-long v12, v12, v6
        move-wide v3, v12

        :fb_ok
        # A fraction that has not moved for five ticks is not the played fill (a neighbour
        # card's bar): refuse it and fall back to the remembered position (#120 resume).
        const/4 v5, 0x0
        iget-wide v6, v14, $SKIP_STATE_CLASS->fbPos:J
        cmp-long v6, v3, v6
        # if-eqz = the same value as the last fallback tick.
        if-eqz v6, :fb_same
        const/4 v6, 0x0
        iput v6, v14, $SKIP_STATE_CLASS->fbSame:I
        # v5 = this tick's position came from a MOVING fraction.
        const/4 v5, 0x1
        goto :fb_okay

        :fb_same
        iget v6, v14, $SKIP_STATE_CLASS->fbSame:I
        add-int/lit8 v6, v6, 0x1
        iput v6, v14, $SKIP_STATE_CLASS->fbSame:I
        const/4 v10, 0x5
        # if-ge = at or past the threshold: refused.
        if-ge v6, v10, :fb_stale

        :fb_okay
        iput-wide v3, v14, $SKIP_STATE_CLASS->fbPos:J
        const-string v1, "fb ok"
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        goto :pos_ok

        :fb_stale
        iput-wide v3, v14, $SKIP_STATE_CLASS->fbPos:J
        const-string v1, "fb stale"
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        const/4 v5, 0x0
        goto :fallback

        :fb_nobar
        const-string v1, "fb no bar"
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        goto :fallback

        :fb_noref
        const-string v1, "fb bar null ref"
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        goto :fallback

        :fb_nomax
        const-string v1, "fb max"
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        goto :fallback

        :fb_novideo
        const-string v1, "fb no video"
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        goto :fallback

        :fb_nodur
        const-string v1, "fb dur"
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V

        :fallback
        # v5 = this tick's position is remembered (-1 controller and no moving fraction).
        const/4 v5, 0x0
        iget-boolean v2, v14, $SKIP_STATE_CLASS->seenPos:Z
        if-eqz v2, :use_last
        const-wide/16 v3, 0x0
        const/4 v2, 0x0
        const/4 v5, 0x0
        iput-boolean v2, v14, $SKIP_STATE_CLASS->frozen:Z
        goto :pos_done

        :use_last
        iget-wide v3, v14, $SKIP_STATE_CLASS->lastPosMs:J
        const/4 v5, 0x1
        goto :pos_done

        :pos_ok
        # A run of unavailable reports outranks the fallback answer: the tick is blind
        # even when the bar produced a number, unless the number came from an installed
        # timeline. Painting a stale fraction is what painted the wrong bands (#120).
        iget v2, v14, $SKIP_STATE_CLASS->noPos:I
        const/4 v6, 0x3
        # if-lt = the run is still short: the fallback stands.
        if-lt v2, v6, :pos_live
        # A moving fraction is a real playhead, whatever the controller says: the state
        # stays renderable on it instead of going blind (#120 resume).
        if-nez v5, :pos_live
        iget-boolean v6, v14, $SKIP_STATE_CLASS->sect:Z
        # An installed timeline keeps a long run renderable: if-eqz = no timeline.
        if-eqz v6, :pos_blind

        :pos_real
        const/4 v2, 0x0
        const/4 v5, 0x0
        iput v2, v14, $SKIP_STATE_CLASS->noPos:I
        # A live report is the truth: the remembered fraction starts over.
        iput v2, v14, $SKIP_STATE_CLASS->fbSame:I
        iput-wide v3, v14, $SKIP_STATE_CLASS->fbPos:J

        :pos_live
        # A real position report (not the remembered fallback) makes this the healthy
        # state the next blind tick falls back to; salute() also demands segments.
        invoke-static {v14}, $SKIP_ENGINE_CLASS;->salute($SKIP_STATE_CLASS;)V
        const/4 v2, 0x1
        iput-boolean v2, v14, $SKIP_STATE_CLASS->seenPos:Z
        const/4 v5, 0x1
        iget-wide v6, v14, $SKIP_STATE_CLASS->lastPosMs:J
        cmp-long v2, v3, v6
        if-eqz v2, :stalled
        # A backward jump past the tolerance is a discontinuity (resume seek, autoskip
        # position lag, user scrub), not playback: arm the settle gate at the reported
        # position and let the chip wait until the position advances past it.
        # Only a jump arms: equal, forward and within-tolerance reports skip the arm
        # (their sum is at or above lastPosMs, so if-gez = at/above zero branches away).
        const-wide/16 v10, $SETTLE_TOLERANCE_MS
        add-long v10, v3, v10
        cmp-long v2, v10, v6
        if-gez v2, :jumped
        iput-wide v10, v14, $SKIP_STATE_CLASS->settleEndMs:J
        const/4 v2, 0x0
        iput v2, v14, $SKIP_STATE_CLASS->settleTicks:I

        :jumped
        iput-wide v3, v14, $SKIP_STATE_CLASS->lastPosMs:J
        iput-wide v8, v14, $SKIP_STATE_CLASS->lastChangeMs:J
        const/4 v2, 0x0
        iput v2, v14, $SKIP_STATE_CLASS->stallTicks:I
        iput-boolean v2, v14, $SKIP_STATE_CLASS->frozen:Z
        goto :pos_done

        # Time-windowed, not tick-counted: position granularity is coarser than a tick.
        :stalled
        iget v2, v14, $SKIP_STATE_CLASS->stallTicks:I
        add-int/lit8 v2, v2, 0x1
        iput v2, v14, $SKIP_STATE_CLASS->stallTicks:I
        iget-wide v6, v14, $SKIP_STATE_CLASS->lastChangeMs:J
        sub-long v6, v8, v6
        const-wide/16 v10, 0x9c4
        cmp-long v2, v6, v10
        if-gtz v2, :pos_done
        const/4 v2, 0x1
        iput-boolean v2, v14, $SKIP_STATE_CLASS->frozen:Z
        goto :pos_done

        :pos_blind
        const/4 v5, 0x0
        const/4 v2, 0x0
        iput-boolean v2, v14, $SKIP_STATE_CLASS->frozen:Z
        goto :pos_done

        :pos_done
        const-string v6, "v5"
        invoke-static {v6, v5}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        const-string v6, "v3"
        long-to-int v7, v3
        invoke-static {v6, v7}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        # A usable position outranks the surface probe: the player can hand the
        # weakref out later than it starts ticking, and a null weakref with a live
        # timeline is a live player, not a dead one.
        if-nez v5, :live_pos
        # Blind tick: no position and no attached surface. It must not clobber a healthy
        # binding — mark the state unknown and hand ownership back at once (#120 resume).
        const/4 v2, 0x1
        iput-boolean v2, v14, $SKIP_STATE_CLASS->blind:Z
        invoke-static {v14}, $SKIP_ENGINE_CLASS;->handBack($SKIP_STATE_CLASS;)V
        # No live position in this state yet: hide beats rendering from timeline zero,
        # which is the first segment on a resume even when the player is at 0:40 (#103).
        iget v2, v14, $SKIP_STATE_CLASS->chipTicks:I
        add-int/lit8 v2, v2, 0x1
        iput v2, v14, $SKIP_STATE_CLASS->chipTicks:I
        const-string v6, "chip"
        invoke-static {v6, v2}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        new-instance v6, Ljava/lang/StringBuilder;
        const-string v7, "dead pos="
        invoke-direct {v6, v7}, Ljava/lang/StringBuilder;-><init>(Ljava/lang/String;)V
        invoke-virtual {v6, v3, v4}, Ljava/lang/StringBuilder;->append(J)Ljava/lang/StringBuilder;
        invoke-virtual {v6}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;
        move-result-object v6
        iget-object v7, v14, $SKIP_STATE_CLASS->view:Landroid/view/View;
        invoke-static {v6, v7}, $SKIP_ENGINE_CLASS;->trace(Ljava/lang/String;Landroid/view/View;)V
        invoke-static {v14}, $SKIP_BUTTON_CLASS;->hide($SKIP_STATE_CLASS;)V
        # Six ticks without any live position: an unattached state can no longer render,
        # kill it so its stale segments cannot come back. An attached one keeps waiting —
        # the next attach/position may still land on it (#103).
        const/4 v6, 0x6
        # if-lt is "less than": below the threshold the state waits.
        if-lt v2, v6, :repost
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->attachedTo(Lp73/a;)Z
        move-result v2
        if-nez v2, :repost
        invoke-static {v14, v0}, $SKIP_ENGINE_CLASS;->stale($SKIP_STATE_CLASS;Lp73/a;)V
        return-void

        :live_pos
        const/4 v2, 0x0
        iput v2, v14, $SKIP_STATE_CLASS->chipTicks:I
        iput v2, v14, $SKIP_STATE_CLASS->deadTicks:I
        iput-boolean v2, v14, $SKIP_STATE_CLASS->blind:Z
        goto :live

        :live
        invoke-static {v14}, $SKIP_ENGINE_CLASS;->dbgState($SKIP_STATE_CLASS;)V
        # TEMP
        invoke-virtual {v14}, Ljava/lang/Object;->hashCode()I
        move-result v11
        const-string v12, "live st"
        invoke-static {v12, v11}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        iget-object v11, v14, $SKIP_STATE_CLASS->segments:$SEGMENT_ARRAY
        invoke-static {v11}, $SKIP_ENGINE_CLASS;->objlog(Ljava/lang/Object;)V
        invoke-static {v14}, $SKIP_BUTTON_CLASS;->onPage($SKIP_STATE_CLASS;)Z
        move-result v2
        const-string v6, "page"
        invoke-static {v6, v2}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        # Ownership was already resolved at the tick head; this state renders.
        invoke-static {}, $BEHAVIOR_STORE_CLASS;->isEnabled()Z
        move-result v2
        if-eqz v2, :hide
        invoke-static {v14}, $SKIP_ENGINE_CLASS;->evaluate($SKIP_STATE_CLASS;)I
        move-result v6
        new-instance v7, Ljava/lang/StringBuilder;
        const-string v10, "eval="
        invoke-direct {v7, v10}, Ljava/lang/StringBuilder;-><init>(Ljava/lang/String;)V
        invoke-virtual {v7, v6}, Ljava/lang/StringBuilder;->append(I)Ljava/lang/StringBuilder;
        const-string v10, "|"
        invoke-virtual {v7, v10}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        invoke-virtual {v7, v3, v4}, Ljava/lang/StringBuilder;->append(J)Ljava/lang/StringBuilder;
        invoke-virtual {v7}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;
        move-result-object v7
        invoke-static {v7}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        if-ltz v6, :repost
        const/4 v7, 0x1
        invoke-static {v14, v6, v7}, $SKIP_ENGINE_CLASS;->skip($SKIP_STATE_CLASS;IZ)V
        goto :repost

        :hide
        invoke-static {v14}, $SKIP_BUTTON_CLASS;->hide($SKIP_STATE_CLASS;)V

        :repost
        invoke-static {v14}, $SKIP_BUTTON_CLASS;->follow($SKIP_STATE_CLASS;)V
        iget-object v0, v14, $SKIP_STATE_CLASS->handler:Landroid/os/Handler;
        if-eqz v0, :return
        iget-object v1, v14, $SKIP_STATE_CLASS->tick:Ljava/lang/Runnable;
        if-eqz v1, :return
        const-wide/16 v2, 0xfa
        invoke-virtual {v0, v1, v2, v3}, Landroid/os/Handler;->postDelayed(Ljava/lang/Runnable;J)Z

        :return
        return-void
    .end method

    .method private static evaluate($SKIP_STATE_CLASS;)I
        .registers 16
        .param p0, "state"

        const/4 v14, -0x1
        if-eqz p0, :hidden
        # TEMP
        iget-object v0, p0, $SKIP_STATE_CLASS->segments:$SEGMENT_ARRAY
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->objlog(Ljava/lang/Object;)V
        iget-object v0, p0, $SKIP_STATE_CLASS->controller:Lp73/a;
        if-eqz v0, :hidden
        # onSeek walks every state in the map, superseded ones included: only the active
        # state of this controller over an attached view may render (live, no ownership).
        invoke-static {p0}, $SKIP_BUTTON_CLASS;->owns($SKIP_STATE_CLASS;)Z
        move-result v3
        const-string v4, "e owns"
        invoke-static {v4, v3}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        if-eqz v3, :hidden
        # Off the page nothing may be armed: a feed card or the minimized chip neither
        # shows nor auto-skips (#97).
        invoke-static {p0}, $SKIP_BUTTON_CLASS;->onPage($SKIP_STATE_CLASS;)Z
        move-result v3
        const-string v4, "e page"
        invoke-static {v4, v3}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        if-eqz v3, :hidden
        invoke-static {}, $BEHAVIOR_STORE_CLASS;->isEnabled()Z
        move-result v3
        const-string v4, "e on"
        invoke-static {v4, v3}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        if-eqz v3, :hidden
        invoke-interface {v0}, Lp73/a;->getPosition()J
        move-result-wide v1
        # #105: the gate reads the RAW position, before the lastPos fallback below — an
        # unavailable (-1) or stale-low report must never render through the fallback.
        # The settle gate: after a discontinuity the player can report a stale or ≈0
        # position for a few ticks. Hide until the position has verifiably moved past
        # the gate end; 0 is the disarmed end, so any position passes it. A paused
        # player never advances, so the gate also expires after a short tick budget.
        iget-wide v10, p0, $SKIP_STATE_CLASS->settleEndMs:J
        # A disarmed gate (end 0) holds nothing; an armed one holds every report
        # below its end, raw -1 included. if-ltz is "below" — at/above falls through.
        const-wide/16 v12, 0x0
        cmp-long v8, v10, v12
        if-eqz v8, :gate_open
        # TEMP gate diagnostics: settle end, budget and the resolved raw position.
        iget v9, p0, $SKIP_STATE_CLASS->settleTicks:I
        const-string v12, "gt"
        invoke-static {v12, v9}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        const-string v9, "ge"
        long-to-int v12, v10
        invoke-static {v9, v12}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        const-string v9, "ep"
        long-to-int v12, v1
        invoke-static {v9, v12}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        cmp-long v8, v1, v10
        if-ltz v8, :gate_hold
        const-wide/16 v10, 0x0
        iput-wide v10, p0, $SKIP_STATE_CLASS->settleEndMs:J
        const/4 v8, 0x0
        iput v8, p0, $SKIP_STATE_CLASS->settleTicks:I
        goto :gate_open

        :gate_hold
        iget v8, p0, $SKIP_STATE_CLASS->settleTicks:I
        add-int/lit8 v8, v8, 0x1
        iput v8, p0, $SKIP_STATE_CLASS->settleTicks:I
        const/16 v10, 0x6
        if-lt v8, v10, :hidden
        const-wide/16 v10, 0x0
        iput-wide v10, p0, $SKIP_STATE_CLASS->settleEndMs:J

        :gate_open
        const-wide/16 v6, -0x1
        cmp-long v3, v1, v6
        if-nez v3, :have_pos
        iget-wide v1, p0, $SKIP_STATE_CLASS->lastPosMs:J

        :have_pos
        # TEMP: which state, and does it carry a list at all.
        invoke-virtual {p0}, Ljava/lang/Object;->hashCode()I
        move-result v3
        const-string v4, "e state"
        invoke-static {v4, v3}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        # An engine bug must degrade to a hidden chip, never to a crash: a state can be
        # observed between its segment clear and the reload of either source (#120).
        iget-object v3, p0, $SKIP_STATE_CLASS->segments:$SEGMENT_ARRAY
        if-eqz v3, :hidden
        invoke-static {v3}, $SKIP_ENGINE_CLASS;->objlog(Ljava/lang/Object;)V
        array-length v4, v3
        iget-object v5, p0, $SKIP_STATE_CLASS->consumed:[Z
        if-eqz v5, :hidden
        array-length v6, v5
        # The flags must belong to THIS list: the two sources can swap between ticks.
        if-ne v4, v6, :guard
        const/4 v6, 0x0
        const/4 v7, -0x1
        # TEMP
        const-string v12, "scan len"
        invoke-static {v12, v4}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V

        :scan
        if-ge v6, v4, :scanned
        aget-boolean v8, v5, v6
        if-nez v8, :next
        aget-object v9, v3, v6
        iget-wide v10, v9, $SEGMENT_CLASS->startMs:J
        # TEMP: the first entries of the list against the position.
        const/4 v12, 0x3
        if-ge v6, v12, :dbg_skip
        const-string v12, "s0 st"
        long-to-int v13, v10
        invoke-static {v12, v13}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        :dbg_skip
        const-wide/16 v12, 0x2ee
        add-long v12, v1, v12
        cmp-long v8, v12, v10
        if-ltz v8, :next
        iget-wide v10, v9, $SEGMENT_CLASS->endMs:J
        const-wide/16 v12, 0x2ee
        sub-long v12, v1, v12
        cmp-long v8, v12, v10
        if-lez v8, :found

        :next
        add-int/lit8 v6, v6, 0x1
        goto :scan

        :found
        move v7, v6

        :scanned
        if-ltz v7, :hidden
        aget-object v9, v3, v7
        iget v8, v9, $SEGMENT_CLASS->category:I
        # TEMP diagnostics: which entry matched and how it classified.
        const-string v12, "eval idx"
        invoke-static {v12, v7}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        const-string v12, "eval cat"
        invoke-static {v12, v8}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        if-ltz v8, :hidden
        invoke-static {v8}, $BEHAVIOR_STORE_CLASS;->getBehavior(I)I
        move-result v8
        if-eqz v8, :auto
        const/4 v10, 0x2
        if-eq v8, v10, :hidden
        iget-wide v12, v9, $SEGMENT_CLASS->endMs:J
        cmp-long v10, v1, v12
        if-ltz v10, :current
        const/4 v10, 0x1
        aput-boolean v10, v5, v7
        invoke-static {p0}, $SKIP_BUTTON_CLASS;->hide($SKIP_STATE_CLASS;)V
        return v14

        :current
        iget-object v10, p0, $SKIP_STATE_CLASS->button:Landroid/widget/TextView;
        if-eqz v10, :log_show
        invoke-virtual {v10}, Landroid/view/View;->getVisibility()I
        move-result v10
        if-eqz v10, :reveal

        :log_show
        aget-object v9, v3, v7
        iget-wide v10, v9, $SEGMENT_CLASS->startMs:J
        invoke-static/range {v10 .. v11}, Ljava/lang/String;->valueOf(J)Ljava/lang/String;
        move-result-object v10
        invoke-static {v10}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        const-string v10, "show"
        invoke-static {v10}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V

        :reveal
        const/4 v10, 0x0
        aput-boolean v10, v5, v7
        invoke-static {p0, v7}, $SKIP_BUTTON_CLASS;->show($SKIP_STATE_CLASS;I)V
        return v14

        :auto
        invoke-static {p0}, $SKIP_BUTTON_CLASS;->hide($SKIP_STATE_CLASS;)V
        return v7

        :guard
        # TEMP diagnostics: the two lengths must belong to each other.
        const-string v14, "guard segs"
        invoke-static {v14, v4}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        const-string v14, "guard use"
        invoke-static {v14, v6}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        const/4 v14, -0x1
        invoke-static {p0}, $SKIP_BUTTON_CLASS;->hide($SKIP_STATE_CLASS;)V
        return v14

        :hidden
        invoke-static {p0}, $SKIP_BUTTON_CLASS;->hide($SKIP_STATE_CLASS;)V
        return v14
    .end method

    .method public static onSeek(Ljava/lang/Object;J)V
        .registers 9
        .param p0, "player"
        .param p1, "position"

        invoke-static {}, $SKIP_ENGINE_CLASS;->onMain()Z
        move-result v0
        if-nez v0, :on_main
        new-instance v0, $SKIP_MAIN_CLASS;
        const/4 v1, 0x2
        const/4 v2, 0x0
        const/4 v3, 0x0
        const/4 v4, 0x0
        const/4 v5, 0x0
        invoke-direct/range {v0 .. v5}, $SKIP_MAIN_CLASS;-><init>(I$SKIP_STATE_CLASS;Lp73/a;Lcom/vk/dto/common/VideoFile;Landroid/view/View;)V
        # Carry the target across the hop: the main thread cannot recover it, and the
        # position may still read -1 when the load needs it.
        iput-wide p1, v0, $SKIP_MAIN_CLASS->pos:J
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->postMain(Ljava/lang/Runnable;)V
        return-void

        :on_main
        sget-object v0, $SKIP_ENGINE_CLASS;->MAP:Ljava/util/WeakHashMap;
        monitor-enter v0
        invoke-virtual {v0}, Ljava/util/WeakHashMap;->values()Ljava/util/Collection;
        move-result-object v1
        new-instance v2, Ljava/util/ArrayList;
        invoke-direct {v2, v1}, Ljava/util/ArrayList;-><init>(Ljava/util/Collection;)V
        monitor-exit v0
        invoke-virtual {v2}, Ljava/util/ArrayList;->iterator()Ljava/util/Iterator;
        move-result-object v3

        :loop
        invoke-interface {v3}, Ljava/util/Iterator;->hasNext()Z
        move-result v4
        if-eqz v4, :return
        invoke-interface {v3}, Ljava/util/Iterator;->next()Ljava/lang/Object;
        move-result-object v4
        check-cast v4, $SKIP_STATE_CLASS;
        # Every seek is a position discontinuity: arm the settle gate at its target.
        const-wide/16 v0, $SETTLE_TOLERANCE_MS
        add-long v0, v7, v0
        iput-wide v0, v4, $SKIP_STATE_CLASS->settleEndMs:J
        const/4 v0, 0x0
        iput v0, v4, $SKIP_STATE_CLASS->settleTicks:I
        invoke-static {v4, v7, v8}, $SKIP_ENGINE_CLASS;->rearm($SKIP_STATE_CLASS;J)V
        invoke-static {v4}, $SKIP_ENGINE_CLASS;->evaluate($SKIP_STATE_CLASS;)I
        move-result v5
        goto :loop

        :return
        return-void
    .end method

    .method public static skip($SKIP_STATE_CLASS;IZ)V
        .registers 12
        .param p0, "state"
        .param p1, "index"
        .param p2, "toast"

        if-eqz p0, :return
        iget-object v0, p0, $SKIP_STATE_CLASS->segments:$SEGMENT_ARRAY
        array-length v1, v0
        if-ge p1, v1, :return
        if-ltz p1, :return
        # The tap/auto path obeys the same page gate as the render, so a card tap can
        # never seek the page player it does not belong to (#97). Same polarity as the
        # render callers: onPage()==1 means on-page and proceeds to the position and
        # consumption guards below; only an off-page call returns here.
        invoke-static {p0}, $SKIP_BUTTON_CLASS;->onPage($SKIP_STATE_CLASS;)Z
        move-result v1
        if-eqz v1, :return
        aget-object v0, v0, p1
        iget-wide v2, v0, $SEGMENT_CLASS->endMs:J
        iget-object v0, p0, $SKIP_STATE_CLASS->controller:Lp73/a;
        invoke-interface {v0}, Lp73/a;->getPosition()J
        move-result-wide v4
        const-wide/16 v6, -0x1
        cmp-long v8, v4, v6
        if-nez v8, :have_pos              # -1 is "not available yet": use the remembered one
        iget-boolean v8, p0, $SKIP_STATE_CLASS->seenPos:Z
        if-eqz v8, :return                # nothing usable at all: leave the segment armed
        iget-wide v4, p0, $SKIP_STATE_CLASS->lastPosMs:J

        :have_pos
        iget-object v6, p0, $SKIP_STATE_CLASS->consumed:[Z
        aget-boolean v8, v6, p1
        if-nez v8, :return                # already consumed
        cmp-long v8, v4, v2
        if-ltz v8, :seek                  # still before the end: seek out of it
        const/4 v8, 0x1
        aput-boolean v8, v6, p1
        invoke-static {p0}, $SKIP_BUTTON_CLASS;->hide($SKIP_STATE_CLASS;)V
        return-void

        :seek
        const/4 v8, 0x1
        aput-boolean v8, v6, p1
        invoke-interface {v0}, Lp73/a;->getDuration()J
        move-result-wide v4
        const-wide/16 v6, 0x0
        cmp-long v8, v4, v6
        if-lez v8, :do_seek
        cmp-long v8, v4, v2
        if-gez v8, :do_seek
        move-wide v2, v4

        :do_seek
        invoke-interface {v0, v2, v3}, Lp73/a;->s(J)V
        invoke-static {p0}, $SKIP_BUTTON_CLASS;->hide($SKIP_STATE_CLASS;)V

        if-eqz p2, :return
        invoke-static {p0}, $SKIP_ENGINE_CLASS;->viewOf($SKIP_STATE_CLASS;)Landroid/view/View;
        move-result-object v0
        if-eqz v0, :return
        invoke-virtual {v0}, Landroid/view/View;->getContext()Landroid/content/Context;
        move-result-object v1
        if-eqz v1, :return
        iget-object v2, p0, $SKIP_STATE_CLASS->segments:$SEGMENT_ARRAY
        aget-object v2, v2, p1
        iget v2, v2, $SEGMENT_CLASS->category:I
        invoke-static {v2}, $CATEGORY_CLASS;->label(I)Ljava/lang/String;
        move-result-object v3
        const-string v4, "Пропущено: "
        invoke-virtual {v4, v3}, Ljava/lang/String;->concat(Ljava/lang/String;)Ljava/lang/String;
        move-result-object v3
        invoke-static {}, Landroid/os/SystemClock;->elapsedRealtime()J
        move-result-wide v4
        iget-wide v6, p0, $SKIP_STATE_CLASS->lastToastMs:J
        sub-long v6, v4, v6
        const-wide/16 v4, 0x4b0
        cmp-long v8, v6, v4
        if-gtz v8, :toast_go
        goto :return

        :toast_go
        invoke-static {v3}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        const/4 v2, 0x0
        invoke-static {v1, v3, v2}, Landroid/widget/Toast;->makeText(Landroid/content/Context;Ljava/lang/CharSequence;I)Landroid/widget/Toast;
        move-result-object v3
        invoke-virtual {v3}, Landroid/widget/Toast;->show()V
        invoke-static {}, Landroid/os/SystemClock;->elapsedRealtime()J
        move-result-wide v6
        iput-wide v6, p0, $SKIP_STATE_CLASS->lastToastMs:J

        :return
        return-void
    .end method

    .method private static stateOf(Lp73/a;)$SKIP_STATE_CLASS;
        .registers 4

        sget-object v0, $SKIP_ENGINE_CLASS->MAP:Ljava/util/WeakHashMap;
        monitor-enter v0
        invoke-virtual {v0, p0}, Ljava/util/WeakHashMap;->get(Ljava/lang/Object;)Ljava/lang/Object;
        move-result-object v1
        check-cast v1, $SKIP_STATE_CLASS;
        monitor-exit v0
        return-object v1
    .end method

    .method private static put(Lp73/a;$SKIP_STATE_CLASS;)V
        .registers 5

        # A hand-off to a new state build must not leave the previous build's chip
        # standing: a replaced state may never tick again, so nothing would ever hide
        # it and the stale label would win forever (#99).
        sget-object v0, $SKIP_ENGINE_CLASS->ACTIVE:$SKIP_STATE_CLASS;
        if-eqz v0, :no_prev
        if-ne v0, p1, :no_prev
        invoke-static {v0}, $SKIP_BUTTON_CLASS;->hide($SKIP_STATE_CLASS;)V

        :no_prev
        sget-object v0, $SKIP_ENGINE_CLASS->MAP:Ljava/util/WeakHashMap;
        monitor-enter v0
        invoke-virtual {v0, p0}, Ljava/util/WeakHashMap;->remove(Ljava/lang/Object;)Ljava/lang/Object;
        move-result-object v1
        check-cast v1, $SKIP_STATE_CLASS;
        if-eqz v1, :store
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->stop($SKIP_STATE_CLASS;)V

        :store
        invoke-virtual {v0, p0, p1}, Ljava/util/WeakHashMap;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
        monitor-exit v0
        sput-object p1, $SKIP_ENGINE_CLASS->ACTIVE:$SKIP_STATE_CLASS;
        # Seed the resolved surface so the first draw has one; ticks re-resolve it.
        invoke-static {p1}, $SKIP_ENGINE_CLASS;->viewOf($SKIP_STATE_CLASS;)Landroid/view/View;
        move-result-object v0
        if-eqz v0, :return
        iput-object v0, p1, $SKIP_STATE_CLASS->view:Landroid/view/View;

        :return
        return-void
    .end method

    .method private static clear(Lp73/a;)V
        .registers 4

        if-eqz p0, :return
        sget-object v0, $SKIP_ENGINE_CLASS->MAP:Ljava/util/WeakHashMap;
        monitor-enter v0
        invoke-virtual {v0, p0}, Ljava/util/WeakHashMap;->remove(Ljava/lang/Object;)Ljava/lang/Object;
        move-result-object v1
        check-cast v1, $SKIP_STATE_CLASS;
        monitor-exit v0
        if-eqz v1, :return
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->stop($SKIP_STATE_CLASS;)V
        sget-object v2, $SKIP_ENGINE_CLASS->ACTIVE:$SKIP_STATE_CLASS;
        if-ne v2, v1, :return
        const/4 v1, 0x0
        sput-object v1, $SKIP_ENGINE_CLASS->ACTIVE:$SKIP_STATE_CLASS;

        :return
        return-void
    .end method

    .method private static stop($SKIP_STATE_CLASS;)V
        .registers 8

        iget-object v0, p0, $SKIP_STATE_CLASS->handler:Landroid/os/Handler;
        if-eqz v0, :button
        iget-object v1, p0, $SKIP_STATE_CLASS->tick:Ljava/lang/Runnable;
        if-eqz v1, :button
        invoke-virtual {v0, v1}, Landroid/os/Handler;->removeCallbacks(Ljava/lang/Runnable;)V

        :button
        # A dying state must not stay the blind-tick fallback (#120 resume), but the
        # listener removal below runs on every path.
        invoke-static {}, $SKIP_ENGINE_CLASS;->healthy()$SKIP_STATE_CLASS;
        move-result-object v0
        if-ne v0, p0, :listeners
        const/4 v0, 0x0
        sput-object v0, $SKIP_ENGINE_CLASS->HEALTHY:Ljava/lang/ref/WeakReference;

        :listeners
        iget-object v2, p0, $SKIP_STATE_CLASS->listener:Landroid/view/View${'$'}OnLayoutChangeListener;
        if-eqz v2, :detach
        iget-object v0, p0, $SKIP_STATE_CLASS->listenerView:Landroid/view/View;
        if-eqz v0, :button_detach
        invoke-virtual {v0, v2}, Landroid/view/View;->removeOnLayoutChangeListener(Landroid/view/View${'$'}OnLayoutChangeListener;)V

        :button_detach
        iget-object v0, p0, $SKIP_STATE_CLASS->buttonView:Landroid/view/View;
        if-eqz v0, :container_detach
        invoke-virtual {v0, v2}, Landroid/view/View;->removeOnLayoutChangeListener(Landroid/view/View${'$'}OnLayoutChangeListener;)V

        :container_detach
        iget-object v0, p0, $SKIP_STATE_CLASS->listenerContainer:Landroid/view/View;
        if-eqz v0, :detach
        invoke-virtual {v0, v2}, Landroid/view/View;->removeOnLayoutChangeListener(Landroid/view/View${'$'}OnLayoutChangeListener;)V

        :detach
        const/4 v0, 0x0
        iput-object v0, p0, $SKIP_STATE_CLASS->listenerView:Landroid/view/View;
        iput-object v0, p0, $SKIP_STATE_CLASS->buttonView:Landroid/view/View;
        iput-object v0, p0, $SKIP_STATE_CLASS->listenerContainer:Landroid/view/View;
        iget-object v5, p0, $SKIP_STATE_CLASS->button:Landroid/widget/TextView;
        if-eqz v5, :overlay
        # The ticker dies below, so this state can no longer hide itself later: hide now.
        invoke-static {p0}, $SKIP_BUTTON_CLASS;->hide($SKIP_STATE_CLASS;)V
        new-instance v0, $SKIP_MAIN_CLASS;
        const/4 v1, 0x3
        move-object v2, p0
        iget-object v3, p0, $SKIP_STATE_CLASS->controller:Lp73/a;
        const/4 v4, 0x0
        invoke-direct/range {v0 .. v5}, $SKIP_MAIN_CLASS-><init>(I$SKIP_STATE_CLASS;Lp73/a;Lcom/vk/dto/common/VideoFile;Landroid/view/View;)V
        const-string v1, "stop"
        invoke-static {v1, v5}, $SKIP_ENGINE_CLASS->trace(Ljava/lang/String;Landroid/view/View;)V
        invoke-static {v0}, $SKIP_ENGINE_CLASS->postMain(Ljava/lang/Runnable;)V

        :overlay
        const/4 v0, 0x0
        iput-object v0, p0, $SKIP_STATE_CLASS->view:Landroid/view/View;

        :return
        return-void
    .end method
""".trimIndent()

private fun playedSectionsSmali(): String = """
    .class public final $PLAYED_SECTIONS_CLASS
    .super Landroid/graphics/drawable/Drawable;

    .field private final source:Landroid/graphics/drawable/Drawable;
    .field private final paint:Landroid/graphics/Paint;
    .field private final alpha:I
    .field private final strength:I
    .field private final track:Z
    .field private final round:Z
    .field private segments:$SEGMENT_ARRAY
    .field private duration:J
    .field private target:Landroid/graphics/Canvas;
    .field private intervals:Ljava/util/List;
    .field private width:I
    .field private center:F
    .field private thick:F
    .field private effective:I
    .field private fraction:F
    .field private fractionEnd:F
    # Flat shell: the sibling progress bar is the visible line, while the wrapper lives on the
    # 24 dp thumb bar. These carry the line's rect in the host bar's coordinates (#120).
    .field private lineX:F
    .field private lineY:F
    .field private lineW:F
    .field private lineT:F
    .field private broken:Z
    .field private list:Ljava/lang/reflect/Field;
    .field private thin:Ljava/lang/reflect/Field;
    .field private thickField:Ljava/lang/reflect/Field;
    .field private selected:Ljava/lang/reflect/Field;
    .field private factor:Ljava/lang/reflect/Field;
    .field private start:Ljava/lang/reflect/Field;
    .field private end:Ljava/lang/reflect/Field;
    # The source carries no interval model at all (Android 17 hands the page bar a plain
    # framework ColorDrawable, see SeekbarSections.apply): the bands are then drawn straight
    # from the engine segments instead of an app list (#118).
    .field private flat:Z
    # Boundary sources (is7/e line, is7/c layer container) carry an ordered list of Float
    # boundaries, not interval objects: drawSpans paints the span between consecutive
    # entries. `scale` normalises the list to bar fractions: is7/e stores 0..1 already,
    # is7/c stores 0..10000 (#122, #124).
    .field private boundary:Z
    .field private scale:F
    # is7/c keeps its band height on its three layer drawables (is7/b->a), not on the
    # container: `thickHost` is that layer, and the thin field is read from it.
    .field private thickHost:Ljava/lang/Object;
    # Diagnostics for the colour mapping; flip to 0x1 for a gate build, 0x0 to ship quiet.
.field private static DEBUG:Z = false

.field private static final NATIVE:I = 0xff528bcc

    .method public constructor <init>(Landroid/graphics/drawable/Drawable;IIZ)V
        .registers 8

        invoke-direct {p0}, Landroid/graphics/drawable/Drawable;-><init>()V
        iput p2, p0, $PLAYED_SECTIONS_CLASS;->alpha:I
        iput p3, p0, $PLAYED_SECTIONS_CLASS;->strength:I
        iput-boolean p4, p0, $PLAYED_SECTIONS_CLASS;->track:Z
        iput-object p1, p0, $PLAYED_SECTIONS_CLASS;->source:Landroid/graphics/drawable/Drawable;
        new-instance v0, Landroid/graphics/Paint;
        invoke-direct {v0}, Landroid/graphics/Paint;-><init>()V
        const/4 v1, 0x1
        invoke-virtual {v0, v1}, Landroid/graphics/Paint;->setAntiAlias(Z)V
        sget-object v1, Landroid/graphics/Paint${'$'}Style;->FILL:Landroid/graphics/Paint${'$'}Style;
        invoke-virtual {v0, v1}, Landroid/graphics/Paint;->setStyle(Landroid/graphics/Paint${'$'}Style;)V
        iput-object v0, p0, $PLAYED_SECTIONS_CLASS;->paint:Landroid/graphics/Paint;
        const-string v0, "ctor"
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        invoke-direct {p0, p1}, $PLAYED_SECTIONS_CLASS;->bind(Landroid/graphics/drawable/Drawable;)V
        return-void
    .end method

    # Re-points a surviving wrapper at the app's freshly rebuilt drawable (#issue121). The
    # app re-installs its own source on every tick, so wrapping anew each time would churn a
    # constructor and an install per tick; the field cache is class-scoped and stays valid
    # while the class does not change.
    .method public setSource(Landroid/graphics/drawable/Drawable;)V
        .registers 3

        iput-object p1, p0, $PLAYED_SECTIONS_CLASS;->source:Landroid/graphics/drawable/Drawable;
        invoke-direct {p0, p1}, $PLAYED_SECTIONS_CLASS;->bind(Landroid/graphics/drawable/Drawable;)V
        return-void
    .end method

    # The shape of the source: which field family carries the intervals, or the flat
    # fallback. Runs from the constructor and from setSource, so a reused wrapper tracks a
    # source class change too instead of keeping a stale binding.
    .method private bind(Landroid/graphics/drawable/Drawable;)V
        .registers 8

        const/4 v0, 0x0
        iput-boolean v0, p0, $PLAYED_SECTIONS_CLASS;->broken:Z
        iput-boolean v0, p0, $PLAYED_SECTIONS_CLASS;->flat:Z
        iput-boolean v0, p0, $PLAYED_SECTIONS_CLASS;->boundary:Z
        iput-object v0, p0, $PLAYED_SECTIONS_CLASS;->thickHost:Ljava/lang/Object;
        # Scale defaults to 1 (already-normalised boundaries, is7/e); is7/c replaces it.
        const/high16 v0, 0x3f800000
        iput v0, p0, $PLAYED_SECTIONS_CLASS;->scale:F
        const/4 v0, 0x0
        instance-of v0, p1, Lis7/b;
        iput-boolean v0, p0, $PLAYED_SECTIONS_CLASS;->round:Z
        # A null source (the app has not set a drawable yet) has no fields to reflect.
        if-eqz p1, :flat
        invoke-virtual {p1}, Ljava/lang/Object;->getClass()Ljava/lang/Class;
        move-result-object v1
        :try_start
        # One branch per drawable family: the field layout differs per family, so a shared
        # "classic" map is wrong for most of them (#124 CCE on is7/c).
        #   is7/b  round interval layer, List<Pair>              -> d/a/b/e/f
        #   yr7/b  rect interval layer,  List<yr7/a>             -> b/a
        #   is7/c  page layer container, List<Float> 0..10000    -> c (+ layer height)
        #   is7/e  redesign line,        List<Float> 0..1       -> q/g
        # Anything else falls through to the is7/b map and degrades to flat if absent.
        # if-eqz is "zero": a miss (instance-of yields 0) takes the next probe, a match
        # falls through to its family label; the last miss lands on the legacy object
        # map. `if-nez` + `goto` here looks equivalent but branches on the MATCH and then
        # sends every family through the wrong probes (#124 round 2).
        if-eqz v0, :check_page
        goto :objects
        :check_page
        instance-of v0, p1, Lis7/c;
        if-eqz v0, :check_line
        goto :scaled_spans
        :check_line
        instance-of v0, p1, Lis7/e;
        if-eqz v0, :check_rect
        goto :spans
        :check_rect
        instance-of v0, p1, Lyr7/b;
        if-eqz v0, :objects
        goto :rect_objects

        :objects
        const-string v2, "d"
        invoke-static {v1, v2}, $PLAYED_SECTIONS_CLASS;->field(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/reflect/Field;
        move-result-object v2
        iput-object v2, p0, $PLAYED_SECTIONS_CLASS;->list:Ljava/lang/reflect/Field;
        const-string v2, "a"
        invoke-static {v1, v2}, $PLAYED_SECTIONS_CLASS;->field(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/reflect/Field;
        move-result-object v2
        iput-object v2, p0, $PLAYED_SECTIONS_CLASS;->thin:Ljava/lang/reflect/Field;
        const-string v2, "b"
        invoke-static {v1, v2}, $PLAYED_SECTIONS_CLASS;->field(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/reflect/Field;
        move-result-object v2
        iput-object v2, p0, $PLAYED_SECTIONS_CLASS;->thickField:Ljava/lang/reflect/Field;
        const-string v2, "e"
        invoke-static {v1, v2}, $PLAYED_SECTIONS_CLASS;->field(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/reflect/Field;
        move-result-object v2
        iput-object v2, p0, $PLAYED_SECTIONS_CLASS;->selected:Ljava/lang/reflect/Field;
        const-string v2, "f"
        invoke-static {v1, v2}, $PLAYED_SECTIONS_CLASS;->field(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/reflect/Field;
        move-result-object v2
        iput-object v2, p0, $PLAYED_SECTIONS_CLASS;->factor:Ljava/lang/reflect/Field;
        const-class v2, Lkotlin/Pair;
        const-string v3, "first"
        invoke-static {v2, v3}, $PLAYED_SECTIONS_CLASS;->field(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/reflect/Field;
        move-result-object v2
        iput-object v2, p0, $PLAYED_SECTIONS_CLASS;->start:Ljava/lang/reflect/Field;
        const-class v2, Lkotlin/Pair;
        const-string v3, "second"
        invoke-static {v2, v3}, $PLAYED_SECTIONS_CLASS;->field(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/reflect/Field;
        move-result-object v2
        iput-object v2, p0, $PLAYED_SECTIONS_CLASS;->end:Ljava/lang/reflect/Field;
        goto :ok

        :rect_objects
        # yr7/b carries the quantised rects itself: `b` is List<yr7/a>, `a` the band height.
        const-string v2, "b"
        invoke-static {v1, v2}, $PLAYED_SECTIONS_CLASS;->field(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/reflect/Field;
        move-result-object v2
        iput-object v2, p0, $PLAYED_SECTIONS_CLASS;->list:Ljava/lang/reflect/Field;
        const-string v2, "a"
        invoke-static {v1, v2}, $PLAYED_SECTIONS_CLASS;->field(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/reflect/Field;
        move-result-object v2
        iput-object v2, p0, $PLAYED_SECTIONS_CLASS;->thin:Ljava/lang/reflect/Field;
        const-class v2, Lyr7/a;
        const-string v3, "a"
        invoke-static {v2, v3}, $PLAYED_SECTIONS_CLASS;->field(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/reflect/Field;
        move-result-object v2
        iput-object v2, p0, $PLAYED_SECTIONS_CLASS;->start:Ljava/lang/reflect/Field;
        const-class v2, Lyr7/a;
        const-string v3, "b"
        invoke-static {v2, v3}, $PLAYED_SECTIONS_CLASS;->field(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/reflect/Field;
        move-result-object v2
        iput-object v2, p0, $PLAYED_SECTIONS_CLASS;->end:Ljava/lang/reflect/Field;
        goto :ok

        :scaled_spans
        # is7/c (IntervalLayersDrawable) is the page shell's whole container: its `c` is the
        # ordered Float boundary list in 0..10000 (`seek/a.t` divides by the duration and
        # floors to that scale), and the band height lives on its layers (is7/b->a), not on
        # the container.
        const-string v2, "c"
        invoke-static {v1, v2}, $PLAYED_SECTIONS_CLASS;->field(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/reflect/Field;
        move-result-object v2
        iput-object v2, p0, $PLAYED_SECTIONS_CLASS;->list:Ljava/lang/reflect/Field;
        const-string v2, "e"
        invoke-static {v1, v2}, $PLAYED_SECTIONS_CLASS;->field(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/reflect/Field;
        move-result-object v2
        invoke-virtual {v2, p1}, Ljava/lang/reflect/Field;->get(Ljava/lang/Object;)Ljava/lang/Object;
        move-result-object v4
        check-cast v4, Ljava/util/List;
        invoke-interface {v4}, Ljava/util/List;->isEmpty()Z
        move-result v5
        # if-nez: isEmpty()==1 (empty) takes the inset fallback, 0 uses the layer.
        if-nez v5, :inset_thin
        const/4 v5, 0x0
        invoke-interface {v4, v5}, Ljava/util/List;->get(I)Ljava/lang/Object;
        move-result-object v5
        iput-object v5, p0, $PLAYED_SECTIONS_CLASS;->thickHost:Ljava/lang/Object;
        const-class v2, Lis7/b;
        const-string v3, "a"
        goto :thin
        :inset_thin
        # No layer to take the height from: the container's own inset (`a`, an I) widens
        # through Field.getFloat, so the bands still get a sane height.
        move-object v2, v1
        const-string v3, "a"
        :thin
        invoke-static {v2, v3}, $PLAYED_SECTIONS_CLASS;->field(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/reflect/Field;
        move-result-object v2
        iput-object v2, p0, $PLAYED_SECTIONS_CLASS;->thin:Ljava/lang/reflect/Field;
        const/16 v2, 0x2710
        int-to-float v2, v2
        iput v2, p0, $PLAYED_SECTIONS_CLASS;->scale:F
        goto :spanned

        :spans
        # `q` is is7/e's full boundary list, already normalised to 0..1 (p is the played
        # prefix), `g` the line thickness. Items are Floats -> drawSpans.
        const-string v2, "q"
        invoke-static {v1, v2}, $PLAYED_SECTIONS_CLASS;->field(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/reflect/Field;
        move-result-object v2
        iput-object v2, p0, $PLAYED_SECTIONS_CLASS;->list:Ljava/lang/reflect/Field;
        const-string v2, "g"
        invoke-static {v1, v2}, $PLAYED_SECTIONS_CLASS;->field(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/reflect/Field;
        move-result-object v2
        iput-object v2, p0, $PLAYED_SECTIONS_CLASS;->thin:Ljava/lang/reflect/Field;

        :spanned
        const/4 v0, 0x1
        iput-boolean v0, p0, $PLAYED_SECTIONS_CLASS;->boundary:Z
        :ok
        :try_end
        return-void

        :flat
        const/4 v0, 0x1
        iput-boolean v0, p0, $PLAYED_SECTIONS_CLASS;->flat:Z
        return-void

        :broken
        const/4 v0, 0x1
        iput-boolean v0, p0, $PLAYED_SECTIONS_CLASS;->broken:Z
        return-void

        .catch Ljava/lang/NoSuchFieldException; {:try_start .. :try_end} :flat
        .catch Ljava/lang/Exception; {:try_start .. :try_end} :broken
    .end method

    # Drops the remembered bands. Called when the bar is about to draw for a different
    # video than the one the cache was filled for (#123).
    .method public clearCache()V
        # Four registers: the wide zero needs a pair that must not overlap p0 (v3).
        .registers 4

        const/4 v0, 0x0
        iput-object v0, p0, $PLAYED_SECTIONS_CLASS->segments:$SEGMENT_ARRAY
        const-wide/16 v1, 0x0
        iput-wide v1, p0, $PLAYED_SECTIONS_CLASS->duration:J
        return-void
    .end method

    .method private static num(Ljava/lang/reflect/Field;Ljava/lang/Object;)F
        .registers 4

        invoke-virtual {p0, p1}, Ljava/lang/reflect/Field;->get(Ljava/lang/Object;)Ljava/lang/Object;
        move-result-object v0
        check-cast v0, Ljava/lang/Number;
        invoke-virtual {v0}, Ljava/lang/Number;->floatValue()F
        move-result v0
        return v0
    .end method

    .method private static field(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/reflect/Field;
        .registers 3

        invoke-virtual {p0, p1}, Ljava/lang/Class;->getDeclaredField(Ljava/lang/String;)Ljava/lang/reflect/Field;
        move-result-object v0
        const/4 v1, 0x1
        invoke-virtual {v0, v1}, Ljava/lang/reflect/Field;->setAccessible(Z)V
        return-object v0
    .end method

    .method protected onBoundsChange(Landroid/graphics/Rect;)V
        .registers 3
        .param p1, "bounds"

        invoke-super {p0, p1}, Landroid/graphics/drawable/Drawable;->onBoundsChange(Landroid/graphics/Rect;)V
        # The wrapped ClipDrawable caches its rect and never re-propagates ours, so the source
        # has to follow the parent directly on every resize as well as at installation (#89).
        iget-object v0, p0, $PLAYED_SECTIONS_CLASS;->source:Landroid/graphics/drawable/Drawable;
        if-eqz v0, :nosource
        invoke-virtual {v0, p1}, Landroid/graphics/drawable/Drawable;->setBounds(Landroid/graphics/Rect;)V

        :nosource
        invoke-virtual {p1}, Landroid/graphics/Rect;->width()I
        move-result v0
        if-gtz v0, :skip
        iput v0, p0, $PLAYED_SECTIONS_CLASS;->width:I
        invoke-virtual {p1}, Landroid/graphics/Rect;->centerY()I
        move-result v0
        int-to-float v0, v0
        iput v0, p0, $PLAYED_SECTIONS_CLASS;->center:F

        :skip
        invoke-virtual {p0}, Landroid/graphics/drawable/Drawable;->invalidateSelf()V
        return-void
    .end method

    .method public setAlpha(I)V
        .registers 4

        iput p1, p0, $PLAYED_SECTIONS_CLASS;->alpha:I
        iget-object v1, p0, $PLAYED_SECTIONS_CLASS;->paint:Landroid/graphics/Paint;
        iget v0, p0, $PLAYED_SECTIONS_CLASS;->strength:I
        mul-int/2addr v0, p1
        mul-int/lit16 v0, v0, 0xb2
        div-int/lit16 v0, v0, 0xff
        div-int/lit16 v0, v0, 0xff
        invoke-virtual {v1, v0}, Landroid/graphics/Paint;->setAlpha(I)V
        iget-object v1, p0, $PLAYED_SECTIONS_CLASS;->source:Landroid/graphics/drawable/Drawable;
        if-eqz v1, :keep
        invoke-virtual {v1, p1}, Landroid/graphics/drawable/Drawable;->setAlpha(I)V

        :keep
        invoke-virtual {p0}, Landroid/graphics/drawable/Drawable;->invalidateSelf()V
        return-void
    .end method

    .method public getAlpha()I
        .registers 2

        iget v0, p0, $PLAYED_SECTIONS_CLASS;->alpha:I
        return v0
    .end method

    .method public setColorFilter(Landroid/graphics/ColorFilter;)V
        .registers 3

        iget-object v0, p0, $PLAYED_SECTIONS_CLASS;->paint:Landroid/graphics/Paint;
        invoke-virtual {v0, p1}, Landroid/graphics/Paint;->setColorFilter(Landroid/graphics/ColorFilter;)V
        invoke-virtual {p0}, Landroid/graphics/drawable/Drawable;->invalidateSelf()V
        return-void
    .end method

    .method public getOpacity()I
        .registers 3

        iget v0, p0, $PLAYED_SECTIONS_CLASS;->alpha:I
        const/16 v1, 0xff
        if-ne v0, v1, :translucent
        const/4 v0, -0x1
        return v0

        :translucent
        const/4 v0, -0x3
        return v0
    .end method

    .method public draw(Landroid/graphics/Canvas;)V
        .registers 14
        .param p1, "canvas"

        # Containment (#120/#122): the interval cast and the field reads happen HERE, not in
        # apply, so the whole body is covered. Any fault degrades to a plain source replay.
        :try_body
        iput-object p1, p0, $PLAYED_SECTIONS_CLASS;->target:Landroid/graphics/Canvas;
        iget-object v3, p0, $PLAYED_SECTIONS_CLASS;->source:Landroid/graphics/drawable/Drawable;
        if-eqz v3, :return
        # The layer rect is the CURRENT bar rect: our own bounds are only written when the
        # wrapper is installed and the ClipDrawable never re-propagates a later rect, so a
        # cached width survived a configuration change and mis-mapped every fraction (#89).
        invoke-virtual {v3}, Landroid/graphics/drawable/Drawable;->getBounds()Landroid/graphics/Rect;
        move-result-object v0
        invoke-virtual {v0}, Landroid/graphics/Rect;->isEmpty()Z
        move-result v1
        if-nez v1, :return
        # The current rect is the bar: width is taken from its edges, not Rect.width(), so a
        # zero-width frame cannot slip through the draw path (#89).
        iget v9, v0, Landroid/graphics/Rect;->left:I
        iget v10, v0, Landroid/graphics/Rect;->right:I
        sub-int v1, v10, v9
        if-lez v1, :return
        iput v1, p0, $PLAYED_SECTIONS_CLASS;->width:I
        invoke-virtual {v0}, Landroid/graphics/Rect;->centerY()I
        move-result v1
        int-to-float v1, v1
        iput v1, p0, $PLAYED_SECTIONS_CLASS;->center:F
        invoke-virtual {p0, v0}, Landroid/graphics/drawable/Drawable;->setBounds(Landroid/graphics/Rect;)V
        invoke-virtual {v3, v0}, Landroid/graphics/drawable/Drawable;->setBounds(Landroid/graphics/Rect;)V
        invoke-virtual {p0}, Landroid/graphics/drawable/Drawable;->getLevel()I
        move-result v0
        invoke-virtual {v3, v0}, Landroid/graphics/drawable/Drawable;->setLevel(I)Z
        iget-boolean v0, p0, $PLAYED_SECTIONS_CLASS;->broken:Z
        if-nez v0, :source
        # The live state is probed BEFORE the cache check: a re-created layer starts with a
        # null cache, and branching to :source on that null never consults the engine, so
        # the bands never come back for a bar the app re-made after a STOP (#89).
        invoke-static {}, $SKIP_ENGINE_CLASS;->active()$SKIP_STATE_CLASS;
        move-result-object v2
        # No state at all is the STOP recovery path and keeps the cache; a state that exists
        # but carries nothing to draw belongs to a video switch, so the previous video's
        # bands must be cleared instead of repainting over the new video's intervals.
        if-eqz v2, :cached
        iget-object v5, v2, $SKIP_STATE_CLASS;->controller:Lp73/a;
        if-eqz v5, :stale
        invoke-interface {v5}, Lp73/a;->getDuration()J
        move-result-wide v6
        const-wide/16 v8, 0x0
        cmp-long v10, v6, v8
        if-lez v10, :stale
        iget-object v5, v2, $SKIP_STATE_CLASS;->segments:$SEGMENT_ARRAY
        if-eqz v5, :stale
        array-length v10, v5
        if-eqz v10, :stale
        iput-object v5, p0, $PLAYED_SECTIONS_CLASS;->segments:$SEGMENT_ARRAY
        iput-wide v6, p0, $PLAYED_SECTIONS_CLASS;->duration:J
        goto :cached

        :stale
        # The live state exists but has nothing to draw yet: it belongs to a video switch,
        # so the previous video's cached bands must not repaint over the new video's native
        # intervals. A missing state keeps the cache: that is the STOP recovery path (#89,
        # CR round 2).
        const/4 v10, 0x0
        iput-object v10, p0, $PLAYED_SECTIONS_CLASS;->segments:$SEGMENT_ARRAY
        const-wide/16 v10, 0x0
        iput-wide v10, p0, $PLAYED_SECTIONS_CLASS;->duration:J

        :cached
        # A flat source has no interval fields to reflect: drawFlat reads the segments
        # directly (the engine state was just refreshed above).
        iget-boolean v0, p0, $PLAYED_SECTIONS_CLASS;->flat:Z
        if-eqz v0, :shaped
        # Containment (#116): a bug in the flat path must degrade to an uncoloured bar,
        # never crash the app's draw callback. Throwable covers a VerifyError too.
        :try_flat
        invoke-direct {p0}, $PLAYED_SECTIONS_CLASS;->drawFlat()V
        :try_flat_end
        return-void

        :flat_fail
        move-exception v0
        const-string v1, "flat-fail"
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        invoke-virtual {v0}, Ljava/lang/Object;->getClass()Ljava/lang/Class;
        move-result-object v0
        invoke-virtual {v0}, Ljava/lang/Class;->getName()Ljava/lang/String;
        move-result-object v0
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        return-void

        :shaped
        # Remembered sections are the fallback: an app STOP clears the engine state but the
        # layer keeps the last known sections and must still paint them on return (#89).
        iget-object v4, p0, $PLAYED_SECTIONS_CLASS;->segments:$SEGMENT_ARRAY
        if-eqz v4, :source
        array-length v5, v4
        if-eqz v5, :source
        iget-object v0, p0, $PLAYED_SECTIONS_CLASS;->list:Ljava/lang/reflect/Field;
        move-object v11, v0
        invoke-virtual {v11, v3}, Ljava/lang/reflect/Field;->get(Ljava/lang/Object;)Ljava/lang/Object;
        move-result-object v9
        if-eqz v9, :return
        check-cast v9, Ljava/util/List;
        iput-object v9, p0, $PLAYED_SECTIONS_CLASS;->intervals:Ljava/util/List;
        iget v8, p0, $PLAYED_SECTIONS_CLASS;->alpha:I
        iget v10, p0, $PLAYED_SECTIONS_CLASS;->strength:I
        mul-int/2addr v8, v10
        mul-int/lit16 v8, v8, 0xb2
        div-int/lit16 v8, v8, 0xff
        div-int/lit16 v8, v8, 0xff
        iput v8, p0, $PLAYED_SECTIONS_CLASS;->effective:I
        iget-boolean v0, p0, $PLAYED_SECTIONS_CLASS;->track:Z
        if-eqz v0, :bg_done
        invoke-virtual {v3, p1}, Landroid/graphics/drawable/Drawable;->draw(Landroid/graphics/Canvas;)V

        :bg_done
        iget-object v0, p0, $PLAYED_SECTIONS_CLASS;->thin:Ljava/lang/reflect/Field;
        move-object v11, v0
        # A container family (is7/c) keeps its height on a layer, not on the bound source:
        # the thin field is then read from that layer instead (#124). The host MUST NOT go
        # into p0: every field op below is written against `this`, so clobbering the p0
        # register with an Object left ART unable to verify the class (#124 device round).
        iget-object v2, p0, $PLAYED_SECTIONS_CLASS;->thickHost:Ljava/lang/Object;
        # if-eqz is "zero": only a null host takes the source fallback; a present layer
        # stays the receiver. With if-nez the host was replaced by the container before
        # getFloat and every thickness read missed (#124 round 2).
        if-eqz v2, :thin_source
        goto :thin_read

        :thin_source
        move-object v2, v3

        :thin_read
        invoke-virtual {v11, v2}, Ljava/lang/reflect/Field;->getFloat(Ljava/lang/Object;)F
        move-result v1
        iput v1, p0, $PLAYED_SECTIONS_CLASS;->thick:F
        iget-boolean v11, p0, $PLAYED_SECTIONS_CLASS;->round:Z
        if-eqz v11, :rect
        invoke-direct {p0}, $PLAYED_SECTIONS_CLASS;->drawRounds()V
        return-void

        :rect
        iget-boolean v11, p0, $PLAYED_SECTIONS_CLASS;->boundary:Z
        # if-eqz: a zero (object family) routes to drawRects, a nonzero one (Float
        # boundary list) falls through to drawSpans. `if-nez` sent the boundary lists
        # into the object reader (#124 round 2).
        if-eqz v11, :rects
        invoke-direct {p0}, $PLAYED_SECTIONS_CLASS;->drawSpans()V
        return-void

        :rects
        invoke-direct {p0}, $PLAYED_SECTIONS_CLASS;->drawRects()V
        return-void

        :source
        invoke-virtual {v3, p1}, Landroid/graphics/drawable/Drawable;->draw(Landroid/graphics/Canvas;)V

        :try_body_end
        :return
        return-void

        :draw_fail
        move-exception v0
        const-string v1, "draw-fail"
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        invoke-virtual {v0}, Ljava/lang/Object;->getClass()Ljava/lang/Class;
        move-result-object v0
        invoke-virtual {v0}, Ljava/lang/Class;->getName()Ljava/lang/String;
        move-result-object v0
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        # Degrade to the uncoloured bar: replay the source and nothing else.
        iget-object v3, p0, $PLAYED_SECTIONS_CLASS;->source:Landroid/graphics/drawable/Drawable;
        if-eqz v3, :fail_ret
        invoke-virtual {v3, p1}, Landroid/graphics/drawable/Drawable;->draw(Landroid/graphics/Canvas;)V

        :fail_ret
        return-void

        .catch Ljava/lang/Throwable; {:try_flat .. :try_flat_end} :flat_fail
        .catch Ljava/lang/Throwable; {:try_body .. :try_body_end} :draw_fail
    .end method

    .method private drawRounds()V
        .registers 17

        move-object/from16 v15, p0
        iget-object v0, v15, $PLAYED_SECTIONS_CLASS;->intervals:Ljava/util/List;
        invoke-interface/range {v0 .. v0}, Ljava/util/List;->size()I
        move-result v2
        iget-object v4, v15, $PLAYED_SECTIONS_CLASS;->target:Landroid/graphics/Canvas;
        iget-object v11, v15, $PLAYED_SECTIONS_CLASS;->paint:Landroid/graphics/Paint;
        const/4 v1, 0x0
        :try_read

        :loop
        if-ge v1, v2, :done
        invoke-interface/range {v0 .. v1}, Ljava/util/List;->get(I)Ljava/lang/Object;
        move-result-object v3
        iget-object v13, v15, $PLAYED_SECTIONS_CLASS;->start:Ljava/lang/reflect/Field;
        move-object v14, v3
        invoke-static/range {v13 .. v14}, $PLAYED_SECTIONS_CLASS;->num(Ljava/lang/reflect/Field;Ljava/lang/Object;)F
        move-result v5
        iget-object v13, v15, $PLAYED_SECTIONS_CLASS;->end:Ljava/lang/reflect/Field;
        invoke-static/range {v13 .. v14}, $PLAYED_SECTIONS_CLASS;->num(Ljava/lang/reflect/Field;Ljava/lang/Object;)F
        move-result v7
        iget v6, v15, $PLAYED_SECTIONS_CLASS;->thick:F
        iget-object v14, v15, $PLAYED_SECTIONS_CLASS;->source:Landroid/graphics/drawable/Drawable;
        iget-object v13, v15, $PLAYED_SECTIONS_CLASS;->selected:Ljava/lang/reflect/Field;
        invoke-virtual/range {v13 .. v14}, Ljava/lang/reflect/Field;->getInt(Ljava/lang/Object;)I
        move-result v13
        if-ne v1, v13, :plain
        iget-object v13, v15, $PLAYED_SECTIONS_CLASS;->thickField:Ljava/lang/reflect/Field;
        invoke-virtual/range {v13 .. v14}, Ljava/lang/reflect/Field;->getFloat(Ljava/lang/Object;)F
        move-result v12
        iget-object v13, v15, $PLAYED_SECTIONS_CLASS;->factor:Ljava/lang/reflect/Field;
        invoke-virtual/range {v13 .. v14}, Ljava/lang/reflect/Field;->getFloat(Ljava/lang/Object;)F
        move-result v13
        sub-float v12, v12, v6
        mul-float/2addr v12, v13
        add-float v6, v12, v6

        :plain
        iget v13, v15, $PLAYED_SECTIONS_CLASS;->thick:F
        const/high16 v12, 0x40000000
        div-float v13, v13, v12
        move v9, v13
        move v10, v13
        div-float v12, v6, v12
        iget v13, v15, $PLAYED_SECTIONS_CLASS;->center:F
        sub-float v6, v13, v12
        add-float v8, v13, v12
        iget v13, v15, $PLAYED_SECTIONS_CLASS;->width:I
        int-to-float v13, v13
        div-float v13, v5, v13
        iput v13, v15, $PLAYED_SECTIONS_CLASS;->fraction:F
        # The colour is chosen by span overlap, so the END fraction travels with the start (#89).
        iget v13, v15, $PLAYED_SECTIONS_CLASS;->width:I
        int-to-float v13, v13
        div-float v13, v7, v13
        iput v13, v15, $PLAYED_SECTIONS_CLASS;->fractionEnd:F
        invoke-direct/range {v15 .. v15}, $PLAYED_SECTIONS_CLASS;->colour()I
        move-result v12
        iget-boolean v13, v15, $PLAYED_SECTIONS_CLASS;->track:Z
        if-eqz v13, :paint_round
        sget v13, $PLAYED_SECTIONS_CLASS;->NATIVE:I
        if-ne v12, v13, :paint_round
        goto :step_round

        :paint_round
        invoke-virtual/range {v11 .. v12}, Landroid/graphics/Paint;->setColor(I)V
        iget v12, v15, $PLAYED_SECTIONS_CLASS;->effective:I
        invoke-virtual/range {v11 .. v12}, Landroid/graphics/Paint;->setAlpha(I)V
        invoke-virtual/range {v4 .. v11}, Landroid/graphics/Canvas;->drawRoundRect(FFFFFFLandroid/graphics/Paint;)V

        :step_round
        add-int/lit8 v1, v1, 0x1
        goto :loop

        :try_end_read

        :done
        return-void

        :read_fail
        const/4 v0, 0x1
        iput-boolean v0, v15, $PLAYED_SECTIONS_CLASS;->broken:Z
        sget-boolean v1, $PLAYED_SECTIONS_CLASS;->DEBUG:Z
        if-eqz v1, :nolog_fail
        const-string v0, "DBG-fail"
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        :nolog_fail
        return-void

        .catch Ljava/lang/Exception; {:try_read .. :try_end_read} :read_fail
    .end method

    .method private drawRects()V
        .registers 17

        move-object/from16 v15, p0
        iget-object v0, v15, $PLAYED_SECTIONS_CLASS;->intervals:Ljava/util/List;
        invoke-interface/range {v0 .. v0}, Ljava/util/List;->size()I
        move-result v2
        iget-object v4, v15, $PLAYED_SECTIONS_CLASS;->target:Landroid/graphics/Canvas;
        iget-object v9, v15, $PLAYED_SECTIONS_CLASS;->paint:Landroid/graphics/Paint;
        iget v13, v15, $PLAYED_SECTIONS_CLASS;->thick:F
        const/high16 v12, 0x40000000
        div-float v12, v13, v12
        iget v13, v15, $PLAYED_SECTIONS_CLASS;->center:F
        sub-float v6, v13, v12
        add-float v8, v13, v12
        const/4 v1, 0x0
        :try_read

        :loop
        if-ge v1, v2, :done
        invoke-interface/range {v0 .. v1}, Ljava/util/List;->get(I)Ljava/lang/Object;
        move-result-object v3
        iget-object v13, v15, $PLAYED_SECTIONS_CLASS;->start:Ljava/lang/reflect/Field;
        move-object v14, v3
        invoke-static/range {v13 .. v14}, $PLAYED_SECTIONS_CLASS;->num(Ljava/lang/reflect/Field;Ljava/lang/Object;)F
        move-result v5
        iget-object v13, v15, $PLAYED_SECTIONS_CLASS;->end:Ljava/lang/reflect/Field;
        invoke-static/range {v13 .. v14}, $PLAYED_SECTIONS_CLASS;->num(Ljava/lang/reflect/Field;Ljava/lang/Object;)F
        move-result v7
        iget v13, v15, $PLAYED_SECTIONS_CLASS;->width:I
        int-to-float v13, v13
        div-float v13, v5, v13
        iput v13, v15, $PLAYED_SECTIONS_CLASS;->fraction:F
        # The colour is chosen by span overlap, so the END fraction travels with the start (#89).
        iget v13, v15, $PLAYED_SECTIONS_CLASS;->width:I
        int-to-float v13, v13
        div-float v13, v7, v13
        iput v13, v15, $PLAYED_SECTIONS_CLASS;->fractionEnd:F
        invoke-direct/range {v15 .. v15}, $PLAYED_SECTIONS_CLASS;->colour()I
        move-result v12
        iget-boolean v14, v15, $PLAYED_SECTIONS_CLASS;->track:Z
        if-eqz v14, :paint_rect
        sget v14, $PLAYED_SECTIONS_CLASS;->NATIVE:I
        if-ne v12, v14, :paint_rect
        goto :step_rect

        :paint_rect
        move v10, v12
        invoke-virtual/range {v9 .. v10}, Landroid/graphics/Paint;->setColor(I)V
        iget v10, v15, $PLAYED_SECTIONS_CLASS;->effective:I
        invoke-virtual/range {v9 .. v10}, Landroid/graphics/Paint;->setAlpha(I)V
        invoke-virtual/range {v4 .. v9}, Landroid/graphics/Canvas;->drawRect(FFFFLandroid/graphics/Paint;)V

        :step_rect
        add-int/lit8 v1, v1, 0x1
        goto :loop

        :try_end_read

        :done
        return-void

        :read_fail
        const/4 v0, 0x1
        iput-boolean v0, v15, $PLAYED_SECTIONS_CLASS;->broken:Z
        return-void

        .catch Ljava/lang/Exception; {:try_read .. :try_end_read} :read_fail
    .end method

    # Boundary-list source (is7/e, IntervalProgressDrawable): the app keeps the interval
    # boundaries as a Float list `q` that it seeds with 0, fills with the sorted section
    # boundaries and terminates with 1, and its own draw() paints the span between every
    # consecutive pair. The bands are those same spans, coloured by engine overlap. The
    # values are already bar-normalised fractions, so no width division is needed (#122).
    .method private drawSpans()V
        .registers 17

        move-object/from16 v15, p0
        iget-object v0, v15, $PLAYED_SECTIONS_CLASS;->intervals:Ljava/util/List;
        if-eqz v0, :done
        invoke-interface {v0}, Ljava/util/List;->size()I
        move-result v2
        const/4 v3, 0x2
        # if-lt: fewer than two boundaries is nothing to span.
        if-lt v2, v3, :done
        iget-object v4, v15, $PLAYED_SECTIONS_CLASS;->target:Landroid/graphics/Canvas;
        iget-object v9, v15, $PLAYED_SECTIONS_CLASS;->paint:Landroid/graphics/Paint;
        iget v13, v15, $PLAYED_SECTIONS_CLASS;->thick:F
        const/high16 v12, 0x40000000
        div-float v12, v13, v12
        iget v13, v15, $PLAYED_SECTIONS_CLASS;->center:F
        sub-float v6, v13, v12
        add-float v8, v13, v12
        const/4 v1, 0x0
        :try_read

        :loop
        add-int/lit8 v3, v2, -0x1
        if-ge v1, v3, :done
        invoke-interface {v0, v1}, Ljava/util/List;->get(I)Ljava/lang/Object;
        move-result-object v3
        check-cast v3, Ljava/lang/Number;
        invoke-virtual {v3}, Ljava/lang/Number;->floatValue()F
        move-result v5
        # The family's own scale (is7/c: 0..10000, is7/e: 0..1) is divided out FIRST:
        # colour() compares the stored fractions against segment/duration ratios, so they
        # have to be normalised, not raw list values.
        iget v14, v15, $PLAYED_SECTIONS_CLASS;->scale:F
        div-float v5, v5, v14
        iput v5, v15, $PLAYED_SECTIONS_CLASS;->fraction:F
        add-int/lit8 v3, v1, 0x1
        invoke-interface {v0, v3}, Ljava/util/List;->get(I)Ljava/lang/Object;
        move-result-object v3
        check-cast v3, Ljava/lang/Number;
        invoke-virtual {v3}, Ljava/lang/Number;->floatValue()F
        move-result v7
        div-float v7, v7, v14
        iput v7, v15, $PLAYED_SECTIONS_CLASS;->fractionEnd:F
        # Fractions to pixels (the list is ordered by the app already).
        iget v13, v15, $PLAYED_SECTIONS_CLASS;->width:I
        int-to-float v13, v13
        mul-float v5, v5, v13
        mul-float v7, v7, v13
        invoke-direct/range {v15 .. v15}, $PLAYED_SECTIONS_CLASS;->colour()I
        move-result v12
        iget-boolean v14, v15, $PLAYED_SECTIONS_CLASS;->track:Z
        if-eqz v14, :paint
        sget v14, $PLAYED_SECTIONS_CLASS;->NATIVE:I
        if-ne v12, v14, :paint
        goto :step

        :paint
        move v10, v12
        invoke-virtual {v9, v10}, Landroid/graphics/Paint;->setColor(I)V
        iget v10, v15, $PLAYED_SECTIONS_CLASS;->effective:I
        invoke-virtual {v9, v10}, Landroid/graphics/Paint;->setAlpha(I)V
        invoke-virtual/range {v4 .. v9}, Landroid/graphics/Canvas;->drawRect(FFFFLandroid/graphics/Paint;)V

        :step
        add-int/lit8 v1, v1, 0x1
        goto :loop

        :try_end
        :done
        return-void

        :read_fail
        const/4 v0, 0x1
        iput-boolean v0, v15, $PLAYED_SECTIONS_CLASS;->broken:Z
        return-void

        .catch Ljava/lang/Exception; {:try_read .. :try_end} :read_fail
    .end method

    # Flat source: no interval list exists to reflect, so the bands are the engine segments
    # themselves, mapped to the bar rect exactly like drawRects maps the app list. Colour and
    # geometry come from the shared colour()/effective path so a flat bar looks like a shaped
    # one (#118 Android 17 ColorDrawable). Register layout is fixed for the /range drawRect:
    # v6 canvas, v7 left, v8 top, v9 right, v10 bottom, v11 paint.
    .method private drawFlat()V
        .registers 16

        iget-object v0, v15, $PLAYED_SECTIONS_CLASS;->segments:$SEGMENT_ARRAY
        if-eqz v0, :source
        array-length v1, v0
        if-eqz v1, :source
        iget-wide v13, v15, $PLAYED_SECTIONS_CLASS;->duration:J
        const-wide/16 v3, 0x0
        cmp-long v3, v13, v3
        if-lez v3, :source
        iget v3, v15, $PLAYED_SECTIONS_CLASS;->width:I
        if-lez v3, :source
        int-to-float v12, v3

        # Band thickness is the track's own line: the progress layer keeps that height in `g`
        # and paints half of it either side of the bounds centre, so half of g overlays it
        # exactly. Half the bounds height is the fallback for a source without the field; a
        # line may be drawn thicker than its 2 dp bounds, hence the 3x ceiling.
        iget-object v7, v15, $PLAYED_SECTIONS_CLASS;->source:Landroid/graphics/drawable/Drawable;
        if-eqz v7, :direct
        invoke-virtual {v7}, Landroid/graphics/drawable/Drawable;->getBounds()Landroid/graphics/Rect;
        move-result-object v3
        invoke-virtual {v3}, Landroid/graphics/Rect;->height()I
        move-result v3
        int-to-float v3, v3
        const/high16 v4, 0x40000000
        div-float v3, v3, v4
        iput v3, v15, $PLAYED_SECTIONS_CLASS;->thick:F

        :try_g
        invoke-virtual {v7}, Ljava/lang/Object;->getClass()Ljava/lang/Class;
        move-result-object v9
        const-string v6, "g"
        invoke-virtual {v9, v6}, Ljava/lang/Class;->getDeclaredField(Ljava/lang/String;)Ljava/lang/reflect/Field;
        move-result-object v9
        const/4 v6, 0x1
        invoke-virtual {v9, v6}, Ljava/lang/reflect/Field;->setAccessible(Z)V
        invoke-virtual {v9, v7}, Ljava/lang/reflect/Field;->getFloat(Ljava/lang/Object;)F
        move-result v9
        const/4 v6, 0x0
        cmpl-float v6, v9, v6
        # cmpl yields the sign of (v9 - v6): branch on v6 <= 0 leaves the fallback for a
        # missing or nonpositive `g`.
        if-lez v6, :nothick
        iget v6, v15, $PLAYED_SECTIONS_CLASS;->thick:F
        const v7, 0x40400000
        mul-float v6, v6, v7
        cmpl-float v6, v9, v6
        # ... and on v6 > 0 the value is ABOVE the 3x ceiling, so the fallback stays too.
        if-gtz v6, :nothick
        iput v9, v15, $PLAYED_SECTIONS_CLASS;->thick:F
        :try_g_end
        goto :nothick

        :g_fail
        goto :nothick

        # Without a source there is no line to copy: the bands are as tall as the bar, so a
        # bar the app has not given a drawable yet still paints something on the first pass.
        :direct
        invoke-virtual {v15}, Landroid/graphics/drawable/Drawable;->getBounds()Landroid/graphics/Rect;
        move-result-object v3
        invoke-virtual {v3}, Landroid/graphics/Rect;->height()I
        move-result v3
        int-to-float v3, v3
        iput v3, v15, $PLAYED_SECTIONS_CLASS;->thick:F

        :nothick
        iget v3, v15, $PLAYED_SECTIONS_CLASS;->center:F
        iget v4, v15, $PLAYED_SECTIONS_CLASS;->thick:F
        const/high16 v5, 0x40000000
        div-float v4, v4, v5
        sub-float v8, v3, v4
        add-float v10, v3, v4

        # The wrapper lives on the thumb bar, the line on its sibling: when the sibling
        # geometry is known (#120), map the bands to the line instead of the host bar.
        iget v3, v15, $PLAYED_SECTIONS_CLASS;->lineW:F
        const/4 v4, 0x0
        cmpl-float v5, v3, v4
        if-lez v5, :nogeo
        move v12, v3
        # Placement comes from the stored centre; the thickness stays whatever `g` (or the
        # bounds fallback) accepted above, not the full view height.
        iget v3, v15, $PLAYED_SECTIONS_CLASS;->lineY:F
        iget v4, v15, $PLAYED_SECTIONS_CLASS;->thick:F
        const/high16 v5, 0x40000000
        div-float v4, v4, v5
        sub-float v8, v3, v4
        add-float v10, v3, v4
        :nogeo

        # draw() only fills effective on the shaped path.
        iget v3, v15, $PLAYED_SECTIONS_CLASS;->alpha:I
        iget v4, v15, $PLAYED_SECTIONS_CLASS;->strength:I
        mul-int/2addr v3, v4
        mul-int/lit16 v3, v3, 0xb2
        div-int/lit16 v3, v3, 0xff
        div-int/lit16 v3, v3, 0xff
        iput v3, v15, $PLAYED_SECTIONS_CLASS;->effective:I

        iget-object v11, v15, $PLAYED_SECTIONS_CLASS;->paint:Landroid/graphics/Paint;
        iget-object v6, v15, $PLAYED_SECTIONS_CLASS;->target:Landroid/graphics/Canvas;
        # A track wrapper still owes the background replay draw() does for it: a flat
        # background reached through the track pass must not lose its own drawable.
        iget-boolean v2, v15, $PLAYED_SECTIONS_CLASS;->track:Z
        if-eqz v2, :nobg
        iget-object v2, v15, $PLAYED_SECTIONS_CLASS;->source:Landroid/graphics/drawable/Drawable;
        if-eqz v2, :nobg
        if-eqz v6, :nobg
        invoke-virtual {v2, v6}, Landroid/graphics/drawable/Drawable;->draw(Landroid/graphics/Canvas;)V

        :nobg
        const/4 v2, 0x0

        :loop
        if-ge v2, v1, :done
        aget-object v5, v0, v2
        # colour() compares the fractions against segment/duration ratios, so they are
        # stored normalised; the pixel edges are derived from them for the draw only.
        iget-wide v3, v5, $SEGMENT_CLASS;->startMs:J
        long-to-float v3, v3
        long-to-float v4, v13
        div-float/2addr v3, v4
        iput v3, v15, $PLAYED_SECTIONS_CLASS;->fraction:F
        iget-wide v3, v5, $SEGMENT_CLASS;->endMs:J
        long-to-float v3, v3
        long-to-float v4, v13
        div-float/2addr v3, v4
        iput v3, v15, $PLAYED_SECTIONS_CLASS;->fractionEnd:F
        sget-boolean v3, $PLAYED_SECTIONS_CLASS;->DEBUG:Z
        if-eqz v3, :nolog_fe
        iget v3, v15, $PLAYED_SECTIONS_CLASS;->fractionEnd:F
        const v4, 0x447a0000
        mul-float v3, v3, v4
        float-to-int v3, v3
        const-string v4, "DBG-fe"
        invoke-static {v4, v3}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        :nolog_fe
        invoke-direct {v15}, $PLAYED_SECTIONS_CLASS;->colour()I
        move-result v4
        # Same colour rule as drawRects, whose branch is identical: a progress wrapper
        # paints every colour (native fallback included) and a track wrapper only the
        # category ones over its replayed background.
        iget-boolean v3, v15, $PLAYED_SECTIONS_CLASS;->track:Z
        if-eqz v3, :paint
        sget v3, $PLAYED_SECTIONS_CLASS;->NATIVE:I
        # v4 != NATIVE: a category colour is exactly what a track wrapper still paints.
        if-ne v4, v3, :paint
        goto :next

        :paint
        iget v3, v15, $PLAYED_SECTIONS_CLASS;->effective:I
        invoke-virtual {v11, v4}, Landroid/graphics/Paint;->setColor(I)V
        invoke-virtual {v11, v3}, Landroid/graphics/Paint;->setAlpha(I)V
        iget v7, v15, $PLAYED_SECTIONS_CLASS;->fraction:F
        mul-float/2addr v7, v12
        iget v9, v15, $PLAYED_SECTIONS_CLASS;->fractionEnd:F
        mul-float/2addr v9, v12
        # The fractions are bar-local: an inset source still starts its line at bounds.left;
        # on the flat sibling path the stored line offset replaces it (#120).
        iget v3, v15, $PLAYED_SECTIONS_CLASS;->lineX:F
        add-float v7, v7, v3
        add-float v9, v9, v3
        invoke-virtual/range {v6 .. v11}, Landroid/graphics/Canvas;->drawRect(FFFFLandroid/graphics/Paint;)V

        :next
        add-int/lit8 v2, v2, 0x1
        goto :loop

        :done
        return-void

        :source
        iget-object v0, v15, $PLAYED_SECTIONS_CLASS;->target:Landroid/graphics/Canvas;
        if-eqz v0, :return
        iget-object v1, v15, $PLAYED_SECTIONS_CLASS;->source:Landroid/graphics/drawable/Drawable;
        if-eqz v1, :return
        invoke-virtual {v1, v0}, Landroid/graphics/drawable/Drawable;->draw(Landroid/graphics/Canvas;)V

        :return
        return-void

        .catch Ljava/lang/Throwable; {:try_g .. :try_g_end} :g_fail
    .end method

    .method public static geometry(Landroid/graphics/drawable/Drawable;Landroid/view/View;Landroid/view/View;)V
        .registers 6

        if-eqz p1, :ret
        if-eqz p2, :ret
        check-cast p0, $PLAYED_SECTIONS_CLASS
        invoke-virtual {p1}, Landroid/view/View;->getLeft()I
        move-result v1
        invoke-virtual {p2}, Landroid/view/View;->getLeft()I
        move-result v2
        sub-int/2addr v1, v2
        int-to-float v1, v1
        iput v1, p0, $PLAYED_SECTIONS_CLASS;->lineX:F
        invoke-virtual {p1}, Landroid/view/View;->getTop()I
        move-result v1
        invoke-virtual {p2}, Landroid/view/View;->getTop()I
        move-result v2
        sub-int/2addr v1, v2
        invoke-virtual {p1}, Landroid/view/View;->getHeight()I
        move-result v2
        div-int/lit8 v2, v2, 0x2
        add-int/2addr v1, v2
        int-to-float v1, v1
        iput v1, p0, $PLAYED_SECTIONS_CLASS;->lineY:F
        invoke-virtual {p1}, Landroid/view/View;->getHeight()I
        move-result v1
        int-to-float v1, v1
        iput v1, p0, $PLAYED_SECTIONS_CLASS;->lineT:F
        invoke-virtual {p1}, Landroid/view/View;->getWidth()I
        move-result v1
        int-to-float v1, v1
        iput v1, p0, $PLAYED_SECTIONS_CLASS;->lineW:F

        :ret
        return-void
    .end method

    .method private colour()I
        .registers 18

        # p0 is v17, which a 4-bit field cannot address, so it is parked in v15 first; the
        # wide reads below clobber v11-v14 and the result accumulator lives in v16. The
        # extra register keeps v16 free: at 17 registers it WAS p0 and the accumulator
        # retyped it, leaving no receiver to write the found fraction back to (#89, #124).
        move-object/from16 v15, p0
        iget-object v0, v15, $PLAYED_SECTIONS_CLASS;->segments:$SEGMENT_ARRAY
        if-eqz v0, :native
        array-length v1, v0
        if-eqz v1, :native
        iget-wide v2, v15, $PLAYED_SECTIONS_CLASS;->duration:J
        const-wide/16 v4, 0x0
        cmp-long v6, v2, v4
        if-lez v6, :native
        iget v7, v15, $PLAYED_SECTIONS_CLASS;->fraction:F
        iget v8, v15, $PLAYED_SECTIONS_CLASS;->fractionEnd:F
        const/4 v6, -0x1
        const/4 v9, 0x0
        const/16 v16, 0x0
        sget-boolean v12, $PLAYED_SECTIONS_CLASS;->DEBUG:Z
        if-eqz v12, :nolog_pre
        aget-object v10, v0, v9
        iget-wide v11, v10, $SEGMENT_CLASS;->startMs:J
        long-to-int v11, v11
        const-string v13, "DBG-s0"
        invoke-static {v13, v11}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        iget-wide v11, v10, $SEGMENT_CLASS;->endMs:J
        long-to-int v11, v11
        const-string v13, "DBG-e0"
        invoke-static {v13, v11}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        const-string v13, "DBG-fr"
        const v14, 0x447a0000
        mul-float v14, v7, v14
        float-to-int v14, v14
        invoke-static {v13, v14}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V

        :nolog_pre
        :loop
        if-ge v9, v1, :scanned
        aget-object v10, v0, v9
        iget-wide v11, v10, $SEGMENT_CLASS;->startMs:J
        long-to-float v11, v11
        long-to-float v14, v2
        div-float v11, v11, v14
        iget-wide v13, v10, $SEGMENT_CLASS;->endMs:J
        long-to-float v13, v13
        long-to-float v14, v2
        div-float v13, v13, v14
        # lo = max(segment start, band start)
        cmpl-float v14, v11, v7
        if-gtz v14, :lo_band
        move v14, v7
        goto :lo

        :lo_band
        move v14, v11

        :lo
        # hi = min(segment end, band end)
        cmpl-float v5, v13, v8
        if-gtz v5, :hi_seg
        move v5, v13
        goto :hi

        :hi_seg
        move v5, v8

        :hi
        # The band takes the colour of the segment it overlaps MOST. The app absorbs a band
        # narrower than its minimum width into the next one, so a band's start is no longer a
        # segment boundary and a nearest-start match flips the colour by one on a narrow
        # (portrait) bar (#89). Overlap is width-stable: the same visible span keeps its colour.
        sub-float v5, v5, v14
        sget-boolean v12, $PLAYED_SECTIONS_CLASS;->DEBUG:Z
        if-eqz v12, :nolog_ov
        const-string v13, "DBG-ov"
        const v12, 0x447a0000
        mul-float v12, v5, v12
        float-to-int v12, v12
        invoke-static {v13, v12}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        :nolog_ov
        cmpl-float v14, v5, v16
        if-lez v14, :next
        move/from16 v16, v5
        move v6, v9

        :next
        add-int/lit8 v9, v9, 0x1
        goto :loop

        :scanned
        # v6 is the best index or -1 when no band overlapped a section at all.
        sget-boolean v12, $PLAYED_SECTIONS_CLASS;->DEBUG:Z
        if-eqz v12, :nolog_pick
        const-string v13, "DBG-pick"
        move v14, v6
        invoke-static {v13, v14}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        :nolog_pick
        if-ltz v6, :native
        aget-object v0, v0, v6
        iget v0, v0, $SEGMENT_CLASS;->category:I
        sget-boolean v12, $PLAYED_SECTIONS_CLASS;->DEBUG:Z
        if-eqz v12, :nolog_cat
        const-string v13, "DBG-cat"
        invoke-static {v13, v0}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        :nolog_cat
        if-ltz v0, :native
        invoke-static {v0}, $BEHAVIOR_STORE_CLASS;->getBehavior(I)I
        move-result v1
        sget-boolean v12, $PLAYED_SECTIONS_CLASS;->DEBUG:Z
        if-eqz v12, :nolog_beh
        const-string v13, "DBG-beh"
        invoke-static {v13, v1}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        :nolog_beh
        const/4 v2, 0x2
        if-eq v1, v2, :native
        invoke-static {v0}, $CATEGORY_CLASS;->color(I)I
        move-result v0
        sget-boolean v1, $PLAYED_SECTIONS_CLASS;->DEBUG:Z
        if-eqz v1, :nolog_ok
        const-string v1, "DBG-ok"
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        :nolog_ok
        return v0

        :native
        sget-boolean v1, $PLAYED_SECTIONS_CLASS;->DEBUG:Z
        if-eqz v1, :nolog_native
        const-string v0, "DBG-native"
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        :nolog_native
        sget v0, $PLAYED_SECTIONS_CLASS;->NATIVE:I
        return v0
    .end method
""".trimIndent()


private fun seekbarSectionsSmali(): String = """
    .class public final $SEEK_SECTIONS_CLASS
    .super Ljava/lang/Object;

    .field private static volatile CURRENT:Ljava/lang/ref/WeakReference;
    .field private static volatile WATCHED:Ljava/lang/ref/WeakReference;
    .field private static volatile LISTENER:Landroid/view/View${'$'}OnLayoutChangeListener;
    # One live wrapper per bar (#issue121): the app replaces its bar's drawable on every
    # tick, so the bar's own drawable can no longer be our wrapper; the cache is what lets
    # a refresh re-attach the same instance instead of constructing one per tick.
    .field private static final CACHE:Ljava/util/WeakHashMap;

    .method static constructor <clinit>()V
        .registers 2

        new-instance v0, Ljava/util/WeakHashMap;
        invoke-direct {v0}, Ljava/util/WeakHashMap;-><init>()V
        sput-object v0, $SEEK_SECTIONS_CLASS;->CACHE:Ljava/util/WeakHashMap;
        return-void
    .end method

    .method public static invalidate()V
        .registers 2

        sget-object v0, $SEEK_SECTIONS_CLASS;->CURRENT:Ljava/lang/ref/WeakReference;
        if-eqz v0, :return
        invoke-virtual {v0}, Ljava/lang/ref/Reference;->get()Ljava/lang/Object;
        move-result-object v0
        check-cast v0, Landroid/graphics/drawable/Drawable;
        if-eqz v0, :return
        invoke-virtual {v0}, Landroid/graphics/drawable/Drawable;->invalidateSelf()V

        :return
        return-void
    .end method

    # Idempotent re-attach of the band layer after an app STOP -> RESTART: the bar drawable
    # and the state both died with the old surface, so the colouring is re-derived from the
    # remembered sections instead of waiting for a section event that may never come (#89).
    .method public static resume(Landroid/view/View;)V
        .registers 3
        .param p0, "view"

        if-nez p0, :have
        sget-object v0, $SEEK_SECTIONS_CLASS;->WATCHED:Ljava/lang/ref/WeakReference;
        if-eqz v0, :return
        invoke-virtual {v0}, Ljava/lang/ref/Reference;->get()Ljava/lang/Object;
        move-result-object p0
        check-cast p0, Landroid/view/View;
        if-eqz p0, :return

        :have
        invoke-static {p0}, $SEEK_SECTIONS_CLASS;->rebind(Landroid/view/View;)V

        :return
        return-void
    .end method

    .method public static rebind(Landroid/view/View;)V
        .registers 4
        .param p0, "view"

        if-eqz p0, :return
        instance-of v0, p0, Landroid/widget/ProgressBar;
        if-nez v0, :bar
        # A re-layout of a container: stay on the bar that already carries the wrapper
        # before falling back to the first ProgressBar in the subtree.
        invoke-static {p0}, $SEEK_SECTIONS_CLASS;->wrapped(Landroid/view/View;)Landroid/widget/ProgressBar;
        move-result-object v1
        # if-nez: a live wrapped bar (nonzero) is kept; null falls through to findBar.
        if-nez v1, :have_bar
        # Attach events carry the player surface, not the bar: walk down to the bar.
        const/16 v0, 0x8
        invoke-static {p0, v0}, $SKIP_ENGINE_CLASS;->findBar(Landroid/view/View;I)Landroid/widget/ProgressBar;
        move-result-object v1
        if-eqz v1, :return

        :have_bar
        move-object p0, v1

        :bar
        invoke-virtual {p0}, Landroid/view/View;->isAttachedToWindow()Z
        move-result v0
        # Only an attached bar can take the layer: a detached one would install the overlay
        # on a drawable nobody is drawing (#89).
        if-eqz v0, :return
        # The register is View-typed on the direct path; cast before the ProgressBar invoke.
        check-cast p0, Landroid/widget/ProgressBar;
        invoke-virtual {p0}, Landroid/widget/ProgressBar;->getProgressDrawable()Landroid/graphics/drawable/Drawable;
        move-result-object v1
        invoke-static {p0, v1}, $SEEK_SECTIONS_CLASS;->apply(Landroid/view/View;Landroid/graphics/drawable/Drawable;)V

        :return
        return-void
    .end method

    .method public static watch(Landroid/view/View;)V
        .registers 4
        .param p0, "view"

        # One listener per bar: a configuration change re-lays the bar out and this is what
        # re-runs the recolor, instead of waiting for a position/tick event (#89). Only the
        # very same bar returns early: a different bar, a never-watched one and a cleared
        # reference (get() yields null) all fall through to the fresh registration below.
        sget-object v0, $SEEK_SECTIONS_CLASS;->WATCHED:Ljava/lang/ref/WeakReference;
        if-eqz v0, :fresh
        invoke-virtual {v0}, Ljava/lang/ref/Reference;->get()Ljava/lang/Object;
        move-result-object v0
        if-ne v0, p0, :fresh
        return-void

        :fresh
        # A new bar (fresh player instance or re-attached view) replaces the watched one.
        # Drop the listener from the previous live bar first, or it keeps invalidation tied to
        # a bar whose overlay is no longer CURRENT (#89).
        sget-object v1, $SEEK_SECTIONS_CLASS;->WATCHED:Ljava/lang/ref/WeakReference;
        if-eqz v1, :detached
        invoke-virtual {v1}, Ljava/lang/ref/Reference;->get()Ljava/lang/Object;
        move-result-object v1
        if-eqz v1, :detached
        sget-object v2, $SEEK_SECTIONS_CLASS;->LISTENER:Landroid/view/View${'$'}OnLayoutChangeListener;
        if-eqz v2, :detached
        check-cast v1, Landroid/view/View;
        invoke-virtual {v1, v2}, Landroid/view/View;->removeOnLayoutChangeListener(Landroid/view/View${'$'}OnLayoutChangeListener;)V

        :detached
        new-instance v0, Ljava/lang/ref/WeakReference;
        invoke-direct {v0, p0}, Ljava/lang/ref/WeakReference;-><init>(Ljava/lang/Object;)V
        sput-object v0, $SEEK_SECTIONS_CLASS;->WATCHED:Ljava/lang/ref/WeakReference;
        sget-object v0, $SEEK_SECTIONS_CLASS;->LISTENER:Landroid/view/View${'$'}OnLayoutChangeListener;
        if-nez v0, :have
        new-instance v0, $SEEK_RELAYOUT_CLASS;
        invoke-direct {v0}, $SEEK_RELAYOUT_CLASS;-><init>()V
        sput-object v0, $SEEK_SECTIONS_CLASS;->LISTENER:Landroid/view/View${'$'}OnLayoutChangeListener;

        :have
        invoke-virtual {p0, v0}, Landroid/view/View;->addOnLayoutChangeListener(Landroid/view/View${'$'}OnLayoutChangeListener;)V
        return-void
    .end method

    .method public static relayout(Landroid/view/View;IIIIIIII)V
        .registers 10
        .param p0, "view"

        # A re-laid bar may be a brand-new drawable: re-attach the layer, not just repaint
        # the one that happened to be current before the layout pass (#89).
        invoke-static {p0}, $SEEK_SECTIONS_CLASS;->resume(Landroid/view/View;)V
        return-void
    .end method

    # A bar the app has not filled yet carries no progress drawable, but the line the user
    # sees lives on the track bar sharing its parent. Resolve that one instead of giving up
    # on the install. Non-static callers pass the bar (or the seek container); the first
    # sibling ProgressBar that carries a drawable of its own wins (#118 review).
    .method public static siblingBar(Landroid/view/View;)Landroid/widget/ProgressBar;
        .registers 7

        if-eqz p0, :null
        instance-of v0, p0, Landroid/widget/ProgressBar;
        # v0 != 0: p0 already is the bar, only its parent has to be walked.
        if-nez v0, :have
        const/4 v0, 0x4
        invoke-static {p0, v0}, $SKIP_ENGINE_CLASS;->findBar(Landroid/view/View;I)Landroid/widget/ProgressBar;
        move-result-object p0
        if-eqz p0, :null

        :have
        invoke-virtual {p0}, Landroid/view/View;->getParent()Landroid/view/ViewParent;
        move-result-object v1
        instance-of v0, v1, Landroid/view/ViewGroup;
        if-eqz v0, :null
        check-cast v1, Landroid/view/ViewGroup;
        const/4 v2, 0x0

        :loop
        invoke-virtual {v1}, Landroid/view/ViewGroup;->getChildCount()I
        move-result v3
        if-ge v2, v3, :null
        invoke-virtual {v1, v2}, Landroid/view/ViewGroup;->getChildAt(I)Landroid/view/View;
        move-result-object v4
        if-eqz v4, :next
        # The bar itself is never its own sibling: skip only the bar, not the others.
        if-eq v4, p0, :next
        instance-of v0, v4, Landroid/widget/ProgressBar;
        if-eqz v0, :next
        check-cast v4, Landroid/widget/ProgressBar;
        # The sibling is the line bar even when its drawable cannot be read (Samsung hides it
        # from getProgressDrawable): the flat draw maps the bands to this view's own rect.
        return-object v4

        :next
        add-int/lit8 v2, v2, 0x1
        goto :loop

        :null
        const/4 v0, 0x0
        return-object v0
    .end method

    # The bar whose own progress drawable IS the handed layer. The composite shell hands
    # apply the container (its child bar owns the drawing); the page shell hands the bar
    # itself. Identity, not class: several ProgressBar siblings exist and only one owns it.
    .method private static barOwning(Landroid/view/View;Landroid/graphics/drawable/Drawable;)Landroid/widget/ProgressBar;
        .registers 6

        if-eqz p0, :null
        instance-of v0, p0, Landroid/widget/ProgressBar;
        # if-eqz: a zero (not a bar) descends; a bar falls through to the identity test.
        if-eqz v0, :deep
        check-cast p0, Landroid/widget/ProgressBar;
        invoke-virtual {p0}, Landroid/widget/ProgressBar;->getProgressDrawable()Landroid/graphics/drawable/Drawable;
        move-result-object v1
        # if-ne: a different drawable keeps descending; only the owner is returned.
        if-ne v1, p1, :deep
        return-object p0

        :deep
        instance-of v0, p0, Landroid/view/ViewGroup;
        if-eqz v0, :null
        check-cast p0, Landroid/view/ViewGroup;
        const/4 v0, 0x0

        :loop
        invoke-virtual {p0}, Landroid/view/ViewGroup;->getChildCount()I
        move-result v1
        if-ge v0, v1, :null
        invoke-virtual {p0, v0}, Landroid/view/ViewGroup;->getChildAt(I)Landroid/view/View;
        move-result-object v1
        invoke-static {v1, p1}, $SEEK_SECTIONS_CLASS;->barOwning(Landroid/view/View;Landroid/graphics/drawable/Drawable;)Landroid/widget/ProgressBar;
        move-result-object v2
        if-eqz v2, :next
        return-object v2

        :next
        add-int/lit8 v0, v0, 0x1
        goto :loop

        :null
        const/4 v0, 0x0
        return-object v0
    .end method

    # The bar in this subtree that already carries our wrapper. A re-layout pass runs
    # after our own install; resolving by wrapper keeps that pass on the same bar instead
    # of drifting to the first ProgressBar child (the thumb) and stacking a second wrapper.
    .method private static wrapped(Landroid/view/View;)Landroid/widget/ProgressBar;
        .registers 6

        if-eqz p0, :null
        instance-of v0, p0, Landroid/widget/ProgressBar;
        if-eqz v0, :deep
        check-cast p0, Landroid/widget/ProgressBar;
        invoke-virtual {p0}, Landroid/widget/ProgressBar;->getProgressDrawable()Landroid/graphics/drawable/Drawable;
        move-result-object v1
        instance-of v0, v1, $PLAYED_SECTIONS_CLASS;
        # if-eqz: a zero (not our wrapper, or no drawable) descends.
        if-eqz v0, :deep
        return-object p0

        :deep
        instance-of v0, p0, Landroid/view/ViewGroup;
        if-eqz v0, :null
        check-cast p0, Landroid/view/ViewGroup;
        const/4 v0, 0x0

        :loop
        invoke-virtual {p0}, Landroid/view/ViewGroup;->getChildCount()I
        move-result v1
        if-ge v0, v1, :null
        invoke-virtual {p0, v0}, Landroid/view/ViewGroup;->getChildAt(I)Landroid/view/View;
        move-result-object v1
        invoke-static {v1}, $SEEK_SECTIONS_CLASS;->wrapped(Landroid/view/View;)Landroid/widget/ProgressBar;
        move-result-object v2
        if-eqz v2, :next
        return-object v2

        :next
        add-int/lit8 v0, v0, 0x1
        goto :loop

        :null
        const/4 v0, 0x0
        return-object v0
    .end method

    # Installs the band wrapper on the bar, or refreshes the wrapper already installed
    # there. The app re-sets its own drawable on this bar on every tick (seek/a.t builds a
    # fresh is7/c; b.a builds a fresh yr7/c via CompositeSeekBarView.setProgressDrawable),
    # so constructing on every apply churned a ctor + an install (and its relayout) per
    # tick: the flicker. From the second cycle on a cached wrapper survives per bar and only
    # its source is swapped: no constructor, no null-clear, and a single re-install of the
    # same instance instead of an install of a brand-new one.
    .method private static attach(Landroid/widget/ProgressBar;Landroid/graphics/drawable/Drawable;)V
        .registers 6

        invoke-virtual {p0}, Landroid/widget/ProgressBar;->getProgressDrawable()Landroid/graphics/drawable/Drawable;
        move-result-object v0
        # v0 == our wrapper: the app did not touch this bar this cycle. if-eqz: a null
        # drawable (nonzero check fails) goes to the lookup; if-nez: a non-null, non-wrapper
        # drawable (zero match) also goes there.
        if-eqz v0, :lookup
        instance-of v1, v0, $PLAYED_SECTIONS_CLASS;
        if-nez v1, :have

        :lookup
        # The app replaced the bar's drawable: take the surviving wrapper for this bar
        # back out of the cache instead of constructing a new one.
        sget-object v1, $SEEK_SECTIONS_CLASS;->CACHE:Ljava/util/WeakHashMap;
        monitor-enter v1
        invoke-virtual {v1, p0}, Ljava/util/WeakHashMap;->get(Ljava/lang/Object;)Ljava/lang/Object;
        move-result-object v2
        check-cast v2, $PLAYED_SECTIONS_CLASS;
        monitor-exit v1
        if-eqz v2, :fresh
        # A recycled bar keeps its wrapper; draw() re-reads the live state's segments on
        # every paint, so the wrapper cannot pin the previous video's bands.
        invoke-virtual {v2, p1}, $PLAYED_SECTIONS_CLASS;->setSource(Landroid/graphics/drawable/Drawable;)V
        invoke-static {v2, p0, p0}, $PLAYED_SECTIONS_CLASS;->geometry(Landroid/graphics/drawable/Drawable;Landroid/view/View;Landroid/view/View;)V
        invoke-virtual {p0, v2}, Landroid/widget/ProgressBar;->setProgressDrawable(Landroid/graphics/drawable/Drawable;)V
        move-object v0, v2
        goto :have

        :fresh
        # First attach for this bar (or a bar whose wrapper died): the only place a
        # constructor may run.
        if-eqz p1, :ret
        instance-of v1, p1, $PLAYED_SECTIONS_CLASS;
        if-nez v1, :ret
        new-instance v2, $PLAYED_SECTIONS_CLASS;
        const/16 v0, 0xff
        const/16 v1, 0xff
        const/4 v3, 0x1
        invoke-direct {v2, p1, v0, v1, v3}, $PLAYED_SECTIONS_CLASS;-><init>(Landroid/graphics/drawable/Drawable;IIZ)V
        invoke-static {v2, p0, p0}, $PLAYED_SECTIONS_CLASS;->geometry(Landroid/graphics/drawable/Drawable;Landroid/view/View;Landroid/view/View;)V
        invoke-virtual {p0, v2}, Landroid/widget/ProgressBar;->setProgressDrawable(Landroid/graphics/drawable/Drawable;)V
        sget-object v1, $SEEK_SECTIONS_CLASS;->CACHE:Ljava/util/WeakHashMap;
        monitor-enter v1
        invoke-virtual {v1, p0, v2}, Ljava/util/WeakHashMap;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
        monitor-exit v1
        move-object v0, v2

        :have
        new-instance v1, Ljava/lang/ref/WeakReference;
        invoke-direct {v1, v0}, Ljava/lang/ref/WeakReference;-><init>(Ljava/lang/Object;)V
        sput-object v1, $SEEK_SECTIONS_CLASS;->CURRENT:Ljava/lang/ref/WeakReference;
        invoke-virtual {v0}, Landroid/graphics/drawable/Drawable;->invalidateSelf()V

        :ret
        return-void
    .end method

    .method public static apply(Landroid/view/View;Landroid/graphics/drawable/Drawable;)V
        .registers 14

        .param p0, "view"
        .param p1, "drawable"

        # Containment (#116): the wrap/install work runs inside the app's layout callback, so
        # any extension fault must be logged and swallowed instead of unwinding into the app.
        # Throwable, because the failure mode seen on device is a VerifyError (an Error).
        :try_apply
        invoke-static {p0}, $SKIP_ENGINE_CLASS;->rememberBar(Landroid/view/View;)V
        # v10: flat install in progress (see the :flat block).
        const/4 v10, 0x0

        # Layer work after a resume starts with no engine state (onRelease dropped it); the
        # remembered video is enough to rebuild the sections the layer draws from (#89).
        invoke-static {}, $SKIP_ENGINE_CLASS;->revive()V

        if-nez p1, :have
        goto :flat

        :have
        invoke-static {p0}, $SEEK_SECTIONS_CLASS;->watch(Landroid/view/View;)V
        # The layer walk below is class-agnostic, but it still needs a layer container. The
        # app's obfuscated families (yr7/c, is7/c) are not built on every ART level, and on
        # Android 17 the page bar's progress drawable is not even a container: `seek_bar_thumb`
        # declares android:progressDrawable="@android:color/transparent" (one_video_seek_view_new
        # layout), which resolves to a plain framework ColorDrawable, and the app never swaps a
        # layer in — `seek/a.t()` builds is7/c only while its e flag is 0 (`if-nez v0, :cond_116`
        # skips the whole build), while the only setProgressDrawable it performs is restoring
        # that same flat `g` on an empty list; `seek/c.<init>` always constructs it with e=1.
        # So a flat drawable is the terminal state: wrap it directly in our own band layer,
        # install it on the bar, and skip the layer walk (#118).
        #
        # Redesign shell (#120): the bar apply is handed is the transparent seek_bar_thumb and
        # the visible track is the sibling seek_bar_progress bar's own is7/e line (a plain
        # Drawable, neither ColorDrawable nor LayerDrawable). is7/e is not a layer container,
        # so it cannot be recoloured layer-wise: wrap THAT bar's line, replay it and paint the
        # category rects on its own geometry, and drop the thumb's own overlay drawable so the
        # app's pucks stop floating above the real line.
        # A LayerDrawable with no sibling line bar is the classic contract: keep the layer walk.
        # On the redesign shell the delivered drawable is the thumb's transparent ColorDrawable
        # and the line is the sibling progress bar; the bands are mapped onto that bar's rect
        # (#120) so its own drawable is not needed at all.
        instance-of v0, p1, Landroid/graphics/drawable/LayerDrawable;
        # if-eqz: a zero (non-layer) takes the flat path, a layer falls through here.
        if-eqz v0, :flat
        # A layer source is a real drawing with real layers, so the flat thumb handling
        # below must not own it: find the bar that actually owns it (the composite shell
        # hands us the container) and attach/refresh the wrapper there (#issue121). The
        # app re-installs its own fresh layer drawable on that bar every tick, which the
        # attach helper absorbs by refreshing the cached wrapper (no constructor).
        invoke-static {p0, p1}, $SEEK_SECTIONS_CLASS;->barOwning(Landroid/view/View;Landroid/graphics/drawable/Drawable;)Landroid/widget/ProgressBar;
        move-result-object v8
        # if-nez: a resolved owner (nonzero) attaches; null falls through to the sibling.
        if-nez v8, :own
        # The page shell hands us the thumb bar: the line lives on its sibling. No sibling
        # at all means an older shell whose own bar is the line — keep the layer walk.
        invoke-static {p0}, $SEEK_SECTIONS_CLASS;->siblingBar(Landroid/view/View;)Landroid/widget/ProgressBar;
        move-result-object v8
        if-eqz v8, :probe_family

        :own
        invoke-static {v8, p1}, $SEEK_SECTIONS_CLASS;->attach(Landroid/widget/ProgressBar;Landroid/graphics/drawable/Drawable;)V
        return-void
        const/4 v10, 0x0
        # A layer source is a real drawing and must be replayed; the thumb's transparent
        # ColorDrawable is not.
        const/4 v11, 0x0
        instance-of v0, p1, Landroid/graphics/drawable/ColorDrawable;
        if-eqz v0, :probe_track
        const/4 v11, 0x1
        :probe_track
        # The thumb bar keeps no bands of its own now.
        instance-of v0, v12, Landroid/widget/ProgressBar;
        if-eqz v0, :probe_done
        check-cast v12, Landroid/widget/ProgressBar;
        const/4 v0, 0x0
        invoke-virtual {v12, v0}, Landroid/widget/ProgressBar;->setProgressDrawable(Landroid/graphics/drawable/Drawable;)V
        :probe_done
        goto :flat_src

        :probe_family
        goto :family

        :flat
        # v10 marks the synthetic single-layer install: there is no separate background
        # layer for the track pass to wrap, and wrapping the same source twice would paint
        # every band twice.
        const/4 v10, 0x1
        # v11: the source is the visible line itself, so the wrapper replays it (track=true)
        # and the track stays visible outside the bands. In the redesign shell apply is handed
        # the transparent thumb bar (ColorDrawable, one_video_seek_view_new); the line is the
        # sibling seek_bar_progress bar's own drawable. Wrap that bar, not the thumb, or the
        # bands sit off-centre in the 24 dp thumb bar as separate slabs (#120).
        const/4 v11, 0x0
        const/4 v8, 0x4
        invoke-static {p0, v8}, $SKIP_ENGINE_CLASS;->findBar(Landroid/view/View;I)Landroid/widget/ProgressBar;
        move-result-object v8
        # A bar whose own drawable is our wrapper, or a real non-ColorDrawable drawable, is
        # itself the line: keep it. A plain ColorDrawable (the thumb's transparent bar) or a
        # null (a bar the app has not filled yet) routes to the sibling line bar below.
        if-eqz v8, :flat_sibling
        invoke-static {v8}, $SKIP_ENGINE_CLASS;->track(Landroid/widget/ProgressBar;)Landroid/graphics/drawable/Drawable;
        move-result-object v3
        if-eqz v3, :flat_sibling
        instance-of v0, v3, Landroid/graphics/drawable/ColorDrawable;
        if-nez v0, :flat_sibling
        move-object p1, v3
        const/4 v11, 0x1
        goto :flat_src

        :flat_sibling
        invoke-static {p0}, $SEEK_SECTIONS_CLASS;->siblingBar(Landroid/view/View;)Landroid/widget/ProgressBar;
        move-result-object v3
        if-eqz v3, :sib_null
        invoke-virtual {v3}, Ljava/lang/Object;->getClass()Ljava/lang/Class;
        move-result-object v0
        invoke-virtual {v0}, Ljava/lang/Class;->getName()Ljava/lang/String;
        move-result-object v0
        const-string v1, "sib: "
        invoke-virtual {v1, v0}, Ljava/lang/String;->concat(Ljava/lang/String;)Ljava/lang/String;
        move-result-object v0
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        goto :sib_have
        :sib_null
        const-string v0, "sib: null"
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        :sib_have
        if-eqz v3, :flat_src
        invoke-static {v3}, $SKIP_ENGINE_CLASS;->track(Landroid/widget/ProgressBar;)Landroid/graphics/drawable/Drawable;
        move-result-object v0
        if-eqz v0, :flat_src
        move-object p1, v0
        const/4 v11, 0x1
        move-object v8, v3

        # The reuse check runs only now, after the sibling reassignment: the sibling's
        # drawable may itself already be our wrapper from an earlier bind, and wrapping a
        # wrapper adds a layer per rebind (#118 review).
        :flat_src
        if-eqz p1, :flat_new
        instance-of v0, p1, $PLAYED_SECTIONS_CLASS
        if-eqz v0, :flat_new
        # A wrapper we installed already comes back as the bar's own drawable: refresh its line
        # geometry, repaint it and re-point CURRENT at it.
        invoke-static {p1, v8, v8}, $PLAYED_SECTIONS_CLASS;->geometry(Landroid/graphics/drawable/Drawable;Landroid/view/View;Landroid/view/View;)V
        new-instance v0, Ljava/lang/ref/WeakReference;
        invoke-direct {v0, p1}, Ljava/lang/ref/WeakReference;-><init>(Ljava/lang/Object;)V
        sput-object v0, $SEEK_SECTIONS_CLASS;->CURRENT:Ljava/lang/ref/WeakReference;
        invoke-virtual {p1}, Landroid/graphics/drawable/Drawable;->invalidateSelf()V
        return-void

        :flat_new
        new-instance v9, $PLAYED_SECTIONS_CLASS;
        const/16 v5, 0xff
        const/16 v6, 0xff
        move v4, v11
        invoke-direct {v9, p1, v5, v6, v4}, $PLAYED_SECTIONS_CLASS;-><init>(Landroid/graphics/drawable/Drawable;IIZ)V
        invoke-static {v9, v8, v8}, $PLAYED_SECTIONS_CLASS;->geometry(Landroid/graphics/drawable/Drawable;Landroid/view/View;Landroid/view/View;)V
        if-eqz v8, :flat_log
        invoke-virtual {v8, v9}, Landroid/widget/ProgressBar;->setProgressDrawable(Landroid/graphics/drawable/Drawable;)V
        new-instance v5, Ljava/lang/ref/WeakReference;
        invoke-direct {v5, v9}, Ljava/lang/ref/WeakReference;-><init>(Ljava/lang/Object;)V
        sput-object v5, $SEEK_SECTIONS_CLASS;->CURRENT:Ljava/lang/ref/WeakReference;

        :flat_log
        if-eqz p1, :flat_log_null

        :flat_log_src
        invoke-virtual {p1}, Ljava/lang/Object;->getClass()Ljava/lang/Class;
        move-result-object v0
        invoke-virtual {v0}, Ljava/lang/Class;->getName()Ljava/lang/String;
        move-result-object v0
        const-string v1, "flat: "
        invoke-virtual {v1, v0}, Ljava/lang/String;->concat(Ljava/lang/String;)Ljava/lang/String;
        move-result-object v0
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        return-void

        :flat_log_null
        const-string v0, "flat: null"
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        return-void

        :attach
        invoke-virtual {p1}, Ljava/lang/Object;->getClass()Ljava/lang/Class;
        move-result-object v0
        invoke-virtual {v0}, Ljava/lang/Class;->getName()Ljava/lang/String;
        move-result-object v0
        const-string v1, "flat: "
        invoke-virtual {v1, v0}, Ljava/lang/String;->concat(Ljava/lang/String;)Ljava/lang/String;
        move-result-object v0
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        move-object p1, v2

        :family
        const-string v0, "apply: "
        invoke-virtual {p1}, Ljava/lang/Object;->getClass()Ljava/lang/Class;
        move-result-object v1
        invoke-virtual {v1}, Ljava/lang/Class;->getName()Ljava/lang/String;
        move-result-object v1
        invoke-virtual {v0, v1}, Ljava/lang/String;->concat(Ljava/lang/String;)Ljava/lang/String;
        move-result-object v0
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        move-object v2, p1
        check-cast v2, Landroid/graphics/drawable/LayerDrawable;
        invoke-virtual {v2}, Landroid/graphics/drawable/LayerDrawable;->getNumberOfLayers()I
        move-result v3
        const-string v1, "n"
        invoke-static {v1, v3}, $SKIP_ENGINE_CLASS;->logInt(Ljava/lang/String;I)V
        if-lez v3, :return

        const/4 v0, -0x1
        const/4 v4, 0x0

        :walk
        if-ge v4, v3, :walked
        invoke-virtual {v2, v4}, Landroid/graphics/drawable/LayerDrawable;->getId(I)I
        move-result v5
        const v6, 0x102000d
        if-ne v5, v6, :next
        move v0, v4

        :next
        add-int/lit8 v4, v4, 0x1
        goto :walk

        :walked
        new-instance v5, Ljava/lang/StringBuilder;
        const-string v6, "idx="
        invoke-direct {v5, v6}, Ljava/lang/StringBuilder;-><init>(Ljava/lang/String;)V
        invoke-virtual {v5, v0}, Ljava/lang/StringBuilder;->append(I)Ljava/lang/StringBuilder;
        invoke-virtual {v5}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;
        move-result-object v5
        invoke-static {v5}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        if-gez v0, :indexed
        const/4 v0, 0x2
        if-ge v0, v3, :fallback

        :indexed
        invoke-virtual {v2, v0}, Landroid/graphics/drawable/LayerDrawable;->getDrawable(I)Landroid/graphics/drawable/Drawable;
        move-result-object v5
        instance-of v6, v5, Landroid/graphics/drawable/ClipDrawable;
        if-eqz v6, :fallback
        const-string v6, "clip"
        invoke-static {v6}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        move-object v7, v5
        check-cast v7, Landroid/graphics/drawable/ClipDrawable;
        invoke-virtual {v7}, Landroid/graphics/drawable/ClipDrawable;->getDrawable()Landroid/graphics/drawable/Drawable;
        move-result-object v8
        if-eqz v8, :fallback
        goto :wrap

        :fallback
        const/4 v7, 0x0
        const/4 v1, 0x0
        invoke-virtual {v2, v1}, Landroid/graphics/drawable/LayerDrawable;->getDrawable(I)Landroid/graphics/drawable/Drawable;
        move-result-object v8
        # v8 != 0: there is still an inner drawable to wrap, so the no-clip path stays
        # reachable. Only a genuinely null layer is the dead end (#118 review).
        if-nez v8, :wrap
        const-string v1, "nul"
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        return-void

        :wrap
        instance-of v5, v8, $PLAYED_SECTIONS_CLASS;
        if-nez v5, :reuse
        goto :create

        :create
        new-instance v9, $PLAYED_SECTIONS_CLASS;
        const/16 v5, 0xff
        const/16 v6, 0xff
        const/4 v4, 0x0
        invoke-direct {v9, v8, v5, v6, v4}, $PLAYED_SECTIONS_CLASS;-><init>(Landroid/graphics/drawable/Drawable;IIZ)V
        if-eqz v7, :add
        invoke-virtual {v7, v9}, Landroid/graphics/drawable/ClipDrawable;->setDrawable(Landroid/graphics/drawable/Drawable;)V
        invoke-virtual {v2}, Landroid/graphics/drawable/LayerDrawable;->getBounds()Landroid/graphics/Rect;
        move-result-object v5
        invoke-virtual {v5}, Landroid/graphics/Rect;->isEmpty()Z
        move-result v6
        if-nez v6, :installed
        invoke-virtual {v9, v5}, Landroid/graphics/drawable/Drawable;->setBounds(Landroid/graphics/Rect;)V
        goto :installed

        :add
        invoke-virtual {v2}, Landroid/graphics/drawable/LayerDrawable;->getNumberOfLayers()I
        move-result v5
        add-int/lit8 v5, v5, -0x1
        if-ltz v5, :add_new
        invoke-virtual {v2, v5}, Landroid/graphics/drawable/LayerDrawable;->getDrawable(I)Landroid/graphics/drawable/Drawable;
        move-result-object v6
        instance-of v7, v6, $PLAYED_SECTIONS_CLASS;
        if-eqz v7, :add_new
        move-object v9, v6
        goto :installed

        :add_new
        # LayerDrawable.addLayer(Drawable) is hidden framework API: NoSuchMethodError on some
        # OEM frameworks (Samsung SM-G998W gate, 2026-12-06). Rebuild the container through the
        # public LayerDrawable(Drawable[]) constructor, copy the layer ids, and re-install it on
        # the bar — the ProgressBar holds the old object, so identity matters here.
        invoke-virtual {v2}, Landroid/graphics/drawable/LayerDrawable;->getNumberOfLayers()I
        move-result v4
        add-int/lit8 v5, v4, 0x1
        new-array v5, v5, [Landroid/graphics/drawable/Drawable;
        const/4 v6, 0x0
        :rebuild_loop
        if-ge v6, v4, :rebuild_end
        invoke-virtual {v2, v6}, Landroid/graphics/drawable/LayerDrawable;->getDrawable(I)Landroid/graphics/drawable/Drawable;
        move-result-object v7
        aput-object v7, v5, v6
        add-int/lit8 v6, v6, 0x1
        goto :rebuild_loop
        :rebuild_end
        aput-object v9, v5, v6
        new-instance v7, Landroid/graphics/drawable/LayerDrawable;
        invoke-direct {v7, v5}, Landroid/graphics/drawable/LayerDrawable;-><init>([Landroid/graphics/drawable/Drawable;)V
        const/4 v6, 0x0
        :reid_loop
        if-ge v6, v4, :reid_end
        invoke-virtual {v2, v6}, Landroid/graphics/drawable/LayerDrawable;->getId(I)I
        move-result v8
        invoke-virtual {v7, v6, v8}, Landroid/graphics/drawable/LayerDrawable;->setId(II)V
        add-int/lit8 v6, v6, 0x1
        goto :reid_loop
        :reid_end
        move-object v2, v7
        const/4 v0, 0x4
        invoke-static {p0, v0}, $SKIP_ENGINE_CLASS;->findBar(Landroid/view/View;I)Landroid/widget/ProgressBar;
        move-result-object v0
        if-eqz v0, :installed
        invoke-virtual {v0, v7}, Landroid/widget/ProgressBar;->setProgressDrawable(Landroid/graphics/drawable/Drawable;)V
        goto :installed

        :reuse
        const-string v5, "reuse"
        invoke-static {v5}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        move-object v9, v8

        :installed
        new-instance v5, Ljava/lang/ref/WeakReference;
        invoke-direct {v5, v9}, Ljava/lang/ref/WeakReference;-><init>(Ljava/lang/Object;)V
        sput-object v5, $SEEK_SECTIONS_CLASS;->CURRENT:Ljava/lang/ref/WeakReference;
        invoke-virtual {v9}, Landroid/graphics/drawable/Drawable;->invalidateSelf()V
        # A flat install is a single synthetic layer: there is no separate background layer
        # for the track pass to wrap, and wrapping the same source twice would paint every
        # band twice.
        if-nez v10, :no_track

        const/4 v0, -0x1
        const/4 v4, 0x0
        const v7, 0x1020000

        :track_walk
        if-ge v4, v3, :track_walked
        invoke-virtual {v2, v4}, Landroid/graphics/drawable/LayerDrawable;->getId(I)I
        move-result v5
        if-ne v5, v7, :track_next
        move v0, v4

        :track_next
        add-int/lit8 v4, v4, 0x1
        goto :track_walk

        :track_walked
        if-gez v0, :track_indexed
        const/4 v0, 0x0

        :track_indexed
        invoke-static {v0}, Ljava/lang/String;->valueOf(I)Ljava/lang/String;
        move-result-object v1
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        invoke-virtual {v2, v0}, Landroid/graphics/drawable/LayerDrawable;->getDrawable(I)Landroid/graphics/drawable/Drawable;
        move-result-object v6
        if-eqz v6, :return
        invoke-virtual {v6}, Ljava/lang/Object;->getClass()Ljava/lang/Class;
        move-result-object v1
        invoke-virtual {v1}, Ljava/lang/Class;->getName()Ljava/lang/String;
        move-result-object v1
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        const/4 v8, 0x0
        instance-of v5, v6, Landroid/graphics/drawable/ClipDrawable;
        if-eqz v5, :track_type
        move-object v8, v6
        check-cast v8, Landroid/graphics/drawable/ClipDrawable;
        invoke-virtual {v8}, Landroid/graphics/drawable/ClipDrawable;->getDrawable()Landroid/graphics/drawable/Drawable;
        move-result-object v6
        if-eqz v6, :return

        :track_type
        instance-of v5, v6, $PLAYED_SECTIONS_CLASS;
        if-nez v5, :track_reuse
        goto :track_wrap

        :track_wrap
        const-string v1, "twrap"
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        new-instance v9, $PLAYED_SECTIONS_CLASS;
        const/16 v5, 0xb2
        const/16 v7, 0xf2
        const/4 v4, 0x1
        invoke-direct {v9, v6, v5, v7, v4}, $PLAYED_SECTIONS_CLASS;-><init>(Landroid/graphics/drawable/Drawable;IIZ)V
        if-eqz v8, :track_add
        invoke-virtual {v8, v9}, Landroid/graphics/drawable/ClipDrawable;->setDrawable(Landroid/graphics/drawable/Drawable;)V
        goto :track_installed

        :track_add
        invoke-virtual {v2, v0, v9}, Landroid/graphics/drawable/LayerDrawable;->setDrawable(ILandroid/graphics/drawable/Drawable;)V
        goto :track_installed

        :track_reuse
        const-string v1, "treuse"
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        move-object v9, v6

        :track_installed
        invoke-virtual {v2}, Landroid/graphics/drawable/LayerDrawable;->getBounds()Landroid/graphics/Rect;
        move-result-object v5
        invoke-virtual {v5}, Landroid/graphics/Rect;->isEmpty()Z
        move-result v6
        if-nez v6, :track_invalid
        invoke-virtual {v9, v5}, Landroid/graphics/drawable/Drawable;->setBounds(Landroid/graphics/Rect;)V

        :track_invalid
        invoke-virtual {v9}, Landroid/graphics/drawable/Drawable;->invalidateSelf()V

        :try_apply_end
        :no_track
        :return
        return-void

        :apply_fail
        move-exception v0
        const-string v1, "apply-fail"
        invoke-static {v1}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        invoke-virtual {v0}, Ljava/lang/Object;->toString()Ljava/lang/String;
        move-result-object v0
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        return-void

        .catch Ljava/lang/Throwable; {:try_apply .. :try_apply_end} :apply_fail
    .end method
""".trimIndent()

/** Re-runs the band recolor on any bar layout/size change (rotation, inset, split resize). */
private fun seekRelayoutSmali(): String = """
    .class public final $SEEK_RELAYOUT_CLASS
    .super Ljava/lang/Object;
    .implements Landroid/view/View${'$'}OnLayoutChangeListener;

    .method public constructor <init>()V
        .registers 1

        invoke-direct {p0}, Ljava/lang/Object;-><init>()V
        return-void
    .end method

    .method public onLayoutChange(Landroid/view/View;IIIIIIII)V
        .registers 10

        invoke-static/range {p1 .. p9}, $SEEK_SECTIONS_CLASS;->relayout(Landroid/view/View;IIIIIIII)V
        return-void
    .end method
""".trimIndent()

/**
 * The skip-button class: `show` sizes the label against the player surface, attaches it and
 * reveals it only once the measured size is written; `place` clamps the button inside that
 * surface with the same width floor.
 */
private fun skipButtonSmali(): String = """
    .class public final $SKIP_BUTTON_CLASS
    .super Ljava/lang/Object;

    .method public static dp(Landroid/content/Context;I)I
        .registers 4

        invoke-virtual {p0}, Landroid/content/Context;->getResources()Landroid/content/res/Resources;
        move-result-object v0
        invoke-virtual {v0}, Landroid/content/res/Resources;->getDisplayMetrics()Landroid/util/DisplayMetrics;
        move-result-object v0
        iget v0, v0, Landroid/util/DisplayMetrics;->density:F
        int-to-float v1, p1
        mul-float/2addr v0, v1
        float-to-int v0, v0
        return v0
    .end method

    # Issue #97 page gate. True only for a live FULL-PAGE player: the surface sits inside
    # `playerContainer`, no `recycler` ancestor (feed card, clip strip, related list) and no
    # visible `miniPlayerView` overlay (the chip). The mini and the page share one container
    # tree, so the overlay presence -- not the container -- is what separates them.
    .method public static onPage($SKIP_STATE_CLASS;)Z
        .registers 8
        .param p0, "state"

        if-eqz p0, :false
        invoke-static {p0}, $SKIP_ENGINE_CLASS;->viewOf($SKIP_STATE_CLASS;)Landroid/view/View;
        move-result-object v0
        if-eqz v0, :false
        invoke-virtual {v0}, Landroid/view/View;->isAttachedToWindow()Z
        move-result v1
        if-eqz v1, :false

        const/4 v1, 0x0
        const/4 v2, 0x0

        # The walk goes to the root: no depth cap, so a recycler or visible mini veto at
        # any ancestor depth is still honored -- a feed/mini surface can never pass just
        # because its veto sits deep in the chain (#97). Termination is the null parent
        # at the top of the loop and the getParent checks at the bottom.
        :loop
        if-eqz v0, :decide
        invoke-virtual {v0}, Landroid/view/View;->getId()I
        move-result v3

        const v4, 0x${PLAYER_CONTAINER_ID.toString(16)}
        if-ne v3, v4, :c_no
        const/4 v1, 0x1

        :c_no
        # Any list in the chain means a card/clip surface, never the page.
        const v4, 0x${LIST_RECYCLER_ID.toString(16)}
        if-ne v3, v4, :l_no
        const/4 v3, 0x0
        return v3

        :l_no
        # A visible mini overlay anywhere in the player host means the player is minimized.
        const v4, 0x${MINIMIZABLE_ID.toString(16)}
        if-ne v3, v4, :m_no
        const v4, 0x${MINI_PLAYER_ID.toString(16)}
        invoke-virtual {v0, v4}, Landroid/view/View;->findViewById(I)Landroid/view/View;
        move-result-object v5
        if-eqz v5, :m_no
        invoke-virtual {v5}, Landroid/view/View;->getVisibility()I
        move-result v6
        if-nez v6, :m_no
        invoke-virtual {v5}, Landroid/view/View;->isAttachedToWindow()Z
        move-result v6
        if-eqz v6, :m_no
        const/4 v3, 0x0
        return v3

        :m_no
        invoke-virtual {v0}, Landroid/view/View;->getParent()Landroid/view/ViewParent;
        move-result-object v5
        if-eqz v5, :decide
        instance-of v6, v5, Landroid/view/View;
        if-eqz v6, :decide
        check-cast v5, Landroid/view/View;
        move-object v0, v5
        add-int/lit8 v2, v2, 0x1
        goto :loop

        :decide
        return v1

        :false
        const/4 v3, 0x0
        return v3
    .end method

    # The segment index enclosing the player's CURRENT position, or -1. Used by the
    # resume redraw so the label is never rebuilt from a stale lastIndex (#99). Same
    # 750ms tolerance as evaluate(); consumed segments are skipped.
    .method public static indexAt($SKIP_STATE_CLASS;)I
        .registers 14
        .param p0, "state"

        const/4 v0, -0x1
        if-eqz p0, :none
        iget-object v1, p0, $SKIP_STATE_CLASS->controller:Lp73/a;
        if-eqz v1, :none
        invoke-interface {v1}, Lp73/a;->getPosition()J
        move-result-wide v2
        # #105: same raw-position gate as evaluate(), ahead of the fallback. An armed
        # gate refuses below its end (raw -1 included); a disarmed one (end 0) passes.
        iget-wide v10, p0, $SKIP_STATE_CLASS->settleEndMs:J
        const-wide/16 v4, 0x0
        cmp-long v8, v10, v4
        if-eqz v8, :gate_open
        cmp-long v8, v2, v10
        if-ltz v8, :none

        :gate_open
        const-wide/16 v4, -0x1
        cmp-long v6, v2, v4
        if-nez v6, :have
        iget-boolean v6, p0, $SKIP_STATE_CLASS->seenPos:Z
        if-eqz v6, :none
        iget-wide v2, p0, $SKIP_STATE_CLASS->lastPosMs:J

        :have
        iget-object v4, p0, $SKIP_STATE_CLASS->segments:$SEGMENT_ARRAY
        iget-object v5, p0, $SKIP_STATE_CLASS->consumed:[Z
        array-length v6, v4
        const/4 v7, 0x0

        :scan
        if-ge v7, v6, :none
        aget-boolean v8, v5, v7
        if-nez v8, :next
        aget-object v9, v4, v7
        iget-wide v10, v9, $SEGMENT_CLASS->startMs:J
        const-wide/16 v12, 0x2ee
        add-long v12, v2, v12
        cmp-long v8, v12, v10
        if-ltz v8, :next
        iget-wide v10, v9, $SEGMENT_CLASS->endMs:J
        const-wide/16 v12, 0x2ee
        sub-long v12, v2, v12
        cmp-long v8, v12, v10
        if-lez v8, :next
        move v0, v7
        return v0

        :next
        add-int/lit8 v7, v7, 0x1
        goto :scan

        :none
        return v0
    .end method

    .method public static show($SKIP_STATE_CLASS;I)V
        .registers 14
        .param p0, "state"
        .param p1, "index"

        if-eqz p0, :return
        invoke-static {p0}, $SKIP_ENGINE_CLASS;->viewOf($SKIP_STATE_CLASS;)Landroid/view/View;
        move-result-object v0
        if-eqz v0, :return
        # Off the page (feed/clip card, minimized chip, no player at all) the chip must not
        # be rendered: park it and let the next tick re-evaluate (#97).
        invoke-static {p0}, $SKIP_BUTTON_CLASS;->onPage($SKIP_STATE_CLASS;)Z
        move-result v1
        if-eqz v1, :off_page
        iput-object v0, p0, $SKIP_STATE_CLASS->view:Landroid/view/View;
        iget-object v1, p0, $SKIP_STATE_CLASS->segments:$SEGMENT_ARRAY
        array-length v2, v1
        if-ge p1, v2, :return
        if-ltz p1, :return
        aget-object v1, v1, p1

        iget-object v2, p0, $SKIP_STATE_CLASS->button:Landroid/widget/TextView;
        invoke-virtual {v0}, Landroid/view/View;->getContext()Landroid/content/Context;
        move-result-object v3
        if-eqz v2, :create
        goto :attach

        :create
        new-instance v2, Landroid/widget/TextView;
        invoke-direct {v2, v3}, Landroid/widget/TextView;-><init>(Landroid/content/Context;)V
        const/4 v4, 0x4
        invoke-virtual {v2, v4}, Landroid/view/View;->setVisibility(I)V
        # A new label carries no placement yet: show() may only reveal it once place()
        # has bound an anchor for THIS button (#92).
        const/4 v4, 0x0
        iput-object v4, p0, $SKIP_STATE_CLASS->anchor:Landroid/view/View;
        iput v4, p0, $SKIP_STATE_CLASS->anchorX:I
        iput v4, p0, $SKIP_STATE_CLASS->anchorY:I
        const v4, -0x33ffffff
        invoke-virtual {v2, v4}, Landroid/widget/TextView;->setBackgroundColor(I)V
        const/16 v4, 0x11
        invoke-virtual {v2, v4}, Landroid/widget/TextView;->setGravity(I)V
        iput-object v2, p0, $SKIP_STATE_CLASS->button:Landroid/widget/TextView;

        :attach
        invoke-virtual {v0}, Landroid/view/View;->getRootView()Landroid/view/View;
        move-result-object v4
        const v5, 0x1020002
        invoke-virtual {v4, v5}, Landroid/view/View;->findViewById(I)Landroid/view/View;
        move-result-object v5
        if-nez v5, :parent
        invoke-virtual {v0}, Landroid/view/View;->getParent()Landroid/view/ViewParent;
        move-result-object v5

        :parent
        if-eqz v5, :update
        check-cast v5, Landroid/view/ViewGroup;
        const-string v10, "show"
        invoke-static {v10, v5}, $SKIP_ENGINE_CLASS;->trace(Ljava/lang/String;Landroid/view/View;)V
        invoke-virtual {v2}, Landroid/view/View;->getParent()Landroid/view/ViewParent;
        move-result-object v4
        if-eqz v4, :attach_add
        if-eq v4, v5, :update
        check-cast v4, Landroid/view/ViewGroup;
        invoke-virtual {v4, v2}, Landroid/view/ViewGroup;->removeView(Landroid/view/View;)V

        :attach_add
        new-instance v4, Landroid/widget/FrameLayout${'$'}LayoutParams;
        const/4 v6, -0x2
        invoke-direct {v4, v6, v6}, Landroid/widget/FrameLayout${'$'}LayoutParams;-><init>(II)V
        const v6, 0x800055
        iput v6, v4, Landroid/widget/FrameLayout${'$'}LayoutParams;->gravity:I
        const/16 v6, 0x10
        invoke-static {v3, v6}, $SKIP_BUTTON_CLASS;->dp(Landroid/content/Context;I)I
        move-result v6
        const/16 v7, 0x70
        invoke-static {v3, v7}, $SKIP_BUTTON_CLASS;->dp(Landroid/content/Context;I)I
        move-result v7
        const/4 v8, 0x0
        invoke-virtual {v4, v6, v8, v6, v7}, Landroid/widget/FrameLayout${'$'}LayoutParams;->setMargins(IIII)V
        invoke-virtual {v5, v2, v4}, Landroid/view/ViewGroup;->addView(Landroid/view/View;Landroid/view/ViewGroup${'$'}LayoutParams;)V
        # The player container may carry elevation and sit above the content view; the
        # elevated sibling would swallow every tap on a chip that draws below it. Lift
        # the chip over the whole subtree for both draw and hit-testing (#99).
        invoke-virtual {v2}, Landroid/view/View;->bringToFront()V
        const/high16 v6, 0x447a0000
        invoke-virtual {v2, v6}, Landroid/view/View;->setTranslationZ(F)V

        :update
        const/16 v4, 0xc
        invoke-static {v3, v4}, $SKIP_BUTTON_CLASS;->dp(Landroid/content/Context;I)I
        move-result v4
        invoke-virtual {v2, v4, v4, v4, v4}, Landroid/widget/TextView;->setPadding(IIII)V
        const/4 v4, 0x2
        const/high16 v5, 0x41600000
        invoke-virtual {v2, v4, v5}, Landroid/widget/TextView;->setTextSize(IF)V
        new-instance v4, $SKIP_CLICK_CLASS;
        invoke-direct {v4, p0, p1}, $SKIP_CLICK_CLASS;-><init>($SKIP_STATE_CLASS;I)V
        invoke-virtual {v2, v4}, Landroid/view/View;->setOnClickListener(Landroid/view/View${'$'}OnClickListener;)V
        iget-object v0, v1, $SEGMENT_CLASS->name:Ljava/lang/String;
        const-string v4, "Пропустить: "
        invoke-virtual {v4, v0}, Ljava/lang/String;->concat(Ljava/lang/String;)Ljava/lang/String;
        move-result-object v4
        invoke-virtual {v2, v4}, Landroid/widget/TextView;->setText(Ljava/lang/CharSequence;)V

        # The chip's backdrop is a fixed 0xCC000000 scrim (never the category
        # colour), so contrast is decided against the scrim, not against the
        # category: white on the scrim is ~13:1 for every category. The luminance
        # branch this replaces compared the TEXT to a colour the background does
        # not use, and picked black for the dark category colours (sponsor green,
        # outro blue) -> black on black.
        invoke-static {}, $SKIP_BUTTON_CLASS;->textColor()I
        move-result v0
        invoke-virtual {v2, v0}, Landroid/widget/TextView;->setTextColor(I)V
        iput p1, p0, $SKIP_STATE_CLASS->lastIndex:I

        # Only hide for the re-measure when the button is up: a per-tick invisible
        # flip blinks the button and swallows taps.
        invoke-virtual {v2}, Landroid/view/View;->getVisibility()I
        move-result v4
        if-nez v4, :visible
        const/4 v4, 0x4
        invoke-virtual {v2, v4}, Landroid/view/View;->setVisibility(I)V

        :visible
        invoke-static {p0}, $SKIP_ENGINE_CLASS;->viewOf($SKIP_STATE_CLASS;)Landroid/view/View;
        move-result-object v4
        # The gate already resolved a live page surface, so `sized()` finds the laid-out
        # frame in that same subtree. The old controller-weakref branch existed to chase the
        # MINI surface; the mini is gated out now, so the decor measurement is the only
        # fallback left (#97).
        invoke-static {v4}, $SKIP_BUTTON_CLASS;->sized(Landroid/view/View;)Landroid/view/View;
        move-result-object v4
        if-eqz v4, :m_decor
        invoke-virtual {v4}, Landroid/view/View;->getWidth()I
        move-result v9
        invoke-virtual {v4}, Landroid/view/View;->getHeight()I
        move-result v10
        goto :m_surface

        :m_decor
        invoke-virtual {v2}, Landroid/view/View;->getRootView()Landroid/view/View;
        move-result-object v4
        const v5, 0x1020002
        invoke-virtual {v4, v5}, Landroid/view/View;->findViewById(I)Landroid/view/View;
        move-result-object v4
        if-eqz v4, :m_display
        invoke-virtual {v4}, Landroid/view/View;->getWidth()I
        move-result v9
        invoke-virtual {v4}, Landroid/view/View;->getHeight()I
        move-result v10
        goto :m_surface

        :m_display
        invoke-virtual {v3}, Landroid/content/Context;->getResources()Landroid/content/res/Resources;
        move-result-object v4
        invoke-virtual {v4}, Landroid/content/res/Resources;->getDisplayMetrics()Landroid/util/DisplayMetrics;
        move-result-object v4
        iget v9, v4, Landroid/util/DisplayMetrics;->widthPixels:I
        iget v10, v4, Landroid/util/DisplayMetrics;->heightPixels:I

        :m_surface
        const/16 v4, 0x8
        invoke-static {v3, v4}, $SKIP_BUTTON_CLASS;->dp(Landroid/content/Context;I)I
        move-result v11
        sub-int v6, v9, v11
        sub-int/2addr v6, v11
        invoke-static {v3, v9}, $SKIP_BUTTON_CLASS;->minWidth(Landroid/content/Context;I)I
        move-result v4
        if-ge v6, v4, :m_w
        move v6, v4

        :m_w
        sub-int v7, v10, v11
        sub-int/2addr v7, v11
        const/4 v4, 0x1
        if-ge v7, v4, :m_h
        move v7, v4

        :m_h
        invoke-virtual {v2, v6}, Landroid/widget/TextView;->setMaxWidth(I)V
        invoke-virtual {v2, v7}, Landroid/widget/TextView;->setMaxHeight(I)V
        move v9, v7
        sget v4, Landroid/view/View${'$'}MeasureSpec;->AT_MOST:I
        invoke-static {v6, v4}, Landroid/view/View${'$'}MeasureSpec;->makeMeasureSpec(II)I
        move-result v8
        invoke-static {v7, v4}, Landroid/view/View${'$'}MeasureSpec;->makeMeasureSpec(II)I
        move-result v5
        invoke-virtual {v2, v8, v5}, Landroid/view/View;->measure(II)V
        invoke-virtual {v2}, Landroid/view/View;->getMeasuredWidth()I
        move-result v6
        invoke-virtual {v2}, Landroid/view/View;->getMeasuredHeight()I
        move-result v7
        if-le v7, v9, :m_clamp
        move v7, v9

        :m_clamp
        const/4 v4, 0x1
        if-ge v6, v4, :m_params
        move v6, v4

        :m_params
        invoke-virtual {v2}, Landroid/view/View;->getLayoutParams()Landroid/view/ViewGroup${'$'}LayoutParams;
        move-result-object v5
        if-eqz v5, :return
        iput v6, v5, Landroid/view/ViewGroup${'$'}LayoutParams;->width:I
        iput v7, v5, Landroid/view/ViewGroup${'$'}LayoutParams;->height:I
        invoke-static {p0}, $SKIP_BUTTON_CLASS;->place($SKIP_STATE_CLASS;)V
        # Nothing measurable means nothing to anchor to: stay hidden (and keep the
        # last-good margins) instead of parking the chip somewhere by default.
        iget-object v4, p0, $SKIP_STATE_CLASS->anchor:Landroid/view/View;
        if-eqz v4, :return
        const/4 v4, 0x0
        invoke-virtual {v2, v4}, Landroid/view/View;->setVisibility(I)V
        return-void

        :off_page
        invoke-static {p0}, $SKIP_BUTTON_CLASS;->hide($SKIP_STATE_CLASS;)V

        :return
        return-void
    .end method

    .method public static hide($SKIP_STATE_CLASS;)V
        .registers 2
        .param p0, "state"

        if-eqz p0, :return
        iget-object v0, p0, $SKIP_STATE_CLASS->button:Landroid/widget/TextView;
        if-eqz v0, :return
        const/16 v1, 0x8
        invoke-virtual {v0, v1}, Landroid/view/View;->setVisibility(I)V

        :return
        return-void
    .end method

    # Fixed light label colour: the background is always the dark scrim above.
    .method public static textColor()I
        .registers 1

        const/4 v0, -0x1
        return v0
    .end method

    # Debug: one line per placement input (tag, view, two ints).
    .method public static dbg(Ljava/lang/String;Landroid/view/View;II)V
        .registers 8

        new-instance v0, Ljava/lang/StringBuilder;
        invoke-direct {v0}, Ljava/lang/StringBuilder;-><init>()V
        invoke-virtual {v0, p0}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        const-string v1, " v="
        invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        if-eqz p1, :null
        invoke-virtual {p1}, Ljava/lang/Object;->getClass()Ljava/lang/Class;
        move-result-object v1
        invoke-virtual {v1}, Ljava/lang/Class;->getName()Ljava/lang/String;
        move-result-object v1
        invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        const-string v1, " #"
        invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        invoke-virtual {p1}, Landroid/view/View;->getId()I
        move-result v1
        invoke-static {v1}, Ljava/lang/Integer;->toHexString(I)Ljava/lang/String;
        move-result-object v1
        invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        const-string v1, " "
        invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        invoke-virtual {p1}, Landroid/view/View;->getWidth()I
        move-result v1
        invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(I)Ljava/lang/StringBuilder;
        const-string v1, "x"
        invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        invoke-virtual {p1}, Landroid/view/View;->getHeight()I
        move-result v1
        invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(I)Ljava/lang/StringBuilder;
        goto :tail

        :null
        const-string v1, "null"
        invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

        :tail
        const-string v1, " a="
        invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        invoke-virtual {v0, p2}, Ljava/lang/StringBuilder;->append(I)Ljava/lang/StringBuilder;
        const-string v1, " b="
        invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        invoke-virtual {v0, p3}, Ljava/lang/StringBuilder;->append(I)Ljava/lang/StringBuilder;
        invoke-virtual {v0}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;
        move-result-object v0
        invoke-static {v0}, $SKIP_ENGINE_CLASS;->log(Ljava/lang/String;)V
        return-void
    .end method

    .method public static minWidth(Landroid/content/Context;I)I
        .registers 4
        .param p0, "context"
        .param p1, "surfaceWidth"

        div-int/lit8 v0, p1, 0x2
        const/16 v1, 0x60
        invoke-static {p0, v1}, $SKIP_BUTTON_CLASS;->dp(Landroid/content/Context;I)I
        move-result v1
        if-lt v0, v1, :widest
        move v0, v1

        :widest
        return v0
    .end method

    # Placement is re-derived from the CURRENT geometry on every call: the container's
    # own laid-out size is the authority, the surface only narrows the box. Nothing is
    # taken from a cached measure or from a previous orientation's window coordinates.
    .method public static place($SKIP_STATE_CLASS;)V
        .registers 16
        .param p0, "state"

        if-eqz p0, :return
        move-object/from16 v15, p0
        iget-object v0, v15, $SKIP_STATE_CLASS->button:Landroid/widget/TextView;
        if-eqz v0, :return
        invoke-static {v15}, $SKIP_ENGINE_CLASS;->viewOf($SKIP_STATE_CLASS;)Landroid/view/View;
        move-result-object v1
        invoke-static {v1}, $SKIP_BUTTON_CLASS;->sized(Landroid/view/View;)Landroid/view/View;
        move-result-object v1
        if-eqz v1, :no_surface
        iput-object v1, v15, $SKIP_STATE_CLASS->view:Landroid/view/View;

        :no_surface
        # Container: the nearest ancestor of the surface that carries a live seek bar, or
        # the surface itself when none does. Never the window content/decor: those answer
        # with a full-window rect, so an off bar sample parks the button in a corner
        # instead of the player. Searching up from the surface keeps container, bar and
        # button in ONE coordinate space (#92).
        invoke-static {v15}, $SKIP_BUTTON_CLASS;->anchorOf($SKIP_STATE_CLASS;)Landroid/view/View;
        move-result-object v2
        if-eqz v2, :have_anchor
        # No live bar at this instant (mid-rotation relayout): fall back to the surface
        # box instead of returning with the previous orientation's margins (#99).
        if-eqz v1, :return
        move-object v2, v1

        :have_anchor
        invoke-static {v15, v1, v0, v2}, $SKIP_LAYOUT_CLASS;->watch($SKIP_STATE_CLASS;Landroid/view/View;Landroid/view/View;Landroid/view/View;)V
        invoke-virtual {v2}, Landroid/view/View;->getWidth()I
        move-result v8
        invoke-virtual {v2}, Landroid/view/View;->getHeight()I
        move-result v9
        const/4 v4, 0x1
        if-lt v9, v4, :return

        const/4 v4, 0x2
        new-array v6, v4, [I
        new-array v7, v4, [I
        invoke-virtual {v2, v7}, Landroid/view/View;->getLocationInWindow([I)V

        # Bounds: the whole container, narrowed to the live surface when there is one.
        const/4 v10, 0x0
        const/4 v11, 0x0
        move v12, v8
        move v13, v9
        const-string v3, "place.cont"
        const/4 v4, 0x0
        aget v10, v7, v4
        const/4 v4, 0x1
        aget v11, v7, v4
        invoke-static {v3, v2, v10, v11}, $SKIP_BUTTON_CLASS;->dbg(Ljava/lang/String;Landroid/view/View;II)V
        const/4 v10, 0x0
        const/4 v11, 0x0
        if-eqz v1, :bounds_done
        if-eq v1, v2, :bounds_done
        invoke-virtual {v1}, Landroid/view/View;->isAttachedToWindow()Z
        move-result v4
        if-eqz v4, :bounds_done
        invoke-virtual {v1, v6}, Landroid/view/View;->getLocationInWindow([I)V
        const/4 v4, 0x0
        aget v10, v6, v4
        aget v5, v7, v4
        sub-int/2addr v10, v5
        const/4 v4, 0x1
        aget v11, v6, v4
        aget v5, v7, v4
        sub-int/2addr v11, v5
        invoke-virtual {v1}, Landroid/view/View;->getWidth()I
        move-result v4
        add-int/2addr v4, v10
        invoke-virtual {v1}, Landroid/view/View;->getHeight()I
        move-result v5
        add-int/2addr v5, v11
        if-le v4, v8, :clip_r
        move v4, v8

        :clip_r
        if-le v5, v9, :clip_b
        move v5, v9

        :clip_b
        if-ltz v10, :clip_l
        const/4 v10, 0x0

        :clip_l
        if-ltz v11, :clip_t
        const/4 v11, 0x0

        :clip_t
        if-gt v4, v10, :bounds_ok
        goto :bounds_done

        :bounds_ok
        if-gt v5, v11, :bounds_set
        goto :bounds_done

        :bounds_set
        move v12, v4
        move v13, v5

        :bounds_done
        invoke-virtual {v0}, Landroid/view/View;->getLayoutParams()Landroid/view/ViewGroup${'$'}LayoutParams;
        move-result-object v3
        if-eqz v3, :return
        check-cast v3, Landroid/widget/FrameLayout${'$'}LayoutParams;

        # Button size: the requested size when show just measured a new one, else the
        # laid-out size. A laid-out size that still differs from the request is a stale
        # pre-handoff measure and would leave the button bigger than the player surface.
        invoke-virtual {v0}, Landroid/view/View;->getWidth()I
        move-result v8
        iget v4, v3, Landroid/view/ViewGroup${'$'}LayoutParams;->width:I
        if-lez v4, :w_ok
        if-eq v4, v8, :w_ok
        move v8, v4

        :w_ok
        invoke-virtual {v0}, Landroid/view/View;->getHeight()I
        move-result v5
        iget v4, v3, Landroid/view/ViewGroup${'$'}LayoutParams;->height:I
        if-lez v4, :h_ok
        if-eq v4, v5, :h_ok
        move v5, v4

        :h_ok
        invoke-virtual {v0}, Landroid/view/View;->getContext()Landroid/content/Context;
        move-result-object v9
        const/16 v4, 0x8
        invoke-static {v9, v4}, $SKIP_BUTTON_CLASS;->dp(Landroid/content/Context;I)I
        move-result v14

        # x from the right edge with a 16dp (2x pad) margin, clamped into the bounds.
        sub-int v12, v12, v8
        sub-int v12, v12, v14
        sub-int v12, v12, v14
        add-int v9, v12, v14
        if-le v12, v9, :x_hi
        move v12, v9

        :x_hi
        add-int v9, v10, v14
        if-ge v12, v9, :x_done
        move v12, v9

        :x_done
        # y: above the live bar this container resolved, else the container's bottom edge
        # -- both in current container coordinates, never a default corner.
        iget-object v4, v15, $SKIP_STATE_CLASS->bar:Landroid/view/View;
        if-eqz v4, :bottom

        :bar_try
        const-string v9, "place.bar"
        invoke-virtual {v4}, Landroid/view/View;->getHeight()I
        move-result v10
        invoke-virtual {v4}, Landroid/view/View;->isAttachedToWindow()Z
        move-result v11
        invoke-static {v9, v4, v10, v11}, $SKIP_BUTTON_CLASS;->dbg(Ljava/lang/String;Landroid/view/View;II)V
        invoke-virtual {v4}, Landroid/view/View;->getHeight()I
        move-result v9
        if-lez v9, :bottom
        invoke-virtual {v4}, Landroid/view/View;->isAttachedToWindow()Z
        move-result v9
        if-eqz v9, :bottom
        invoke-virtual {v4, v6}, Landroid/view/View;->getLocationInWindow([I)V
        const/4 v9, 0x1
        aget v9, v6, v9
        const/4 v4, 0x1
        aget v4, v7, v4
        sub-int v9, v9, v4
        sub-int v9, v9, v5
        sub-int v9, v9, v14
        const-string v4, "place.bary"
        const/4 v10, 0x0
        invoke-static {v4, v2, v9, v10}, $SKIP_BUTTON_CLASS;->dbg(Ljava/lang/String;Landroid/view/View;II)V
        goto :y_clamp

        :bottom
        sub-int v9, v13, v5
        sub-int v9, v9, v14

        :y_clamp
        sub-int v4, v13, v5
        sub-int v4, v4, v14
        if-le v9, v4, :y_hi
        move v9, v4

        :y_hi
        add-int v4, v11, v14
        if-ge v9, v4, :y_done
        move v9, v4

        :y_done
        const-string v4, "place.xy"
        const/4 v10, 0x0
        invoke-static {v4, v2, v12, v9}, $SKIP_BUTTON_CLASS;->dbg(Ljava/lang/String;Landroid/view/View;II)V
        # x and y are in container coordinates, the margins below are offsets inside the
        # button's own parent: shift by the difference of the two window origins.
        invoke-virtual {v0}, Landroid/view/View;->getParent()Landroid/view/ViewParent;
        move-result-object v10
        if-eqz v10, :no_shift
        instance-of v4, v10, Landroid/view/View;
        if-eqz v4, :no_shift
        check-cast v10, Landroid/view/View;
        const/4 v4, 0x0
        aget v11, v7, v4
        invoke-virtual {v10, v6}, Landroid/view/View;->getLocationInWindow([I)V
        aget v4, v6, v4
        sub-int v11, v11, v4
        add-int/2addr v12, v11
        const/4 v4, 0x1
        aget v11, v7, v4
        aget v4, v6, v4
        sub-int v11, v11, v4
        add-int/2addr v9, v11

        :no_shift
        # Remember what this placement followed, so the per-tick follow can tell an
        # animation offset from a stable layout (#92).
        iput-object v2, v15, $SKIP_STATE_CLASS->anchor:Landroid/view/View;
        const/4 v4, 0x0
        aget v4, v7, v4
        iput v4, v15, $SKIP_STATE_CLASS->anchorX:I
        const/4 v4, 0x1
        aget v4, v7, v4
        iput v4, v15, $SKIP_STATE_CLASS->anchorY:I
        iput v8, v3, Landroid/view/ViewGroup${'$'}LayoutParams;->width:I
        iput v5, v3, Landroid/view/ViewGroup${'$'}LayoutParams;->height:I
        const/4 v4, 0x0
        iget v8, v3, Landroid/widget/FrameLayout${'$'}LayoutParams;->leftMargin:I
        if-eq v8, v12, :m_right
        iput v12, v3, Landroid/widget/FrameLayout${'$'}LayoutParams;->leftMargin:I
        const/4 v4, 0x1

        :m_right
        iget v8, v3, Landroid/widget/FrameLayout${'$'}LayoutParams;->rightMargin:I
        if-eqz v8, :m_bottom
        const/4 v8, 0x0
        iput v8, v3, Landroid/widget/FrameLayout${'$'}LayoutParams;->rightMargin:I
        const/4 v4, 0x1

        :m_bottom
        iget v8, v3, Landroid/widget/FrameLayout${'$'}LayoutParams;->bottomMargin:I
        if-eqz v8, :m_top
        const/4 v8, 0x0
        iput v8, v3, Landroid/widget/FrameLayout${'$'}LayoutParams;->bottomMargin:I
        const/4 v4, 0x1

        :m_top
        iget v8, v3, Landroid/widget/FrameLayout${'$'}LayoutParams;->topMargin:I
        if-eq v8, v9, :m_gravity
        iput v9, v3, Landroid/widget/FrameLayout${'$'}LayoutParams;->topMargin:I
        const/4 v4, 0x1

        :m_gravity
        iget v8, v3, Landroid/widget/FrameLayout${'$'}LayoutParams;->gravity:I
        const v5, 0x800030
        if-eq v8, v5, :changed
        iput v5, v3, Landroid/widget/FrameLayout${'$'}LayoutParams;->gravity:I
        const/4 v4, 0x1

        :changed
        # A deferred (INVISIBLE) button is revealed again the moment the geometry really
        # resolves; GONE stays GONE because only show() owns that transition (#92).
        invoke-virtual {v0}, Landroid/view/View;->getVisibility()I
        move-result v6
        const/16 v5, 0x4
        if-ne v6, v5, :vis_done
        const/4 v6, 0x0
        invoke-virtual {v0, v6}, Landroid/view/View;->setVisibility(I)V

        :vis_done
        if-eqz v4, :return
        invoke-virtual {v0}, Landroid/view/View;->requestLayout()V

        :return
        return-void
    .end method

    # The nearest ancestor of the surface (the surface included) that holds a live seek bar.
    # Walking UP from the surface -- never down from the window -- is what keeps the
    # container, the bar and the button in one coordinate space: a bar found through the
    # window root can belong to another player instance with its own origin (#92).
    # No live bar anywhere resolves to the surface's own box (still never a corner).
    .method private static anchorOf($SKIP_STATE_CLASS;)Landroid/view/View;
        .registers 8
        .param p0, "state"

        invoke-static {p0}, $SKIP_ENGINE_CLASS;->viewOf($SKIP_STATE_CLASS;)Landroid/view/View;
        move-result-object v0
        invoke-static {v0}, $SKIP_BUTTON_CLASS;->sized(Landroid/view/View;)Landroid/view/View;
        move-result-object v0
        if-eqz v0, :null

        move-object v1, v0
        const/4 v2, 0x0
        const/16 v3, 0xa

        :loop
        if-eqz v1, :fallback
        if-ge v2, v3, :fallback

        const v4, 0x${SEEK_BAR_VIEW_ID.toString(16)}
        invoke-virtual {v1, v4}, Landroid/view/View;->findViewById(I)Landroid/view/View;
        move-result-object v5
        # A page-bar hit is kept; the card bar is only tried when the page bar is missing.
        if-nez v5, :have
        const v4, 0x${SEEK_BAR_ID.toString(16)}
        invoke-virtual {v1, v4}, Landroid/view/View;->findViewById(I)Landroid/view/View;
        move-result-object v5

        :have
        if-eqz v5, :up
        invoke-virtual {v5}, Landroid/view/View;->getHeight()I
        move-result v6
        if-lez v6, :up
        invoke-virtual {v5}, Landroid/view/View;->isAttachedToWindow()Z
        move-result v6
        if-eqz v6, :up
        iput-object v5, p0, $SKIP_STATE_CLASS->bar:Landroid/view/View;
        return-object v1

        :up
        invoke-virtual {v1}, Landroid/view/View;->getParent()Landroid/view/ViewParent;
        move-result-object v1
        if-eqz v1, :fallback
        instance-of v6, v1, Landroid/view/View;
        if-eqz v6, :fallback
        check-cast v1, Landroid/view/View;
        add-int/lit8 v2, v2, 0x1
        goto :loop

        :fallback
        const/4 v5, 0x0
        iput-object v5, p0, $SKIP_STATE_CLASS->bar:Landroid/view/View;
        return-object v0

        :null
        const/4 v5, 0x0
        iput-object v5, p0, $SKIP_STATE_CLASS->bar:Landroid/view/View;
        return-object v5
    .end method

    # Per tick: a controls slide or a fold animation moves the anchor WITHOUT a layout
    # pass, so a placement sampled mid-animation would freeze at the old offset -- the
    # corner-park the field report shows (#92). Re-place when the origin actually moved.
    .method public static follow($SKIP_STATE_CLASS;)V
        .registers 5
        .param p0, "state"

        if-eqz p0, :return
        iget-object v0, p0, $SKIP_STATE_CLASS->button:Landroid/widget/TextView;
        if-eqz v0, :return
        invoke-virtual {v0}, Landroid/view/View;->getVisibility()I
        move-result v1
        # GONE means "no video right now": only show() may bring that back. VISIBLE and
        # the deferred INVISIBLE state must both keep following (#92).
        const/16 v3, 0x8
        if-eq v1, v3, :return
        iget-object v2, p0, $SKIP_STATE_CLASS->anchor:Landroid/view/View;
        if-eqz v2, :return
        invoke-virtual {v2}, Landroid/view/View;->isAttachedToWindow()Z
        move-result v1
        if-eqz v1, :return

        const/4 v1, 0x2
        new-array v1, v1, [I
        invoke-virtual {v2, v1}, Landroid/view/View;->getLocationInWindow([I)V
        const/4 v3, 0x0
        aget v0, v1, v3
        iget v3, p0, $SKIP_STATE_CLASS->anchorX:I
        if-ne v0, v3, :moved
        const/4 v3, 0x1
        aget v0, v1, v3
        iget v3, p0, $SKIP_STATE_CLASS->anchorY:I
        # x unchanged: a y move still re-places, an unchanged y returns.
        if-eq v0, v3, :return

        :moved
        invoke-static {p0}, $SKIP_BUTTON_CLASS;->place($SKIP_STATE_CLASS;)V

        :return
        return-void
    .end method

    # Only the current state (its controller is the ACTIVE one) may render, and only
    # through a live attached surface. Recomputed from ACTIVE and the view, so no
    # stored owner and no claim can go stale.
    .method public static owns($SKIP_STATE_CLASS;)Z
        .registers 4
        .param p0, "state"

        if-eqz p0, :deny
        invoke-static {p0}, $SKIP_ENGINE_CLASS;->current($SKIP_STATE_CLASS;)Z
        move-result v0
        if-eqz v0, :deny
        iget-object v0, p0, $SKIP_STATE_CLASS->view:Landroid/view/View;
        if-eqz v0, :deny
        invoke-virtual {v0}, Landroid/view/View;->isAttachedToWindow()Z
        move-result v1
        if-eqz v1, :deny
        const/4 v0, 0x1
        return v0

        :deny
        const/4 v0, 0x0
        return v0
    .end method

    .method private static sized(Landroid/view/View;)Landroid/view/View;
        .registers 4
        .param p0, "view"

        :loop
        if-eqz p0, :null
        invoke-virtual {p0}, Landroid/view/View;->getWidth()I
        move-result v0
        if-lez v0, :up
        invoke-virtual {p0}, Landroid/view/View;->getHeight()I
        move-result v0
        if-lez v0, :up
        return-object p0

        :up
        invoke-virtual {p0}, Landroid/view/View;->getParent()Landroid/view/ViewParent;
        move-result-object v0
        if-eqz v0, :null
        instance-of v1, v0, Landroid/view/View;
        if-eqz v1, :null
        check-cast v0, Landroid/view/View;
        move-object p0, v0
        goto :loop

        :null
        const/4 v0, 0x0
        return-object v0
    .end method
""".trimIndent()

private fun skipClickSmali(): String = """
    .class public final $SKIP_CLICK_CLASS
    .super Ljava/lang/Object;
    .implements Landroid/view/View${'$'}OnClickListener;

    .field private final state:$SKIP_STATE_CLASS;
    .field private final index:I

    .method public constructor <init>($SKIP_STATE_CLASS;I)V
        .registers 3

        invoke-direct {p0}, Ljava/lang/Object;-><init>()V
        iput-object p1, p0, $SKIP_CLICK_CLASS->state:$SKIP_STATE_CLASS;
        iput p2, p0, $SKIP_CLICK_CLASS->index:I
        return-void
    .end method

    .method public onClick(Landroid/view/View;)V
        # p0 is occupied by `this` + the view in .registers 3 and `iget v1, p0` would write
        # it; five registers give v0-v2 as plain locals (#124).
        .registers 5

        iget-object v0, p0, $SKIP_CLICK_CLASS->state:$SKIP_STATE_CLASS;
        iget v1, p0, $SKIP_CLICK_CLASS->index:I
        const/4 v2, 0x0
        invoke-static {v0, v1, v2}, $SKIP_ENGINE_CLASS;->skip($SKIP_STATE_CLASS;IZ)V
        return-void
    .end method
""".trimIndent()

/**
 * Re-places the button whenever its surface lays out, so rotation and surface
 * swaps settle without waiting for the next tick. The listener lives on the
 * state and is detached in `stop`.
 */
private fun skipLayoutSmali(): String = """
    .class public final $SKIP_LAYOUT_CLASS
    .super Ljava/lang/Object;
    .implements Landroid/view/View${'$'}OnLayoutChangeListener;

    .field private final state:$SKIP_STATE_CLASS;

    .method public constructor <init>($SKIP_STATE_CLASS;)V
        .registers 2

        invoke-direct {p0}, Ljava/lang/Object;-><init>()V
        iput-object p1, p0, $SKIP_LAYOUT_CLASS->state:$SKIP_STATE_CLASS;
        return-void
    .end method

    .method public onLayoutChange(Landroid/view/View;IIIIIIII)V
        .registers 11
        .param p1, "view"
        .param p2, "left"
        .param p3, "top"
        .param p4, "right"
        .param p5, "bottom"
        .param p6, "oldLeft"
        .param p7, "oldTop"
        .param p8, "oldRight"
        .param p9, "oldBottom"

        iget-object v0, p0, $SKIP_LAYOUT_CLASS->state:$SKIP_STATE_CLASS;
        invoke-static {v0}, $SKIP_BUTTON_CLASS;->place($SKIP_STATE_CLASS;)V
        return-void
    .end method

    .method public static watch($SKIP_STATE_CLASS;Landroid/view/View;Landroid/view/View;Landroid/view/View;)V
        .registers 6
        .param p0, "state"
        .param p1, "surface"
        .param p2, "button"
        .param p3, "container"

        if-eqz p0, :return
        iget-object v0, p0, $SKIP_STATE_CLASS->listener:Landroid/view/View${'$'}OnLayoutChangeListener;
        if-nez v0, :created
        new-instance v0, $SKIP_LAYOUT_CLASS
        invoke-direct {v0, p0}, $SKIP_LAYOUT_CLASS;-><init>($SKIP_STATE_CLASS;)V
        iput-object v0, p0, $SKIP_STATE_CLASS->listener:Landroid/view/View${'$'}OnLayoutChangeListener;

        :created
        iget-object v1, p0, $SKIP_STATE_CLASS->listenerView:Landroid/view/View;
        if-eq v1, p1, :surface
        if-eqz v1, :surface_add
        invoke-virtual {v1, v0}, Landroid/view/View;->removeOnLayoutChangeListener(Landroid/view/View${'$'}OnLayoutChangeListener;)V

        :surface_add
        if-eqz p1, :surface
        invoke-virtual {p1, v0}, Landroid/view/View;->addOnLayoutChangeListener(Landroid/view/View${'$'}OnLayoutChangeListener;)V
        iput-object p1, p0, $SKIP_STATE_CLASS->listenerView:Landroid/view/View;

        :surface
        iget-object v1, p0, $SKIP_STATE_CLASS->buttonView:Landroid/view/View;
        if-eq v1, p2, :button
        if-eqz v1, :button_add
        invoke-virtual {v1, v0}, Landroid/view/View;->removeOnLayoutChangeListener(Landroid/view/View${'$'}OnLayoutChangeListener;)V

        :button_add
        if-eqz p2, :button
        invoke-virtual {p2, v0}, Landroid/view/View;->addOnLayoutChangeListener(Landroid/view/View${'$'}OnLayoutChangeListener;)V
        iput-object p2, p0, $SKIP_STATE_CLASS->buttonView:Landroid/view/View;

        :button
        # The container is watched too: a rotation re-lays out the container even when
        # the surface itself is replaced, and place() needs the fresh height then.
        iget-object v1, p0, $SKIP_STATE_CLASS->listenerContainer:Landroid/view/View;
        if-eq v1, p3, :return
        if-eqz v1, :container_add
        invoke-virtual {v1, v0}, Landroid/view/View;->removeOnLayoutChangeListener(Landroid/view/View${'$'}OnLayoutChangeListener;)V

        :container_add
        if-eqz p3, :return
        invoke-virtual {p3, v0}, Landroid/view/View;->addOnLayoutChangeListener(Landroid/view/View${'$'}OnLayoutChangeListener;)V
        iput-object p3, p0, $SKIP_STATE_CLASS->listenerContainer:Landroid/view/View;

        :return
        return-void
    .end method
""".trimIndent()
