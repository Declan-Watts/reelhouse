import { describe, expect, it, vi } from 'vitest';
import type { PlexStreamDto } from '../data/plexModels';
import { codecLabel, decisionReason, decisionStreamLabel, orderedTracks, playbackMode, postPlayCard, postPlayWindow } from '../ui/player/playerDetails';
import { stepHeldSeek } from '../ui/player/playbackSeek';
import { StreamSelection } from '../ui/player/streamSelection';
import { pollSubtitleTracks } from '../ui/player/subtitleRefresh';

describe('Player 1B', () => {
  it('keeps polling after a transient subtitle metadata failure', async () => {
    vi.useFakeTimers();
    try {
      const refresh = vi.fn<() => Promise<Set<number>>>()
        .mockRejectedValueOnce(new Error('Metadata temporarily unavailable'))
        .mockResolvedValueOnce(new Set([7]))
        .mockResolvedValueOnce(new Set([7, 8]));
      const polling = pollSubtitleTracks(new Set([7]), refresh, new AbortController().signal);
      await vi.runAllTimersAsync();
      expect(await polling).toBe('added');
      expect(refresh).toHaveBeenCalledTimes(3);
    } finally {
      vi.useRealTimers();
    }
  });

  it('distinguishes a failed refresh from a pending import and retries against the same tracks', async () => {
    vi.useFakeTimers();
    try {
      const originalTracks = new Set([7]);
      const { signal } = new AbortController();
      const refresh = vi.fn<() => Promise<Set<number>>>().mockRejectedValue(new Error('Metadata unavailable'));
      const failed = pollSubtitleTracks(originalTracks, refresh, signal);
      await vi.runAllTimersAsync();
      expect(await failed).toBe('failed');
      expect(refresh).toHaveBeenCalledTimes(4);

      refresh.mockResolvedValue(new Set([7]));
      const pending = pollSubtitleTracks(originalTracks, refresh, signal);
      await vi.runAllTimersAsync();
      expect(await pending).toBe('pending');

      refresh.mockResolvedValue(new Set([7, 8]));
      const retried = pollSubtitleTracks(originalTracks, refresh, signal);
      await vi.runAllTimersAsync();
      expect(await retried).toBe('added');
    } finally {
      vi.useRealTimers();
    }
  });

  it('paces repeats, accelerates, keeps the origin on direction changes, and clamps to duration', () => {
    const start = stepHeldSeek(null, 'ArrowRight', false, 0, 30_000, 500_000);
    expect(start?.positionMs).toBe(40_000);
    expect(stepHeldSeek(start, 'ArrowRight', true, 80, 31_000, 500_000)).toBe(start);
    const second = stepHeldSeek(start, 'ArrowRight', true, 1_000, 31_000, 500_000);
    expect(second?.positionMs).toBe(60_000);
    const reverse = stepHeldSeek(second, 'ArrowLeft', false, 2_000, 31_000, 500_000);
    expect(reverse?.positionMs).toBe(30_000);
    expect(stepHeldSeek(reverse, 'ArrowLeft', true, 3_000, 31_000, 500_000)).toMatchObject({ positionMs: 0, origin: 30_000 });
    expect(stepHeldSeek(null, 'ArrowRight', false, 0, 495_000, 500_000)?.positionMs).toBe(500_000);
    expect(stepHeldSeek(null, 'ArrowLeft', true, 3_100, 30_000, 500_000)).toBeNull();
  });

  it('resolves intro, non-final credits, final credits, seek back, and natural end', () => {
    const intro = { type: 'intro', startTimeOffset: 2000, endTimeOffset: 8000, final: false };
    const credits = { type: 'credits', startTimeOffset: 10_000, endTimeOffset: 12_000, final: false };
    const final = { type: 'credits', startTimeOffset: 18_000, endTimeOffset: 20_000, final: true };
    const markers = [final, credits, intro];
    expect(postPlayWindow(markers, 2000, true, false, false).skip).toBe(intro);
    expect(postPlayWindow(markers, 8000, true, false, false).skip).toBeUndefined();
    expect(postPlayWindow(markers, 11_000, true, false, false).skip).toBe(credits);
    expect(postPlayWindow(markers, 18_000, true, false, false).visible).toBe(true);
    expect(postPlayWindow(markers, 22_000, true, false, false).visible).toBe(true);
    expect(postPlayWindow(markers, 17_999, true, false, false).visible).toBe(false);
    expect(postPlayWindow(markers, 18_000, true, false, true).visible).toBe(false);
    expect(postPlayWindow(markers, 20_000, true, true, true).visible).toBe(true);
    expect(postPlayWindow([], 20_000, true, true, false).visible).toBe(true);
    expect(postPlayWindow(markers, 18_000, false, false, false).skip).toBe(final);
  });

  it('chooses the post-play card from next episode state, autoplay, and inactivity', () => {
    expect(postPlayCard(false, true, true, true, false, 0)).toBe('hidden');
    expect(postPlayCard(true, false, false, true, false, 0)).toBe('waiting');
    expect(postPlayCard(true, false, true, true, false, 0)).toBe('no-next');
    expect(postPlayCard(true, true, true, false, false, 0)).toBe('manual');
    expect(postPlayCard(true, true, true, true, true, 0)).toBe('manual');
    expect(postPlayCard(true, true, true, true, false, 2)).toBe('countdown');
    expect(postPlayCard(true, true, true, true, false, 3)).toBe('still-watching');
  });

  it('sorts and labels tracks by playing and device language, with forced tracks last', () => {
    const stream = (id: number, language: string, languageTag: string, title?: string): PlexStreamDto =>
      ({ id, language, languageTag, streamType: 3, selected: false, default: false, codec: 'srt', title });
    const english = stream(1, 'English', 'en-US', 'SDH');
    const spanish = stream(2, 'Spanish', 'es-ES');
    const french = stream(3, 'French', 'fr');
    const forced = { ...stream(4, 'English', 'en-US'), forced: true };
    const duplicate = { ...spanish, id: 5 };
    const rows = orderedTracks([forced, french, spanish, english, duplicate], english, 'es');
    expect(rows.map((row) => row.id)).toEqual([1, 2, 5, 3, 4]);
    expect(rows[0]?.label).toBe('English (US) · SDH');
    expect(rows[4]?.label).toBe('English (US) · Forced');
    expect(rows[1]?.detail).toContain('Track 1');
    expect(rows[2]?.detail).toContain('Track 2');
  });

  it('reports modes from the active path, independently of the cap', () => {
    const output = { direct: false, width: 1280, height: 536 };
    const copy = { streamType: 1, decision: 'copy' };
    const audio = { streamType: 2, decision: 'transcode' };
    const video = { streamType: 1, decision: 'transcode' };
    expect(playbackMode({ ...output, direct: true })).toBe('direct_play');
    expect(playbackMode(output)).toBe('unknown');
    expect(playbackMode({ ...output, decision: { streams: [copy] } })).toBe('direct_stream');
    expect(playbackMode({ ...output, decision: { streams: [copy, audio] } })).toBe('converting_audio');
    expect(playbackMode({ ...output, decision: { streams: [video, audio] } })).toBe('converting_video');
  });

  it('explains Plex decisions with structured stream data and omits absent codecs', () => {
    const copy = { streamType: 1, decision: 'copy', codec: 'h264' };
    const audio = { streamType: 2, decision: 'transcode', codec: 'aac' };
    const burn = { streamType: 3, decision: 'burn' };
    const raw = { transcodeDecisionText: 'Direct play not available; Conversion OK.' };
    expect(decisionReason({ ...raw, streams: [copy, audio] })).toBe('The server is converting the audio for playback.');
    expect(decisionReason({ ...raw, streams: [burn] })).toBe('The server is adding subtitles to the picture.');
    expect(decisionReason({ ...raw, streams: [] })).toBeUndefined();
    expect(decisionStreamLabel(copy.decision, copy.codec)).toBe('H.264 (copied)');
    expect(decisionStreamLabel(audio.decision, audio.codec)).toBe('AAC (converted)');
    expect(codecLabel('avc1.640028')).toBe('H.264');
    expect(codecLabel(' Unknown ')).toBeUndefined();
  });

  it('commits once a source is ready and never compensates a committed selection', async () => {
    const putOld = vi.fn(async () => {});
    const change = new StreamSelection(putOld);
    change.markWritten();
    expect(change.commit()).toBe(true);
    expect(change.commit()).toBe(false);
    expect(change.beginRollback()).toBe(false);
    await change.compensate();
    expect(putOld).not.toHaveBeenCalled();
  });

  it('ignores a late ready event and compensates one successful PUT after rollback', async () => {
    const putOld = vi.fn(async () => {});
    const change = new StreamSelection(putOld);
    expect(change.beginRollback()).toBe(true);
    change.markWritten();
    expect(change.beginRollback()).toBe(false);
    expect(change.commit()).toBe(false);
    await change.compensate();
    change.settle();
    await change.compensate();
    expect(putOld).toHaveBeenCalledOnce();
  });

  it('handles supersession with or without a successful PUT, and leaves failed compensation retryable', async () => {
    const putOld = vi.fn<() => Promise<void>>().mockRejectedValueOnce(new Error('offline')).mockResolvedValue(undefined);
    const change = new StreamSelection(putOld);
    change.settle();
    await change.compensate();
    expect(putOld).not.toHaveBeenCalled();
    change.markWritten();
    expect(change.commit()).toBe(false);
    await expect(change.compensate()).rejects.toThrow('offline');
    await change.compensate();
    expect(putOld).toHaveBeenCalledTimes(2);
  });
});
