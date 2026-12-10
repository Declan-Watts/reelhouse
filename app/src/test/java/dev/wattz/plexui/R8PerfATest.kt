package dev.wattz.plexui

import dev.wattz.plexui.ui.player.DecoderEntry
import dev.wattz.plexui.ui.player.directPlayDecoderTypes
import dev.wattz.plexui.ui.player.isSoftwareCodecName
import dev.wattz.plexui.ui.player.playbackTargetBufferBytes
import dev.wattz.plexui.ui.player.preferHardwareDecoders
import dev.wattz.plexui.ui.player.progressSampleIntervalMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class R8PerfATest {
    private val mib = 1024 * 1024

    @Test
    fun lowMemoryTvUsesFlagOrHeapAt192OrLess() {
        assertTrue(isLowMemoryTv(lowRamDevice = true, memoryClassMb = 512))
        assertTrue(isLowMemoryTv(lowRamDevice = false, memoryClassMb = 192))
        assertTrue(isLowMemoryTv(lowRamDevice = false, memoryClassMb = 128))
        assertFalse(isLowMemoryTv(lowRamDevice = false, memoryClassMb = 256))
    }

    @Test
    fun imageDecodesLeaveCoresForUi() {
        assertEquals(1, imageDecodeParallelism(1))
        assertEquals(1, imageDecodeParallelism(2))
        assertEquals(2, imageDecodeParallelism(4))
        assertEquals(2, imageDecodeParallelism(8))
        assertEquals(1, imageDecodeParallelism(4, lowMemory = true))
        assertEquals(1, imageDecodeParallelism(8, lowMemory = true))
    }

    @Test
    fun playbackBufferIsAQuarterOfHeapBetween16And64Mib() {
        assertEquals(16 * mib, playbackTargetBufferBytes(48))
        assertEquals(32 * mib, playbackTargetBufferBytes(128))
        assertEquals(48 * mib, playbackTargetBufferBytes(192))
        assertEquals(64 * mib, playbackTargetBufferBytes(512))
    }

    @Test
    fun progressSamplesSlowerWhileHudHidden() {
        assertEquals(250L, progressSampleIntervalMs(hudVisible = true))
        assertEquals(500L, progressSampleIntervalMs(hudVisible = false))
    }

    @Test
    fun hardwareDecodersWinWhenPresent() {
        data class Codec(val name: String, val software: Boolean)
        val hw = Codec("OMX.amlogic.hevc.decoder.awesome", false)
        val sw = Codec("c2.android.hevc.decoder", true)
        assertEquals(listOf(hw), preferHardwareDecoders(listOf(sw, hw)) { it.software })
        assertEquals(listOf(sw), preferHardwareDecoders(listOf(sw)) { it.software })
    }

    @Test
    fun softwareCodecNamesMatchMedia3Rules() {
        assertTrue(isSoftwareCodecName("c2.android.av1.decoder"))
        assertTrue(isSoftwareCodecName("OMX.google.h264.decoder"))
        assertTrue(isSoftwareCodecName("OMX.SEC.vp8.sw.dec"))
        assertTrue(isSoftwareCodecName("libdav1d"))
        assertFalse(isSoftwareCodecName("OMX.amlogic.avc.decoder.awesome"))
        assertFalse(isSoftwareCodecName("c2.mtk.hevc.decoder"))
        assertFalse(isSoftwareCodecName("arc.foo"))
    }

    @Test
    fun directPlayNeedsHardwareVideoButKeepsAudio() {
        val types = directPlayDecoderTypes(listOf(
            DecoderEntry(listOf("video/avc", "video/hevc"), softwareOnly = false),
            DecoderEntry(listOf("video/av01", "video/avc"), softwareOnly = true),
            DecoderEntry(listOf("audio/opus"), softwareOnly = true),
        ))
        assertEquals(setOf("video/avc", "video/hevc", "audio/opus"), types)
    }

    @Test
    fun deviceWithoutHardwareVideoKeepsSoftwareTypes() {
        val types = directPlayDecoderTypes(listOf(
            DecoderEntry(listOf("video/avc", "video/av01"), softwareOnly = true),
            DecoderEntry(listOf("audio/mp4a-latm"), softwareOnly = true),
        ))
        assertEquals(setOf("video/avc", "video/av01", "audio/mp4a-latm"), types)
    }
}
