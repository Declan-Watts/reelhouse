package dev.wattz.plexui.ui.player

/**
 * How often the player samples its position. The visible HUD moves the bar; when it is hidden only
 * skip markers, Up Next and the exit position read the sample, so it can be coarser.
 */
internal fun progressSampleIntervalMs(hudVisible: Boolean): Long = if (hudVisible) 250L else 500L

/** While playing, the HUD hides after this long without a remote press (owner, 1.0.15). */
internal const val PlayerHudIdleMs = 5_000L

/**
 * Media3 holds its buffer in Java heap. Its default byte target is about 137 MiB, which a 128 to
 * 192 MB TV heap cannot spare. Cap the target to a quarter of the app heap, between 16 and 64 MiB.
 */
internal fun playbackTargetBufferBytes(memoryClassMb: Int): Int =
    (memoryClassMb / 4).coerceIn(16, 64) * 1024 * 1024

/** Drops software decoders when a hardware decoder can play the same type; keeps all otherwise. */
internal fun <T> preferHardwareDecoders(decoders: List<T>, softwareOnly: (T) -> Boolean): List<T> =
    decoders.filterNot(softwareOnly).ifEmpty { decoders }

/** Name rules from Media3's MediaCodecUtil, for API 28 where MediaCodecInfo.isSoftwareOnly is missing. */
internal fun isSoftwareCodecName(name: String): Boolean {
    val lower = name.lowercase()
    if (lower.startsWith("arc.")) return false
    return lower.startsWith("omx.google.") || lower.startsWith("omx.ffmpeg.") ||
        (lower.startsWith("omx.sec.") && ".sw." in lower) ||
        lower == "omx.qcom.video.decoder.hevcswvdec" ||
        lower.startsWith("c2.android.") || lower.startsWith("c2.google.") ||
        (!lower.startsWith("omx.") && !lower.startsWith("c2."))
}

internal data class DecoderEntry(val types: List<String>, val softwareOnly: Boolean)

/**
 * MIME types eligible for direct play. Video types need a hardware decoder, because a software
 * decode of HEVC, VP9 or AV1 stutters on a TV box where a Plex transcode would not. A device that
 * reports no hardware video decoder at all (an emulator) keeps every type.
 */
internal fun directPlayDecoderTypes(decoders: List<DecoderEntry>): Set<String> {
    fun isVideo(type: String) = type.startsWith("video/")
    val anyHardwareVideo = decoders.any { entry -> !entry.softwareOnly && entry.types.any(::isVideo) }
    return decoders.flatMap { entry ->
        entry.types.filter { !isVideo(it) || !anyHardwareVideo || !entry.softwareOnly }
    }.toSet()
}
