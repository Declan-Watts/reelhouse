import { useCallback, useEffect, useRef, useState } from 'react';
import { clearPointerHover, trackPointerHover } from '../../nav/spatialNav';
import { ProgressStrip } from '../components/BadgeComponents';
import { FallbackTile } from './FallbackTile';
import { CheckIcon, CloudIcon, MoreIcon } from './Icons';
import { isArrowHeld } from './keyHold';
import { Vocabulary } from './vocabulary';

interface BaseKitCardProps {
  title: string;
  subtitle?: string | null;
  imageUrl?: string | null;
  onClick: () => void;
  onFocus?: () => void;
  onOptions?: () => void;
  watched?: boolean;
  progressFraction?: number;
  timeLeftLabel?: string | null;
  episodeCodeLabel?: string | null;
  notOnServer?: boolean;
  badgeLabel?: string | null;
  showCaption?: boolean;
  reserveSubtitleLine?: boolean;
  titleLines?: 1 | 2;
  focusId?: string;
  upTarget?: string;
  priority?: boolean;
}

export interface PosterCardProps extends BaseKitCardProps {
  widthPx?: number;
  fluid?: boolean;
}

export interface LandscapeCardProps extends BaseKitCardProps {
  widthPx?: number;
  heightPx?: number;
  fluid?: boolean;
}

function buildAccessibleLabel(props: BaseKitCardProps): string {
  const parts: string[] = [props.title];
  if (props.subtitle) parts.push(props.subtitle);
  if (props.timeLeftLabel) parts.push(props.timeLeftLabel);
  if (props.watched) parts.push(Vocabulary.WATCHED);
  if (props.badgeLabel) parts.push(props.badgeLabel);
  else if (props.notOnServer) parts.push(Vocabulary.NOT_ON_YOUR_SERVER);
  return parts.join(', ');
}

function KitCardShell({
  props,
  colStyle,
  frameStyle,
  reserveTwoTitleLines,
}: {
  props: BaseKitCardProps;
  colStyle: React.CSSProperties;
  frameStyle: React.CSSProperties;
  reserveTwoTitleLines: boolean;
}) {
  const {
    title,
    subtitle,
    imageUrl,
    onClick,
    onFocus,
    onOptions,
    watched = false,
    progressFraction = 0,
    timeLeftLabel,
    episodeCodeLabel,
    notOnServer = false,
    badgeLabel,
    showCaption = true,
    reserveSubtitleLine = false,
    titleLines = 2,
    focusId,
    upTarget,
    priority = false,
  } = props;

  const btnRef = useRef<HTMLButtonElement | null>(null);
  const [loadedUrl, setLoadedUrl] = useState<string | null>(null);
  const [failedUrl, setFailedUrl] = useState<string | null>(null);
  // Cards entering while an arrow key is held show their artwork without the reveal (R4-F-9).
  const [enteredWhileHeld] = useState(isArrowHeld);

  const imgRef = useCallback(
    (node: HTMLImageElement | null) => {
      if (node && imageUrl && node.complete && node.naturalWidth > 0) {
        setLoadedUrl(imageUrl);
      }
    },
    [imageUrl],
  );

  useEffect(() => {
    const el = btnRef.current;
    if (!el || !onOptions) return;
    const handler = () => onOptions();
    el.addEventListener('reelhouse:open-options', handler);
    return () => el.removeEventListener('reelhouse:open-options', handler);
  }, [onOptions]);

  const showFallback = !imageUrl || failedUrl === imageUrl;
  const isLoaded = Boolean(imageUrl && loadedUrl === imageUrl && failedUrl !== imageUrl);

  return (
    <div className="media-card-col" style={colStyle}>
      <div className="kit-card-frame-wrap">
        <button
          ref={btnRef}
          type="button"
          className="media-card-frame"
          style={frameStyle}
          data-focusable="true"
          data-focus-id={focusId}
          data-focus-up={upTarget}
          data-has-options={onOptions ? 'true' : undefined}
          aria-label={buildAccessibleLabel(props)}
          onFocus={onFocus}
          onPointerMove={trackPointerHover}
          onPointerLeave={(e) => clearPointerHover(e.currentTarget)}
          onClick={onClick}
          onContextMenu={(e) => {
            if (onOptions) {
              e.preventDefault();
              onOptions();
            }
          }}
        >
          <FallbackTile title={title} subtitle={subtitle} showText={!showCaption} />
          {!showFallback && (
            <img
              ref={imgRef}
              src={imageUrl}
              alt=""
              loading={priority ? 'eager' : 'lazy'}
              decoding="async"
              className={`media-card-img${isLoaded ? ' is-loaded' : ''}`}
              style={enteredWhileHeld ? { transition: 'none' } : undefined}
              onLoad={() => setLoadedUrl(imageUrl)}
              onError={() => setFailedUrl(imageUrl)}
            />
          )}

          {badgeLabel ? (
            <span className={`availability-badge${badgeLabel === Vocabulary.NEW ? ' is-new' : ''}`}>
              <span>{badgeLabel}</span>
            </span>
          ) : notOnServer ? (
            <span
              className="kit-card-cloud"
              role="img"
              aria-label={Vocabulary.NOT_ON_YOUR_SERVER}
            >
              <CloudIcon />
            </span>
          ) : null}

          {watched && (
            <span className="kit-card-watched" aria-hidden="true">
              <CheckIcon />
            </span>
          )}

          {episodeCodeLabel && (
            <span className="kit-card-ep-code" aria-hidden="true">
              {episodeCodeLabel}
            </span>
          )}

          {timeLeftLabel && (
            <span className="time-left-chip" aria-hidden="true">
              {timeLeftLabel}
            </span>
          )}

          {progressFraction > 0 && <ProgressStrip fraction={progressFraction} />}
        </button>

        {/* Sibling More button (never nested in card button; Tab-reachable, skipped by arrows) */}
        {onOptions && (
          <button
            type="button"
            className="kit-card-more"
            aria-label={`More options for ${title}`}
            onClick={(e) => {
              e.stopPropagation();
              onOptions();
            }}
          >
            <MoreIcon />
          </button>
        )}
      </div>

      {showCaption && (
        <div
          className={`media-card-caption${
            reserveTwoTitleLines && titleLines === 2 ? ' has-two-lines' : ''
          }${subtitle || reserveSubtitleLine ? ' has-subtitle' : ''}`}
        >
          <span className={`media-card-title ${titleLines === 2 ? 'clamp-2' : 'clamp-1'}`}>
            {title}
          </span>
          {(subtitle || reserveSubtitleLine) && (
            <span className="media-card-subtitle clamp-1">{subtitle ?? ''}</span>
          )}
        </div>
      )}
    </div>
  );
}

export function PosterCard({
  widthPx = 150,
  fluid = false,
  ...rest
}: PosterCardProps) {
  const heightPx = widthPx === 150 ? 225 : widthPx * 1.5;
  return (
    <KitCardShell
      props={rest}
      reserveTwoTitleLines
      colStyle={fluid ? { width: '100%' } : { width: `calc(${widthPx} * var(--u))` }}
      frameStyle={
        fluid
          ? { width: '100%', aspectRatio: '2 / 3' }
          : { width: `calc(${widthPx} * var(--u))`, height: `calc(${heightPx} * var(--u))` }
      }
    />
  );
}

export function LandscapeCard({
  widthPx = 280,
  heightPx = 158,
  fluid = false,
  reserveSubtitleLine = true,
  ...rest
}: LandscapeCardProps) {
  return (
    <KitCardShell
      props={{ ...rest, reserveSubtitleLine }}
      reserveTwoTitleLines={false}
      colStyle={fluid ? { width: '100%' } : { width: `calc(${widthPx} * var(--u))` }}
      frameStyle={
        fluid
          ? { width: '100%', aspectRatio: '16 / 9' }
          : { width: `calc(${widthPx} * var(--u))`, height: `calc(${heightPx} * var(--u))` }
      }
    />
  );
}
