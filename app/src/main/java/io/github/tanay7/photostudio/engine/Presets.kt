package io.github.tanay7.photostudio.engine

/** A crop shape for the Crop tool. [w] = 0 means free; [w] = -1 means the photo's own shape. */
data class AspectPreset(val label: String, val w: Int, val h: Int) {
    val isFree: Boolean get() = w == 0
    val isOriginal: Boolean get() = w < 0
    fun ratio(originalRatio: Float): Float? = when { isFree -> null; isOriginal -> originalRatio; else -> w.toFloat() / h }

    companion object {
        val Free = AspectPreset("Free", 0, 0)
        val Original = AspectPreset("Original", -1, -1)
        val all = listOf(
            Free, Original, AspectPreset("1:1", 1, 1), AspectPreset("4:5", 4, 5), AspectPreset("3:4", 3, 4),
            AspectPreset("2:3", 2, 3), AspectPreset("9:16", 9, 16), AspectPreset("4:3", 4, 3), AspectPreset("3:2", 3, 2),
            AspectPreset("5:4", 5, 4), AspectPreset("16:9", 16, 9), AspectPreset("1.91:1", 191, 100), AspectPreset("21:9", 21, 9),
            AspectPreset("3:1", 3, 1),
        )
    }
}

enum class PresetGroup(val title: String) {
    Profile("Profile pictures (DP)"), Posts("Posts"), Stories("Stories & status"), Banners("Covers & banners"),
    Video("Thumbnails"), Print("Print, ID & screens"),
}

/**
 * A ready-made output size. Profile pictures are square and shown in a circle by every app, so they are previewed
 * as a circle. Sizes follow the platforms' recommendations as published in 2026 (for WhatsApp, 640 × 640 is the size
 * it keeps; 1080 × 1080 is the high-resolution choice); they can always be changed with Custom.
 */
data class SizePreset(
    val id: String,
    val group: PresetGroup,
    val title: String,
    val width: Int,
    val height: Int,
    val circle: Boolean = false,
    val icon: String = "image",
) {
    val subtitle: String get() = "$width × $height"
}

object SizePresets {
    val all: List<SizePreset> = listOf(
        SizePreset("wa_dp", PresetGroup.Profile, "WhatsApp DP", 640, 640, circle = true, icon = "chat"),
        SizePreset("wa_dp_hd", PresetGroup.Profile, "WhatsApp DP (HD)", 1080, 1080, circle = true, icon = "chat"),
        SizePreset("ig_dp", PresetGroup.Profile, "Instagram DP", 320, 320, circle = true, icon = "camera"),
        SizePreset("ig_dp_hd", PresetGroup.Profile, "Instagram DP (HD)", 1080, 1080, circle = true, icon = "camera"),
        SizePreset("fb_dp", PresetGroup.Profile, "Facebook DP", 320, 320, circle = true, icon = "groups"),
        SizePreset("x_dp", PresetGroup.Profile, "X (Twitter) DP", 400, 400, circle = true, icon = "tag"),
        SizePreset("li_dp", PresetGroup.Profile, "LinkedIn DP", 400, 400, circle = true, icon = "work"),
        SizePreset("yt_dp", PresetGroup.Profile, "YouTube DP", 800, 800, circle = true, icon = "video"),
        SizePreset("tt_dp", PresetGroup.Profile, "TikTok DP", 200, 200, circle = true, icon = "music"),
        SizePreset("th_dp", PresetGroup.Profile, "Threads DP", 320, 320, circle = true, icon = "tag"),

        SizePreset("ig_square", PresetGroup.Posts, "Instagram square", 1080, 1080, icon = "camera"),
        SizePreset("ig_portrait", PresetGroup.Posts, "Instagram portrait 4:5", 1080, 1350, icon = "camera"),
        SizePreset("ig_34", PresetGroup.Posts, "Instagram portrait 3:4", 1080, 1440, icon = "camera"),
        SizePreset("ig_landscape", PresetGroup.Posts, "Instagram landscape", 1080, 566, icon = "camera"),
        SizePreset("fb_post", PresetGroup.Posts, "Facebook post", 1200, 630, icon = "groups"),
        SizePreset("x_post", PresetGroup.Posts, "X (Twitter) post", 1200, 675, icon = "tag"),
        SizePreset("li_post", PresetGroup.Posts, "LinkedIn post", 1200, 627, icon = "work"),
        SizePreset("pin", PresetGroup.Posts, "Pinterest pin", 1000, 1500, icon = "pin"),

        SizePreset("wa_status", PresetGroup.Stories, "WhatsApp status", 1080, 1920, icon = "chat"),
        SizePreset("ig_story", PresetGroup.Stories, "Instagram story / reel", 1080, 1920, icon = "camera"),
        SizePreset("fb_story", PresetGroup.Stories, "Facebook story", 1080, 1920, icon = "groups"),
        SizePreset("tt_video", PresetGroup.Stories, "TikTok cover", 1080, 1920, icon = "music"),

        SizePreset("fb_cover", PresetGroup.Banners, "Facebook cover", 851, 315, icon = "groups"),
        SizePreset("x_header", PresetGroup.Banners, "X (Twitter) header", 1500, 500, icon = "tag"),
        SizePreset("li_banner", PresetGroup.Banners, "LinkedIn banner", 1584, 396, icon = "work"),
        SizePreset("yt_banner", PresetGroup.Banners, "YouTube banner", 2560, 1440, icon = "video"),

        SizePreset("yt_thumb", PresetGroup.Video, "YouTube thumbnail", 1280, 720, icon = "video"),
        SizePreset("hd", PresetGroup.Video, "HD 1080p", 1920, 1080, icon = "video"),
        SizePreset("uhd", PresetGroup.Video, "4K UHD", 3840, 2160, icon = "video"),

        SizePreset("passport", PresetGroup.Print, "Passport 35 × 45 mm", 413, 531, icon = "badge"),
        SizePreset("us_passport", PresetGroup.Print, "US passport 2 × 2 in", 600, 600, icon = "badge"),
        SizePreset("print_4x6", PresetGroup.Print, "Print 4 × 6 in", 1200, 1800, icon = "image"),
        SizePreset("print_5x7", PresetGroup.Print, "Print 5 × 7 in", 1500, 2100, icon = "image"),
        SizePreset("a4", PresetGroup.Print, "A4 (300 dpi)", 2480, 3508, icon = "file"),
    )

    operator fun get(id: String?): SizePreset? = all.firstOrNull { it.id == id }

    /** Long-edge sizes offered under Custom. */
    val longEdges = listOf(720, 1080, 1440, 1600, 2048, 2560, 3840)
    val percents = listOf(10, 25, 33, 50, 75, 100, 150, 200)
}

/** Undo and redo: every committed step keeps the whole edit (they share their unchanged parts). */
data class HistoryEntry(val label: String, val state: EditState)

data class History(val entries: List<HistoryEntry> = listOf(HistoryEntry("Original", EditState())), val index: Int = 0) {
    val current: EditState get() = entries[index].state
    val canUndo: Boolean get() = index > 0
    val canRedo: Boolean get() = index < entries.size - 1

    fun push(label: String, state: EditState, limit: Int = 120): History {
        if (state == current) return this
        val kept = entries.subList(0, index + 1) + HistoryEntry(label, state)
        val trimmed = if (kept.size > limit) listOf(kept.first()) + kept.takeLast(limit - 1) else kept
        return History(trimmed, trimmed.size - 1)
    }

    fun undo() = if (canUndo) copy(index = index - 1) else this
    fun redo() = if (canRedo) copy(index = index + 1) else this
    fun jump(i: Int) = copy(index = i.coerceIn(0, entries.size - 1))
}
