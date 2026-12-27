package app.serifu.core

/**
 * Every numeric threshold in the Serifu build spec. Tuning changes live here,
 * not as inline literals scattered through the pipeline.
 */
object Tuning {
    const val REF_UNIT_DIVISOR = 1080f

    const val SETTLE_DELAY_DEFAULT_MS = 450
    const val SETTLE_DELAY_MIN_MS = 250
    const val SETTLE_DELAY_MAX_MS = 1000
    const val SETTLE_DELAY_STEP_MS = 50

    const val MIN_SCREENSHOT_INTERVAL_API_30_MS = 1050L
    const val MIN_SCREENSHOT_INTERVAL_API_33_MS = 350L
    const val API_SCREENSHOT_INTERVAL_BREAK = 33
    const val CAPTURE_INTERNAL_ERROR_RETRY_MS = 500L
    const val CAPTURE_MAX_RETRIES = 1

    const val OFFSCREEN_SAFE_MS = 50L
    const val FRAME_COMMIT_TIMEOUT_MS = 48L
    const val SELF_DETECT_LATIN_LINES = 2
    const val SELF_DETECT_PREFIX_CHARS = 12
    const val SELF_DETECT_MIN_MATCH_CHARS = 4

    const val SECURE_BLACK_MEAN_MAX = 6f
    const val SECURE_BLACK_STDDEV_MAX = 3f

    const val FINGERPRINT_COLS = 32
    const val FINGERPRINT_ROWS = 56
    const val SAME_PAGE_MAD = 2.0f
    /** Localized cell luma delta that indicates moved/changed content on sparse pages. */
    const val SAME_PAGE_CELL_DIFF_THRESHOLD = 16
    /** Max unmasked cells allowed to exceed [SAME_PAGE_CELL_DIFF_THRESHOLD] for a cache hit. */
    const val SAME_PAGE_MAX_CHANGED_CELLS = 8
    const val STATUS_BAR_MASK_FRACTION = 0.04f
    const val NAV_BAR_MASK_FRACTION = 0.05f
    const val PAGE_CACHE_SIZE = 12
    const val SCROLL_REUSE_WINDOW_MS = 10_000L
    const val SCROLL_COARSE_FRACTION = 0.6f
    const val SCROLL_FINE_RADIUS_ROWS = 8
    const val LUMA_PYRAMID_QUARTER = 4
    const val LUMA_PYRAMID_TINY = 16
    // Coarse (1/16) rows per fine (1/4) row. Derived, not coincidentally 4.
    const val SCROLL_FINE_SCALE = LUMA_PYRAMID_TINY / LUMA_PYRAMID_QUARTER
    const val SCROLL_ACCEPT_MAD = 3.0f
    const val SCROLL_MIN_OVERLAP_FRACTION = 0.5f
    /** Minimum mean absolute deviation from overlap mean luma to trust a scroll offset. */
    const val SCROLL_MIN_TEXTURE_MAD = 4.0f
    /** Far-away coarse offsets must be at least this much worse than the best offset. */
    const val SCROLL_DISTINCT_RATIO = 1.5f
    const val SCROLL_DISTINCT_DELTA = 2.0f
    const val SCROLL_DISTINCT_MIN_SEP_ROWS = 4
    const val SCROLL_DX_SEARCH_COLS = 4
    const val SHIFT_PREVIEW_ONSCREEN_FRACTION = 0.85f

    const val OCR_LONG_SIDE_MAX_PX = 2400
    /** Frames at least this long get a half-scale rescue OCR pass (below). */
    const val OCR_RESCUE_MIN_LONG_SIDE_PX = 1000
    const val OCR_RESCUE_SCALE = 0.5f
    /** Rescue lines must look like missed giants: char size at least this multiple of the primary median. */
    const val OCR_RESCUE_MIN_CHAR_RATIO = 1.8f
    /** Native-res tile rescue (portrait frames): tile size, overlap, and its ratio gate. */
    const val OCR_RESCUE_TILE_PX = 512
    const val OCR_RESCUE_TILE_OVERLAP_PX = 128
    const val OCR_RESCUE_TILE_MIN_CHAR_RATIO = 1.5f
    /**
     * Tiles are cut from a frame at most this wide on its short side, so the
     * pass costs and sees the same on every panel: a 20:9 phone page is 8
     * tiles, where native 1440 px tiles would be 32, each half as wide
     * relative to the page.
     */
    const val OCR_RESCUE_TILE_FRAME_SHORT_PX = 720
    const val LINE_MIN_SIZE_REF_UNITS = 10f
    const val LINE_MIN_CONFIDENCE = 0.35f
    const val ROTATED_ANGLE_DEG = 8f
    const val VERTICAL_ASPECT = 1.35f
    const val VERTICAL_RETILE_CONFIDENCE = 0.6f
    const val VERTICAL_RETILE_COUNT_MISMATCH = 0.4f
    const val VERTICAL_RETILE_GAP_FRACTION = 0.02f
    const val VERTICAL_RETILE_CELL_SPACING = 0.25f
    const val VERTICAL_RETILE_CONFIDENCE_GAIN = 0.1f
    /** Minimum luma contrast from background to count a pixel as glyph ink during retiling. */
    const val VERTICAL_RETILE_INK_DELTA = 64
    /** Quiet margin around retiled strips so ML Kit does not clip edge glyphs. */
    const val VERTICAL_RETILE_STRIP_PAD_FACTOR = 0.35f
    /** Upscale small vertical strips to at least this height before re-OCR. */
    const val VERTICAL_RETILE_MIN_STRIP_HEIGHT_PX = 48

    const val SIZE_COMPAT_RATIO = 1.8f
    const val VERTICAL_GAP_X_FACTOR = 1.85f
    const val VERTICAL_OVERLAP_Y = 0.30f
    const val HORIZONTAL_GAP_Y_FACTOR = 1.65f
    const val HORIZONTAL_OVERLAP_X = 0.30f
    const val UNKNOWN_CENTER_FACTOR = 1.5f
    const val INK_WALL_BG_PERCENTILE = 0.70f
    const val INK_WALL_RAY_LOW = 0.25f
    const val INK_WALL_RAY_MID = 0.50f
    const val INK_WALL_RAY_HIGH = 0.75f
    const val INK_DELTA = 0.35f
    const val BG_TOLERANCE = 0.12f
    const val INK_RUN_REF_UNITS = 1.5f
    const val OTHER_RUN_MIN = 3
    const val INK_WALL_RAY_HITS_REQUIRED = 2
    const val SAMPLE_RING_PX = 3
    const val PILL_MASK_RING_PX = 4
    const val PILL_OVERLAP_DROP_FRACTION = 0.50f
    /** Full-res luma contrast delta for reinforcing 1–2 px bubble walls at quarter scale. */
    const val WALL_FULL_RES_DELTA = 0.30f
    /** Minimum contrasting pixels in a 4x4 block to block quarter-scale flood-fill. */
    const val WALL_FULL_RES_MIN_PIXELS = 2
    /** Or total soft contrast (deltas >= 0.7*soft) in a 4x4 block to block fill: seals thin gray outlines. */
    const val WALL_FULL_RES_SUM_MIN = 0.75f
    /** Max per-channel RGB delta from modal interior before blocking flood on tinted bubbles. */
    const val WALL_CHROMA_MAX_DELTA = 44

    const val FURIGANA_SIZE_RATIO = 0.6f
    const val FURIGANA_GAP_FACTOR = 0.6f
    const val FURIGANA_OVERLAP = 0.8f

    const val LINE_GROUP_OVERLAP = 0.5f
    const val READING_BAND_FRACTION = 0.15f
    const val BUBBLE_MERGE_LETTERING_OVERLAP = 0.35f
    const val BUBBLE_MERGE_PATCH_OVERLAP = 0.40f
    const val BUBBLE_MERGE_FALLBACK_OVERLAP = 0.50f

    const val REGION_EXPAND_CHAR_FACTOR = 3f
    const val REGION_EXPAND_UNION_FACTOR = 0.5f
    const val LEAK_PERIMETER_FRACTION = 0.25f
    const val LETTERING_MIDDLE_HEIGHT_FRACTION = 0.70f
    const val LETTERING_SHRINK_FRACTION = 0.06f
    /** Rows narrower than this fraction of the median width are a tail, not the body. */
    const val TAIL_WIDTH_RATIO = 0.72f
    /** Pull the clean in from the detected wall so the balloon outline survives. */
    const val CLEAN_WALL_INSET_PX = 1.25f
    /** Extra inset for rectangular caption boxes so their ruled frame stays crisp. */
    const val CAPTION_BORDER_INSET_PX = 2.0f
    /** How far the clean may reach past the mask to cover antialiased glyph edges. */
    const val CLEAN_COVER_PAD_PX = 3
    /** Same-colour stroke, in frame pixels, that hides the quarter-scale stair. */
    const val CLEAN_FEATHER_PX = 2f
    /** Density-scaled feather width for organic bubble cleans. */
    const val CLEAN_FEATHER_DP = 1.2f
    const val PATCH_PAD_DP = 4f
    /** Lines thinner than this carry no reliable stroke shapes to grow. */
    const val INK_COVER_MIN_GLYPH_PX = 8
    /** Least luma difference (0-255) between lettering and background to trace strokes. */
    const val INK_COVER_MIN_CONTRAST = 60
    /** How far past an OCR box, in glyph sizes, a cut-off stroke may reach. */
    const val INK_COVER_SNAP_FACTOR = 0.45f
    /** Glyphs a vertical column may gain at each end. */
    const val INK_COVER_MAX_EXTRA_GLYPHS = 4
    /** Luma difference (0-255) from the local background that counts as a stroke to erase. */
    const val ERASE_INK_DELTA = 16
    /** Local grain (0-255) up to which a background counts as plain, not screentone. */
    const val ERASE_QUIET_GRAIN = 5
    /** Above this area the coarse background patch is used instead. */
    const val ERASE_MAX_PIXELS = 1_600_000L
    /** Largest search area, in pixels, for balloons that close right around their text. */
    const val SNUG_MAX_PIXELS = 400_000L
    /** Largest share of the frame a balloon interior may take up; past that it is open page. */
    const val BALLOON_MAX_FRAME_FRACTION = 0.15f
    /** Most empty paper a balloon may hold per area of lettering. */
    const val BALLOON_MAX_PAPER_PER_INK = 40L
    /** Slant up to which lettering in a balloon still counts as dialogue, not a sound effect. */
    const val BALLOON_MAX_TILT_DEG = 25f
    /** Lines of one balloon farther apart than this, in glyph sizes, are separate texts. */
    const val BALLOON_TEXT_REACH = 2.5f
    /** Size ratio beyond which lines of one balloon are separate texts. */
    const val BALLOON_TEXT_SIZE_RATIO = 2.5f
    /** A balloon that narrows to less than this share between two texts has a lobe for each. */
    const val BALLOON_WAIST_RATIO = 0.6f
    /** Share of a balloon interior that may drift in tone before it is shading, not paper. */
    const val REGION_SHADED_FRACTION = 0.12f
    const val REGION_SHADED_DELTA = 0.045f
    /** Below this ring stddev, FREE_TEXT sits on clean paper/solid tone rather than busy art. */
    const val FREE_TEXT_UNIFORM_STDDEV_MAX = 0.10f
    /** Soft concentric feather halo width around FREE_TEXT patches. */
    const val FREE_TEXT_FEATHER_DP = 7f
    /** Subtle contrast halo stroke around FREE_TEXT over textured art. */
    const val FREE_TEXT_HALO_STROKE_DP = 1.6f
    /** Reference short-side dp for resolution-independent book baking density. */
    const val BOOK_REFERENCE_SHORT_DP = 360f

    const val FILL_SAMPLE_COUNT = 64
    const val RING_SAMPLE_COUNT = 48
    const val RING_LUMA_PERCENTILE = 0.75f
    const val TEXT_LUMINANCE_SPLIT = 0.45f
    const val FILL_ALPHA = 255
    const val DIALOGUE_RING_STDDEV_MAX = 0.10f
    const val CAPTION_FILL_RATIO = 0.92f
    const val SFX_RING_STDDEV_MIN = 0.18f
    const val SFX_SIZE_FACTOR = 2.5f
    const val INK_ARGB = 0xFF16140F.toInt()
    const val PAPER_ARGB = 0xFFF3EEE3.toInt()

    const val LUMA_R = 54
    const val LUMA_G = 183
    const val LUMA_B = 19

    const val CHAR_BUDGET_MIN = 8
    const val CHAR_BUDGET_REFERENCE_SP = 12f
    const val CHAR_BUDGET_FACTOR = 0.85f
    const val TRANSLATION_CACHE_SIZE = 1000
    const val TRANSLATOR_IDLE_MS = 600_000L
    const val PREVIOUS_PAGE_CONTEXT_LINES = 8
    const val MLKIT_PACK_APPROX_BYTES = 30L * 1024 * 1024
    /**
     * `downloadModelIfNeeded` waits forever when Wi-Fi is required and absent.
     * Past this, the page would stay in the source language with no explanation.
     */
    const val MLKIT_DOWNLOAD_TIMEOUT_MS = 30_000L
    /**
     * A pack the user asked for is about 30 MB, so 30 s would report a timeout
     * on any connection slower than 8 Mbit/s while the download is still running.
     */
    const val MLKIT_PACK_DOWNLOAD_TIMEOUT_MS = 600_000L
    /**
     * A mask this many times the text's own box has flooded the page.
     * A real balloon stays well under it; painting the page covers the art.
     */
    const val REGION_MASK_AREA_FACTOR = 12f
    /** Per-bubble cap once this language pair has completed one translation. */
    const val MLKIT_TRANSLATE_TIMEOUT_MS = 4_000L
    /**
     * First inference after the pack is on disk also loads the model.
     * Four seconds returns the source line, which then looks like a translation.
     */
    const val MLKIT_TRANSLATE_COLD_TIMEOUT_MS = 90_000L
    /** Page-level cap across sequential cold-budget bubbles (first-run model load). */
    const val MLKIT_PAGE_COLD_TIMEOUT_MS = 120_000L
    const val AI_REMOTE_TIMEOUT_MS = 30_000L
    const val PROMPT_MAX_BUBBLES_PER_REQUEST = 20
    const val PROMPT_MAX_SRC_CHARS = 400
    const val LLM_RESPONSE_MAX_CHARS = 262_144
    const val LLM_TRANSLATION_LENGTH_FACTOR = 4

    /** Bergamot decode config. Beam 1 + int8 keeps page latency low. */
    const val BERGAMOT_BEAM_SIZE = 1
    const val BERGAMOT_MAX_LENGTH_BREAK = 128
    const val BERGAMOT_MINI_BATCH_WORDS = 1024
    const val BERGAMOT_WORKSPACE_MB = 128
    const val BERGAMOT_MAX_LENGTH_FACTOR = 2.0
    const val BERGAMOT_GEMM_PRECISION = "int8shiftAlphaAll"
    const val BERGAMOT_CATALOG_CACHE_MS = 6 * 60 * 60 * 1000L
    /** Small JSON: a stuck socket must not outlive cancellation by minutes. */
    const val BERGAMOT_CATALOG_TIMEOUT_MS = 30_000L
    const val BERGAMOT_DOWNLOAD_TIMEOUT_MS = 120_000L
    const val BERGAMOT_TRANSLATE_TIMEOUT_MS = 30_000L
    const val BERGAMOT_LOAD_TIMEOUT_MS = 90_000L
    const val BERGAMOT_PIVOT_LANGUAGE = "en"
    const val EMPTY_PAGE_RETRY_WINDOW_MS = 3_000L
    const val EMPTY_PAGE_RETRY_MAX = 2
    const val EMPTY_PAGE_RETRY_FIRST_MS = 800L
    const val EMPTY_PAGE_RETRY_SECOND_MS = 1_600L

    const val MIN_FONT_SP_DEFAULT = 9
    const val MAX_FONT_SP_DEFAULT = 22
    const val MIN_FONT_SP_FLOOR = 8
    const val MIN_FONT_SP_CEILING = 14
    const val MAX_FONT_SP_FLOOR = 16
    const val MAX_FONT_SP_CEILING = 28
    const val FIT_MAX_ITERATIONS = 7
    const val FIT_EPSILON_PX = 0.5f
    const val LINE_SPACING_MULTIPLIER = 0.95f
    const val OVERFLOW_WIDTH_FRACTION = 0.20f
    const val OVERFLOW_HEIGHT_FRACTION = 0.30f
    const val ABSOLUTE_MIN_FONT_SP = 8
    const val EMERGENCY_MIN_FONT_SP = 6
    const val COLLISION_MIN_GAP_DP = 6f
    const val LETTER_SPACING_CAPS = 0.035f
    const val LETTER_SPACING_DIALOGUE = 0.012f
    const val LETTER_SPACING_SHOUT = 0.06f
    const val BALLOON_LEADING_OPEN = 1.0f
    const val BALLOON_LEADING_STACKED = 0.92f
    const val BALLOON_LEADING_TIGHT = 0.88f
    const val DIALOGUE_CORNER_DP = 14f
    const val CAPTION_CORNER_DP = 2f
    const val PATCH_EDGE_STROKE_DP = 1.5f
    const val PATCH_EDGE_STROKE_ALPHA = 128
    const val OVERLAP_OUTLINE_FRACTION = 0.10f
    const val OVERLAP_OUTLINE_DP = 1f
    const val OVERLAP_OUTLINE_CONTRAST = 0.15f
    const val OVERFLOW_GROW_STEP = 1.1f
    const val OVERFLOW_GROW_MAX_STEPS = 24
    const val GLYPH_AREA_FACTOR = 0.5f
    const val TAG_CORNER_DP = 6f
    const val TAG_PAD_VERTICAL_DP = 4f
    const val TAG_PAD_HORIZONTAL_DP = 8f
    const val SFX_MIN_SP = 11
    const val SFX_MAX_SP = 14
    const val SFX_ANGLE_CLAMP_DEG = 12f
    const val SFX_OUTLINE_STROKE_DP = 3.5f
    const val SFX_OUTLINE_FONT_RATIO = 0.24f
    const val SFX_OUTLINE_MIN_DP = 2.0f
    const val SFX_OUTLINE_MAX_DP = 5.5f
    const val SHOW_FADE_MS = 90
    const val UPGRADE_CROSSFADE_MS = 150
    const val PEEK_HIDE_MS = 80
    /** Finger-down to first real scroll; hide lettering if no non-zero delta arrives. */
    const val SCROLL_HIDE_GRACE_MS = 80L
    const val PEEK_SHOW_MS = 120
    const val HUD_DISMISS_MS = 6_000L
    const val HUD_WIDTH_DP = 264
    const val HUD_ROW_HEIGHT_DP = 44
    const val HUD_ENTRANCE_MS = 120
    const val HUD_EXIT_MS = 80
    const val PILL_IDLE_DELAY_MS = 3_000L
    const val PILL_ALPHA_FADE_MS = 120
    const val PILL_SIZE_DP = 44
    const val PILL_OFFSCREEN_DP = 10
    const val PILL_TOUCH_EXTEND_DP = 8
    const val PILL_RING_DP = 2.0f
    const val PILL_RING_INSET_DP = 3
    const val PILL_BREATHE_PERIOD_MS = 2_400
    const val PILL_BREATHE_STOP_MS = 10_000L
    const val PILL_SPINNER_TURN_MS = 900
    const val PILL_DRAG_SCALE = 1.06f
    const val PILL_SPRING_STIFFNESS = 800f
    const val PILL_SPRING_DAMPING = 0.75f
    const val PILL_IDLE_ALPHA_DEFAULT = 0.55f
    const val PILL_IDLE_ALPHA_MIN = 0.3f
    const val PILL_IDLE_ALPHA_MAX = 1.0f
    const val PILL_Y_FRACTION_DEFAULT = 0.62f
    const val TOOLTIP_DISMISS_MS = 4_000L

    /** Welcome, then Languages, Accessibility, and Reader apps. */
    const val ONBOARDING_STEPS = 4

    fun minScreenshotIntervalMs(sdkInt: Int): Long =
        if (sdkInt >= API_SCREENSHOT_INTERVAL_BREAK) {
            MIN_SCREENSHOT_INTERVAL_API_33_MS
        } else {
            MIN_SCREENSHOT_INTERVAL_API_30_MS
        }

    fun emptyPageRetryDelayMs(attemptIndex: Int): Long = when (attemptIndex) {
        0 -> EMPTY_PAGE_RETRY_FIRST_MS
        else -> EMPTY_PAGE_RETRY_SECOND_MS
    }

    fun snapSettleDelay(ms: Int): Int {
        val clamped = ms.coerceIn(SETTLE_DELAY_MIN_MS, SETTLE_DELAY_MAX_MS)
        val steps = (clamped - SETTLE_DELAY_MIN_MS + SETTLE_DELAY_STEP_MS / 2) / SETTLE_DELAY_STEP_MS
        return (SETTLE_DELAY_MIN_MS + steps * SETTLE_DELAY_STEP_MS)
            .coerceIn(SETTLE_DELAY_MIN_MS, SETTLE_DELAY_MAX_MS)
    }

    fun snapMinFontSp(sp: Int): Int = sp.coerceIn(MIN_FONT_SP_FLOOR, MIN_FONT_SP_CEILING)

    fun snapMaxFontSp(sp: Int): Int = sp.coerceIn(MAX_FONT_SP_FLOOR, MAX_FONT_SP_CEILING)

    fun snapPillIdleAlpha(alpha: Float): Float = alpha.coerceIn(PILL_IDLE_ALPHA_MIN, PILL_IDLE_ALPHA_MAX)

    fun snapPillYFraction(fraction: Float): Float = fraction.coerceIn(0f, 1f)

    fun refUnit(frameWidth: Int, frameHeight: Int): Float =
        minOf(frameWidth, frameHeight) / REF_UNIT_DIVISOR
}
