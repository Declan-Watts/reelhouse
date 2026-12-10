import { describe, expect, it, vi } from 'vitest';
import {
  parseMetadataContainer,
  type PlexMediaDto,
  type PlexPartDto,
  type SelectedServer,
} from '../data/plexModels';
import {
  availableQualityOptions,
  buildTimelineRequest,
  browserSupportsDirectPlay,
  requireTranscodeDecision,
  directPlayPart,
  directPlayUrl,
  formatStreamLabel,
  getSelectedAudioStreamId,
  getSelectedSubtitleStreamId,
  parseQualityId,
  QUALITY_OPTIONS,
  resolveEffectiveQuality,
  sourceResolutionHeight,
  transcodeDecisionUrl,
  transcodeUrl,
  type TimelineState,
} from '../data/plexPlayback';
import { loadHls } from '../ui/player/loadHls';
import { stepHeldSeek } from '../ui/player/playbackSeek';

const server: SelectedServer = {
  id: 'server-1',
  name: 'Plex Test',
  baseUrl: 'https://plex.example:32400/',
  accessToken: 'fake+token &',
};

const movie = parseMetadataContainer(
  JSON.stringify({
    MediaContainer: {
      Metadata: [
        {
          ratingKey: '789',
          type: 'movie',
          title: 'Test Movie',
          Media: [
            {
              container: 'mkv',
              videoCodec: 'hevc',
              audioCodec: 'ac3',
              Part: [
                {
                  key: '/library/parts/1/file.mkv',
                  container: 'mkv',
                  Stream: [
                    { id: 1, streamType: 1, codec: 'hevc' },
                    { id: 2, streamType: 2, codec: 'ac3', default: true },
                    { id: 3, streamType: 2, codec: 'aac', selected: true },
                    { id: 4, streamType: 3, codec: 'srt', language: 'English' },
                  ],
                },
              ],
            },
          ],
        },
      ],
    },
  }),
)[0]!;

describe('PlexPlaybackTest', () => {
  it('uses selected audio and video streams for direct play', () => {
    const part = movie.media[0]!.parts[0]!;
    const checked: Array<[string, number]> = [];
    const selected = directPlayPart(movie, (codec, type) => {
      checked.push([codec, type]);
      return codec === 'hevc' || codec === 'aac';
    });

    expect(selected).toEqual(part);
    expect(checked).toEqual([
      ['hevc', 1],
      ['aac', 2],
    ]);
    expect(directPlayPart(movie, (codec) => codec !== 'aac')).toBeNull();
    expect(directPlayPart(movie, (codec) => codec !== 'hevc')).toBeNull();
  });

  it('requires compatible container, part, and both codecs', () => {
    const part: PlexPartDto = { key: '/library/parts/2/file', streams: [] };
    const media: PlexMediaDto = { container: 'mp4', videoCodec: 'h264', audioCodec: 'aac', parts: [part] };
    const eligible = (m: PlexMediaDto[]) => directPlayPart({ ...movie, media: m }, () => true);

    for (const container of ['mp4', 'mkv', 'webm', 'ts', 'mpegts', 'mov']) {
      expect(eligible([{ ...media, container }])).toEqual(part);
    }
    expect(eligible([{ ...media, container: 'avi' }])).toBeNull();
    expect(eligible([{ ...media, audioCodec: undefined }])).toBeNull();
    expect(eligible([{ ...media, parts: [] }, media])).toBeNull();
    expect(eligible([{ ...media, parts: [{ ...part, key: '//other.test/file' }] }])).toBeNull();
    expect(eligible([])).toBeNull();
  });

  it('keeps part path and query and encodes token in directPlayUrl', () => {
    const url = new URL(
      directPlayUrl(server, { key: '/library/parts/1/A%20Film.mkv?source=original', streams: [] }),
    );
    expect(url.pathname).toBe('/library/parts/1/A%20Film.mkv');
    expect(url.searchParams.get('source')).toBe('original');
    expect(url.searchParams.get('X-Plex-Token')).toBe(server.accessToken);
  });

  it('encodes metadata path, offset, and session in transcodeUrl', () => {
    const url = new URL(transcodeUrl(server, 'tv & box', 'ep +5', 1_390_999, 'fake/session'));
    expect(url.pathname).toBe('/video/:/transcode/universal/start.m3u8');
    expect(url.searchParams.get('path')).toBe('/library/metadata/ep +5');
    expect(url.searchParams.get('protocol')).toBe('hls');
    expect(url.searchParams.get('directPlay')).toBe('0');
    expect(url.searchParams.get('directStream')).toBe('1');
    expect(url.searchParams.get('offset')).toBe('1390');
    expect(url.searchParams.get('fastSeek')).toBe('1');
    expect(url.searchParams.get('hasMDE')).toBe('1');
    expect(url.searchParams.get('X-Plex-Session-Identifier')).toBe('fake/session');
    expect(url.searchParams.get('session')).toBe('fake/session');
    expect(url.searchParams.get('X-Plex-Client-Identifier')).toBe('tv & box');
    expect(url.searchParams.get('X-Plex-Product')).toBe('Reelhouse');
    expect(url.searchParams.get('X-Plex-Token')).toBe(server.accessToken);

    const neg = new URL(transcodeUrl(server, 'tv', '789', -1_000, 'fake-session'));
    expect(neg.searchParams.get('offset')).toBe('0');
  });

  it('requires approval of HLS even when Plex refuses direct play', () => {
    expect(() => requireTranscodeDecision({
      MediaContainer: { directPlayDecisionCode: 3000, generalDecisionCode: 1001, transcodeDecisionCode: 1001 },
    })).not.toThrow();
    for (const container of [
      { generalDecisionCode: 2000, transcodeDecisionCode: 1001 },
      { generalDecisionCode: 1001, transcodeDecisionCode: 3000 },
      {},
    ]) {
      expect(() => requireTranscodeDecision({ MediaContainer: container })).toThrow();
    }
  });

  it('routes MKV HEVC/EAC3 to HLS and classifies a Dolby Vision Profile 5 refusal', () => {
    vi.stubGlobal('document', { createElement: () => ({ canPlayType: () => '' }) });
    try {
      const media = movie.media[0]!;
      const part: PlexPartDto = {
        ...media.parts[0]!,
        streams: [
          { streamType: 1, codec: 'hevc', default: false, selected: false, forced: false },
          { streamType: 2, codec: 'eac3', default: true, selected: true, forced: false },
        ],
      };
      expect(browserSupportsDirectPlay({ ...movie, media: [{ ...media, parts: [part] }] })).toBeNull();
      const refusal = (text: string) => () => requireTranscodeDecision({
        MediaContainer: {
          generalDecisionCode: 2000, directPlayDecisionCode: 3000, transcodeDecisionCode: 2003,
          transcodeDecisionText: text,
        },
      });
      expect(refusal('File is unplayable. DoVi (Profile 5) color space is not supported.'))
        .toThrow(expect.objectContaining({ unsupportedDolbyVision: true }));
      expect(refusal('File is unplayable.')).toThrow(expect.objectContaining({ unsupportedDolbyVision: false }));
    } finally {
      vi.unstubAllGlobals();
    }
  });

  it('direct plays only when the browser can play the default selected audio and video', () => {
    const canPlayType = vi.fn().mockReturnValue('probably');
    vi.stubGlobal('document', { createElement: () => ({ canPlayType }) });
    try {
      const media = movie.media[0]!;
      const original = media.parts[0]!;
      const mp4 = { ...original, container: 'mp4' };
      expect(browserSupportsDirectPlay({ ...movie, media: [{ ...media, parts: [mp4] }] })).toBeNull();
      const defaultAudio = {
        ...mp4,
        streams: mp4.streams.map((stream) => ({ ...stream, selected: stream.default })),
      };
      expect(browserSupportsDirectPlay({ ...movie, media: [{ ...media, parts: [defaultAudio] }] }))
        .toBe(defaultAudio);
      canPlayType.mockReturnValueOnce('');
      expect(browserSupportsDirectPlay({ ...movie, media: [{ ...media, parts: [defaultAudio] }] }))
        .toBeNull();
    } finally {
      vi.unstubAllGlobals();
    }
  });

  it('loads hls.js and resolves its separate worker URL', async () => {
    const { Hls, workerPath } = await loadHls();
    expect(typeof Hls.isSupported).toBe('function');
    expect(workerPath).toMatch(/hls\.worker[^/]*\.js$/);
  });

  it('caps key repeats and accumulates one clamped seek target', () => {
    const start = stepHeldSeek(null, 'ArrowRight', false, 0, 20_000, 45_000);
    expect(start?.positionMs).toBe(30_000);
    expect(stepHeldSeek(start, 'ArrowRight', true, 109, 20_000, 45_000)).toBe(start);
    const next = stepHeldSeek(start, 'ArrowRight', true, 110, 20_000, 45_000);
    expect(next?.positionMs).toBe(40_000);
    expect(stepHeldSeek(next, 'ArrowRight', true, 220, 20_000, 45_000)?.positionMs).toBe(45_000);
    expect(stepHeldSeek(null, 'ArrowLeft', true, 110, 20_000, 45_000)).toBeNull();
  });

  it('builds timeline request with milliseconds and Plex headers', () => {
    const states: TimelineState[] = ['playing', 'paused', 'stopped'];
    for (const state of states) {
      const req = buildTimelineRequest(
        server,
        'tv',
        'Test Web',
        'fake-session',
        'ep +5',
        state,
        1_390_999,
        2_520_000,
      );
      const url = new URL(req.url);
      expect(url.pathname).toBe('/:/timeline');
      expect(url.searchParams.get('ratingKey')).toBe('ep +5');
      expect(url.searchParams.get('key')).toBe('/library/metadata/ep +5');
      expect(url.searchParams.get('state')).toBe(state);
      expect(url.searchParams.get('time')).toBe('1390999');
      expect(url.searchParams.get('duration')).toBe('2520000');
      expect(url.searchParams.has('X-Plex-Token')).toBe(false);
      expect(req.headers['X-Plex-Client-Identifier']).toBe('tv');
      expect(req.headers['X-Plex-Device-Name']).toBe('Test Web');
      expect(req.headers['X-Plex-Product']).toBe('Reelhouse');
      expect(req.headers['X-Plex-Session-Identifier']).toBe('fake-session');
      expect(req.headers['X-Plex-Token']).toBe(server.accessToken);
    }
  });

  it('defines expected quality tiers and filters by source resolution', () => {
    expect(QUALITY_OPTIONS.map((q) => q.label)).toEqual([
      'Original',
      '1080p (8 Mbps)',
      '720p (4 Mbps)',
      '480p (1.5 Mbps)',
    ]);
    expect(parseQualityId('720p')).toBe('720p');
    expect(parseQualityId('invalid')).toBe('original');
    expect(parseQualityId(null)).toBe('original');

    const withRes = (overrides: Partial<PlexMediaDto>) => ({
      ...movie,
      media: [{ ...movie.media[0]!, ...overrides }],
    });

    // 4K shows all tiers
    const uhd = withRes({ videoResolution: '4k', width: 3840, height: 1600 });
    expect(sourceResolutionHeight(uhd)).toBe(2160);
    expect(availableQualityOptions(uhd).map((q) => q.id)).toEqual([
      'original',
      '1080p',
      '720p',
      '480p',
    ]);

    // 1080p hides 1080p (at or above source)
    const fhd = withRes({ videoResolution: '1080', width: 1920, height: 800 });
    expect(sourceResolutionHeight(fhd)).toBe(1080);
    expect(availableQualityOptions(fhd).map((q) => q.id)).toEqual(['original', '720p', '480p']);
    expect(resolveEffectiveQuality('1080p', fhd)).toBe('original');
    expect(resolveEffectiveQuality('720p', fhd)).toBe('720p');

    // Widescreen 1920x800 without videoResolution string still resolves to 1080
    const wideFhd = withRes({ videoResolution: undefined, width: 1920, height: 800 });
    expect(sourceResolutionHeight(wideFhd)).toBe(1080);
    expect(availableQualityOptions(wideFhd).map((q) => q.id)).toEqual(['original', '720p', '480p']);

    // 720p hides 1080p and 720p
    const hd = withRes({ videoResolution: '720' });
    expect(availableQualityOptions(hd).map((q) => q.id)).toEqual(['original', '480p']);

    // 480p shows only Original
    const sd = withRes({ videoResolution: '480' });
    expect(availableQualityOptions(sd).map((q) => q.id)).toEqual(['original']);

    // Unknown resolution shows all tiers
    const unknown = withRes({ videoResolution: undefined, width: undefined, height: undefined });
    expect(sourceResolutionHeight(unknown)).toBeNull();
    expect(availableQualityOptions(unknown).map((q) => q.id)).toEqual([
      'original',
      '1080p',
      '720p',
      '480p',
    ]);
  });

  it('builds transcode params for quality tiers and subtitle modes', () => {
    const orig = new URL(
      transcodeUrl(server, 'cid', '789', 120_000, 'sess-1', {
        quality: 'original',
        subtitles: 'none',
      }),
    );
    expect(orig.searchParams.get('directPlay')).toBe('0');
    expect(orig.searchParams.get('directStream')).toBe('1');
    expect(orig.searchParams.get('subtitles')).toBe('none');
    expect(orig.searchParams.has('maxVideoBitrate')).toBe(false);
    expect(orig.searchParams.has('videoResolution')).toBe(false);
    expect(orig.searchParams.has('videoQuality')).toBe(false);

    const q1080 = new URL(
      transcodeUrl(server, 'cid', '789', 120_000, 'sess-2', {
        quality: '1080p',
        subtitles: 'burn',
      }),
    );
    expect(q1080.searchParams.get('directPlay')).toBe('0');
    expect(q1080.searchParams.get('directStream')).toBe('0');
    expect(q1080.searchParams.get('maxVideoBitrate')).toBe('8000');
    expect(q1080.searchParams.get('videoResolution')).toBe('1920x1080');
    expect(q1080.searchParams.get('videoQuality')).toBe('60');
    expect(q1080.searchParams.get('subtitles')).toBe('burn');

    const q720 = new URL(
      transcodeUrl(server, 'cid', '789', 0, 'sess-3', { quality: '720p', subtitles: 'none' }),
    );
    expect(q720.searchParams.get('maxVideoBitrate')).toBe('4000');
    expect(q720.searchParams.get('videoResolution')).toBe('1280x720');
    expect(q720.searchParams.get('videoQuality')).toBe('100');

    const q480 = new URL(
      transcodeDecisionUrl(server, 'cid', '789', 30_000, 'sess-4', {
        quality: '480p',
        subtitles: 'burn',
      }),
    );
    expect(q480.pathname).toBe('/video/:/transcode/universal/decision');
    expect(q480.searchParams.get('directPlay')).toBe('0');
    expect(q480.searchParams.get('directStream')).toBe('0');
    expect(q480.searchParams.get('maxVideoBitrate')).toBe('1500');
    expect(q480.searchParams.get('videoResolution')).toBe('720x480');
    expect(q480.searchParams.get('videoQuality')).toBe('60');
    expect(q480.searchParams.get('subtitles')).toBe('burn');
    expect(q480.searchParams.has('X-Plex-Token')).toBe(false);
  });

  it('formats stream labels from extendedDisplayTitle/displayTitle and marks forced tracks', () => {
    expect(
      formatStreamLabel({
        id: 1,
        streamType: 2,
        selected: true,
        default: true,
        extendedDisplayTitle: 'English (AAC 5.1)',
        displayTitle: 'English',
      }),
    ).toBe('English (AAC 5.1)');

    expect(
      formatStreamLabel({
        id: 2,
        streamType: 3,
        selected: false,
        default: false,
        forced: true,
        displayTitle: 'English (SRT)',
      }),
    ).toBe('English (SRT) (Forced)');

    expect(
      formatStreamLabel({
        id: 3,
        streamType: 3,
        selected: false,
        default: false,
        forced: true,
        extendedDisplayTitle: 'English (SRT Forced)',
      }),
    ).toBe('English (SRT Forced)');

    expect(
      formatStreamLabel({
        id: 5,
        streamType: 2,
        selected: false,
        default: false,
        extendedDisplayTitle: '(English EAC3 5.1 + Atmos)',
      }),
    ).toBe('English EAC3 5.1 + Atmos');

    expect(
      formatStreamLabel({
        id: 4,
        streamType: 2,
        selected: false,
        default: false,
        language: 'Japanese',
        codec: 'eac3',
      }),
    ).toBe('Japanese (EAC3)');

    expect(
      formatStreamLabel({
        id: 5,
        streamType: 3,
        selected: false,
        default: false,
        forced: true,
      }),
    ).toBe('Unknown (Forced)');
  });

  it('parses part id and detects selected audio and subtitle streams', () => {
    const parsed = parseMetadataContainer(
      JSON.stringify({
        MediaContainer: {
          Metadata: [
            {
              ratingKey: '42',
              type: 'movie',
              title: 'Sample',
              Media: [
                {
                  videoResolution: '1080',
                  Part: [
                    {
                      id: 9901,
                      key: '/library/parts/9901/file.mkv',
                      Stream: [
                        { id: 10, streamType: 2, default: true, selected: false, displayTitle: 'English' },
                        { id: 11, streamType: 2, selected: true, extendedDisplayTitle: 'French (AC3 5.1)' },
                        { id: 20, streamType: 3, forced: true, selected: true, displayTitle: 'English (PGS)' },
                      ],
                    },
                  ],
                },
              ],
            },
          ],
        },
      }),
    )[0]!;

    expect(parsed.media[0]?.parts[0]?.id).toBe(9901);
    expect(getSelectedAudioStreamId(parsed)).toBe(11);
    expect(getSelectedSubtitleStreamId(parsed)).toBe(20);
  });
});
