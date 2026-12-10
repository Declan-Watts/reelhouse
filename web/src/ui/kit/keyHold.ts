/** A card counts as entering under a held key if an arrow repeat arrived this recently (R4-F-9). */
export const ARROW_HOLD_WINDOW_MS = 250;

let lastRepeatAt = Number.NEGATIVE_INFINITY;

export function noteArrowKey(event: Pick<KeyboardEvent, 'key' | 'repeat'>, nowMs: number): void {
  if (event.repeat && event.key.startsWith('Arrow')) lastRepeatAt = nowMs;
}

/** True while an arrow key is auto-repeating; cards entering then skip their artwork reveal. */
export function isArrowHeld(nowMs = performance.now()): boolean {
  const elapsed = nowMs - lastRepeatAt;
  return elapsed >= 0 && elapsed < ARROW_HOLD_WINDOW_MS;
}

if (typeof window !== 'undefined') {
  window.addEventListener('keydown', (event) => noteArrowKey(event, performance.now()), {
    capture: true,
  });
}
