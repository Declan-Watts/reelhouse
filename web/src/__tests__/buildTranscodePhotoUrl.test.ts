import { describe, expect, it } from 'vitest';
import { buildTranscodePhotoUrl } from '../data/plexModels';

describe('buildTranscodePhotoUrl', () => {
  it('encodes relative server paths with token and size', () => {
    const url = buildTranscodePhotoUrl(
      'https://192-168-1-50.example.plex.direct:32400/',
      '/library/metadata/9001/thumb/111',
      'fake-token',
      280,
      420,
    );
    expect(url).toBe(
      'https://192-168-1-50.example.plex.direct:32400/photo/:/transcode?width=280&height=420&minSize=1&upscale=1&url=%2Flibrary%2Fmetadata%2F9001%2Fthumb%2F111&X-Plex-Token=fake-token',
    );
    expect(buildTranscodePhotoUrl('https://server.invalid', null, 'fake-token', 280, 420)).toBeNull();
  });

  it('resizes metadata-static.plex.tv URLs via images.plex.tv without leaking the server token', () => {
    const poster = buildTranscodePhotoUrl(
      'https://server.invalid',
      'https://metadata-static.plex.tv/1/gracenote/poster.jpg',
      'super-secret-server-token',
      300,
      450,
    );
    expect(poster).toBe(
      'https://images.plex.tv/photo?size=medium-360&scale=1&url=https%3A%2F%2Fmetadata-static.plex.tv%2F1%2Fgracenote%2Fposter.jpg',
    );
    expect(poster).not.toContain('super-secret-server-token');

    expect(
      buildTranscodePhotoUrl('', 'https://metadata-static.plex.tv/1/gracenote/tile.jpg', 't', 400, 192),
    ).toBe(
      'https://images.plex.tv/photo?size=large-480&scale=1&url=https%3A%2F%2Fmetadata-static.plex.tv%2F1%2Fgracenote%2Ftile.jpg',
    );
    expect(
      buildTranscodePhotoUrl('', 'https://metadata-static.plex.tv/1/gracenote/land.jpg', 't', 560, 316),
    ).toBe(
      'https://images.plex.tv/photo?size=large-720&scale=1&url=https%3A%2F%2Fmetadata-static.plex.tv%2F1%2Fgracenote%2Fland.jpg',
    );
    expect(
      buildTranscodePhotoUrl('', 'https://metadata-static.plex.tv/1/gracenote/hero.jpg', 't', 1280, 720),
    ).toBe(
      'https://images.plex.tv/photo?size=large-1280&scale=1&url=https%3A%2F%2Fmetadata-static.plex.tv%2F1%2Fgracenote%2Fhero.jpg',
    );
    expect(
      buildTranscodePhotoUrl('', 'https://metadata-static.plex.tv/1/gracenote/uhd.jpg', 't', 1920, 1080),
    ).toBe('https://metadata-static.plex.tv/1/gracenote/uhd.jpg');
  });

  it('rewrites image.tmdb.org original URLs to sized paths without leaking the server token', () => {
    const poster = buildTranscodePhotoUrl(
      'https://server.invalid',
      'https://image.tmdb.org/t/p/original/poster.jpg',
      'super-secret-server-token',
      300,
      450,
    );
    expect(poster).toBe('https://image.tmdb.org/t/p/w342/poster.jpg');
    expect(poster).not.toContain('super-secret-server-token');

    expect(
      buildTranscodePhotoUrl('', 'https://image.tmdb.org/t/p/original/poster.jpg', 't', 480, 720),
    ).toBe('https://image.tmdb.org/t/p/w500/poster.jpg');
    expect(
      buildTranscodePhotoUrl('', 'https://image.tmdb.org/t/p/original/art.jpg', 't', 600, 338),
    ).toBe('https://image.tmdb.org/t/p/w780/art.jpg');
    expect(
      buildTranscodePhotoUrl('', 'https://image.tmdb.org/t/p/original/art.jpg', 't', 1280, 720),
    ).toBe('https://image.tmdb.org/t/p/w1280/art.jpg');
    expect(
      buildTranscodePhotoUrl('', 'https://image.tmdb.org/t/p/w500/already.jpg', 't', 300, 450),
    ).toBe('https://image.tmdb.org/t/p/w500/already.jpg');
  });

  it('leaves unknown hosts, tokenized URLs, and non-positive widths untouched', () => {
    expect(
      buildTranscodePhotoUrl('https://server.invalid', 'https://example.invalid/poster.jpg', 'secret', 300, 450),
    ).toBe('https://example.invalid/poster.jpg');
    expect(
      buildTranscodePhotoUrl('', 'https://metadata-static.plex.tv/1/x.jpg?X-Plex-Token=abc', 'secret', 300, 450),
    ).toBe('https://metadata-static.plex.tv/1/x.jpg?X-Plex-Token=abc');
    expect(
      buildTranscodePhotoUrl('', 'https://image.tmdb.org/t/p/original/poster.jpg', 'secret', 0, 0),
    ).toBe('https://image.tmdb.org/t/p/original/poster.jpg');
  });
});
