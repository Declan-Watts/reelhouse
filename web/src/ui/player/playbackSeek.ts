const SEEK_REPEAT_MS = 110;

export interface HeldSeek {
  key: 'ArrowLeft' | 'ArrowRight';
  origin: number;
  positionMs: number;
  startedAt: number;
  lastStep: number;
}

export function scrubMultiplier(elapsedMs: number): number {
  if (elapsedMs < 1000) return 1;
  if (elapsedMs < 2000) return 2;
  if (elapsedMs < 3000) return 3;
  return 6;
}

export function stepHeldSeek(
  pending: HeldSeek | null,
  key: HeldSeek['key'],
  repeat: boolean,
  time: number,
  currentMs: number,
  durationMs: number,
): HeldSeek | null {
  if (repeat && (!pending || (pending.key === key && time - pending.lastStep < SEEK_REPEAT_MS))) {
    return pending;
  }
  const startedAt = pending?.startedAt ?? time;
  const delta = (key === 'ArrowRight' ? 10_000 : -10_000) * scrubMultiplier(time - startedAt);
  const target = (pending?.positionMs ?? currentMs) + delta;
  const positionMs = Math.max(0, durationMs > 0 ? Math.min(target, durationMs) : target);
  return { key, positionMs, startedAt, origin: pending?.origin ?? currentMs, lastStep: time };
}
