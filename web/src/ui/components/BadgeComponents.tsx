import { useEffect, useRef, useState } from 'react';
import { clearPointerHover, trackPointerHover } from '../../nav/spatialNav';
import { formatTimeLeftChip, type CardBadge } from './badges';
import { CalendarIcon, CheckIcon, ClockIcon, CloudDownloadIcon } from './Icons';

export function AvailabilityBadge({ badge }: { badge: CardBadge }) {
  const tone = badge.kind === 'new' ? ' is-new' : badge.kind === 'requested' ? ' is-requested' : '';
  return (
    <span className={`availability-badge${tone}`}>
      {badge.kind === 'not_downloaded' && <CloudDownloadIcon />}
      {badge.kind === 'requested' && <ClockIcon />}
      {badge.kind === 'coming_soon' && <CalendarIcon />}
      {badge.kind === 'new' && <CheckIcon />}
      <span>{badge.label}</span>
    </span>
  );
}

export function TimeLeftChip({ minutesLeft }: { minutesLeft: number }) {
  return <span className="time-left-chip">{formatTimeLeftChip(minutesLeft)}</span>;
}

export function ProgressStrip({ fraction }: { fraction: number }) {
  const pct = `${Math.min(100, Math.max(0, fraction * 100)).toFixed(2)}%`;
  return (
    <div className="progress-strip" aria-hidden="true">
      <div className="progress-strip-fill" style={{ width: pct }} />
    </div>
  );
}

const TILE_GRADIENTS: ReadonlyArray<readonly [string, string]> = [
  ['#2B3142', '#1A1D26'],
  ['#3A2A33', '#1A1D26'],
  ['#263A3A', '#1A1D26'],
  ['#3A3326', '#1A1D26'],
  ['#2C2A3F', '#1A1D26'],
];

interface GenreTileProps {
  name: string;
  index: number;
  onClick: () => void;
  onFocus?: () => void;
  imageUrl?: string | null;
  count?: number | null;
  observeKey?: string;
  onVisible?: () => void;
  focusId?: string;
  grid?: boolean;
  upTarget?: string;
}

export function GenreTile({
  name,
  index,
  onClick,
  onFocus,
  imageUrl,
  count,
  observeKey,
  onVisible,
  focusId,
  grid,
  upTarget,
}: GenreTileProps) {
  const pair = TILE_GRADIENTS[index % TILE_GRADIENTS.length] ?? TILE_GRADIENTS[0]!;
  const btnRef = useRef<HTMLButtonElement | null>(null);
  const onVisibleRef = useRef(onVisible);
  onVisibleRef.current = onVisible;
  const [loadedUrl, setLoadedUrl] = useState<string | null>(null);
  const [failedUrl, setFailedUrl] = useState<string | null>(null);

  useEffect(() => {
    if (!onVisibleRef.current) return;
    const el = btnRef.current;
    if (!el) return;
    if (typeof IntersectionObserver === 'undefined') {
      onVisibleRef.current();
      return;
    }
    let fired = false;
    const observer = new IntersectionObserver(
      (entries) => {
        if (!fired && entries.some((entry) => entry.isIntersecting)) {
          fired = true;
          observer.disconnect();
          onVisibleRef.current?.();
        }
      },
      { rootMargin: '250px' },
    );
    observer.observe(el);
    return () => observer.disconnect();
  }, [observeKey]);

  const showImage = Boolean(imageUrl && failedUrl !== imageUrl);
  const isLoaded = Boolean(imageUrl && loadedUrl === imageUrl && failedUrl !== imageUrl);

  return (
    <button
      ref={btnRef}
      type="button"
      className={`genre-tile${grid ? ' genre-tile-grid' : ''}`}
      style={{ background: `linear-gradient(135deg, ${pair[0]}, ${pair[1]})` }}
      data-focusable="true"
      data-focus-id={focusId}
      data-focus-up={upTarget}
      onClick={onClick}
      onFocus={onFocus}
      onPointerMove={trackPointerHover}
      onPointerLeave={(e) => clearPointerHover(e.currentTarget)}
    >
      {showImage && imageUrl && (
        <img
          src={imageUrl}
          alt=""
          loading="lazy"
          decoding="async"
          className={`genre-tile-img${isLoaded ? ' is-loaded' : ''}`}
          onLoad={() => setLoadedUrl(imageUrl)}
          onError={() => setFailedUrl(imageUrl)}
        />
      )}
      {isLoaded && <span className="genre-tile-scrim" aria-hidden="true" />}
      <span className="genre-tile-label clamp-1">{name}</span>
      {count != null && count > 0 && <span className="genre-tile-count">{count}</span>}
    </button>
  );
}
