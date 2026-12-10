package dev.wattz.plexui

import dev.wattz.plexui.data.*
import org.junit.Assert.*
import org.junit.Test

class DMetadataTest {
    @Test fun decodesObservedMovieAndSyntheticEdgeCases() {
        val (movie, show, episode) = parseMetadataContainer(FIXTURE)
        assertEquals(9.2, movie.rating)
        assertEquals(9.5, movie.audienceRating)
        assertEquals("rottentomatoes://image.rating.ripe", movie.ratingImage)
        assertEquals("41", movie.roles.single().id)
        assertEquals("Denis Villeneuve", movie.directors.single().tag)
        assertEquals("Jon Spaihts", movie.writers.single().tag)
        assertEquals("/image/logo", movie.toMediaItem().clearLogoPath)
        assertEquals(17, movie.chapters.size)
        assertEquals(555237L, movie.chapters[1].startTimeOffset)
        assertEquals(movie.chapters[0].id, movie.chapters[1].id)
        assertEquals("/chapter/1", movie.chapters[1].thumb)
        assertTrue(movie.markers.isEmpty())
        assertEquals(WatchState.InProgress(199000, 10016200), movie.toMediaItem().watchState)
        val (video, audio, forced, sdh) = movie.media.single().parts.single().streams
        assertEquals("bt709", video.colorTrc)
        assertTrue(audio.selected)
        assertEquals(6, audio.channels)
        assertTrue(audio.profile!!.contains("atmos"))
        assertEquals("en-US", audio.languageTag)
        assertTrue(forced.forced)
        assertFalse(forced.hearingImpaired)
        assertTrue(sdh.hearingImpaired)
        assertEquals(0.0, show.rating)
        assertEquals("themoviedb://image.rating", show.audienceRatingImage)
        assertEquals(ShowProgress(3, 192), show.toMediaItem().showProgress)
        assertEquals(4, show.toMediaItem().childCount)
        assertEquals("fixture-season", episode.toMediaItem().parentRatingKey)
        assertEquals(WatchState.Watched, episode.watchState)
        assertNull(episode.rating)
        assertNull(episode.audienceRating)
        assertTrue(episode.markers.last().final)
        assertTrue(episode.media.single().parts.single().streams.single().doviPresent)
        val server = SelectedServer("fixture", "Fixture", "https://example.invalid", "fake")
        assertNull(previewThumbnailUrl(server, movie.media.single().parts.single(), 10000))
        assertTrue(previewThumbnailUrl(server, episode.media.single().parts.single(), 10000)!!
            .contains("/library/parts/23/indexes/sd/10000"))
    }

    @Test fun readsApprovedDecisionDetailsAndPartitionsArtworkKeys() {
        val body = """{"MediaContainer":{"transcodeDecisionCode":1001,"directPlayDecisionCode":2000,
            "transcodeDecisionText":"Approved","Metadata":[{"Media":[{"width":1280,"height":720,
            "Part":[{"decision":"transcode","Stream":[{"streamType":2,"decision":"copy","codec":"eac3"}]}]}]}]}}"""
        val decision = parseApprovedDecision(body)
        assertEquals(1280, decision.width)
        assertEquals("transcode", decision.containerDecision)
        assertEquals(TranscodeStreamDecision(2, "copy", "eac3"), decision.streams.single())
        val key = plexArtworkCacheKey("https://example.invalid/photo?X-Plex-Token=fake-one")!!
        assertFalse(key.contains("fake-one"))
        assertFalse(key.contains("X-Plex-Token"))
        assertNotEquals(key, plexArtworkCacheKey("https://example.invalid/photo?X-Plex-Token=fake-two"))
    }

    private companion object {
        val FIXTURE = """
            {"MediaContainer":{"Metadata":[
            {"ratingKey":"3791","title":"Dune: Part Two","type":"movie","viewCount":1,"viewOffset":199000,"duration":10016200,
             "rating":9.2,"audienceRating":9.5,"ratingImage":"rottentomatoes://image.rating.ripe","audienceRatingImage":"rottentomatoes://image.rating.upright",
             "Role":[{"id":41,"tag":"Fixture Actor","role":"Fixture Character","thumb":"/credits/41"}],
             "Director":[{"tag":"Denis Villeneuve"}],"Writer":[{"tag":"Jon Spaihts"}],
             "Image":[{"type":"coverPoster","url":"/image/poster"},{"type":"clearLogo","url":"/image/logo"}],
             "Chapter":[{"id":5055,"startTimeOffset":16,"endTimeOffset":555237,"thumb":"/chapter/0"},
                        {"id":5055,"startTimeOffset":555237,"endTimeOffset":1289930,"thumb":"/chapter/1"},
                        {"id":5055,"startTimeOffset":1289930,"endTimeOffset":1771040,"thumb":"/chapter/2"},
                        {"id":5055,"startTimeOffset":1771040,"endTimeOffset":2408920,"thumb":"/chapter/3"},
                        {"id":5055,"startTimeOffset":2408920,"endTimeOffset":3040930,"thumb":"/chapter/4"},
                        {"id":5055,"startTimeOffset":3040930,"endTimeOffset":3634150,"thumb":"/chapter/5"},
                        {"id":5055,"startTimeOffset":3634150,"endTimeOffset":4194540,"thumb":"/chapter/6"},
                        {"id":5055,"startTimeOffset":4194540,"endTimeOffset":4780500,"thumb":"/chapter/7"},
                        {"id":5055,"startTimeOffset":4780500,"endTimeOffset":5439950,"thumb":"/chapter/8"},
                        {"id":5055,"startTimeOffset":5439950,"endTimeOffset":5946090,"thumb":"/chapter/9"},
                        {"id":5055,"startTimeOffset":5946090,"endTimeOffset":6575880,"thumb":"/chapter/10"},
                        {"id":5055,"startTimeOffset":6575880,"endTimeOffset":7180450,"thumb":"/chapter/11"},
                        {"id":5055,"startTimeOffset":7180450,"endTimeOffset":7824630,"thumb":"/chapter/12"},
                        {"id":5055,"startTimeOffset":7824630,"endTimeOffset":8330299,"thumb":"/chapter/13"},
                        {"id":5055,"startTimeOffset":8330299,"endTimeOffset":8659260,"thumb":"/chapter/14"},
                        {"id":5055,"startTimeOffset":8659260,"endTimeOffset":9465820,"thumb":"/chapter/15"},
                        {"id":5055,"startTimeOffset":9465820,"endTimeOffset":10016200,"thumb":"/chapter/16"}],
             "Media":[{"videoResolution":"1080","videoCodec":"h264","audioCodec":"eac3","bitrate":12595,"audioChannels":6,"audioProfile":"dolby digital plus + dolby atmos","Part":[{"id":22,"key":"/parts/22","Stream":[
             {"streamType":1,"codec":"h264","colorTrc":"bt709","profile":"high","languageTag":"en-US","displayTitle":"1080p"},
             {"streamType":2,"codec":"eac3","selected":true,"channels":6,"profile":"dolby digital plus + dolby atmos","languageTag":"en-US","displayTitle":"English (EAC3 5.1 + Atmos)"},
             {"streamType":3,"codec":"srt","selected":true,"forced":true,"languageTag":"en-US","displayTitle":"English Forced"},
             {"streamType":3,"codec":"srt","hearingImpaired":true,"languageTag":"en-US","displayTitle":"English SDH","title":"SDH"}]}]}]},
            {"ratingKey":"fixture-show","title":"Fixture Show","type":"show","leafCount":192,"viewedLeafCount":3,"childCount":4,"rating":0,"ratingImage":"rottentomatoes://image.rating.rotten","audienceRating":7.8,"audienceRatingImage":"themoviedb://image.rating","tagline":"Fixture tagline","studio":"Fixture studio"},
            {"ratingKey":"fixture-episode","title":"Fixture Episode","type":"episode","parentRatingKey":"fixture-season","grandparentRatingKey":"fixture-show","viewCount":1,
             "Marker":[{"type":"intro","startTimeOffset":5000,"endTimeOffset":40000},{"type":"credits","startTimeOffset":200000,"endTimeOffset":220000,"final":true}],
             "Media":[{"Part":[{"id":23,"indexes":"sd","Stream":[{"streamType":1,"DOVIPresent":true,"colorTrc":"smpte2084"}]}]}]}
            ]}}
        """.trimIndent()
    }
}
