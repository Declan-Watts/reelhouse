import { useEffect, useMemo, useRef, useState, type ReactNode, type SVGProps } from 'react';
import {
  buildTranscodePhotoUrl,
  isItemInLibrary,
  isItemPartiallyWatched,
  itemPrimaryTitle,
  itemProgressFraction,
  itemWatchState,
  type MediaItem,
  type PlexMetadataDto,
  type SelectedServer,
} from '../../data/plexModels';
import type { PlexCredit } from '../../data/reelhouseContracts';
import { focusElement, getFocusableElements, trackPointerHover } from '../../nav/spatialNav';
import { PosterCard } from '../kit/MediaCard';
import { OptionRow, type OptionItem } from '../kit/OptionsSheet';
import { useReducedMotion } from '../kit/reducedMotion';
import { TitleCopy } from './titleCopy';
import {
  castInitials,
  crewLine,
  MAX_CAST_DISPLAY,
  splitDetailColumns,
  TITLE_TAB_LABELS,
  type DetailRow,
  type TitleTab,
} from './titleLogic';

/** Poster width in the More like this and More with panes (one full row fits the pane). */
export const TITLE_PANE_POSTER_PX = 112;

/** Pane settle (MOTION-SPEC `Settle`): a tab or season passed within it never loads. */
export const TITLE_SETTLE_MS = 150;

type IconProps = SVGProps<SVGSVGElement>;

export function TrailerIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" {...props}>
      <rect x="3.5" y="5.5" width="17" height="13" rx="2.5" />
      <path d="M10.5 9.5v5l4-2.5z" fill="currentColor" stroke="none" />
    </svg>
  );
}

export function DownloadIcon(props: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" {...props}>
      <path d="M12 4v10M7.5 9.5L12 14l4.5-4.5M5 18.5h14" />
    </svg>
  );
}

/**
 * A secondary action as a round glass icon. Focus (or hover) fills it cream and shows its label
 * beside the icon, as drawn in T2 f2. The label is always the accessible name.
 */
export function TitleIconAction({
  icon,
  label,
  onClick,
  focusId,
  disabled = false,
}: {
  icon: ReactNode;
  label: string;
  onClick: () => void;
  focusId?: string;
  disabled?: boolean;
}) {
  return (
    <button
      type="button"
      className="title-icon-action"
      aria-label={label}
      data-focusable="true"
      data-focus-id={focusId}
      disabled={disabled}
      onClick={onClick}
      onPointerMove={trackPointerHover}
    >
      {icon}
      <span className="title-icon-label">{label}</span>
    </button>
  );
}

/**
 * Small opaque menu that pops from the More button's corner (T2 f2, MOTION 4.8 menu). It is a
 * focus scope: arrows stay inside, Back (reelhouse:dismiss) or a choice closes it and focus
 * returns to More.
 */
export function TitleMoreMenu({
  open,
  options,
  onDismiss,
  returnFocusId,
}: {
  open: boolean;
  options: readonly OptionItem[];
  onDismiss: () => void;
  returnFocusId: string;
}) {
  const ref = useRef<HTMLDivElement | null>(null);
  const wasOpen = useRef(false);

  useEffect(() => {
    if (open) {
      wasOpen.current = true;
      const el = ref.current;
      if (el) focusElement(getFocusableElements(el)[0] ?? null, { scroll: false });
      return;
    }
    if (wasOpen.current) {
      wasOpen.current = false;
      focusElement(document.querySelector<HTMLElement>(`[data-focus-id="${returnFocusId}"]`), { scroll: false });
    }
  }, [open, returnFocusId]);

  useEffect(() => {
    const el = ref.current;
    if (!open || !el) return;
    const onDismissEvent = () => onDismiss();
    const onPointerDown = (e: PointerEvent) => {
      if (!el.contains(e.target as Node)) onDismiss();
    };
    el.addEventListener('reelhouse:dismiss', onDismissEvent);
    document.addEventListener('pointerdown', onPointerDown, true);
    return () => {
      el.removeEventListener('reelhouse:dismiss', onDismissEvent);
      document.removeEventListener('pointerdown', onPointerDown, true);
    };
  }, [open, onDismiss]);

  if (!open) return null;
  return (
    <div ref={ref} className="title-more-menu" role="menu" data-focus-modal="true" aria-label={TitleCopy.MORE}>
      {options.map((item) => (
        <OptionRow key={item.id} item={item} />
      ))}
    </div>
  );
}

/**
 * The tab strip under the hero. Focusing a tab switches the pane after the settle; a tab passed
 * within it never loads. Selected is the coral underline; focus is cream.
 */
export function TitleTabStrip({
  tabs,
  activeTab,
  onSelect,
}: {
  tabs: readonly TitleTab[];
  activeTab: TitleTab;
  onSelect: (tab: TitleTab) => void;
}) {
  const reducedMotion = useReducedMotion();
  const timerRef = useRef<number | null>(null);

  useEffect(
    () => () => {
      if (timerRef.current !== null) window.clearTimeout(timerRef.current);
    },
    [],
  );

  const scheduleSelect = (tab: TitleTab) => {
    if (timerRef.current !== null) window.clearTimeout(timerRef.current);
    if (tab === activeTab) return;
    if (reducedMotion) {
      onSelect(tab);
      return;
    }
    timerRef.current = window.setTimeout(() => {
      timerRef.current = null;
      onSelect(tab);
    }, TITLE_SETTLE_MS);
  };

  return (
    <div className="title-tabs" data-title-zone="tabs">
      <div className="title-tabs-list" role="tablist" aria-label="Title sections" data-focus-row="detail-tabs">
        {tabs.map((tab) => {
          const isSelected = tab === activeTab;
          return (
            <button
              key={tab}
              type="button"
              role="tab"
              aria-selected={isSelected}
              className={`title-tab-btn${isSelected ? ' is-selected' : ''}`}
              data-focusable="true"
              data-focus-id={isSelected ? 'detail-active-tab' : `detail-tab-${tab}`}
              data-focus-up="detail-primary"
              data-focus-down={tab === 'details' ? undefined : 'detail-tab-anchor'}
              onClick={() => {
                if (timerRef.current !== null) window.clearTimeout(timerRef.current);
                onSelect(tab);
              }}
              onFocus={() => scheduleSelect(tab)}
              onPointerMove={trackPointerHover}
            >
              {TITLE_TAB_LABELS[tab]}
            </button>
          );
        })}
      </div>
    </div>
  );
}

/** Swaps pane content in place: old fades out 90 ms, new fades in 120 ms (MOTION 4.4). */
export function TitlePaneSwitch({ paneKey, children }: { paneKey: string; children: ReactNode }) {
  return (
    <div key={paneKey} className="title-pane-swap">
      {children}
    </div>
  );
}

function posterUrl(server: SelectedServer, item: MediaItem): string | null {
  return buildTranscodePhotoUrl(
    server.baseUrl,
    item.posterPath,
    server.accessToken,
    TITLE_PANE_POSTER_PX * 2,
    TITLE_PANE_POSTER_PX * 3,
  );
}

function PanePosterRow({
  items,
  server,
  rowId,
  firstFocusId,
  onOpen,
  onOptions,
}: {
  items: readonly MediaItem[];
  server: SelectedServer;
  rowId: string;
  firstFocusId: string;
  onOpen: (item: MediaItem) => void;
  onOptions?: (item: MediaItem) => void;
}) {
  return (
    <div className="horizontal-row title-pane-posters" data-focus-row={rowId} data-scroll-row="true">
      {items.map((item, idx) => (
        <PosterCard
          key={`${item.type}/${item.ratingKey}`}
          title={itemPrimaryTitle(item)}
          subtitle={item.year ? String(item.year) : null}
          imageUrl={posterUrl(server, item)}
          watched={itemWatchState(item).kind === 'watched'}
          progressFraction={isItemPartiallyWatched(item) ? itemProgressFraction(item) : 0}
          notOnServer={!isItemInLibrary(item)}
          widthPx={TITLE_PANE_POSTER_PX}
          showCaption={false}
          focusId={idx === 0 ? firstFocusId : `${rowId}-${item.ratingKey}`}
          upTarget="detail-active-tab"
          onClick={() => onOpen(item)}
          onOptions={onOptions ? () => onOptions(item) : undefined}
        />
      ))}
    </div>
  );
}

export function MoreLikeThisPane({
  items,
  server,
  onOpen,
  onOptions,
}: {
  items: readonly MediaItem[];
  server: SelectedServer;
  onOpen: (item: MediaItem) => void;
  /** Options key / context menu opens the shared title sheet (R5-HOLD). */
  onOptions?: (item: MediaItem) => void;
}) {
  const unique = useMemo(() => {
    const seen = new Set<string>();
    return items.filter((item) => {
      const k = `${item.type}/${item.ratingKey}`;
      if (seen.has(k)) return false;
      seen.add(k);
      return true;
    });
  }, [items]);
  if (unique.length === 0) return null;
  return <PanePosterRow items={unique} server={server} rowId="detail-more-like-this" firstFocusId="detail-tab-anchor" onOpen={onOpen}
    onOptions={onOptions} />;
}

export interface MoreWithState {
  readonly id: string;
  readonly name: string;
  readonly items: MediaItem[];
}

/**
 * Cast and crew pane: one row of round photos (cream ring on the photo only), the crew on one
 * line under it. Enter on a person swaps the pane to "More with {name}" once the server answers;
 * Back returns to that person.
 */
export function CastPane({
  metadata,
  server,
  moreWith,
  moreWithCheckedId,
  onRequestMoreWith,
  onNothingMoreWith,
  onOpen,
  onOptions,
}: {
  metadata: PlexMetadataDto;
  server: SelectedServer;
  moreWith: MoreWithState | null;
  moreWithCheckedId: string | null;
  onRequestMoreWith?: (actor: PlexCredit) => void;
  onNothingMoreWith?: (name: string) => void;
  onOpen: (item: MediaItem) => void;
  onOptions?: (item: MediaItem) => void;
}) {
  const cast = useMemo(() => (metadata.roles ?? []).slice(0, MAX_CAST_DISPLAY), [metadata.roles]);
  const crew = useMemo(() => crewLine(metadata), [metadata]);
  const [openedFor, setOpenedFor] = useState<{ person: PlexCredit; focusId: string } | null>(null);
  const restoreRef = useRef<string | null>(null);

  const ready = Boolean(openedFor && moreWith && moreWith.id === openedFor.person.id && moreWith.items.length > 0);
  const checkedEmpty = Boolean(openedFor && moreWithCheckedId === openedFor.person.id && !ready);

  useEffect(() => {
    if (!checkedEmpty || !openedFor) return;
    setOpenedFor(null);
    onNothingMoreWith?.(openedFor.person.tag);
  }, [checkedEmpty, openedFor, onNothingMoreWith]);

  useEffect(() => {
    if (ready) {
      focusElement(document.querySelector<HTMLElement>('[data-focus-id="detail-more-with-first"]'), { scroll: false });
    } else if (!openedFor && restoreRef.current) {
      const id = restoreRef.current;
      restoreRef.current = null;
      focusElement(document.querySelector<HTMLElement>(`[data-focus-id="${id}"]`), { scroll: false });
    }
  }, [ready, openedFor]);

  // Back while "More with" shows (or loads) returns to the person, before the page's own Back.
  useEffect(() => {
    if (!openedFor) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key !== 'Escape' && e.key !== 'Backspace') return;
      if (document.querySelector('[data-focus-modal="true"]')) return;
      e.preventDefault();
      e.stopImmediatePropagation();
      restoreRef.current = openedFor.focusId;
      setOpenedFor(null);
    };
    window.addEventListener('keydown', onKeyDown, true);
    return () => window.removeEventListener('keydown', onKeyDown, true);
  }, [openedFor]);

  if (ready && openedFor && moreWith) {
    return (
      <TitlePaneSwitch paneKey={`more-with-${moreWith.id}`}>
        <div className="title-more-with" data-title-more-with="open">
          <h3 className="title-pane-heading">{TitleCopy.moreWith(moreWith.name)}</h3>
          <PanePosterRow items={moreWith.items} server={server} rowId="detail-more-with" firstFocusId="detail-more-with-first"
            onOpen={onOpen} onOptions={onOptions} />
        </div>
      </TitlePaneSwitch>
    );
  }

  const line: DetailRow[] = openedFor ? [{ label: TitleCopy.LOOKING, value: '' }] : crew;
  return (
    <TitlePaneSwitch paneKey="cast">
      <div className="title-cast-pane" data-title-more-with={openedFor ? 'open' : undefined}>
        {cast.length > 0 && (
          <div className="horizontal-row title-cast-row" data-focus-row="detail-cast" data-scroll-row="true">
            {cast.map((person, idx) => {
              const focusId = idx === 0 ? 'detail-tab-anchor' : `cast-${person.id ?? idx}`;
              return (
                <CastFace
                  key={person.id ?? `${person.tag}-${idx}`}
                  person={person}
                  server={server}
                  focusId={focusId}
                  onSelect={
                    onRequestMoreWith && person.id?.trim()
                      ? () => {
                          setOpenedFor({ person, focusId });
                          onRequestMoreWith(person);
                        }
                      : undefined
                  }
                />
              );
            })}
          </div>
        )}
        {line.length > 0 && (
          <div className="title-crew-line">
            {line.map((row) => (
              <span key={row.label}>
                <b>{row.label}</b>
                {row.value && ` ${row.value}`}
              </span>
            ))}
          </div>
        )}
      </div>
    </TitlePaneSwitch>
  );
}

function CastFace({
  person,
  server,
  focusId,
  onSelect,
}: {
  person: PlexCredit;
  server: SelectedServer;
  focusId: string;
  onSelect?: () => void;
}) {
  const [failedUrl, setFailedUrl] = useState<string | null>(null);
  const thumbUrl = buildTranscodePhotoUrl(server.baseUrl, person.thumb ?? null, server.accessToken, 192, 192);
  const showPhoto = Boolean(thumbUrl && failedUrl !== thumbUrl);
  return (
    <button
      type="button"
      className="title-cast-face"
      data-focusable="true"
      data-focus-id={focusId}
      data-focus-up="detail-active-tab"
      aria-label={[person.tag, person.role?.trim()].filter(Boolean).join(', ')}
      onClick={onSelect}
      onPointerMove={trackPointerHover}
    >
      <span className="title-cast-photo">
        {showPhoto && thumbUrl ? (
          <img src={thumbUrl} alt="" loading="lazy" decoding="async" onError={() => setFailedUrl(thumbUrl)} />
        ) : (
          <span className="title-cast-initials" aria-hidden="true">
            {castInitials(person.tag)}
          </span>
        )}
      </span>
      <span className="title-cast-name">{person.tag}</span>
      {person.role?.trim() && <span className="title-cast-role">{person.role.trim()}</span>}
    </button>
  );
}

/** Details in two columns (T2 f4). Not focusable; `lead` is an optional synopsis or tagline. */
export function DetailsPane({ rows, lead, leadLines = 1 }: { rows: readonly DetailRow[]; lead?: string | null; leadLines?: 1 | 3 }) {
  const [left, right] = splitDetailColumns(rows);
  return (
    <TitlePaneSwitch paneKey="details">
      <div className="title-details-pane">
        {lead?.trim() && <p className={`title-details-lead clamp-${leadLines}`}>{lead.trim()}</p>}
        <div className="title-details-cols">
          {[left, right].map((col, i) => (
            <dl key={i} className="title-details-col">
              {col.map((row) => (
                <div key={row.label} className="title-details-row">
                  <dt>{row.label}</dt>
                  <dd>{row.value}</dd>
                </div>
              ))}
            </dl>
          ))}
        </div>
      </div>
    </TitlePaneSwitch>
  );
}
