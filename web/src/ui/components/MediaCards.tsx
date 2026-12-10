import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import {
  buildTranscodePhotoUrl,
  itemEpisodeSubtitle,
  itemPrimaryTitle,
  itemProgressFraction,
  itemRemainingMinutes,
  type MediaItem,
  type SelectedServer,
} from '../../data/plexModels';
import { clearPointerHover, trackPointerHover } from '../../nav/spatialNav';
import { FallbackTile } from '../kit/FallbackTile';
import { CheckIcon, CloudIcon, MoreIcon } from '../kit/Icons';
import { PosterRow } from '../kit/PosterRow';
import { Vocabulary } from '../kit/vocabulary';
import { cardBadge, type CardBadge } from './badges';
import { AvailabilityBadge, ProgressStrip, TimeLeftChip } from './BadgeComponents';

export const LANDSCAPE_CARD_WIDTH_DP = 280;
export const LANDSCAPE_CARD_HEIGHT_DP = 158;
export const POSTER_CARD_WIDTH_DP = 150;
export const POSTER_CARD_HEIGHT_DP = 225;

interface LandscapeMediaCardProps {
  item: MediaItem;
  server: SelectedServer;
  onFocus: () => void;
  onClick: () => void;
  onDetail?: () => void;
  onOptions?: () => void;
  badge?: CardBadge | null;
  watched?: boolean;
  notOnServer?: boolean;
  focusId?: string;
  upTarget?: string;
  priority?: boolean;
}

export function LandscapeMediaCard({
  item,
  server,
  onFocus,
  onClick,
  onDetail,
  onOptions,
  badge,
  watched = false,
  notOnServer = false,
  focusId,
  upTarget,
  priority = false,
}: LandscapeMediaCardProps) {
  const btnRef = useRef<HTMLButtonElement | null>(null);
  const title = itemPrimaryTitle(item);
  const subtitle = itemEpisodeSubtitle(item);
  const remaining = itemRemainingMinutes(item);
  const progress = itemProgressFraction(item);
  const imageUrl = buildTranscodePhotoUrl(
    server.baseUrl,
    item.landscapePath,
    server.accessToken,
    560,
    316,
  );
  const [loadedUrl, setLoadedUrl] = useState<string | null>(null);
  const [failedUrl, setFailedUrl] = useState<string | null>(null);

  const imgRef = useCallback(
    (node: HTMLImageElement | null) => {
      if (node && imageUrl && node.complete && node.naturalWidth > 0) {
        setLoadedUrl(imageUrl);
      }
    },
    [imageUrl],
  );

  const optionsAction = onOptions ?? onDetail;

  useEffect(() => {
    const el = btnRef.current;
    if (!el || !optionsAction) return;
    const onDetailEv = () => optionsAction();
    el.addEventListener('plex-open-detail', onDetailEv);
    el.addEventListener('reelhouse:open-options', onDetailEv);
    return () => {
      el.removeEventListener('plex-open-detail', onDetailEv);
      el.removeEventListener('reelhouse:open-options', onDetailEv);
    };
  }, [optionsAction]);

  const showFallback = !imageUrl || failedUrl === imageUrl;
  const isLoaded = Boolean(imageUrl && loadedUrl === imageUrl && failedUrl !== imageUrl);

  return (
    <div className="media-card-col" style={{ width: `calc(${LANDSCAPE_CARD_WIDTH_DP} * var(--u))` }}>
      <div className="kit-card-frame-wrap">
        <button
          ref={btnRef}
          type="button"
          className="media-card-frame"
          style={{
            width: `calc(${LANDSCAPE_CARD_WIDTH_DP} * var(--u))`,
            height: `calc(${LANDSCAPE_CARD_HEIGHT_DP} * var(--u))`,
          }}
          data-focusable="true"
          data-focus-id={focusId}
          data-focus-up={upTarget}
          data-has-detail-action={onDetail ? 'true' : undefined}
          data-has-options={onOptions ? 'true' : undefined}
          aria-label={subtitle ? `${title} · ${subtitle}` : title}
          onFocus={onFocus}
          onPointerMove={trackPointerHover}
          onPointerLeave={(e) => clearPointerHover(e.currentTarget)}
          onClick={onClick}
          onContextMenu={(e) => {
            if (optionsAction) {
              e.preventDefault();
              optionsAction();
            }
          }}
        >
          <FallbackTile title={title} subtitle={subtitle} showText={false} />
          {!showFallback && (
            <img
              ref={imgRef}
              src={imageUrl}
              alt=""
              loading={priority ? 'eager' : 'lazy'}
              decoding="async"
              className={`media-card-img${isLoaded ? ' is-loaded' : ''}`}
              onLoad={() => setLoadedUrl(imageUrl)}
              onError={() => setFailedUrl(imageUrl)}
            />
          )}
          {badge ? (
            <AvailabilityBadge badge={badge} />
          ) : notOnServer ? (
            <span className="kit-card-cloud" role="img" aria-label={Vocabulary.NOT_ON_YOUR_SERVER}>
              <CloudIcon />
            </span>
          ) : null}
          {watched && (
            <span className="kit-card-watched" aria-hidden="true">
              <CheckIcon />
            </span>
          )}
          {remaining != null && <TimeLeftChip minutesLeft={remaining} />}
          {progress > 0 && <ProgressStrip fraction={progress} />}
        </button>

        {optionsAction && (
          <button
            type="button"
            className="kit-card-more"
            aria-label={`More options for ${title}`}
            onClick={(e) => {
              e.stopPropagation();
              optionsAction();
            }}
          >
            <MoreIcon />
          </button>
        )}
      </div>
      <div className="media-card-caption">
        <span className="media-card-title clamp-2">{title}</span>
        {subtitle && <span className="media-card-subtitle clamp-1">{subtitle}</span>}
      </div>
    </div>
  );
}

interface PosterMediaCardProps {
  item: MediaItem;
  server: SelectedServer;
  onFocus?: () => void;
  onClick: () => void;
  onOptions?: () => void;
  badge?: CardBadge | null;
  watched?: boolean;
  notOnServer?: boolean;
  subtitle?: string | null;
  widthDp?: number;
  fluid?: boolean;
  showTitle?: boolean;
  focusId?: string;
  upTarget?: string;
  priority?: boolean;
}

export function PosterMediaCard({
  item,
  server,
  onFocus,
  onClick,
  onOptions,
  badge,
  watched = false,
  notOnServer = false,
  subtitle,
  widthDp = POSTER_CARD_WIDTH_DP,
  fluid = false,
  showTitle = true,
  focusId,
  upTarget,
  priority = false,
}: PosterMediaCardProps) {
  const btnRef = useRef<HTMLButtonElement | null>(null);
  const heightDp = widthDp === POSTER_CARD_WIDTH_DP ? POSTER_CARD_HEIGHT_DP : widthDp * 1.5;
  const title = itemPrimaryTitle(item);
  const progress = itemProgressFraction(item);
  const imageUrl = buildTranscodePhotoUrl(
    server.baseUrl,
    item.posterPath,
    server.accessToken,
    300,
    450,
  );
  const [loadedUrl, setLoadedUrl] = useState<string | null>(null);
  const [failedUrl, setFailedUrl] = useState<string | null>(null);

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
    <div
      className="media-card-col"
      style={fluid ? { width: '100%' } : { width: `calc(${widthDp} * var(--u))` }}
    >
      <div className="kit-card-frame-wrap">
        <button
          ref={btnRef}
          type="button"
          className="media-card-frame"
          style={
            fluid
              ? { width: '100%', aspectRatio: '2 / 3' }
              : {
                  width: `calc(${widthDp} * var(--u))`,
                  height: `calc(${heightDp} * var(--u))`,
                }
          }
          data-focusable="true"
          data-focus-id={focusId}
          data-focus-up={upTarget}
          data-has-options={onOptions ? 'true' : undefined}
          aria-label={subtitle ? `${title} · ${subtitle}` : title}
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
          <FallbackTile title={title} subtitle={subtitle} showText={!showTitle} />
          {!showFallback && (
            <img
              ref={imgRef}
              src={imageUrl}
              alt=""
              loading={priority ? 'eager' : 'lazy'}
              decoding="async"
              className={`media-card-img${isLoaded ? ' is-loaded' : ''}`}
              onLoad={() => setLoadedUrl(imageUrl)}
              onError={() => setFailedUrl(imageUrl)}
            />
          )}
          {badge ? (
            <AvailabilityBadge badge={badge} />
          ) : notOnServer ? (
            <span className="kit-card-cloud" role="img" aria-label={Vocabulary.NOT_ON_YOUR_SERVER}>
              <CloudIcon />
            </span>
          ) : null}
          {watched && (
            <span className="kit-card-watched" aria-hidden="true">
              <CheckIcon />
            </span>
          )}
          {progress > 0 && <ProgressStrip fraction={progress} />}
        </button>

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
      {showTitle && (
        <div className="media-card-caption">
          <span className="media-card-title has-two-lines clamp-2">{title}</span>
          {subtitle && <span className="media-card-subtitle clamp-1">{subtitle}</span>}
        </div>
      )}
    </div>
  );
}

export function SkeletonLandscapeCard() {
  return (
    <div className="media-card-col" style={{ width: `calc(${LANDSCAPE_CARD_WIDTH_DP} * var(--u))` }}>
      <div
        className="skeleton-block"
        style={{
          width: `calc(${LANDSCAPE_CARD_WIDTH_DP} * var(--u))`,
          height: `calc(${LANDSCAPE_CARD_HEIGHT_DP} * var(--u))`,
          borderRadius: 'var(--r-card)',
        }}
      />
      <div
        className="skeleton-block"
        style={{
          marginTop: 'calc(10 * var(--u))',
          width: 'calc(170 * var(--u))',
          height: 'calc(16 * var(--u))',
        }}
      />
      <div
        className="skeleton-block"
        style={{
          marginTop: 'calc(6 * var(--u))',
          width: 'calc(110 * var(--u))',
          height: 'calc(14 * var(--u))',
        }}
      />
    </div>
  );
}

export function SkeletonPosterCard({ widthDp = POSTER_CARD_WIDTH_DP }: { widthDp?: number }) {
  const heightDp = widthDp === POSTER_CARD_WIDTH_DP ? POSTER_CARD_HEIGHT_DP : widthDp * 1.5;
  return (
    <div className="media-card-col" style={{ width: `calc(${widthDp} * var(--u))` }}>
      <div
        className="skeleton-block"
        style={{
          width: `calc(${widthDp} * var(--u))`,
          height: `calc(${heightDp} * var(--u))`,
          borderRadius: 'var(--r-card)',
        }}
      />
      <div
        className="skeleton-block"
        style={{
          marginTop: 'calc(10 * var(--u))',
          width: `calc(${Math.min(widthDp * 0.7, 104)} * var(--u))`,
          height: 'calc(16 * var(--u))',
        }}
      />
    </div>
  );
}

interface ActionButtonProps {
  label: string;
  onClick: () => void;
  highlighted?: boolean;
  compact?: boolean;
  noScale?: boolean;
  fullWidth?: boolean;
  icon?: ReactNode;
  trailing?: ReactNode;
  focusId?: string;
  upTarget?: string;
  disabled?: boolean;
  ariaSelected?: boolean;
}

export function ActionButton({
  label,
  onClick,
  highlighted = false,
  compact = false,
  noScale = false,
  fullWidth = false,
  icon,
  trailing,
  focusId,
  upTarget,
  disabled = false,
  ariaSelected,
}: ActionButtonProps) {
  const classes = [
    'plex-action-btn',
    highlighted ? 'is-highlighted' : '',
    compact ? 'is-compact' : '',
    noScale ? 'is-no-scale' : '',
    fullWidth ? 'dialog-btn-full' : '',
  ]
    .filter(Boolean)
    .join(' ');

  return (
    <button
      type="button"
      className={classes}
      data-focusable="true"
      data-focus-id={focusId}
      data-focus-up={upTarget}
      aria-pressed={ariaSelected}
      disabled={disabled}
      onClick={onClick}
      onPointerMove={trackPointerHover}
    >
      <span style={{ display: 'inline-flex', alignItems: 'center', gap: 'calc(8 * var(--u))' }}>
        {icon}
        <span>{label}</span>
      </span>
      {trailing}
    </button>
  );
}

interface TitlePosterRowProps {
  title: string;
  items: MediaItem[];
  server: SelectedServer;
  onOpen: (item: MediaItem) => void;
  rowIdPrefix: string;
  upTarget?: string;
}

export function TitlePosterRow({
  title,
  items,
  server,
  onOpen,
  rowIdPrefix,
  upTarget,
}: TitlePosterRowProps) {
  if (items.length === 0) return null;
  const seen = new Set<string>();
  const posters: MediaItem[] = [];
  for (const item of items) {
    const key = `${item.type}/${item.ratingKey}`;
    if (!seen.has(key)) {
      seen.add(key);
      posters.push(item);
    }
  }

  return (
    <PosterRow
      title={title}
      items={posters}
      getKey={(item) => `${item.type}/${item.ratingKey}`}
      rowId={rowIdPrefix}
      variant="posters"
      renderItem={(item) => (
        <PosterMediaCard
          item={item}
          server={server}
          onClick={() => onOpen(item)}
          badge={cardBadge(item)}
          focusId={`${rowIdPrefix}_${item.type}_${item.ratingKey}`}
          upTarget={upTarget}
        />
      )}
    />
  );
}
