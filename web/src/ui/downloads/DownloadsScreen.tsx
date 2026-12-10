import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { downloadSections, retryDownloads, viewerOwns, type DownloadItem } from '../../data/downloads';
import { downloadsClient } from '../../data/downloadsClient';
import { useSession } from '../../services/appServices';
import type { MediaItem, SelectedServer } from '../../data/plexModels';
import { focusElement, isTopTabsFocused, restoreRouteFocus, trackPointerHover } from '../../nav/spatialNav';
import { SearchIcon } from '../kit/Icons';
import { OptionsSheet } from '../kit/OptionsSheet';
import { ToastHost, useToastController } from '../kit/Toast';
import { Vocabulary } from '../kit/vocabulary';
import { homeArtUrl } from '../home/useHomeData';
import { useReportScroll } from '../shellContext';
import { downloadsCopy } from './downloadsCopy';
import {
  downloadOkAction,
  downloadOpenTarget,
  downloadsMessage,
  failedItems,
  retryToast,
  retryingStatus,
  tryAgainAllLabel,
} from './downloadsLogic';
import {
  LOOKING_KEY,
  downloadChildTitle,
  downloadRowDetail,
  downloadRowMeta,
  downloadStatus,
  downloadsEntries,
  downloadsRowOrder,
  downloadsSummary,
  focusAfterCollapse,
  rowGrouped,
  rowLead,
  type DownloadStatus,
  type DownloadsEntry,
} from './downloadsRows';
import './downloadsRetry.css';
import { SCREEN_DOWNLOADS_REFRESH_MS, useDownloadMatch, useDownloadViewer, useDownloads } from './useDownloads';

/** "Still looking" open or closed, kept for the session so coming back shows the same view. */
const lookingMemory = { expanded: false };

const THUMB_SIZE = { width: 68, height: 100 };
const focusIdFor = (key: string) => `downloads-${key}`;

/**
 * Downloads tab (W12): a summary line, then one row per film or show, the viewer's own first.
 * Refreshes every 5 s while shown; rows keep their place while the screen is open and re-sort on
 * the next visit. Up/Down only; OK opens the title or opens a show's episodes; on a failed title OK
 * offers Try again or Open title, and on a show group with failed episodes Try again (all) or Open
 * (the row's Try again button does the same with a pointer). Back
 * closes an open group first, then App takes it (the tab, then Home).
 */
export function DownloadsScreen({ server, onOpen }: { server: SelectedServer; onOpen: (item: MediaItem) => void }) {
  const toast = useToastController();
  const scrollRef = useRef<HTMLDivElement | null>(null);
  const pageRef = useRef<HTMLDivElement | null>(null);
  useReportScroll(scrollRef);
  const result = useDownloads(SCREEN_DOWNLOADS_REFRESH_MS);
  const viewer = useDownloadViewer();
  const [lookingExpanded, setLookingExpanded] = useState(lookingMemory.expanded);
  const [expandedRows, setExpandedRows] = useState<ReadonlySet<string>>(() => new Set());
  const [pendingFocus, setPendingFocus] = useState<string | null>(null);
  useEffect(() => { lookingMemory.expanded = lookingExpanded; }, [lookingExpanded]);
  useEffect(() => { document.title = `${Vocabulary.DOWNLOADS} · Reelhouse`; }, []);

  const sections = useMemo(() => result?.kind === 'loaded'
    ? downloadSections(result.snapshot, (item) => viewerOwns(viewer, item), Date.now()) : [], [result, viewer]);
  // The order rows had on this visit; polls never move a row under the remote.
  const rowOrder = useRef<string[]>([]);
  const entries = useMemo(() => {
    const next = downloadsEntries(sections, rowOrder.current, expandedRows, lookingExpanded);
    rowOrder.current = [...new Set([...rowOrder.current, ...downloadsRowOrder(next)])];
    return next;
  }, [sections, expandedRows, lookingExpanded]);
  const summary = useMemo(() => downloadsSummary(sections), [sections]);
  const nowMs = useMemo(() => Date.now(), [sections]);
  // While away from home the last list would be stale, so only the message shows.
  const message = downloadsMessage(result, sections.length > 0);

  const notFound = useCallback(() => { toast.show(Vocabulary.DOWNLOADS_NOT_FOUND); }, [toast]);
  const open = useCallback((item: DownloadItem, match: MediaItem | null) => {
    const target = downloadOpenTarget(item, match);
    if (target) onOpen(target);
    else notFound();
  }, [notFound, onOpen]);

  // Try again on failed titles: row or item keys with a call running, and the OK choice that is open.
  // A show group sends all its failed ids in one call and is marked busy by its row key.
  const { authToken } = useSession();
  const [retrying, setRetrying] = useState<ReadonlySet<string>>(() => new Set());
  const retryingNow = useRef(new Set<string>());
  const [choice, setChoice] = useState<Choice | null>(null);
  const tryAgain = useCallback(async (key: string, ids: readonly string[]) => {
    if (!authToken || ids.length === 0 || retryingNow.current.has(key)) return;
    retryingNow.current.add(key);
    setRetrying(new Set(retryingNow.current));
    const { outcome, count } = await retryDownloads(authToken, ids);
    retryingNow.current.delete(key);
    setRetrying(new Set(retryingNow.current));
    toast.show(retryToast(outcome, count));
    if (outcome === 'started') void downloadsClient.refresh(authToken);
  }, [authToken, toast]);
  const choose = useCallback((next: Choice) => setChoice(next), []);

  // Coming back from a title: return to the row focused before leaving, else the first row.
  // Arriving from the tab bar leaves focus on the tab, like the other tabs.
  const placed = useRef(false);
  useEffect(() => {
    if (placed.current || result == null) return;
    placed.current = true;
    if (isTopTabsFocused()) return;
    if (restoreRouteFocus(window.location.pathname + window.location.search)) return;
    focusElement(document.querySelector<HTMLElement>('.downloads-list [data-focusable="true"]'), { scroll: false });
  }, [result]);

  useEffect(() => {
    if (!pendingFocus) return;
    setPendingFocus(null);
    focusElement(document.querySelector<HTMLElement>(`[data-focus-id="${CSS.escape(focusIdFor(pendingFocus))}"]`));
  }, [pendingFocus, entries]);

  // Back closes an open show group first, then "Still looking"; after that App has it.
  const backState = useRef({ expandedRows, lookingExpanded, entries });
  backState.current = { expandedRows, lookingExpanded, entries };
  useEffect(() => {
    const page = pageRef.current;
    if (!page) return;
    const onBack = (event: Event) => {
      const state = backState.current;
      if (state.expandedRows.size > 0) {
        event.preventDefault();
        const focused = (document.activeElement as HTMLElement | null)?.dataset.entryKey ?? null;
        setPendingFocus(focusAfterCollapse(focused, state.entries));
        setExpandedRows(new Set());
      } else if (state.lookingExpanded) {
        event.preventDefault();
        setPendingFocus(LOOKING_KEY);
        setLookingExpanded(false);
      }
    };
    page.addEventListener('reelhouse:back', onBack);
    return () => page.removeEventListener('reelhouse:back', onBack);
  }, []);

  const toggleRow = useCallback((key: string) => {
    setExpandedRows((current) => {
      const next = new Set(current);
      if (next.has(key)) next.delete(key);
      else next.add(key);
      return next;
    });
  }, []);

  const group = choice?.group;
  return (
    <div ref={pageRef} className="tab-screen downloads-screen" data-focus-content="true">
      <div ref={scrollRef} className="tab-scroll-area" data-scroll-vertical="true">
        <div className="downloads-body">
          <div className="downloads-titleline">
            <h1 className="t-headline-medium">{Vocabulary.DOWNLOADS}</h1>
            {summary.length > 0 && (
              <div className="downloads-summary">
                {summary.map((chip) => (
                  <span key={chip.label} className="downloads-sum">
                    <span className={`dl-dot is-${chip.tone}`} aria-hidden="true" />
                    <b key={chip.count} className="dl-swap">{chip.count}</b>
                    {chip.label}
                  </span>
                ))}
              </div>
            )}
          </div>
          {message && <p className="downloads-message t-body-large" role="status">{message}</p>}
          {result?.kind === 'loaded' && (
            <div className="downloads-list">
              {entries.map((entry) => (
                <DownloadsLine key={entry.key} entry={entry} server={server} watchlist={viewer.watchlist}
                  nowMs={nowMs} retrying={retrying} onOpen={open} onChoose={choose} onRetry={tryAgain}
                  onToggleRow={toggleRow} onToggleLooking={() => setLookingExpanded((current) => !current)} />
              ))}
            </div>
          )}
        </div>
      </div>
      <OptionsSheet
        open={choice != null}
        title={choice?.item.title ?? ''}
        subtitle={choice ? downloadStatus(choice.item).label : null}
        options={group ? [
          { id: 'retry', label: tryAgainAllLabel(group.failed),
            onClick: () => { setChoice(null); void tryAgain(group.key, group.failed.map((i) => i.id)); } },
          { id: 'open', label: group.expanded ? downloadsCopy.closeGroupChoice : downloadsCopy.openGroupChoice,
            onClick: () => { setChoice(null); toggleRow(group.key); } },
        ] : choice ? [
          { id: 'retry', label: downloadsCopy.tryAgain, onClick: () => { setChoice(null); void tryAgain(choice.item.id, [choice.item.id]); } },
          { id: 'open', label: downloadsCopy.openTitle, onClick: () => { setChoice(null); open(choice.item, choice.match); } },
        ] : []}
        onDismiss={() => setChoice(null)}
      />
      <ToastHost controller={toast} />
    </div>
  );
}

/** The OK choice: one failed title, or a show group with failed episodes. */
interface Choice {
  item: DownloadItem;
  match: MediaItem | null;
  group?: { key: string; failed: DownloadItem[]; expanded: boolean };
}

interface RetryProps {
  retrying: ReadonlySet<string>;
  onChoose: (choice: Choice) => void;
  /** Try again under [key] (an item id, or a group's row key) for [ids]. */
  onRetry: (key: string, ids: readonly string[]) => void;
}

function DownloadsLine({ entry, server, watchlist, nowMs, onOpen, onToggleRow, onToggleLooking, ...retry }: {
  entry: DownloadsEntry;
  server: SelectedServer;
  watchlist: readonly MediaItem[];
  nowMs: number;
  onOpen: (item: DownloadItem, match: MediaItem | null) => void;
  onToggleRow: (key: string) => void;
  onToggleLooking: () => void;
} & RetryProps) {
  switch (entry.kind) {
    case 'section':
      return <h2 className="dl-head is-big">{entry.title} <span className="n">{entry.count}</span></h2>;
    case 'failed':
      return (
        <h3 className="dl-head is-failed">
          {Vocabulary.DOWNLOADS_GROUP_FAILED} <span className="n">{downloadsCopy.failedCount(entry.count, entry.titles)}</span>
        </h3>
      );
    case 'row':
      return <DownloadRowLine entry={entry} server={server} watchlist={watchlist} nowMs={nowMs}
        onOpen={onOpen} onToggle={onToggleRow} {...retry} />;
    case 'child':
      return <DownloadChildLine entry={entry} server={server} watchlist={watchlist} onOpen={onOpen} {...retry} />;
    case 'looking':
      return <LookingLine entry={entry} onToggle={onToggleLooking} />;
  }
}

function DownloadRowLine({ entry, server, watchlist, nowMs, onOpen, onToggle, retrying, onChoose, onRetry }: {
  entry: Extract<DownloadsEntry, { kind: 'row' }>;
  server: SelectedServer;
  watchlist: readonly MediaItem[];
  nowMs: number;
  onOpen: (item: DownloadItem, match: MediaItem | null) => void;
  onToggle: (key: string) => void;
} & RetryProps) {
  const ref = useRef<HTMLButtonElement>(null);
  const lead = rowLead(entry.row);
  const match = useDownloadMatch(server, lead, watchlist, ref);
  const grouped = rowGrouped(entry.row);
  const failed = grouped ? failedItems(entry.row.items) : [];
  const action = downloadOkAction(lead, grouped, failed.length);
  const retryKey = action === 'chooseGroup' ? entry.key : lead.id;
  const retryIds = action === 'chooseGroup' ? failed.map((item) => item.id) : [lead.id];
  const busy = (action === 'choose' || action === 'chooseGroup') && retrying.has(retryKey);
  const status = busy ? retryingStatus : downloadStatus(lead);
  const meta = downloadRowMeta(entry.row);
  const detail = downloadRowDetail(entry.row, nowMs);
  const hint = grouped ? (entry.expanded ? downloadsCopy.closeGroup : downloadsCopy.openGroup) : null;
  const thumb = match?.posterPath ? homeArtUrl(server, match.posterPath, THUMB_SIZE) : null;
  const onClick = () => {
    if (action === 'toggle') onToggle(entry.key);
    else if (action === 'choose') onChoose({ item: lead, match });
    else if (action === 'chooseGroup') onChoose({ item: lead, match, group: { key: entry.key, failed, expanded: entry.expanded } });
    else onOpen(lead, match);
  };
  return (
    <RetryWrap show={action === 'choose' || action === 'chooseGroup'} busy={busy} onRetry={() => onRetry(retryKey, retryIds)}>
    <button ref={ref} type="button" className="dl-row" data-focusable="true" data-focus-id={focusIdFor(entry.key)}
      data-entry-key={entry.key} aria-expanded={grouped ? entry.expanded : undefined}
      aria-label={[lead.title, meta, detail, status.label, status.extra, hint].filter(Boolean).join(', ')}
      onPointerMove={trackPointerHover} onClick={onClick}>
      <span className="dl-thumb" aria-hidden="true">{thumb && <img src={thumb} alt="" loading="lazy" decoding="async" />}</span>
      <span className="dl-text" aria-hidden="true">
        <span className="dl-title">{lead.title}{meta && <small>{meta}</small>}</span>
        {detail && <span className="dl-detail">{detail}</span>}
      </span>
      <StatusColumn status={status} />
    </button>
    </RetryWrap>
  );
}

/**
 * A failed line gets a visible Try again button for the pointer. It is not a focus stop: the
 * remote and keyboard reach the same action through OK on the row (one focus stop per row).
 */
function RetryWrap({ show, busy, onRetry, children }: {
  show: boolean;
  busy: boolean;
  onRetry: () => void;
  children: ReactNode;
}) {
  if (!show) return <>{children}</>;
  return (
    <div className="dl-row-wrap">
      {children}
      <button type="button" className="dl-retry" tabIndex={-1} disabled={busy} onClick={onRetry}>
        {downloadsCopy.tryAgain}
      </button>
    </div>
  );
}

function DownloadChildLine({ entry, server, watchlist, onOpen, retrying, onChoose, onRetry }: {
  entry: Extract<DownloadsEntry, { kind: 'child' }>;
  server: SelectedServer;
  watchlist: readonly MediaItem[];
  onOpen: (item: DownloadItem, match: MediaItem | null) => void;
} & RetryProps) {
  const ref = useRef<HTMLButtonElement>(null);
  const match = useDownloadMatch(server, entry.item, watchlist, ref);
  const action = downloadOkAction(entry.item, false);
  // A child is busy on its own call or while its show group's call runs.
  const busy = action === 'choose' && (retrying.has(entry.item.id) || retrying.has(entry.parentKey));
  const status = busy ? retryingStatus : downloadStatus(entry.item);
  const title = downloadChildTitle(entry.item);
  return (
    <RetryWrap show={action === 'choose'} busy={busy} onRetry={() => onRetry(entry.item.id, [entry.item.id])}>
    <button ref={ref} type="button" className="dl-row is-child" data-focusable="true" data-focus-id={focusIdFor(entry.key)}
      data-entry-key={entry.key}
      aria-label={[entry.item.title, title, status.label, status.extra].filter(Boolean).join(', ')}
      onPointerMove={trackPointerHover}
      onClick={() => (action === 'choose' ? onChoose({ item: entry.item, match }) : onOpen(entry.item, match))}>
      <span className="dl-thumb is-empty" aria-hidden="true" />
      <span className="dl-text" aria-hidden="true"><span className="dl-title">{title}</span></span>
      <StatusColumn status={status} />
    </button>
    </RetryWrap>
  );
}

function LookingLine({ entry, onToggle }: { entry: Extract<DownloadsEntry, { kind: 'looking' }>; onToggle: () => void }) {
  const hint = entry.expanded ? downloadsCopy.okToHide : downloadsCopy.okToShow;
  return (
    <button type="button" className="dl-row" data-focusable="true" data-focus-id={focusIdFor(entry.key)}
      data-entry-key={entry.key} aria-expanded={entry.expanded}
      aria-label={[downloadsCopy.stillLooking, entry.count, downloadsCopy.stillLookingLine, hint].join(', ')}
      onPointerMove={trackPointerHover} onClick={onToggle}>
      <span className="dl-thumb is-icon" aria-hidden="true"><SearchIcon /></span>
      <span className="dl-text" aria-hidden="true">
        <span className="dl-title">{downloadsCopy.stillLooking}<small>{entry.count}</small></span>
        <span className="dl-detail">{downloadsCopy.stillLookingLine}</span>
      </span>
      <span className="dl-end dl-hint" aria-hidden="true">{hint}</span>
    </button>
  );
}

/** Status words, the time left or %, and a real bar while bytes move. Focus turns it all ink on cream. */
function StatusColumn({ status }: { status: DownloadStatus }) {
  return (
    <span className={`dl-end is-${status.tone}`} aria-hidden="true">
      <span className="dl-line">
        <span className="dl-st"><span key={status.label} className="dl-swap">{status.label}</span></span>
        {status.extra && <span className="dl-extra">{status.extra}</span>}
      </span>
      {status.progress != null && (
        <span className="dl-bar"><i style={{ transform: `scaleX(${status.progress})` }} /></span>
      )}
    </span>
  );
}

