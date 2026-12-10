import type { AuthSessionActions } from './authRecoveryCoordinator';
import type { ConnectionKind, SelectedServer } from './plexModels';
import type { ReduceMotion, SavedBrowseState } from './reelhouseContracts';
import { parseQualityId, type QualityId } from './plexPlayback';

export interface SessionState {
  authToken: string | null;
  selectedServer: SelectedServer | null;
}

export interface PendingPin {
  id: number;
  code: string;
}

const KEY_CLIENT_ID = 'plexui_client_id';
const KEY_AUTH_TOKEN = 'plexui_auth_token';
const KEY_SERVER = 'plexui_selected_server';
const KEY_PENDING_PIN = 'plexui_pending_pin';
const KEY_SOUNDS_ENABLED = 'plexui_sounds_enabled';
const KEY_TRAILER_PREVIEWS_ENABLED = 'plexui_trailer_previews_enabled';
const KEY_AUTOPLAY_NEXT = 'plexui_autoplay_next';
const KEY_REDUCE_MOTION = 'plexui_reduce_motion';
const KEY_BROWSE_STATE = 'plexui_browse_state';
const KEY_PLAYBACK_QUALITY = 'plexui_playback_quality';

export interface PreferencesState {
  autoplayNext: boolean;
  reduceMotion: ReduceMotion;
  recentSearches: string[];
  browseState: SavedBrowseState | null;
}

type PreferencesListener = (preferences: PreferencesState) => void;
type Listener = (state: SessionState) => void;
type BoolListener = (enabled: boolean) => void;

function generateUuid(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (c) => {
    const r = Math.floor(Math.random() * 16);
    const v = c === 'x' ? r : (r & 0x3) | 0x8;
    return v.toString(16);
  });
}

function safeStorage(): Storage | null {
  try {
    return typeof window !== 'undefined' ? window.localStorage : null;
  } catch {
    return null;
  }
}

function parseConnectionKind(raw: unknown): ConnectionKind | null {
  if (raw === 'local' || raw === 'remote' || raw === 'relay') return raw;
  return null;
}

export class SessionStore implements AuthSessionActions {
  private readonly preferencesListeners = new Set<PreferencesListener>();
  private readonly listeners = new Set<Listener>();
  private readonly trailerPreviewListeners = new Set<BoolListener>();
  private state: SessionState;

  constructor() {
    this.state = this.readState();
  }

  private readState(): SessionState {
    const storage = safeStorage();
    if (!storage) return { authToken: null, selectedServer: null };
    const authToken = storage.getItem(KEY_AUTH_TOKEN)?.trim() || null;
    let selectedServer: SelectedServer | null = null;
    const rawServer = storage.getItem(KEY_SERVER);
    if (rawServer) {
      try {
        const parsed = JSON.parse(rawServer) as Partial<SelectedServer>;
        if (parsed.id && parsed.name && parsed.baseUrl && parsed.accessToken) {
          const connectionKind = parseConnectionKind(parsed.connectionKind);
          const resolvedAtMs =
            typeof parsed.resolvedAtMs === 'number' && Number.isFinite(parsed.resolvedAtMs)
              ? parsed.resolvedAtMs
              : null;
          selectedServer = {
            id: parsed.id,
            name: parsed.name,
            baseUrl: parsed.baseUrl,
            accessToken: parsed.accessToken,
            ...(connectionKind !== null ? { connectionKind } : {}),
            ...(resolvedAtMs !== null ? { resolvedAtMs } : {}),
          };
        }
      } catch {
        // Ignore corrupt stored server
      }
    }
    return { authToken, selectedServer };
  }

  private emit(): void {
    const previous = this.state;
    this.state = this.readState();
    if (previous.authToken !== this.state.authToken || previous.selectedServer?.id !== this.state.selectedServer?.id) {
      safeStorage()?.removeItem(KEY_BROWSE_STATE);
      this.emitPreferences();
    }
    for (const listener of this.listeners) {
      listener(this.state);
    }
  }

  getState(): SessionState {
    return this.state;
  }

  getAuthToken(): string | null {
    return this.state.authToken;
  }

  getSelectedServer(): SelectedServer | null {
    return this.state.selectedServer;
  }

  subscribe(listener: Listener): () => void {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  }

  getOrCreateClientId(): string {
    const storage = safeStorage();
    const existing = storage?.getItem(KEY_CLIENT_ID)?.trim();
    if (existing) return existing;
    const generated = generateUuid();
    storage?.setItem(KEY_CLIENT_ID, generated);
    return generated;
  }

  saveAuthToken(token: string): void {
    const storage = safeStorage();
    storage?.setItem(KEY_AUTH_TOKEN, token);
    storage?.removeItem(KEY_PENDING_PIN);
    this.emit();
  }

  saveSelectedServer(server: SelectedServer): void {
    const storage = safeStorage();
    storage?.setItem(KEY_SERVER, JSON.stringify(server));
    this.emit();
  }

  clearSelectedServer(): void {
    const storage = safeStorage();
    storage?.removeItem(KEY_SERVER);
    this.emit();
  }

  signOut(): void {
    const storage = safeStorage();
    storage?.removeItem(KEY_AUTH_TOKEN);
    storage?.removeItem(KEY_SERVER);
    storage?.removeItem(KEY_PENDING_PIN);
    this.emit();
  }

  getPendingPin(): PendingPin | null {
    const storage = safeStorage();
    const raw = storage?.getItem(KEY_PENDING_PIN);
    if (!raw) return null;
    try {
      const parsed = JSON.parse(raw) as Partial<PendingPin>;
      if (typeof parsed.id === 'number' && typeof parsed.code === 'string' && parsed.code.length > 0) {
        return { id: parsed.id, code: parsed.code };
      }
    } catch {
      // ignore
    }
    return null;
  }

  savePendingPin(pin: PendingPin): void {
    safeStorage()?.setItem(KEY_PENDING_PIN, JSON.stringify(pin));
  }

  clearPendingPin(): void {
    safeStorage()?.removeItem(KEY_PENDING_PIN);
  }

  getSoundsEnabled(): boolean {
    const raw = safeStorage()?.getItem(KEY_SOUNDS_ENABLED);
    if (raw === null || raw === undefined) return true;
    return raw !== 'false';
  }

  setSoundsEnabled(enabled: boolean): void {
    safeStorage()?.setItem(KEY_SOUNDS_ENABLED, enabled ? 'true' : 'false');
  }

  getTrailerPreviewsEnabled(): boolean {
    const raw = safeStorage()?.getItem(KEY_TRAILER_PREVIEWS_ENABLED);
    if (raw === null || raw === undefined) return true;
    return raw !== 'false';
  }

  setTrailerPreviewsEnabled(enabled: boolean): void {
    safeStorage()?.setItem(KEY_TRAILER_PREVIEWS_ENABLED, enabled ? 'true' : 'false');
    for (const listener of this.trailerPreviewListeners) {
      listener(enabled);
    }
  }

  toggleTrailerPreviewsEnabled(): boolean {
    const next = !this.getTrailerPreviewsEnabled();
    this.setTrailerPreviewsEnabled(next);
    return next;
  }

  subscribeTrailerPreviews(listener: BoolListener): () => void {
    this.trailerPreviewListeners.add(listener);
    return () => {
      this.trailerPreviewListeners.delete(listener);
    };
  }

  getPreferences(): PreferencesState {
    const storage = safeStorage();
    const motion = storage?.getItem(KEY_REDUCE_MOTION);
    const recentKey = this.recentSearchKey();
    const rawRecent = parsePreference(recentKey ? storage?.getItem(recentKey) : null);
    const rawBrowse = parsePreference(storage?.getItem(KEY_BROWSE_STATE));
    const browse = rawBrowse && typeof rawBrowse === 'object' ? rawBrowse as Partial<SavedBrowseState> : null;
    return {
      autoplayNext: storage?.getItem(KEY_AUTOPLAY_NEXT) !== 'false',
      reduceMotion: motion === 'on' || motion === 'off' ? motion : 'system',
      recentSearches: Array.isArray(rawRecent) ? rawRecent.filter((item): item is string => typeof item === 'string').slice(0, 8) : [],
      browseState: browse && typeof browse.sectionId === 'string' && typeof browse.view === 'string' &&
        typeof browse.sort === 'string' ? browse as SavedBrowseState : null,
    };
  }

  subscribePreferences(listener: PreferencesListener): () => void {
    this.preferencesListeners.add(listener);
    return () => { this.preferencesListeners.delete(listener); };
  }

  setAutoplayNext(enabled: boolean): void {
    safeStorage()?.setItem(KEY_AUTOPLAY_NEXT, String(enabled));
    this.emitPreferences();
  }

  setReduceMotion(mode: ReduceMotion): void {
    safeStorage()?.setItem(KEY_REDUCE_MOTION, mode);
    this.emitPreferences();
  }

  recordRecentSearch(query: string): void {
    const trimmed = query.trim();
    const key = this.recentSearchKey();
    if (!trimmed || !key) return;
    const history = this.getPreferences().recentSearches.filter((item) => item.toLowerCase() !== trimmed.toLowerCase());
    safeStorage()?.setItem(key, JSON.stringify([trimmed, ...history].slice(0, 8)));
    this.emitPreferences();
  }

  clearRecentSearches(): void {
    const key = this.recentSearchKey();
    if (key) safeStorage()?.removeItem(key);
    this.emitPreferences();
  }

  saveBrowseState(state: SavedBrowseState | null): void {
    const storage = safeStorage();
    if (!state || !this.state.authToken || !this.state.selectedServer) storage?.removeItem(KEY_BROWSE_STATE);
    else storage?.setItem(KEY_BROWSE_STATE, JSON.stringify({ ...state, offset: 0, focusedKey: undefined }));
    this.emitPreferences();
  }

  private recentSearchKey(): string | null {
    const { authToken, selectedServer } = this.state;
    if (!authToken || !selectedServer) return null;
    return `plexui_recent_searches_${scopeFingerprint(authToken)}_${encodeURIComponent(selectedServer.id)}`;
  }

  private emitPreferences(): void {
    const value = this.getPreferences();
    for (const listener of this.preferencesListeners) listener(value);
  }

  getPlaybackQuality(): QualityId {
    return parseQualityId(safeStorage()?.getItem(KEY_PLAYBACK_QUALITY));
  }

  setPlaybackQuality(quality: QualityId): void {
    safeStorage()?.setItem(KEY_PLAYBACK_QUALITY, quality);
  }
}

function parsePreference(raw: string | null | undefined): unknown {
  if (!raw) return null;
  try { return JSON.parse(raw); } catch { return null; }
}

// A local namespace discriminator. The credential itself stays in the existing session store.
export function scopeFingerprint(value: string): string {
  let hash = 14695981039346656037n;
  for (const char of value) hash = BigInt.asUintN(64, (hash ^ BigInt(char.codePointAt(0) ?? 0)) * 1099511628211n);
  return hash.toString(16);
}
