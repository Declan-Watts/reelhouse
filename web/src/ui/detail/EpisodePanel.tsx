import { useEffect, useRef, useState } from 'react';
import {
  buildTranscodePhotoUrl,
  isMetadataWatched,
  metadataToMediaItem,
  type PlexMetadataDto,
  type SelectedServer,
} from '../../data/plexModels';
import { ProgressStrip } from '../components/BadgeComponents';
import { KitButton } from '../kit/Controls';
import { FallbackTile } from '../kit/FallbackTile';
import { CheckIcon, PlayIcon, StartOverIcon } from '../kit/Icons';
import { SidePanel } from '../kit/Overlay';
import {
  formatDate,
  formatEpisodeCode,
  formatRuntime,
  formatTimeLeft,
  Vocabulary,
} from '../kit/vocabulary';
import { episodeStateSummary, formatEpisodeHeading } from './titleLogic';

interface EpisodePanelProps {
  episode: PlexMetadataDto | null;
  open: boolean;
  error: string | null;
  onRetry: () => void;
  showTitle: string;
  server: SelectedServer;
  onDismiss: () => void;
  onPlay: (ratingKey: string, fromStart: boolean) => void;
  onToggleWatched: (episode: PlexMetadataDto, watched: boolean) => void;
}

/**
 * Web Episode Details right panel (desktop/tablet) and bottom sheet (phone <= 640px) (CONCEPT 4.9).
 */
export function EpisodePanel({
  episode,
  open,
  error,
  onRetry,
  showTitle,
  server,
  onDismiss,
  onPlay,
  onToggleWatched,
}: EpisodePanelProps) {
  const [failedUrl, setFailedUrl] = useState<string | null>(null);

  const code = episode ? formatEpisodeCode(episode.parentIndex, episode.index) : null;
  const panelTitle = episode ? formatEpisodeHeading(episode) : 'Episode details';

  const mediaItem = episode ? metadataToMediaItem(episode) : null;
  const thumbUrl = mediaItem
    ? buildTranscodePhotoUrl(server.baseUrl, mediaItem.landscapePath, server.accessToken, 640, 360)
    : null;

  const offset = Math.max(0, episode?.viewOffset ?? 0);
  const duration = Math.max(0, episode?.duration ?? 0);
  const inProgress = offset > 0 && (duration <= 0 || offset < duration);
  const remainingMs = inProgress && duration > offset ? duration - offset : 0;
  const timeLeft = remainingMs > 0 ? formatTimeLeft(remainingMs) : null;
  const progress = inProgress && duration > 0 ? Math.min(1, Math.max(0, offset / duration)) : null;
  const watched = episode ? isMetadataWatched(episode) : false;

  const metaLine = episode
    ? [
        formatDate(episode.originallyAvailableAt),
        formatRuntime(duration),
        episodeStateSummary(episode),
      ]
        .filter((p): p is string => Boolean(p))
        .join(' · ')
    : '';

  const showFallback = !thumbUrl || failedUrl === thumbUrl;

  const body = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (open) body.current?.querySelector<HTMLElement>('[data-focus-id="episode-panel-retry"], [data-focus-id="episode-panel-play"]')
      ?.focus({ preventScroll: true });
  }, [open, error, episode?.ratingKey]);

  return (
    <SidePanel
      open={open}
      title={panelTitle}
      subtitle={showTitle || null}
      onDismiss={onDismiss}
    >
      {episode ? (
        <div ref={body} className="episode-panel-body">
          <div className="episode-panel-scroll">
            <div className="episode-panel-still">
              {showFallback ? (
                <FallbackTile title={episode.title} subtitle={code} />
              ) : (
                <img
                  src={thumbUrl}
                  alt=""
                  decoding="async"
                  onError={() => setFailedUrl(thumbUrl)}
                />
              )}
              {watched && (
                <span className="kit-card-watched" aria-label={Vocabulary.WATCHED}>
                  <CheckIcon />
                </span>
              )}
              {progress !== null && progress > 0 && <ProgressStrip fraction={progress} />}
            </div>

            {metaLine && <div className="t-body-medium episode-panel-meta">{metaLine}</div>}

            {episode.summary?.trim() && (
              <p className="t-body-large episode-panel-summary">{episode.summary.trim()}</p>
            )}
          </div>

          <div className="episode-panel-actions">
            <KitButton
              label={inProgress ? Vocabulary.RESUME : Vocabulary.PLAY}
              sublabel={timeLeft}
              icon={<PlayIcon />}
              variant="primary"
              progressFraction={progress}
              focusId="episode-panel-play"
              className="episode-panel-btn"
              onClick={() => {
                onDismiss();
                onPlay(episode.ratingKey, false);
              }}
            />
            {(inProgress || watched) && (
              <KitButton
                label={Vocabulary.START_OVER}
                icon={<StartOverIcon />}
                variant="secondary"
                focusId="episode-panel-restart"
                className="episode-panel-btn"
                onClick={() => {
                  onDismiss();
                  onPlay(episode.ratingKey, true);
                }}
              />
            )}
            <KitButton
              label={watched ? 'Mark unwatched' : 'Mark watched'}
              icon={<CheckIcon />}
              variant="ghost"
              focusId="episode-panel-watched"
              className="episode-panel-btn"
              onClick={() => onToggleWatched(episode, !watched)}
            />
          </div>
        </div>
      ) : open && (
        <div ref={body} className="episode-panel-actions">
          <p role={error ? 'alert' : 'status'}>{error ?? 'Loading episode details…'}</p>
          {error && <KitButton label={Vocabulary.RETRY} variant="primary" focusId="episode-panel-retry" onClick={onRetry} />}
        </div>
      )}
    </SidePanel>
  );
}
