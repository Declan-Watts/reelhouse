import { describe, expect, it, vi } from 'vitest';
import {
  inLibrary,
  NOT_IN_LIBRARY,
  parseMetadataContainer,
  type MediaItem,
} from '../data/plexModels';
import {
  buildTrailerPlaybackUrl,
  parseExtrasContainer,
  selectDiscoverHlsTrailer,
  selectMetadataMp4Trailer,
  trailerGuidIdForMediaItem,
  trailerGuidIdForMetadata,
  TrailerService,
} from '../data/plexTrailers';

describe('plexTrailers', () => {
  it('selects Discover HLS trailer preferring subtype=trailer and AVC/AAC', () => {
    const clips = parseExtrasContainer(
      JSON.stringify({
        MediaContainer: {
          Metadata: [
            {
              type: 'clip',
              subtype: 'behindTheScenes',
              extraType: 5,
              Media: [
                {
                  protocol: 'hls',
                  videoCodec: 'h264',
                  audioCodec: 'aac',
                  Part: [{ key: '/library/metadata/abc/extras/bts/parts/hls.m3u8' }],
                },
              ],
            },
            {
              type: 'clip',
              subtype: 'trailer',
              extraType: 1,
              Media: [
                {
                  protocol: 'hls',
                  videoCodec: 'hevc',
                  audioCodec: 'ac3',
                  Part: [{ key: '/library/metadata/abc/extras/t1/parts/hls.m3u8' }],
                },
                {
                  protocol: 'hls',
                  videoCodec: 'h264',
                  audioCodec: 'aac',
                  Part: [{ key: '/library/metadata/abc/extras/t2/parts/hls-2500.m3u8' }],
                },
                {
                  protocol: 'hls',
                  videoCodec: 'h264',
                  audioCodec: 'aac',
                  Part: [{ key: '/library/metadata/abc/extras/t2/parts/hls.m3u8' }],
                },
              ],
            },
          ],
        },
      }),
    );

    const chosen = selectDiscoverHlsTrailer(clips);
    expect(chosen).toEqual({
      kind: 'hls',
      providerBaseUrl: 'https://discover.provider.plex.tv',
      partKey: '/library/metadata/abc/extras/t2/parts/hls.m3u8',
    });
  });

  it('ignores non-relative or external trailer part keys', () => {
    const clips = parseExtrasContainer(
      JSON.stringify({
        MediaContainer: {
          Metadata: [
            {
              type: 'clip',
              subtype: 'trailer',
              Media: [
                {
                  protocol: 'hls',
                  videoCodec: 'h264',
                  audioCodec: 'aac',
                  Part: [
                    { key: 'https://evil.example/hls.m3u8' },
                    { key: '//evil.example/hls.m3u8' },
                  ],
                },
              ],
            },
          ],
        },
      }),
    );

    expect(selectDiscoverHlsTrailer(clips)).toBeNull();
    expect(() =>
      buildTrailerPlaybackUrl(
        {
          kind: 'hls',
          providerBaseUrl: 'https://discover.provider.plex.tv',
          partKey: '//evil.example/hls.m3u8',
        },
        'fake-token',
      ),
    ).toThrow();
  });

  it('selects Metadata provider MP4 trailer with best codec and bitrate', () => {
    const clips = parseExtrasContainer(
      JSON.stringify({
        MediaContainer: {
          Metadata: [
            {
              type: 'clip',
              subtype: 'trailer',
              extraType: 1,
              Media: [
                {
                  container: 'mp4',
                  videoCodec: 'h264',
                  audioCodec: 'aac',
                  bitrate: 1500,
                  Part: [{ key: '/library/metadata/abc/extras/c1/parts/mp4-1500', container: 'mp4' }],
                },
                {
                  container: 'mp4',
                  videoCodec: 'h264',
                  audioCodec: 'aac',
                  bitrate: 2500,
                  Part: [{ key: '/library/metadata/abc/extras/c1/parts/mp4-2500', container: 'mp4' }],
                },
              ],
            },
          ],
        },
      }),
    );

    const chosen = selectMetadataMp4Trailer(clips);
    expect(chosen).toEqual({
      kind: 'mp4',
      providerBaseUrl: 'https://metadata.provider.plex.tv',
      partKey: '/library/metadata/abc/extras/c1/parts/mp4-2500',
    });

    const playbackUrl = new URL(buildTrailerPlaybackUrl(chosen!, 'account-tok'));
    expect(playbackUrl.origin).toBe('https://metadata.provider.plex.tv');
    expect(playbackUrl.pathname).toBe('/library/metadata/abc/extras/c1/parts/mp4-2500');
    expect(playbackUrl.searchParams.get('X-Plex-Token')).toBe('account-tok');
  });

  it('uses show GUID for episodes and seasons, and item GUID for movies/shows', () => {
    const baseItem: MediaItem = {
      ratingKey: '101',
      type: 'episode',
      title: 'Pilot',
      showTitle: 'Severance',
      summary: '',
      year: 2022,
      contentRating: null,
      seasonNumber: 1,
      episodeNumber: 1,
      durationMs: 0,
      viewOffsetMs: 0,
      artPath: null,
      landscapePath: null,
      posterPath: null,
      grandparentRatingKey: '50',
      guid: 'plex://episode/ep111',
      grandparentGuid: 'plex://show/show999',
      availability: inLibrary('101'),
      onWatchlist: false,
      genres: [],
      libraryAddedAt: null,
      originallyAvailableAt: null,
    };

    expect(trailerGuidIdForMediaItem(baseItem)).toBe('show999');
    expect(trailerGuidIdForMediaItem({ ...baseItem, type: 'season' })).toBe('show999');
    expect(trailerGuidIdForMediaItem({ ...baseItem, grandparentGuid: null })).toBeNull();
    expect(
      trailerGuidIdForMediaItem({
        ...baseItem,
        type: 'movie',
        guid: 'plex://movie/mov777',
        grandparentGuid: null,
      }),
    ).toBe('mov777');
    expect(
      trailerGuidIdForMediaItem({
        ...baseItem,
        type: 'movie',
        ratingKey: 'disc555',
        guid: null,
        grandparentGuid: null,
        availability: NOT_IN_LIBRARY,
      }),
    ).toBe('disc555');

    const epDto = parseMetadataContainer(
      JSON.stringify({
        MediaContainer: {
          Metadata: [
            {
              ratingKey: '101',
              type: 'episode',
              title: 'Pilot',
              guid: 'plex://episode/ep111',
              grandparentGuid: 'plex://show/show999',
            },
          ],
        },
      }),
    )[0]!;
    expect(trailerGuidIdForMetadata(epDto)).toBe('show999');
  });

  it('tries Discover HLS first, falls back to Metadata MP4, and caches hits and misses', async () => {
    const calls: string[] = [];
    const fetchMock = vi.fn(async (input: RequestInfo | URL): Promise<Response> => {
      const url = String(input);
      calls.push(url);
      if (url.includes('discover.provider.plex.tv/library/metadata/hit-hls/extras')) {
        return new Response(
          JSON.stringify({
            MediaContainer: {
              Metadata: [
                {
                  type: 'clip',
                  subtype: 'trailer',
                  Media: [
                    {
                      protocol: 'hls',
                      videoCodec: 'h264',
                      audioCodec: 'aac',
                      Part: [{ key: '/library/metadata/hit-hls/extras/1/parts/hls.m3u8' }],
                    },
                  ],
                },
              ],
            },
          }),
          { status: 200 },
        );
      }
      if (url.includes('metadata.provider.plex.tv/library/metadata/hit-mp4/extras')) {
        return new Response(
          JSON.stringify({
            MediaContainer: {
              Metadata: [
                {
                  type: 'clip',
                  subtype: 'trailer',
                  Media: [
                    {
                      container: 'mp4',
                      videoCodec: 'h264',
                      audioCodec: 'aac',
                      Part: [{ key: '/library/metadata/hit-mp4/extras/2/parts/mp4-2500' }],
                    },
                  ],
                },
              ],
            },
          }),
          { status: 200 },
        );
      }
      return new Response(JSON.stringify({ MediaContainer: { Metadata: [] } }), { status: 200 });
    });

    const service = new TrailerService({ fetchFn: fetchMock as unknown as typeof fetch });

    const hls = await service.resolveTrailer('hit-hls', 'tok', 'cid');
    expect(hls?.kind).toBe('hls');
    expect(calls).toHaveLength(1);

    // Cached hit does not re-fetch
    const hlsAgain = await service.resolveTrailer('hit-hls', 'tok', 'cid');
    expect(hlsAgain).toEqual(hls);
    expect(calls).toHaveLength(1);

    // Discover empty -> falls back to Metadata MP4
    const mp4 = await service.resolveTrailer('hit-mp4', 'tok', 'cid');
    expect(mp4?.kind).toBe('mp4');
    expect(calls).toHaveLength(3);

    // Miss is cached too
    const miss1 = await service.resolveTrailer('no-trailer', 'tok', 'cid');
    expect(miss1).toBeNull();
    const afterMiss1 = calls.length;
    const miss2 = await service.resolveTrailer('no-trailer', 'tok', 'cid');
    expect(miss2).toBeNull();
    expect(calls.length).toBe(afterMiss1);
  });
});
