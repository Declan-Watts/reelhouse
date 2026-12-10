import { useEffect, useRef, useState } from 'react';
import {
  buildTranscodePhotoUrl,
  isMetadataWatched,
  metadataToMediaItem,
  type PlexMetadataDto,
  type SelectedServer,
} from '../../data/plexModels';
import type { PlexSeason } from '../../data/plexShow';
import { trackPointerHover } from '../../nav/spatialNav';
import { ProgressStrip } from '../components/BadgeComponents';
import { KitButton } from '../kit/Controls';
import { FallbackTile } from '../kit/FallbackTile';
import { CheckIcon, MoreIcon } from '../kit/Icons';
import { SkeletonBlock, SkeletonGroup } from '../kit/Loading';
import { useReducedMotion } from '../kit/reducedMotion';
import { formatDate, formatRuntime, formatTimeLeft, Vocabulary } from '../kit/vocabulary';
import { TitleCopy } from './titleCopy';
import { episodeRowInfo, formatEpisodeHeading, pickSeasonAnchorEpisode, seasonChipLabel } from './titleLogic';
import { TITLE_SETTLE_MS } from './TitlePanes';

interface EpisodesPaneProps {
  seasons: readonly PlexSeason[];
  selectedSeasonKey: string | null;
  anchoredEpisodeKey: string | null;
  upNextKey: string | null;
  isLoading: boolean;
  error: string | null;
  server: SelectedServer;
  onSelectSeason: (seasonKey: string) => void;
  onFocusEpisode: (episode: PlexMetadataDto) => void;
  onPlay: (ratingKey: string, fromStart: boolean) => void;
  onEpisodeOptions: (episode: PlexMetadataDto) => void;
  onRetry: () => void;
}

/**
 * T3 episode list in the Episodes pane: season chips "S1 · 3/13" that switch on focus after the
 * settle, then a vertical list of rows opening at the next episode. Enter plays; M or the context
 * menu key opens the episode options. Phone (<= 640 px) keeps its touch list with a More button.
 */
export function EpisodesPane({
  seasons,
  selectedSeasonKey,
  anchoredEpisodeKey,
  upNextKey,
  isLoading,
  error,
  server,
  onSelectSeason,
  onFocusEpisode,
  onPlay,
  onEpisodeOptions,
  onRetry,
}: EpisodesPaneProps) {
  const reducedMotion = useReducedMotion();
  const settleRef = useRef<number | null>(null);
  const listRef = useRef<HTMLDivElement | null>(null);

  const selected =
    seasons.find((s) => s.metadata.ratingKey === selectedSeasonKey) ?? seasons[0] ?? null;
  const anchorEp =
    (selected &&
      (selected.episodes.find((ep) => ep.ratingKey === anchoredEpisodeKey) ??
        pickSeasonAnchorEpisode(selected))) ??
    null;
  const selectedKey = selected?.metadata.ratingKey ?? null;

  useEffect(
    () => () => {
      if (settleRef.current !== null) window.clearTimeout(settleRef.current);
    },
    [],
  );

  // Open the list at the next episode (one row of context above it), with no scroll animation.
  useEffect(() => {
    const list = listRef.current;
    if (!list || !anchorEp) return;
    const row = list.querySelector<HTMLElement>(`[data-episode-key="${anchorEp.ratingKey}"]`);
    const prev = row?.previousElementSibling as HTMLElement | null;
    list.scrollTop = Math.max(0, (prev ?? row)?.offsetTop ?? 0);
    // Only when the season changes; focus moves keep their own scroll.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [selectedKey]);

  if (isLoading && seasons.length === 0) {
    return (
      <SkeletonGroup delayMs={150} className="title-episodes-skeleton">
        <SkeletonBlock width="96px" height="34px" radius="var(--r-chip)" />
        <SkeletonBlock width="100%" height="72px" radius="var(--r-card)" />
        <SkeletonBlock width="100%" height="72px" radius="var(--r-card)" />
        <SkeletonBlock width="100%" height="72px" radius="var(--r-card)" />
      </SkeletonGroup>
    );
  }

  if (error && seasons.length === 0) {
    return (
      <div className="title-inline-error">
        <span className="t-body-large">{error}</span>
        <KitButton
          label={Vocabulary.RETRY}
          variant="primary"
          focusId="detail-tab-anchor"
          upTarget="detail-active-tab"
          onClick={onRetry}
        />
      </div>
    );
  }

  if (!selected) return null;

  const hasChips = seasons.length > 1;
  const rowUpTarget = hasChips ? 'detail-season-picker' : 'detail-active-tab';
  const firstKey = selected.episodes[0]?.ratingKey;

  const scheduleSeason = (key: string) => {
    if (settleRef.current !== null) window.clearTimeout(settleRef.current);
    if (key === selectedKey) return;
    if (reducedMotion) {
      onSelectSeason(key);
      return;
    }
    settleRef.current = window.setTimeout(() => {
      settleRef.current = null;
      onSelectSeason(key);
    }, TITLE_SETTLE_MS);
  };

  return (
    <div className="title-episodes" data-title-zone="content">
      <div className="title-season-line">
        {hasChips ? (
          <div className="horizontal-row title-season-chips" data-focus-row="detail-seasons" data-scroll-row="true">
            {seasons.map((season) => {
              const isSelected = season.metadata.ratingKey === selectedKey;
              return (
                <button
                  key={season.metadata.ratingKey}
                  type="button"
                  className={`kit-chip${isSelected ? ' is-selected' : ''}`}
                  aria-pressed={isSelected}
                  data-focusable="true"
                  data-focus-id={isSelected ? 'detail-season-picker' : `season-${season.metadata.ratingKey}`}
                  data-focus-up="detail-active-tab"
                  data-focus-down="detail-tab-anchor"
                  onFocus={() => scheduleSeason(season.metadata.ratingKey)}
                  onClick={() => {
                    if (settleRef.current !== null) window.clearTimeout(settleRef.current);
                    onSelectSeason(season.metadata.ratingKey);
                  }}
                  onPointerMove={trackPointerHover}
                >
                  <span>{seasonChipLabel(season)}</span>
                </button>
              );
            })}
          </div>
        ) : (
          <span className="title-season-single">{seasonChipLabel(selected)}</span>
        )}
        <span className="title-episode-hint">{TitleCopy.EPISODE_HINT}</span>
      </div>

      <div key={selectedKey} ref={listRef} className="title-episode-list title-pane-swap" data-scroll-vertical="true">
        {selected.episodes.map((episode) => (
          <EpisodeRow
            key={episode.ratingKey}
            episode={episode}
            upNextKey={upNextKey}
            server={server}
            focusId={episode.ratingKey === anchorEp?.ratingKey ? 'detail-tab-anchor' : `episode-${episode.ratingKey}`}
            upTarget={episode.ratingKey === firstKey ? rowUpTarget : undefined}
            onFocus={() => onFocusEpisode(episode)}
            onPlay={() => onPlay(episode.ratingKey, false)}
            onOptions={() => onEpisodeOptions(episode)}
          />
        ))}
      </div>

      {/* Phone <= 640px: touch list with a visible 44px More button per row */}
      <div className="episodes-phone-list">
        {selected.episodes.map((episode) => (
          <PhoneEpisodeRow
            key={episode.ratingKey}
            episode={episode}
            server={server}
            onPlay={() => onPlay(episode.ratingKey, false)}
            onOptions={() => onEpisodeOptions(episode)}
          />
        ))}
      </div>
    </div>
  );
}

function EpisodeRow({
  episode,
  upNextKey,
  server,
  focusId,
  upTarget,
  onFocus,
  onPlay,
  onOptions,
}: {
  episode: PlexMetadataDto;
  upNextKey: string | null;
  server: SelectedServer;
  focusId: string;
  upTarget?: string;
  onFocus: () => void;
  onPlay: () => void;
  onOptions: () => void;
}) {
  const ref = useRef<HTMLButtonElement | null>(null);
  const [failedUrl, setFailedUrl] = useState<string | null>(null);
  const info = episodeRowInfo(episode, upNextKey);
  const thumbUrl = buildTranscodePhotoUrl(
    server.baseUrl,
    metadataToMediaItem(episode).landscapePath,
    server.accessToken,
    234,
    132,
  );
  const statusLabel = info.status === 'watched' ? TitleCopy.WATCHED : info.status === 'upNext' ? TitleCopy.UP_NEXT : null;

  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    const open = () => onOptions();
    el.addEventListener('reelhouse:open-options', open);
    return () => el.removeEventListener('reelhouse:open-options', open);
  }, [onOptions]);

  return (
    <button
      ref={ref}
      type="button"
      className="title-episode-row"
      data-focusable="true"
      data-focus-id={focusId}
      data-focus-up={upTarget}
      data-has-options="true"
      data-episode-key={episode.ratingKey}
      aria-label={[info.title, info.meta, statusLabel].filter(Boolean).join(', ')}
      onFocus={onFocus}
      onClick={onPlay}
      onContextMenu={(e) => {
        e.preventDefault();
        onOptions();
      }}
      onPointerMove={trackPointerHover}
    >
      <span className="title-episode-still">
        {thumbUrl && failedUrl !== thumbUrl ? (
          <img src={thumbUrl} alt="" loading="lazy" decoding="async" onError={() => setFailedUrl(thumbUrl)} />
        ) : (
          <FallbackTile title={episode.title} />
        )}
        {info.status === 'watched' && (
          <span className="title-episode-check" aria-hidden="true">
            <CheckIcon />
          </span>
        )}
        {info.progress > 0 && <ProgressStrip fraction={info.progress} />}
      </span>
      <span className="title-episode-copy">
        <span className="title-episode-head">
          <span className="title-episode-name">{info.title}</span>
          {info.meta && <span className="title-episode-meta">{info.meta}</span>}
          {statusLabel && <span className={`title-episode-status is-${info.status}`}>{statusLabel}</span>}
        </span>
        {episode.summary?.trim() && <span className="title-episode-summary clamp-2">{episode.summary.trim()}</span>}
      </span>
    </button>
  );
}

function PhoneEpisodeRow({
  episode,
  server,
  onPlay,
  onOptions,
}: {
  episode: PlexMetadataDto;
  server: SelectedServer;
  onPlay: () => void;
  onOptions: () => void;
}) {
  const [failedUrl, setFailedUrl] = useState<string | null>(null);
  const mediaItem = metadataToMediaItem(episode);
  const watched = isMetadataWatched(episode);
  const offset = Math.max(0, episode.viewOffset ?? 0);
  const duration = Math.max(0, episode.duration ?? 0);
  const inProgress = offset > 0 && (duration <= 0 || offset < duration);
  const remainingMs = inProgress && duration > offset ? duration - offset : 0;
  const timeLeft = remainingMs > 0 ? formatTimeLeft(remainingMs) : null;
  const progress = inProgress && duration > 0 ? Math.min(1, Math.max(0, offset / duration)) : 0;
  const codeBadge =
    episode.parentIndex === 0 && episode.index != null
      ? `Sp ${episode.index}`
      : episode.index != null
        ? `E${episode.index}`
        : null;
  const thumbUrl = buildTranscodePhotoUrl(
    server.baseUrl,
    mediaItem.landscapePath,
    server.accessToken,
    360,
    202,
  );
  const title = formatEpisodeHeading(episode);
  const meta = [
    watched ? Vocabulary.WATCHED : null,
    formatRuntime(duration),
    formatDate(episode.originallyAvailableAt),
  ]
    .filter((p): p is string => Boolean(p))
    .join(' · ');

  return (
    <div className="phone-ep-row">
      <button type="button" className="phone-ep-main" onClick={onPlay}>
        <div className="phone-ep-thumb">
          {!thumbUrl || failedUrl === thumbUrl ? (
            <FallbackTile title={episode.title} subtitle={codeBadge} />
          ) : (
            <img
              src={thumbUrl}
              alt=""
              loading="lazy"
              decoding="async"
              onError={() => setFailedUrl(thumbUrl)}
            />
          )}
          {watched && (
            <span className="kit-card-watched" aria-hidden="true">
              <CheckIcon />
            </span>
          )}
          {timeLeft ? (
            <span className="time-left-chip" aria-hidden="true">
              {timeLeft}
            </span>
          ) : codeBadge ? (
            <span className="kit-card-ep-code" aria-hidden="true">
              {codeBadge}
            </span>
          ) : null}
          {progress > 0 && <ProgressStrip fraction={progress} />}
        </div>
        <div className="phone-ep-copy">
          <div className="phone-ep-title clamp-2">{title}</div>
          {meta && <div className="phone-ep-meta">{meta}</div>}
        </div>
      </button>
      <button
        type="button"
        className="phone-ep-more"
        aria-label={`More options for ${episode.title}`}
        onClick={onOptions}
      >
        <MoreIcon />
      </button>
    </div>
  );
}
