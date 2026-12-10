import { describe, expect, it, vi } from 'vitest';
import {
  ArrowRepeatPacer,
  clearPointerHover,
  focusOnPointerMove,
  getLastHoveredElement,
  KEY_REPEAT_PACE_MS,
  trackPointerHover,
} from '../nav/spatialNav';
import { prefersReducedMotion } from '../ui/kit/reducedMotion';

describe('spatialNav input ownership & pacing', () => {
  it('paces repeated arrow moves to 110 ms while letting initial presses pass', () => {
    const pacer = new ArrowRepeatPacer(KEY_REPEAT_PACE_MS);

    expect(pacer.shouldDrop(false, 1000)).toBe(false);
    expect(pacer.shouldDrop(true, 1040)).toBe(true);
    expect(pacer.shouldDrop(true, 1109)).toBe(true);
    expect(pacer.shouldDrop(true, 1110)).toBe(false);
    expect(pacer.shouldDrop(true, 1190)).toBe(true);
    expect(pacer.shouldDrop(true, 1220)).toBe(false);
    // Fresh non-repeat keydown always passes immediately.
    expect(pacer.shouldDrop(false, 1250)).toBe(false);
  });

  it('tracks pointer hover intent without moving DOM focus', () => {
    const focusSpy = vi.fn();
    const fakeEl = { focus: focusSpy } as unknown as HTMLElement;

    clearPointerHover();
    expect(getLastHoveredElement()).toBeNull();

    // Zero movement is ignored (content scrolling under a resting cursor).
    focusOnPointerMove({ currentTarget: fakeEl, movementX: 0, movementY: 0 });
    expect(getLastHoveredElement()).toBeNull();
    expect(focusSpy).not.toHaveBeenCalled();

    // Real mouse movement records pointer intent without calling focus().
    focusOnPointerMove({ currentTarget: fakeEl, movementX: 4, movementY: 0 });
    expect(getLastHoveredElement()).toBe(fakeEl);
    expect(focusSpy).not.toHaveBeenCalled();

    // Touch pointers do not overwrite hover intent.
    const fakeEl2 = { focus: focusSpy } as unknown as HTMLElement;
    trackPointerHover({ currentTarget: fakeEl2, movementX: 4, movementY: 0, pointerType: 'touch' });
    expect(getLastHoveredElement()).toBe(fakeEl);

    clearPointerHover(fakeEl);
    expect(getLastHoveredElement()).toBeNull();
  });

  it('evaluates explicit reduced motion preferences deterministically', () => {
    expect(prefersReducedMotion('on')).toBe(true);
    expect(prefersReducedMotion('off')).toBe(false);
  });
});
