import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { ChevronLeftIcon, ChevronRightIcon } from './Icons';

interface PosterRowProps<T> {
  title: string;
  subtitle?: string | null;
  items: readonly T[];
  getKey: (item: T) => string;
  renderItem: (item: T, index: number) => ReactNode;
  rowId: string;
  variant?: 'posters' | 'landscape' | 'genres';
}

/**
 * Reusable horizontal row with desktop hover scroll chevrons (N2 item 8)
 * and `data-scroll-row` / `data-focus-row` spatial nav hooks.
 */
export function PosterRow<T>({
  title,
  subtitle,
  items,
  getKey,
  renderItem,
  rowId,
  variant = 'posters',
}: PosterRowProps<T>) {
  const rowRef = useRef<HTMLDivElement | null>(null);
  const [canLeft, setCanLeft] = useState(false);
  const [canRight, setCanRight] = useState(false);

  const updateScrollBounds = useCallback(() => {
    const el = rowRef.current;
    if (!el) return;
    setCanLeft(el.scrollLeft > 4);
    setCanRight(el.scrollLeft + el.clientWidth < el.scrollWidth - 4);
  }, []);

  useEffect(() => {
    updateScrollBounds();
    const el = rowRef.current;
    if (!el) return;
    el.addEventListener('scroll', updateScrollBounds, { passive: true });
    window.addEventListener('resize', updateScrollBounds);
    return () => {
      el.removeEventListener('scroll', updateScrollBounds);
      window.removeEventListener('resize', updateScrollBounds);
    };
  }, [items.length, updateScrollBounds]);

  if (items.length === 0) return null;

  const scrollByPage = (dir: -1 | 1) => {
    const el = rowRef.current;
    if (!el) return;
    el.scrollBy({ left: dir * el.clientWidth * 0.8, behavior: 'smooth' });
  };

  const rowClass =
    variant === 'posters'
      ? 'horizontal-row horizontal-row-posters'
      : variant === 'genres'
        ? 'horizontal-row horizontal-row-genres'
        : 'horizontal-row';

  return (
    <section aria-label={title}>
      <div className="poster-row-head">
        <h2 className="t-title-large">{title}</h2>
        {subtitle && <span className="t-body-medium">{subtitle}</span>}
      </div>
      <div className="poster-row-wrap">
        <button
          type="button"
          tabIndex={-1}
          aria-label={`Scroll ${title} left`}
          className={`row-chevron is-left${canLeft ? ' is-available' : ''}`}
          onClick={() => scrollByPage(-1)}
        >
          <ChevronLeftIcon />
        </button>

        <div
          ref={rowRef}
          className={rowClass}
          data-focus-row={rowId}
          data-scroll-row="true"
        >
          {items.map((item, idx) => (
            <div key={getKey(item)}>{renderItem(item, idx)}</div>
          ))}
        </div>

        <button
          type="button"
          tabIndex={-1}
          aria-label={`Scroll ${title} right`}
          className={`row-chevron is-right${canRight ? ' is-available' : ''}`}
          onClick={() => scrollByPage(1)}
        >
          <ChevronRightIcon />
        </button>
      </div>
    </section>
  );
}
