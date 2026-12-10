import { expect, it } from 'vitest';
import { itemShowProgress, itemWatchState, metadataToMediaItem, parseMetadataContainer } from '../data/plexModels';
import { parseApprovedDecision, previewThumbnailUrl } from '../data/playbackMetadata';

it('decodes observed Dune metadata and synthetic edge cases', () => {
  const [movie, show, episode] = parseMetadataContainer(fixture);
  expect(movie).toMatchObject({
    rating: 9.2, audienceRating: 9.5, ratingImage: 'rottentomatoes://image.rating.ripe',
    directors: [{ tag: 'Denis Villeneuve' }], writers: [{ tag: 'Jon Spaihts' }],
    roles: [{ id: '41' }], clearLogoPath: '/image/logo', markers: [],
  });
  expect(movie!.chapters).toHaveLength(17);
  expect(movie!.chapters?.[1]).toMatchObject({ id: movie!.chapters?.[0]?.id, startTimeOffset: 555237, thumb: '/chapter/1' });
  expect(itemWatchState(metadataToMediaItem(movie!))).toEqual({ kind: 'inProgress', offset: 199000, duration: 10016200 });
  const part = movie!.media[0]!.parts[0]!;
  expect(part.streams).toMatchObject([
    { colorTrc: 'bt709' }, { selected: true, channels: 6, languageTag: 'en-US' },
    { forced: true, hearingImpaired: false }, { hearingImpaired: true },
  ]);
  expect(show).toMatchObject({ rating: 0, audienceRatingImage: 'themoviedb://image.rating', childCount: 4 });
  expect(itemShowProgress(metadataToMediaItem(show!))).toEqual({ viewed: 3, total: 192 });
  expect(episode!.rating).toBeUndefined();
  expect(episode!.audienceRating).toBeUndefined();
  expect(episode!.markers?.[1]?.final).toBe(true);
  const indexedPart = episode!.media[0]!.parts[0]!;
  expect(indexedPart.streams[0]?.doviPresent).toBe(true);
  const server = { id: 'fixture', name: 'Fixture', baseUrl: 'https://example.invalid', accessToken: 'fake' };
  expect(previewThumbnailUrl(server, part, 10_000)).toBeNull();
  expect(previewThumbnailUrl(server, indexedPart, 10_000)).toContain('/library/parts/23/indexes/sd/10000');
});

it('keeps output and stream decisions from the A1-approved response', () => {
  const body = { MediaContainer: { transcodeDecisionCode: 1001, directPlayDecisionCode: 2000,
    transcodeDecisionText: 'Approved', Metadata: [{ Media: [{ width: 1280, height: 720,
      Part: [{ decision: 'transcode', Stream: [{ streamType: 2, decision: 'copy', codec: 'eac3' }] }] }] }] } };
  expect(parseApprovedDecision(body)).toMatchObject({
    width: 1280, height: 720, containerDecision: 'transcode',
    streams: [{ streamType: 2, decision: 'copy', codec: 'eac3' }],
  });
});

const fixture = `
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
`;
