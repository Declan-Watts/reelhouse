import type { CatalogSession } from './catalogRepository';
import { itemDiscoverRatingKey, itemLibraryRatingKey, type MediaItem } from './plexModels';
import type { LibraryMutation, MutationCommit, MutationState } from './reelhouseContracts';

interface Entry {
  session: CatalogSession;
  action: LibraryMutation;
  epoch: number;
}

type Listener = (state: MutationState) => void;

export function sameScope(left: CatalogSession, right: CatalogSession): boolean {
  return left.authToken === right.authToken && left.server.id === right.server.id;
}

/** The queue lives with the session services. Scope changes drop writes that have yet to start. */
export class MutationQueue {
  private pending: Entry | null = null;
  private timer: ReturnType<typeof setTimeout> | null = null;
  private readonly inFlight = new Set<Entry>();
  private failed: { entry: Entry; error: unknown } | null = null;
  private committed: MutationCommit | null = null;
  private commitSequence = 0;
  private epoch = 0;
  private tail = Promise.resolve();
  private readonly listeners = new Set<Listener>();
  private state: MutationState = { pending: null, inFlight: [], failure: null, committed: null };

  constructor(
    private readonly currentSession: () => Promise<CatalogSession>,
    private readonly write: (session: CatalogSession, action: LibraryMutation) => Promise<void>,
    private readonly onOverlay: (keys: ReadonlySet<string>) => void = () => {},
    private readonly undoWindowMs = 5000,
  ) {}

  getState(): MutationState { return this.state; }

  subscribe(listener: Listener): () => void {
    this.listeners.add(listener);
    return () => { this.listeners.delete(listener); };
  }

  async enqueue(action: LibraryMutation): Promise<void> {
    if (!mutationKey(action).trim()) throw new Error('A library action needs a title key');
    const epoch = this.epoch;
    const session = await this.currentSession();
    if (this.epoch !== epoch) return;
    if (this.pending) this.flush(this.pending);
    this.failed = null;
    const entry = { session, action, epoch: this.epoch };
    this.pending = entry;
    this.timer = setTimeout(() => {
      if (this.pending !== entry) return;
      this.flush(entry);
      this.publish();
    }, this.undoWindowMs);
    this.publish();
  }

  undo(): boolean {
    if (!this.pending) return false;
    this.clearPending();
    this.publish();
    return true;
  }

  cancelWatched(key: string): boolean {
    const action = this.pending?.action;
    return action?.kind === 'watched' && action.key === key ? this.undo() : false;
  }

  retry(): boolean {
    if (!this.failed) return false;
    const { entry } = this.failed;
    this.failed = null;
    this.commit(entry);
    this.publish();
    return true;
  }

  reset(): void {
    this.epoch += 1;
    this.clearPending();
    this.inFlight.clear();
    this.failed = null;
    this.committed = null;
    this.publish();
  }

  private clearPending() {
    if (this.timer !== null) clearTimeout(this.timer);
    this.timer = null;
    this.pending = null;
  }

  private flush(entry: Entry) {
    this.clearPending();
    this.commit(entry);
  }

  private commit(entry: Entry) {
    this.inFlight.add(entry);
    this.tail = this.tail.then(async () => {
      try {
        if (this.epoch !== entry.epoch) return;
        const active = await this.currentSession().catch(() => null);
        if (!active || this.epoch !== entry.epoch || !sameScope(entry.session, active)) return;
        await this.write(active, entry.action);
        if (entry.epoch === this.epoch) {
          this.committed = {
            action: entry.action,
            sequence: ++this.commitSequence,
            serverId: entry.session.server.id,
            scopeGeneration: entry.epoch,
          };
        }
      } catch (error) {
        if (entry.epoch === this.epoch) this.failed = { entry, error };
      } finally {
        this.inFlight.delete(entry);
        this.publish();
      }
    });
  }

  private publish() {
    const inFlight = [...this.inFlight].map(({ action }) => action);
    const pending = this.pending?.action ?? null;
    this.onOverlay(new Set([...inFlight, pending].flatMap((action) =>
      action?.kind === 'removeWatchlist' ? [mutationKey(action)] : [],
    )));
    this.state = {
      pending,
      inFlight,
      failure: this.failed && { action: this.failed.entry.action, error: this.failed.error },
      committed: this.committed,
    };
    for (const listener of this.listeners) listener(this.state);
  }
}

export function mutationKey(action: LibraryMutation): string {
  return action.kind === 'removeWatchlist' ? itemDiscoverRatingKey(action.item) ?? action.item.ratingKey : action.key;
}

export function applyMutationOverlay(
  items: readonly MediaItem[],
  state: MutationState,
  rowId?: string,
): MediaItem[] {
  const actions = state.pending ? [...state.inFlight, state.pending] : state.inFlight;
  const hidden = new Set<string>();
  const watched = new Map<string, boolean>();
  for (const action of actions) {
    if (action.kind === 'watched') watched.set(action.key, action.watched);
    if (action.kind === 'removeContinueWatching') hidden.add(action.key);
  }
  return items.flatMap((item) => {
    const key = itemLibraryRatingKey(item) ?? item.ratingKey;
    if (rowId === 'continue_watching' && hidden.has(key)) return [];
    const change = watched.get(key);
    if (change === undefined) return [item];
    // Shows and seasons read their watched state from leaf counts.
    const viewedLeafCount = item.leafCount === undefined ? item.viewedLeafCount : change ? item.leafCount : 0;
    return [{ ...item, viewOffsetMs: 0, viewCount: change ? 1 : 0, viewedLeafCount }];
  });
}
