import { useCallback, useEffect, useMemo, useRef, useSyncExternalStore, type ReactNode } from 'react';
import type { CatalogRepository } from '../../data/catalogRepository';
import { itemDiscoverRatingKey, itemPrimaryTitle, type MediaItem } from '../../data/plexModels';
import type { LibraryMutation } from '../../data/reelhouseContracts';
import { useAppServices } from '../../services/appServices';
import { CheckIcon, CloseIcon, InfoIcon, PlayIcon, PlusIcon } from './Icons';
import { OptionsSheet, type OptionItem } from './OptionsSheet';
import type { ToastController } from './Toast';
import {
  isDestructiveTitleAction,
  mutationFailed,
  titleActionDone,
  titleActionEffect,
  titleActionFailed,
  titleActionLabel,
  titleActions,
  titleWatchlistKey,
  type TitleAction,
} from './titleActions';
import { Vocabulary } from './vocabulary';

export interface TitleActionTarget {
  item: MediaItem;
  continueWatching?: boolean;
}

export interface TitleActionRunner {
  mutate(mutation: LibraryMutation, action: TitleAction): void;
  addToWatchlist(item: MediaItem): void;
}

/**
 * Runs sheet mutations through the shared queue (optimistic, five second Undo) and watchlist adds
 * through the store, with a plain-words toast for each. Retry is offered for writes it started.
 */
export function useTitleActionRunner(
  catalog: CatalogRepository,
  toast: ToastController,
  onUndo?: (mutation: LibraryMutation) => void,
): TitleActionRunner {
  const started = useRef(new Set<LibraryMutation>());
  const undoToast = useRef<{ id: number; mutation: LibraryMutation } | null>(null);
  const undoRef = useRef(onUndo);
  undoRef.current = onUndo;

  useEffect(() => catalog.mutations.subscribe((state) => {
    const open = undoToast.current;
    if (open && state.pending !== open.mutation) {
      toast.dismiss(open.id);
      undoToast.current = null;
    }
    const failed = state.failure?.action;
    if (failed && started.current.delete(failed)) {
      toast.show(mutationFailed(failed), {
        actionLabel: Vocabulary.RETRY,
        onAction: () => { if (catalog.mutations.retry()) started.current.add(failed); },
        assertive: true,
      });
    }
  }), [catalog, toast]);

  return useMemo(() => ({
    mutate(mutation, action) {
      catalog.mutations.enqueue(mutation).then(() => {
        started.current.add(mutation);
        const id = toast.show(titleActionDone(action), {
          actionLabel: Vocabulary.UNDO,
          onAction: () => { if (catalog.mutations.undo()) undoRef.current?.(mutation); },
        });
        undoToast.current = { id, mutation };
      }, () => toast.show(titleActionFailed(action), { assertive: true }));
    },
    addToWatchlist(item) {
      catalog.addToWatchlist(item).then(
        () => toast.show(titleActionDone('addToWatchlist')),
        () => toast.show(titleActionFailed('addToWatchlist'), { assertive: true }),
      );
    },
  }), [catalog, toast]);
}

const ICONS: Record<TitleAction, ReactNode> = {
  play: <PlayIcon />,
  resume: <PlayIcon />,
  open: <InfoIcon />,
  markWatched: <CheckIcon />,
  markUnwatched: <CheckIcon />,
  removeContinueWatching: <CloseIcon />,
  addToWatchlist: <PlusIcon />,
  removeFromWatchlist: <CloseIcon />,
};

/** Sheet rows for [actions], with a screen's own [extras] after the play and open rows. */
export function titleActionOptions(
  actions: readonly TitleAction[],
  onAction: (action: TitleAction) => void,
  extras: readonly OptionItem[] = [],
): OptionItem[] {
  const rows: OptionItem[] = actions.map((action) => ({
    id: action,
    label: titleActionLabel[action],
    icon: ICONS[action],
    destructive: isDestructiveTitleAction(action),
    onClick: () => onAction(action),
  }));
  const split = actions.findIndex((action) => action !== 'play' && action !== 'resume' && action !== 'open');
  const at = split < 0 ? rows.length : split;
  return [...rows.slice(0, at), ...extras, ...rows.slice(at)];
}

interface TitleActionsSheetProps {
  target: TitleActionTarget | null;
  onClose: () => void;
  onOpen: (item: MediaItem) => void;
  onPlay?: (key: string) => void;
  toast: ToastController;
  runner?: TitleActionRunner;
  subtitle?: (item: MediaItem) => string | null;
  extras?: readonly OptionItem[];
  beforeAction?: (action: TitleAction, target: TitleActionTarget) => void;
}

const defaultSubtitle = (item: MediaItem) => (item.year ? String(item.year) : null);

/** The shared title sheet for the options key, context menu and M on every card (R5-HOLD). */
export function TitleActionsSheet({
  target, onClose, onOpen, onPlay, toast, runner, subtitle = defaultSubtitle, extras, beforeAction,
}: TitleActionsSheetProps) {
  const { catalog } = useAppServices();
  const ownRunner = useTitleActionRunner(catalog, toast);
  const actions = runner ?? ownRunner;
  const store = catalog.watchlistStore;
  const subscribe = useCallback((notify: () => void) => store.subscribe(notify), [store]);
  const snapshot = useSyncExternalStore(subscribe, () => store.getState());
  const watchlistKey = target ? titleWatchlistKey(target.item) : null;
  const membership = !watchlistKey ? 'unknown'
    : snapshot.items.some((saved) => itemDiscoverRatingKey(saved) === watchlistKey) ? 'member'
      : snapshot.loaded || snapshot.absentKeys.has(watchlistKey) ? 'notMember' : 'unknown';

  useEffect(() => {
    if (watchlistKey && membership === 'unknown') void catalog.membership(watchlistKey).catch(() => {});
  }, [catalog, membership, watchlistKey]);

  const options = useMemo(() => {
    if (!target) return [];
    const run = (action: TitleAction) => {
      beforeAction?.(action, target);
      const effect = titleActionEffect(action, target.item);
      onClose();
      if (!effect) return;
      if (effect.kind === 'play') onPlay?.(effect.key);
      else if (effect.kind === 'open') onOpen(target.item);
      else if (effect.kind === 'mutate') actions.mutate(effect.mutation, action);
      else actions.addToWatchlist(target.item);
    };
    const list = titleActions(target.item, membership, {
      continueWatching: target.continueWatching,
      canPlay: Boolean(onPlay),
    });
    return titleActionOptions(list, run, extras);
  }, [actions, beforeAction, extras, membership, onClose, onOpen, onPlay, target]);

  return (
    <OptionsSheet open={Boolean(target)} title={target ? itemPrimaryTitle(target.item) : ''}
      subtitle={target ? subtitle(target.item) : null} options={options} onDismiss={onClose} />
  );
}
