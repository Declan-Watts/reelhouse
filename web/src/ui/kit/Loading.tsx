import { useEffect, useState, type CSSProperties, type ReactNode } from 'react';

/**
 * Delays skeleton appearance by `delayMs` (150 ms default) so fast loads never flash,
 * and pulses the entire group on a single compositor opacity layer.
 */
export function SkeletonGroup({
  delayMs = 150,
  className,
  children,
}: {
  delayMs?: number;
  className?: string;
  children: ReactNode;
}) {
  const [visible, setVisible] = useState(delayMs <= 0);

  useEffect(() => {
    if (delayMs <= 0) {
      setVisible(true);
      return;
    }
    setVisible(false);
    const timer = window.setTimeout(() => setVisible(true), delayMs);
    return () => window.clearTimeout(timer);
  }, [delayMs]);

  if (!visible) return null;

  return (
    <div className={`skeleton-group${className ? ` ${className}` : ''}`} aria-hidden="true">
      {children}
    </div>
  );
}

export function SkeletonBlock({
  width,
  height,
  radius,
  style,
}: {
  width: string;
  height: string;
  radius?: string;
  style?: CSSProperties;
}) {
  return (
    <div
      className="skeleton-block"
      style={{
        width,
        height,
        borderRadius: radius,
        ...style,
      }}
    />
  );
}

export function SkeletonPosterRow({
  count = 6,
  showHeading = true,
}: {
  count?: number;
  showHeading?: boolean;
}) {
  return (
    <div>
      {showHeading && (
        <div className="media-row-title">
          <SkeletonBlock width="calc(160 * var(--u))" height="calc(22 * var(--u))" />
        </div>
      )}
      <div className="horizontal-row horizontal-row-posters">
        {Array.from({ length: count }, (_, idx) => (
          <div
            key={idx}
            className="media-card-col"
            style={{ width: 'calc(150 * var(--u))' }}
          >
            <SkeletonBlock
              width="calc(150 * var(--u))"
              height="calc(225 * var(--u))"
              radius="var(--r-card)"
            />
            <SkeletonBlock
              width="calc(104 * var(--u))"
              height="calc(16 * var(--u))"
              style={{ marginTop: 'calc(9 * var(--u))' }}
            />
          </div>
        ))}
      </div>
    </div>
  );
}

export function SkeletonLandscapeRow({
  count = 3,
  showHeading = true,
}: {
  count?: number;
  showHeading?: boolean;
}) {
  return (
    <div>
      {showHeading && (
        <div className="media-row-title">
          <SkeletonBlock width="calc(180 * var(--u))" height="calc(22 * var(--u))" />
        </div>
      )}
      <div className="horizontal-row">
        {Array.from({ length: count }, (_, idx) => (
          <div
            key={idx}
            className="media-card-col"
            style={{ width: 'calc(280 * var(--u))' }}
          >
            <SkeletonBlock
              width="calc(280 * var(--u))"
              height="calc(158 * var(--u))"
              radius="var(--r-card)"
            />
            <SkeletonBlock
              width="calc(170 * var(--u))"
              height="calc(16 * var(--u))"
              style={{ marginTop: 'calc(9 * var(--u))' }}
            />
            <SkeletonBlock
              width="calc(110 * var(--u))"
              height="calc(14 * var(--u))"
              style={{ marginTop: 'calc(5 * var(--u))' }}
            />
          </div>
        ))}
      </div>
    </div>
  );
}

export function SkeletonGenreGrid({ count = 8 }: { count?: number }) {
  return (
    <div
      style={{
        display: 'grid',
        gridTemplateColumns: 'repeat(auto-fill, minmax(160px, 1fr))',
        gap: '16px',
        padding: '0 var(--safe-h)',
      }}
    >
      {Array.from({ length: count }, (_, idx) => (
        <SkeletonBlock
          key={idx}
          width="100%"
          height="calc(96 * var(--u))"
          radius="var(--r-card)"
        />
      ))}
    </div>
  );
}

/**
 * Poster grid skeleton at the shared density (--grid-cols, 7 at TV size, same as PlexDensity on TV),
 * so the loaded grid lands in the same columns. Tablet and phone fall back to auto-fill.
 */
export function SkeletonPosterGrid({ count = 14 }: { count?: number }) {
  return (
    <div className="kit-skeleton-poster-grid">
      {Array.from({ length: count }, (_, idx) => (
        <div key={idx} style={{ display: 'flex', flexDirection: 'column', gap: '8px' }}>
          <SkeletonBlock
            width="100%"
            height="auto"
            radius="var(--r-card)"
            style={{ aspectRatio: '2 / 3' }}
          />
          <SkeletonBlock width="72%" height="14px" />
        </div>
      ))}
    </div>
  );
}

/** 800 ms linear rotating spinner arc; mount only while loading. */
export function PlexSpinner({
  size = 36,
  strokeWidth = 3,
  label = 'Loading',
}: {
  size?: number;
  strokeWidth?: number;
  label?: string;
}) {
  return (
    <span
      className="kit-spinner"
      role="status"
      aria-label={label}
      style={{
        width: `${size}px`,
        height: `${size}px`,
        borderWidth: `${strokeWidth}px`,
      }}
    />
  );
}
