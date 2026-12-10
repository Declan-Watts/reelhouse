package dev.wattz.plexui.ui.player

import android.content.Context
import android.media.MediaCodecList
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioCapabilities

@OptIn(UnstableApi::class)
internal class DeviceCodecs private constructor(
    private val supported: Set<String>, private val audio: AudioCapabilities?,
) {
    companion object {
        private val decoderTypes by lazy {
            directPlayDecoderTypes(
                MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                    .filterNot { it.isEncoder }
                    .map { info ->
                        val software = if (Build.VERSION.SDK_INT >= 29) info.isSoftwareOnly else isSoftwareCodecName(info.name)
                        DecoderEntry(info.supportedTypes.map { it.lowercase() }, software)
                    },
            )
        }

        fun snapshot(context: Context): DeviceCodecs {
            val audio = runCatching {
                AudioCapabilities.getCapabilities(context, AudioAttributes.DEFAULT, null)
            }.getOrNull()
            return DeviceCodecs(decoderTypes, audio)
        }
    }

    fun supports(codec: String, streamType: Int, channels: Int?): Boolean {
        val mime = when (streamType) {
            1 -> when (codec) {
                "h264", "avc" -> "video/avc"
                "h265", "hevc" -> "video/hevc"
                "av1" -> "video/av01"
                "vp8" -> "video/x-vnd.on2.vp8"
                "vp9" -> "video/x-vnd.on2.vp9"
                "mpeg2video", "mpeg2" -> "video/mpeg2"
                "mpeg4" -> "video/mp4v-es"
                "vc1" -> "video/wvc1"
                else -> null
            }

            2 -> when (codec) {
                "aac" -> "audio/mp4a-latm"
                "ac3" -> "audio/ac3"
                "eac3" -> "audio/eac3"
                "dca", "dts" -> "audio/vnd.dts"
                "dts-hd", "dtshd" -> "audio/vnd.dts.hd"
                "truehd" -> "audio/true-hd"
                "mp2" -> "audio/mpeg-L2"
                "mp3" -> "audio/mpeg"
                "opus" -> "audio/opus"
                "vorbis" -> "audio/vorbis"
                "flac" -> "audio/flac"
                "alac" -> "audio/alac"
                else -> null
            }

            else -> null
        }
        if (mime == null) return false
        if (mime in supported) return true
        if (streamType != 2) return false
        val format = Format.Builder().setSampleMimeType(mime).apply {
            channels?.takeIf { it > 0 }?.let(::setChannelCount)
        }.build()
        return audio?.isPassthroughPlaybackSupported(format, AudioAttributes.DEFAULT) == true
    }
}
