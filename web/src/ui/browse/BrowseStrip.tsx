import { useCallback, useEffect, useRef, useState, useSyncExternalStore, type ReactNode, type RefObject } from 'react';
import type { FirstCharacter } from '../../data/reelhouseContracts';
import { focusElement, trackPointerHover } from '../../nav/spatialNav';
import { KitBadge } from '../kit/KitBadge';
import { BrowseCopy, letterBucketFor, type BrowseDetailLine } from './browseDetail';
import { sectionNoun } from './browseState';

/** Focus rests this long before the detail line or the grid follows (MOTION-SPEC Rest). */
const REST_MS = 300;

/** A tiny store so focus moves update the strip and the rail without re-rendering the grid. */
export interface ValueStore<T> {
  get(): T;
  set(value: T): void;
  subscribe(listener: () => void): () => void;
}

export function createValueStore<T>(initial: T): ValueStore<T> {
  let value = initial;
  const listeners = new Set<() => void>();
  return {
    get: () => value,
    set(next) {
      if (Object.is(next, value)) return;
      value = next;
      listeners.forEach((l) => l());
    },
    subscribe(listener) {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
  };
}

function useStoreValue<T>(store: ValueStore<T>): T {
  return useSyncExternalStore(store.subscribe, store.get, store.get);
}

/**
 * B2 detail line: a fixed strip above every grid. The left names the focused title once focus has
 * rested 300 ms (a held key never changes it; the new text fades in). The right holds the count and
 * the grid's own controls (Sort, Unwatched).
 */
export function BrowseDetailStrip({ store, count, placeholder, upFocusId, children }: {
  store: ValueStore<BrowseDetailLine | null>;
  count?: string | null;
  placeholder?: string;
  /** Up from the strip's controls goes here (the selected view chip), not to the account pill. */
  upFocusId?: string;
  children?: ReactNode;
}) {
  const focused = useStoreValue(store);
  const stripRef = useRef<HTMLDivElement | null>(null);
  useEffect(() => {
    const strip = stripRef.current;
    if (!strip || !upFocusId) return;
    const onDirection = (event: Event) => {
      if ((event as CustomEvent<{ direction: string }>).detail.direction !== 'up') return;
      const target = document.querySelector<HTMLElement>(`[data-focus-id="${CSS.escape(upFocusId)}"]`);
      if (target && focusElement(target, { scroll: false })) event.preventDefault();
    };
    strip.addEventListener('reelhouse:direction', onDirection);
    return () => strip.removeEventListener('reelhouse:direction', onDirection);
  }, [upFocusId]);
  const [shown, setShown] = useState<BrowseDetailLine | null>(focused);
  useEffect(() => {
    if (focused?.key === shown?.key) return;
    if (shown === null || focused === null) {
      setShown(focused);
      return;
    }
    const timer = window.setTimeout(() => setShown(focused), REST_MS);
    return () => window.clearTimeout(timer);
  }, [focused, shown]);

  return (
    <div className="browse-strip" data-focus-row="browse-strip" ref={stripRef}>
      <div className="browse-strip-text" key={shown?.key ?? 'none'} aria-live="polite">
        <div className="browse-strip-title clamp-1">{shown?.title ?? placeholder ?? ''}</div>
        {shown && (shown.meta.length > 0 || shown.status) && (
          <div className="browse-strip-meta">
            {shown.meta.length > 0 && <span className="clamp-1">{shown.meta.join('   ')}</span>}
            {shown.status && <KitBadge label={shown.status} />}
          </div>
        )}
      </div>
      {count && <span className="t-label-medium browse-count">{count}</span>}
      {children}
    </div>
  );
}

/** True when nothing follows [cell] on its grid row (the last column or the last item). */
export function isRowEnd(cell: HTMLElement): boolean {
  const next = cell.nextElementSibling as HTMLElement | null;
  return !next || Math.abs(next.getBoundingClientRect().top - cell.getBoundingClientRect().top) >= 2;
}

/** Right at the last column of a grid without a rail stays put (never the account pill). */
export function useRightEdgeStop(ref: RefObject<HTMLElement | null>, cellSelector: string): void {
  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    const onDirection = (event: Event) => {
      if ((event as CustomEvent<{ direction: string }>).detail.direction !== 'right') return;
      const cell = (event.target as HTMLElement | null)?.closest<HTMLElement>(cellSelector);
      if (cell && isRowEnd(cell)) event.preventDefault();
    };
    el.addEventListener('reelhouse:direction', onDirection);
    return () => el.removeEventListener('reelhouse:direction', onDirection);
  });
}

export function railFocusId(label: string): string {
  return `browse-rail-${label}`;
}

/** Focus the rail on the letter of [position] (Right at the last column). */
export function focusRailAt(buckets: readonly FirstCharacter[], position: number): boolean {
  const bucket = letterBucketFor(buckets, position);
  if (!bucket) return false;
  const el = document.querySelector<HTMLElement>(`[data-focus-id="${CSS.escape(railFocusId(bucket.label))}"]`);
  return focusElement(el, { scroll: false });
}

/**
 * B2 visible A to Z rail beside a title-sorted grid. The current letter (from [positionStore]) carries
 * the coral mark. Up and Down walk letters; focus resting on a new letter calls [onRestJump] (the grid
 * cuts there). Left or OK calls [onLeave] (focus to the first title of that letter). Right stays put.
 * Back returns to the grid via [onBack].
 */
export function LetterRail({ buckets, positionStore, sectionType, onRestJump, onLeave, onBack }: {
  buckets: readonly FirstCharacter[];
  positionStore: ValueStore<number>;
  sectionType: string | null | undefined;
  onRestJump: (bucket: FirstCharacter) => void;
  onLeave: (bucket: FirstCharacter) => void;
  onBack: () => void;
}) {
  const railRef = useRef<HTMLDivElement | null>(null);
  const currentLabel = useSyncExternalStore(
    positionStore.subscribe,
    () => letterBucketFor(buckets, positionStore.get())?.label ?? null,
  );
  const [focusedIndex, setFocusedIndex] = useState(-1);
  const jumpedRef = useRef(-1);
  const [singular, plural] = sectionNoun(sectionType);

  useEffect(() => {
    if (focusedIndex < 0 || focusedIndex === jumpedRef.current) return;
    const timer = window.setTimeout(() => {
      const bucket = buckets[focusedIndex];
      if (!bucket) return;
      jumpedRef.current = focusedIndex;
      onRestJump(bucket);
    }, REST_MS);
    return () => window.clearTimeout(timer);
  }, [buckets, focusedIndex, onRestJump]);

  const indexOf = useCallback((el: EventTarget | null) => {
    const label = el instanceof HTMLElement ? el.dataset.letter : undefined;
    return label === undefined ? -1 : buckets.findIndex((b) => b.label === label);
  }, [buckets]);

  useEffect(() => {
    const rail = railRef.current;
    if (!rail) return;
    const onDirection = (event: Event) => {
      const dir = (event as CustomEvent<{ direction: string }>).detail.direction;
      const index = indexOf(event.target);
      if (index < 0) return;
      if (dir === 'left') {
        event.preventDefault();
        onLeave(buckets[index]!);
      } else if (dir === 'right' || (dir === 'up' && index === 0) || (dir === 'down' && index === buckets.length - 1)) {
        event.preventDefault();
      }
    };
    const onBackEvent = (event: Event) => {
      event.preventDefault();
      onBack();
    };
    rail.addEventListener('reelhouse:direction', onDirection);
    rail.addEventListener('reelhouse:back', onBackEvent);
    return () => {
      rail.removeEventListener('reelhouse:direction', onDirection);
      rail.removeEventListener('reelhouse:back', onBackEvent);
    };
  }, [buckets, indexOf, onBack, onLeave]);

  const focusedBucket = focusedIndex >= 0 ? buckets[focusedIndex] : undefined;
  return (
    <div className="browse-rail-wrap">
      <div className="browse-rail" ref={railRef} role="group" aria-label={BrowseCopy.LETTER_RAIL}>
        {buckets.map((bucket, index) => (
          <button
            key={`${bucket.label}:${bucket.offset}`}
            type="button"
            className={`browse-rail-letter${bucket.label === currentLabel ? ' is-current' : ''}`}
            data-focusable="true"
            data-focus-id={railFocusId(bucket.label)}
            data-letter={bucket.label}
            aria-label={BrowseCopy.letterCount(bucket.label, bucket.count, singular, plural)}
            onFocus={(event) => {
              // Entering from the grid lands on the current letter without a jump.
              if (!railRef.current?.contains(event.relatedTarget as Node | null)) jumpedRef.current = index;
              setFocusedIndex(index);
            }}
            onBlur={() => setFocusedIndex((current) => (current === index ? -1 : current))}
            onPointerMove={trackPointerHover}
            onClick={() => onLeave(bucket)}
          >
            {bucket.label}
          </button>
        ))}
      </div>
      {focusedBucket && (
        <div className="browse-rail-label" aria-hidden="true">
          {BrowseCopy.letterCount(focusedBucket.label, focusedBucket.count, singular, plural)}
        </div>
      )}
    </div>
  );
}

/** The large letter at the centre after a jump: in 120 ms, holds 600 ms, out 200 ms. */
export function BigLetter({ jump }: { jump: { label: string; nonce: number } | null }) {
  if (!jump) return null;
  return (
    <div className="browse-big-letter-wrap" aria-hidden="true">
      <div className="browse-big-letter" key={jump.nonce}>{jump.label}</div>
    </div>
  );
}
