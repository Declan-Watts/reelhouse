import { describe, expect, it } from 'vitest';
import {
  audioToast,
  availabilityLabel,
  formatCount,
  formatDate,
  formatEndsAt,
  formatEpisodeCode,
  formatEpisodeJoined,
  formatMediaBadges,
  formatPosition,
  formatRating,
  formatRemainingPosition,
  formatRuntime,
  formatSeasonName,
  formatSeasonWatched,
  formatTimeLeft,
  formatTrackLabel,
  isSdhSubtitleStream,
  lastPositionLine,
  membershipLabel,
  saveActionLabel,
  moviePrimaryAction,
  playbackModeLabel,
  playingInSeconds,
  QUALITY_OPTIONS,
  reconnectingAt,
  resumedAtToast,
  showHeadingLine,
  showPrimaryAction,
  showProgressLabel,
  subtitlesToast,
  switchFailedMessage,
  Vocabulary,
} from '../ui/kit/vocabulary';
import { formatOffset } from '../ui/detail/detailFormat';

/** Shared parity case table matching app/src/test/java/dev/wattz/plexui/VocabularyTest.kt. */
describe('vocabulary parity', () => {
  it('formats state labels and primary actions', () => {
    expect(availabilityLabel('available')).toBe('On your server');
    expect(availabilityLabel('missing')).toBe('Not on your server');
    expect(availabilityLabel('unknown_pending')).toBe('Checking your server');
    expect(availabilityLabel('unknown_failed')).toBe("Couldn't check your server");

    expect(membershipLabel('member')).toBe('Saved');
    expect(membershipLabel('not_member')).toBe('Watchlist');
    expect(membershipLabel('unknown')).toBeNull();
    expect(saveActionLabel(false, true)).toBe('Watchlist');
    expect(saveActionLabel(false, false)).toBe('Download');
    expect(saveActionLabel(true, false)).toBe('Saved');
    expect(Vocabulary.TOAST_DOWNLOAD_SAVED).toBe(
      "Added to your watchlist. It plays here once it's on your server.",
    );

    expect(showProgressLabel(3, 192, 6)).toBe('3 of 192 watched');
    expect(showProgressLabel(10, 10, 1)).toBe('Watched');
    expect(showProgressLabel(0, 30, 3)).toBe('3 seasons');
    expect(showProgressLabel(0, 10, 1)).toBe('1 season');
    expect(showProgressLabel(0, 0, null)).toBeNull();

    expect(moviePrimaryAction(false)).toBe('Play');
    expect(moviePrimaryAction(true)).toBe('Resume');
    expect(Vocabulary.START_OVER).toBe('Start over');

    expect(showPrimaryAction('in_progress', 'S1 E4')).toBe('Resume S1 E4');
    expect(showPrimaryAction('next_unwatched', 'S1 E5')).toBe('Play S1 E5');
    expect(showPrimaryAction('never_started', 'S1 E1')).toBe('Play S1 E1');
    expect(showPrimaryAction('all_watched', 'S1 E1')).toBe('Play S1 E1');

    expect(showHeadingLine('in_progress', 'S1 E4', 'Lovesick Danny')).toBe(
      'Continue S1 E4 · Lovesick Danny',
    );
    expect(showHeadingLine('next_unwatched', 'S1 E5', 'Title')).toBe('Next up S1 E5 · Title');
    expect(showHeadingLine('never_started', 'S1 E1', 'Pilot')).toBe(
      'Start watching S1 E1 · Pilot',
    );
    expect(showHeadingLine('all_watched', 'S1 E1', 'Pilot')).toBe('Watched · Play from S1 E1');
  });

  it('formats runtime, time left, positions, dates, episodes and counts', () => {
    expect(formatRuntime(166 * 60_000)).toBe('2h 46m');
    expect(formatRuntime(120 * 60_000)).toBe('2h');
    expect(formatRuntime(43 * 60_000)).toBe('43 min');
    expect(formatRuntime(0)).toBeNull();
    expect(formatRuntime(30_000)).toBeNull();

    expect(formatTimeLeft(163 * 60_000)).toBe('2h 43m left');
    expect(formatTimeLeft(49 * 60_000)).toBe('49 min left');
    expect(formatTimeLeft(35_000)).toBe('Less than 1 min left');
    expect(formatTimeLeft(0)).toBeNull();

    expect(formatPosition((56 * 60 + 20) * 1000)).toBe('56:20');
    expect(formatPosition((3600 + 50 * 60 + 36) * 1000)).toBe('1:50:36');
    expect(formatOffset((3600 + 50 * 60 + 36) * 1000)).toBe('1:50:36');
    expect(formatRemainingPosition((3600 + 50 * 60 + 36) * 1000)).toBe('-1:50:36');

    expect(formatEndsAt(22, 7, false)).toBe('Ends at 10:07 pm');
    expect(formatEndsAt(22, 7, true)).toBe('Ends at 22:07');
    expect(formatEndsAt(0, 5, false)).toBe('Ends at 12:05 am');

    expect(formatEpisodeCode(1, 4)).toBe('S1 E4');
    expect(formatEpisodeCode(0, 2)).toBe('Special 2');
    expect(formatEpisodeJoined('S1 E4', 'Lovesick Danny')).toBe('S1 E4 · Lovesick Danny');
    expect(formatSeasonName(1)).toBe('Season 1');
    expect(formatSeasonName(0)).toBe('Specials');
    expect(formatSeasonWatched(3, 13)).toBe('3 of 13 watched');
    expect(formatSeasonWatched(0, 0)).toBeNull();

    expect(formatDate('2016-05-24')).toBe('24 May 2016');
    expect(formatDate('2024-01-05T12:00:00Z')).toBe('5 Jan 2024');
    expect(formatDate('not-a-date')).toBeNull();

    expect(formatCount(1, 'movie', 'movies')).toBe('1 movie');
    expect(formatCount(487, 'movie', 'movies')).toBe('487 movies');
    expect(formatCount(178, 'unwatched show', 'unwatched shows')).toBe('178 unwatched shows');
  });

  it('formats playback labels, tracks and media badges', () => {
    expect(QUALITY_OPTIONS).toHaveLength(4);
    expect(QUALITY_OPTIONS[0]?.label).toBe('Original');
    expect(QUALITY_OPTIONS[1]?.label).toBe('Limit to 1080p');
    expect(playbackModeLabel('direct_play')).toBe('Direct play');
    expect(playbackModeLabel('direct_stream')).toBe('Direct stream');
    expect(playbackModeLabel('converting_audio')).toBe('Converting audio');
    expect(playbackModeLabel('converting_video')).toBe('Converting video');
    expect(playbackModeLabel('unknown')).toBe('Unknown');
    expect(switchFailedMessage('English')).toBe("Couldn't switch. Back on English.");

    expect(
      formatTrackLabel({ language: 'English', region: 'US', forced: true, sdh: true }),
    ).toEqual({ label: 'English (US)', chips: ['Forced', 'SDH'] });

    expect(isSdhSubtitleStream(true, null, null)).toBe(true);
    expect(isSdhSubtitleStream(false, 'English SDH', null)).toBe(true);
    expect(isSdhSubtitleStream(false, null, 'English (CC)')).toBe(true);
    expect(isSdhSubtitleStream(false, 'English', 'English (SRT)')).toBe(false);

    expect(
      formatMediaBadges({
        videoResolution: '4k',
        doviPresent: true,
        colorTrc: 'smpte2084',
        audioProfile: 'truehd atmos',
        audioChannels: 8,
        hasSdhSubtitle: true,
      }),
    ).toEqual(['4K', 'Dolby Vision', 'Dolby Atmos', '7.1', 'CC']);

    expect(
      formatMediaBadges({
        videoResolution: '1080',
        doviPresent: false,
        colorTrc: 'smpte2084',
        audioChannels: 6,
        hasSdhSubtitle: false,
      }),
    ).toEqual(['1080p', 'HDR10', '5.1']);

    expect(
      formatMediaBadges({ videoResolution: '720', colorTrc: 'arib-std-b67' }),
    ).toEqual(['720p', 'HDR']);

    expect(playingInSeconds(8)).toBe('Playing in 8 s');
    expect(reconnectingAt((56 * 60 + 20) * 1000)).toBe('At 56:20.');
    expect(lastPositionLine((56 * 60 + 20) * 1000)).toBe('Last position 56:20.');
    expect(subtitlesToast('English (SDH)')).toBe('Subtitles: English (SDH)');
    expect(audioToast('English')).toBe('Audio: English');
    expect(resumedAtToast((43 * 60 + 10) * 1000)).toBe('Resumed at 43:10');
  });

  it('formats ratings including sourced zero and omits unknown or absent values', () => {
    expect(formatRating('rottentomatoes://image.rating.ripe', 9.2)).toEqual({
      kind: 'critic_ripe',
      valueText: '92%',
      sourceLabel: 'Critics',
    });
    expect(formatRating('rottentomatoes://image.rating.upright', 9.5)).toEqual({
      kind: 'audience_upright',
      valueText: '95%',
      sourceLabel: 'Audience',
    });
    expect(formatRating('rottentomatoes://image.rating.rotten', 0)).toEqual({
      kind: 'critic_rotten',
      valueText: '0%',
      sourceLabel: 'Critics',
    });
    expect(formatRating('imdb://image.rating', 7.8)).toEqual({
      kind: 'imdb',
      valueText: 'IMDb 7.8',
      sourceLabel: null,
    });
    expect(formatRating('themoviedb://image.rating', 7.8)).toEqual({
      kind: 'tmdb',
      valueText: 'TMDB 7.8',
      sourceLabel: 'Audience',
    });
    expect(formatRating('rottentomatoes://image.rating.ripe', null)).toBeNull();
    expect(formatRating('unknown://rating', 8.5)).toBeNull();
  });
});
