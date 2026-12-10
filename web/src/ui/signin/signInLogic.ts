import type { PlexPinResponse } from '../../data/plexModels';

export const DEFAULT_PIN_LIFETIME_MS = 5 * 60 * 1000;
const SESSION_PIN_KEY = 'reelhouse_pending_pin';

export interface StoredWebPendingPin {
  readonly id: number;
  readonly code: string;
  readonly deadlineMs: number;
}

/**
 * Computes an absolute epoch-ms deadline from expiresAt when valid,
 * otherwise falls back to createdAtMs + expiresIn seconds.
 */
export function computePinDeadlineMs(
  pin: Pick<PlexPinResponse, 'expiresAt' | 'expiresIn'>,
  createdAtMs: number,
): number {
  if (pin.expiresAt) {
    const parsed = Date.parse(pin.expiresAt);
    if (!Number.isNaN(parsed)) return parsed;
  }
  if (typeof pin.expiresIn === 'number' && Number.isFinite(pin.expiresIn) && pin.expiresIn > 0) {
    return createdAtMs + pin.expiresIn * 1000;
  }
  return createdAtMs + DEFAULT_PIN_LIFETIME_MS;
}

export function remainingPinMs(deadlineMs: number, nowMs: number): number {
  return Math.max(0, deadlineMs - nowMs);
}

export function formatPinCountdown(remainingMs: number): string {
  const totalSeconds = Math.ceil(Math.max(0, remainingMs) / 1000);
  const minutes = Math.floor(totalSeconds / 60);
  const seconds = totalSeconds % 60;
  return `Code refreshes in ${minutes}:${String(seconds).padStart(2, '0')}`;
}

function safeSessionStorage(): Storage | null {
  try {
    return typeof window !== 'undefined' ? window.sessionStorage : null;
  } catch {
    return null;
  }
}

export function saveWebPendingPin(pin: StoredWebPendingPin): void {
  safeSessionStorage()?.setItem(SESSION_PIN_KEY, JSON.stringify(pin));
}

export function readWebPendingPin(): StoredWebPendingPin | null {
  const raw = safeSessionStorage()?.getItem(SESSION_PIN_KEY);
  if (!raw) return null;
  try {
    const parsed = JSON.parse(raw) as Partial<StoredWebPendingPin>;
    if (
      typeof parsed.id === 'number' &&
      typeof parsed.code === 'string' &&
      parsed.code.length > 0 &&
      typeof parsed.deadlineMs === 'number' &&
      Number.isFinite(parsed.deadlineMs)
    ) {
      return { id: parsed.id, code: parsed.code, deadlineMs: parsed.deadlineMs };
    }
  } catch {
    // ignore corrupt entry
  }
  return null;
}

export type OfflineReconnectAction = 'resume' | 'expired' | 'restart';

export function resolveOfflineReconnect(
  pending: StoredWebPendingPin | null,
  nowMs: number,
): OfflineReconnectAction {
  if (!pending) return 'restart';
  return nowMs >= pending.deadlineMs ? 'expired' : 'resume';
}

export function clearWebPendingPin(): void {
  safeSessionStorage()?.removeItem(SESSION_PIN_KEY);
}
