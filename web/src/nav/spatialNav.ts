import type { NavSound } from '../audio/soundEngine';
import { prefersReducedMotion } from '../ui/kit/reducedMotion';

export type Direction = 'up' | 'down' | 'left' | 'right';
export type InputMode = 'keyboard' | 'pointer' | 'touch';

export interface SpatialNavCallbacks {
  onSound: (sound: NavSound) => void;
  onBack: () => boolean;
}

const FOCUSABLE_SELECTOR = '[data-focusable="true"]:not([disabled]):not([aria-disabled="true"])';
const TABBABLE_SELECTOR =
  'button:not([disabled]), [href], input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])';

export const KEY_REPEAT_PACE_MS = 110;
const ROW_SCROLL_MS = 200;
const ROW_SCROLL_HELD_MS = 90;
const HOME_VERTICAL_SCROLL_MS = 240;

let lastHoveredEl: HTMLElement | null = null;
let currentInputMode: InputMode = 'keyboard';
const activeScrollTweens = new WeakMap<HTMLElement, number>();

function setInputMode(mode: InputMode): void {
  if (currentInputMode === mode) return;
  currentInputMode = mode;
  if (typeof document !== 'undefined') {
    document.documentElement.dataset.input = mode;
  }
}

export function getInputMode(): InputMode {
  return currentInputMode;
}

/** Pure easing matching cubic-bezier(0.2, 0, 0, 1) (fast out, smooth settle). */
function easeEnter(t: number): number {
  const clamped = Math.min(1, Math.max(0, t));
  return 1 - Math.pow(1 - clamped, 3.2);
}

/** Retargetable rAF scroll tween so held arrows never stall behind browser smooth scroll. */
function animateScroll(
  container: HTMLElement,
  axis: 'left' | 'top',
  target: number,
  durationMs: number,
  linear: boolean,
): void {
  const existing = activeScrollTweens.get(container);
  if (existing !== undefined) {
    window.cancelAnimationFrame(existing);
    activeScrollTweens.delete(container);
  }
  const max =
    axis === 'left'
      ? Math.max(0, container.scrollWidth - container.clientWidth)
      : Math.max(0, container.scrollHeight - container.clientHeight);
  const clampedTarget = Math.min(max, Math.max(0, target));
  const start = axis === 'left' ? container.scrollLeft : container.scrollTop;

  if (durationMs <= 0 || Math.abs(clampedTarget - start) < 1 || prefersReducedMotion()) {
    if (axis === 'left') container.scrollLeft = clampedTarget;
    else container.scrollTop = clampedTarget;
    return;
  }

  const startTime = performance.now();
  const step = (now: number) => {
    const progress = Math.min(1, (now - startTime) / durationMs);
    const eased = linear ? progress : easeEnter(progress);
    const next = start + (clampedTarget - start) * eased;
    if (axis === 'left') container.scrollLeft = next;
    else container.scrollTop = next;

    if (progress < 1) {
      activeScrollTweens.set(container, window.requestAnimationFrame(step));
    } else {
      activeScrollTweens.delete(container);
    }
  };
  activeScrollTweens.set(container, window.requestAnimationFrame(step));
}

function isElementVisible(el: HTMLElement): boolean {
  if (!el.isConnected || el.closest('[inert]')) return false;
  const rect = el.getBoundingClientRect();
  return rect.width > 0 && rect.height > 0;
}

function activeScopeRoot(): HTMLElement | Document {
  const modals = document.querySelectorAll<HTMLElement>('[data-focus-modal="true"]');
  const topModal = modals.length > 0 ? modals[modals.length - 1] : null;
  return topModal ?? document;
}

function isPlayerOwningInput(): boolean {
  const hasModal =
    Boolean(document.querySelector('[data-focus-modal="true"]')) ||
    Boolean(document.querySelector('[data-player-panel="true"]'));
  if (hasModal) return false;
  return (
    Boolean(document.querySelector('[data-input-owner="player"]')) ||
    Boolean(document.querySelector('[data-player-active="true"]'))
  );
}

/** Single-pass visibility + rect collection to avoid double getBoundingClientRect calls. */
function collectFocusableRects(root: ParentNode = activeScopeRoot()): Map<HTMLElement, DOMRect> {
  const map = new Map<HTMLElement, DOMRect>();
  const nodes = root.querySelectorAll<HTMLElement>(FOCUSABLE_SELECTOR);
  for (let i = 0; i < nodes.length; i += 1) {
    const el = nodes[i]!;
    if (el.closest('[inert]')) continue;
    const rect = el.getBoundingClientRect();
    if (rect.width > 0 && rect.height > 0) {
      map.set(el, rect);
    }
  }
  return map;
}

export function getFocusableElements(root: ParentNode = activeScopeRoot()): HTMLElement[] {
  return Array.from(collectFocusableRects(root).keys());
}

export function focusElement(
  el: HTMLElement | null,
  options?: { scroll?: boolean; instant?: boolean; held?: boolean },
): boolean {
  if (!el || !isElementVisible(el)) return false;
  el.focus({ preventScroll: true });
  if (options?.scroll !== false) {
    const behavior: ScrollBehavior =
      options?.instant || prefersReducedMotion() ? 'auto' : 'smooth';
    scrollElementIntoView(el, behavior, Boolean(options?.held));
  }
  return true;
}

function scrollElementIntoView(
  el: HTMLElement,
  behavior: ScrollBehavior,
  held: boolean,
): void {
  const instant = behavior === 'auto' || prefersReducedMotion();

  // Horizontal row: hold focused card at 30% pivot from left (matching TV Compose pivot).
  const rowContainer = el.closest<HTMLElement>('[data-scroll-row="true"]');
  if (rowContainer) {
    const rowRect = rowContainer.getBoundingClientRect();
    const elRect = el.getBoundingClientRect();
    const elLeftInRow = rowContainer.scrollLeft + (elRect.left - rowRect.left);
    const targetLeft = elLeftInRow - rowRect.width * 0.3;
    const duration = instant ? 0 : held ? ROW_SCROLL_HELD_MS : ROW_SCROLL_MS;
    animateScroll(rowContainer, 'left', targetLeft, duration, held);
  }

  // Home page scrolls as one (hero + rows): first row shows full hero, later rows sit below tabs.
  const homeRow = el.closest<HTMLElement>('[data-home-row="true"]');
  const homePage = el.closest<HTMLElement>('[data-home-rows-scroll="true"]');
  if (homeRow && homePage) {
    const isFirstRow = !homeRow.previousElementSibling;
    const tabsBottom = document.querySelector('.top-tabs')?.getBoundingClientRect().bottom ?? 0;
    const pageRect = homePage.getBoundingClientRect();
    const rowRect = homeRow.getBoundingClientRect();
    const targetTop = isFirstRow
      ? 0
      : homePage.scrollTop + (rowRect.top - pageRect.top) - (tabsBottom - pageRect.top) - 8;
    animateScroll(
      homePage,
      'top',
      Math.max(0, targetTop),
      instant ? 0 : HOME_VERTICAL_SCROLL_MS,
      false,
    );
    return;
  }

  // Generic vertical scroll container (honours `behavior` for instant restores).
  const scrollArea = el.closest<HTMLElement>('[data-scroll-vertical="true"]');
  if (scrollArea) {
    const areaRect = scrollArea.getBoundingClientRect();
    const elRect = el.getBoundingClientRect();
    const margin = Math.min(areaRect.height * 0.14, 72);
    if (elRect.top < areaRect.top + margin) {
      scrollArea.scrollBy({ top: elRect.top - (areaRect.top + margin), behavior });
    } else if (elRect.bottom > areaRect.bottom - margin) {
      scrollArea.scrollBy({ top: elRect.bottom - (areaRect.bottom - margin), behavior });
    }
  }
}

function findNextInRow(current: HTMLElement, dir: 'left' | 'right'): HTMLElement | null {
  const row = current.closest<HTMLElement>('[data-focus-row]');
  if (!row) return null;
  const items = getFocusableElements(row);
  const idx = items.indexOf(current);
  if (idx < 0) return null;
  const nextIdx = dir === 'right' ? idx + 1 : idx - 1;
  return items[nextIdx] ?? null;
}

function findNextByGeometry(
  current: HTMLElement,
  dir: Direction,
  candidates: Map<HTMLElement, DOMRect>,
): HTMLElement | null {
  const cur = candidates.get(current) ?? current.getBoundingClientRect();
  const curCx = cur.left + cur.width / 2;
  const curCy = cur.top + cur.height / 2;

  let best: HTMLElement | null = null;
  let bestScore = Number.POSITIVE_INFINITY;

  for (const [el, rect] of candidates) {
    if (el === current) continue;
    const cx = rect.left + rect.width / 2;
    const cy = rect.top + rect.height / 2;

    let primary = 0;
    let secondary = 0;
    let overlaps = false;

    if (dir === 'right') {
      if (cx <= curCx + 2) continue;
      primary = Math.max(0, rect.left - cur.right);
      if (primary === 0 && cx <= curCx + 4) continue;
      secondary = Math.abs(cy - curCy);
      overlaps = rect.top < cur.bottom - 2 && rect.bottom > cur.top + 2;
    } else if (dir === 'left') {
      if (cx >= curCx - 2) continue;
      primary = Math.max(0, cur.left - rect.right);
      if (primary === 0 && cx >= curCx - 4) continue;
      secondary = Math.abs(cy - curCy);
      overlaps = rect.top < cur.bottom - 2 && rect.bottom > cur.top + 2;
    } else if (dir === 'down') {
      if (cy <= curCy + 2) continue;
      primary = Math.max(0, rect.top - cur.bottom);
      if (primary === 0 && rect.top <= cur.top + 4) continue;
      secondary = Math.abs(cx - curCx);
      overlaps = rect.left < cur.right - 2 && rect.right > cur.left + 2;
    } else {
      if (cy >= curCy - 2) continue;
      primary = Math.max(0, cur.top - rect.bottom);
      if (primary === 0 && rect.bottom >= cur.bottom - 4) continue;
      secondary = Math.abs(cx - curCx);
      overlaps = rect.left < cur.right - 2 && rect.right > cur.left + 2;
    }

    const score = primary * 1.2 + secondary * (overlaps ? 0.5 : 3.5);
    if (score < bestScore) {
      bestScore = score;
      best = el;
    }
  }

  return best;
}

function findExplicitTarget(current: HTMLElement, dir: Direction): HTMLElement | null {
  const attr = `data-focus-${dir}`;
  const selectorOrId = current.getAttribute(attr);
  if (!selectorOrId) return null;
  const scope = activeScopeRoot();
  if (selectorOrId === 'selected-tab') {
    return scope.querySelector<HTMLElement>('[data-selected-tab="true"]');
  }
  if (selectorOrId === 'first-content') {
    const contentRoot = scope.querySelector<HTMLElement>('[data-focus-content="true"]');
    if (!contentRoot) return null;
    return getFocusableElements(contentRoot)[0] ?? null;
  }
  return scope.querySelector<HTMLElement>(`[data-focus-id="${CSS.escape(selectorOrId)}"]`);
}

function isEditableInput(el: Element | null): boolean {
  if (!el) return false;
  const tag = el.tagName;
  return tag === 'INPUT' || tag === 'TEXTAREA' || (el as HTMLElement).isContentEditable;
}

export function isTopTabsFocused(): boolean {
  const active = document.activeElement as HTMLElement | null;
  return Boolean(active?.closest('[data-focus-group="top-tabs"]'));
}

export function hasActiveFocusable(root: ParentNode = activeScopeRoot()): boolean {
  const active = document.activeElement as HTMLElement | null;
  if (!active || !active.isConnected) return false;
  if (active.getAttribute('data-focusable') !== 'true') return false;
  if (active.hasAttribute('disabled') || active.getAttribute('aria-disabled') === 'true') return false;
  if (root !== document && !root.contains(active)) return false;
  return isElementVisible(active);
}

export function hasActiveContentFocus(): boolean {
  const active = document.activeElement as HTMLElement | null;
  if (!active || !active.closest('[data-focus-content="true"]')) return false;
  return hasActiveFocusable(document);
}

export function getFirstContentFocusable(root: ParentNode = activeScopeRoot()): HTMLElement | null {
  const contentRoot =
    root === document
      ? document.querySelector<HTMLElement>('[data-focus-content="true"]')
      : root;
  if (!contentRoot) return null;
  return getFocusableElements(contentRoot)[0] ?? null;
}

export function focusSelectedTab(): boolean {
  const tab = document.querySelector<HTMLElement>('[data-selected-tab="true"]');
  return focusElement(tab, { scroll: false });
}

export function focusTab(tabId: string): boolean {
  const tab = document.querySelector<HTMLElement>(`[data-tab-id="${CSS.escape(tabId)}"]`);
  return focusElement(tab, { scroll: false });
}

// Per-route focus memory for Back restoration
const routeFocusMemory = new Map<string, string>();

export function rememberRouteFocus(routeKey: string, focusId: string): void {
  routeFocusMemory.set(routeKey, focusId);
}

export function getRememberedRouteFocus(routeKey: string): string | null {
  return routeFocusMemory.get(routeKey) ?? null;
}

export function clearRouteFocus(pathname: string): void {
  for (const key of routeFocusMemory.keys()) {
    if (key === pathname || key.startsWith(`${pathname}?`)) routeFocusMemory.delete(key);
  }
}

export function restoreRouteFocus(routeKey: string): boolean {
  const id = routeFocusMemory.get(routeKey);
  if (!id) return false;
  const el = document.querySelector<HTMLElement>(`[data-focus-id="${CSS.escape(id)}"]`);
  return focusElement(el, { instant: true });
}

export function restoreFirstMatchingRouteFocus(routeKeys: readonly string[]): boolean {
  for (const key of routeKeys) {
    if (restoreRouteFocus(key)) return true;
  }
  return false;
}

export function recoverContentFocus(routeKeys?: readonly string[]): boolean {
  if (isPlayerOwningInput()) return false;
  if (document.querySelector('[data-focus-pending="true"]')) return false;
  const scope = activeScopeRoot();
  if (hasActiveFocusable(scope)) return false;
  if (scope === document && isTopTabsFocused()) return false;
  if (scope === document && !document.querySelector('[data-focus-content="true"]')) return false;

  const keys =
    routeKeys && routeKeys.length > 0
      ? routeKeys
      : [window.location.pathname + window.location.search];
  if (scope === document && restoreFirstMatchingRouteFocus(keys)) {
    return true;
  }

  const first = getFirstContentFocusable(scope);
  if (first) {
    return focusElement(first, { scroll: false });
  }
  return false;
}

/** Pure repeat pacer for arrow keys (one move per 110 ms while held). */
export class ArrowRepeatPacer {
  private lastAcceptedMs = Number.NEGATIVE_INFINITY;
  private readonly minIntervalMs: number;

  constructor(minIntervalMs = KEY_REPEAT_PACE_MS) {
    this.minIntervalMs = minIntervalMs;
  }

  shouldDrop(repeat: boolean, nowMs: number): boolean {
    if (!repeat) {
      this.lastAcceptedMs = nowMs;
      return false;
    }
    if (nowMs - this.lastAcceptedMs < this.minIntervalMs) {
      return true;
    }
    this.lastAcceptedMs = nowMs;
    return false;
  }
}

function getTabbableElements(root: ParentNode): HTMLElement[] {
  return Array.from(root.querySelectorAll<HTMLElement>(TABBABLE_SELECTOR)).filter(isElementVisible);
}

export function installSpatialNav(callbacks: SpatialNavCallbacks): () => void {
  let activeRoutePath = window.location.pathname + window.location.search;
  const pacer = new ArrowRepeatPacer(KEY_REPEAT_PACE_MS);
  let pressedEl: HTMLElement | null = null;
  let pressedTimer: number | null = null;

  if (typeof document !== 'undefined') {
    document.documentElement.dataset.input = currentInputMode;
  }

  const clearPressed = (): void => {
    if (pressedTimer !== null) {
      window.clearTimeout(pressedTimer);
      pressedTimer = null;
    }
    if (pressedEl) {
      pressedEl.removeAttribute('data-pressed');
      pressedEl = null;
    }
  };

  const onFocusIn = (event: FocusEvent): void => {
    const target = event.target as HTMLElement | null;
    if (!target) return;
    const focusId = target.getAttribute('data-focus-id');
    if (focusId && !target.closest('[data-focus-group="top-tabs"]') && !target.closest('[data-focus-modal="true"]')) {
      activeRoutePath = window.location.pathname + window.location.search;
      routeFocusMemory.set(activeRoutePath, focusId);
    }
  };

  const onKeyUp = (event: KeyboardEvent): void => {
    if (event.key === 'Enter') {
      clearPressed();
    }
  };

  const onKeyDown = (event: KeyboardEvent): void => {
    if (event.key !== 'Shift' && event.key !== 'Control' && event.key !== 'Alt' && event.key !== 'Meta') {
      setInputMode('keyboard');
    }

    const scope = activeScopeRoot();
    const isModal = scope !== document;

    // Modal Tab / Shift+Tab focus trap (CONCEPT 5.2, N2 item 14).
    if (event.key === 'Tab' && isModal) {
      const tabbables = getTabbableElements(scope);
      if (tabbables.length === 0) {
        event.preventDefault();
        return;
      }
      const current = document.activeElement as HTMLElement | null;
      const idx = current ? tabbables.indexOf(current) : -1;
      const nextIdx = event.shiftKey
        ? idx <= 0
          ? tabbables.length - 1
          : idx - 1
        : idx < 0 || idx >= tabbables.length - 1
          ? 0
          : idx + 1;
      event.preventDefault();
      tabbables[nextIdx]?.focus();
      return;
    }

    // Yield to the player when it owns input and no modal is open.
    if (isPlayerOwningInput()) {
      return;
    }

    const active = document.activeElement as HTMLElement | null;
    const inInput = isEditableInput(active);

    // Backspace / Escape -> Back (first match: modal dismiss via callbacks.onBack).
    if (event.key === 'Escape' || (event.key === 'Backspace' && !inInput)) {
      if (event.repeat) {
        event.preventDefault();
        return;
      }
      event.preventDefault();
      const handled = callbacks.onBack();
      callbacks.onSound(handled ? 'back' : 'bump');
      return;
    }

    // Enter -> activate focused element (never repeats; sets press feedback state).
    if (event.key === 'Enter' && !inInput) {
      if (active && active.getAttribute('data-focusable') === 'true') {
        event.preventDefault();
        if (event.repeat) return;
        clearPressed();
        pressedEl = active;
        active.setAttribute('data-pressed', 'true');
        pressedTimer = window.setTimeout(clearPressed, 150);
        callbacks.onSound('select');
        active.click();
      }
      return;
    }

    // Context menu / Shift+F10 / legacy 'm'/'i' opens card options or detail.
    const isOptionsShortcut =
      event.key === 'ContextMenu' ||
      (event.key === 'F10' && event.shiftKey) ||
      (!inInput && (event.key === 'm' || event.key === 'M' || event.key === 'i' || event.key === 'I'));
    if (isOptionsShortcut && active) {
      if (active.getAttribute('data-has-options') === 'true') {
        event.preventDefault();
        if (!event.repeat) {
          callbacks.onSound('select');
          active.dispatchEvent(new CustomEvent('reelhouse:open-options', { bubbles: true }));
        }
        return;
      }
      if (active.getAttribute('data-has-detail-action') === 'true') {
        event.preventDefault();
        if (!event.repeat) {
          callbacks.onSound('select');
          active.dispatchEvent(new CustomEvent('plex-open-detail', { bubbles: true }));
        }
        return;
      }
    }

    let dir: Direction | null = null;
    if (event.key === 'ArrowUp') dir = 'up';
    else if (event.key === 'ArrowDown') dir = 'down';
    else if (event.key === 'ArrowLeft') dir = 'left';
    else if (event.key === 'ArrowRight') dir = 'right';
    if (!dir) return;

    if (inInput && (dir === 'left' || dir === 'right')) {
      return;
    }

    event.preventDefault();

    const nowMs = event.timeStamp > 0 ? event.timeStamp : performance.now();
    if (pacer.shouldDrop(event.repeat, nowMs)) {
      return;
    }

    const isCandidate = (el: HTMLElement | null): el is HTMLElement =>
      el !== null && el !== scope && scope.contains(el) &&
      el.matches(FOCUSABLE_SELECTOR) && isElementVisible(el);

    // Start from the hovered card when it belongs to this focus scope.
    const hovered = lastHoveredEl;
    const hasHoveredOrigin = isCandidate(hovered);
    const origin = hasHoveredOrigin ? hovered : isCandidate(active) ? active : null;
    if (hasHoveredOrigin) lastHoveredEl = null;

    if (origin && !origin.dispatchEvent(new CustomEvent('reelhouse:direction', {
      bubbles: true,
      cancelable: true,
      detail: { direction: dir },
    }))) return;

    const candidateRects = collectFocusableRects(scope);
    if (candidateRects.size === 0) {
      callbacks.onSound('bump');
      return;
    }

    if (!origin || !candidateRects.has(origin)) {
      if (document.querySelector('[data-focus-pending="true"]')) return;
      const contentFirst =
        getFirstContentFocusable(scope) ??
        (scope === document
          ? document.querySelector<HTMLElement>('[data-selected-tab="true"]')
          : null) ??
        candidateRects.keys().next().value ??
        null;
      if (focusElement(contentFirst, { held: event.repeat })) {
        callbacks.onSound('move');
      } else {
        callbacks.onSound('bump');
      }
      return;
    }

    // 1. Explicit directional overrides
    const explicit = findExplicitTarget(origin, dir);
    if (explicit && explicit !== origin && isElementVisible(explicit)) {
      if (origin.closest('[data-focus-group="top-tabs"]') && dir === 'down') {
        const currentRoute = window.location.pathname + window.location.search;
        if (restoreRouteFocus(currentRoute)) {
          callbacks.onSound('move');
          return;
        }
      }
      focusElement(explicit, { held: event.repeat });
      callbacks.onSound('move');
      return;
    }

    // 2. Horizontal rows strictly confine Left/Right to items in the same row
    if ((dir === 'left' || dir === 'right') && origin.closest('[data-focus-row]')) {
      const inRow = findNextInRow(origin, dir);
      if (inRow) {
        if (origin.closest('[data-focus-group="top-tabs"]')) {
          inRow.dispatchEvent(new CustomEvent('plex-tab-arrow-focus', { bubbles: true }));
        }
        focusElement(inRow, { held: event.repeat });
        callbacks.onSound('move');
      } else {
        callbacks.onSound('bump');
      }
      return;
    }

    // 3. Up from top-tabs is always an edge
    if (dir === 'up' && origin.closest('[data-focus-group="top-tabs"]')) {
      callbacks.onSound('bump');
      return;
    }

    // 4. Up/down within content vs top-tabs
    if (!isModal && (dir === 'up' || dir === 'down')) {
      const contentOnly = new Map<HTMLElement, DOMRect>();
      for (const [el, rect] of candidateRects) {
        if (!el.closest('[data-focus-group="top-tabs"]')) {
          contentOnly.set(el, rect);
        }
      }
      const nextInContent = findNextByGeometry(origin, dir, contentOnly);
      if (nextInContent) {
        focusElement(nextInContent, { held: event.repeat });
        callbacks.onSound('move');
        return;
      }
      if (dir === 'up') {
        const selectedTab = document.querySelector<HTMLElement>('[data-selected-tab="true"]');
        if (selectedTab && selectedTab !== origin && isElementVisible(selectedTab)) {
          focusElement(selectedTab, { scroll: false });
          callbacks.onSound('move');
          return;
        }
      }
      callbacks.onSound('bump');
      return;
    }

    // 5. General geometric navigation (grids, dialogs, panels)
    const next = findNextByGeometry(origin, dir, candidateRects);
    if (next) {
      focusElement(next, { held: event.repeat });
      callbacks.onSound('move');
    } else {
      callbacks.onSound('bump');
    }
  };

  let recoveryRafId: number | null = null;
  const scheduleFocusRecovery = (): void => {
    if (recoveryRafId !== null) return;
    recoveryRafId = window.requestAnimationFrame(() => {
      recoveryRafId = null;
      if (currentInputMode !== 'keyboard') return;
      recoverContentFocus();
    });
  };

  const onPointerDown = (event: PointerEvent): void => {
    setInputMode(event.pointerType === 'touch' ? 'touch' : 'pointer');
  };
  const onPointerMove = (event: PointerEvent): void => {
    if (event.pointerType === 'touch') return;
    if (event.movementX !== 0 || event.movementY !== 0) {
      setInputMode('pointer');
    }
  };
  const onWheel = (): void => {
    setInputMode('pointer');
  };

  // Throttle DOM mutation checks inside rAF rather than measuring layout synchronously per mutation.
  const observer =
    typeof MutationObserver !== 'undefined' && document.body
      ? new MutationObserver(() => {
          if (currentInputMode !== 'keyboard') return;
          scheduleFocusRecovery();
        })
      : null;

  if (observer && document.body) {
    observer.observe(document.body, { childList: true, subtree: true });
  }

  document.addEventListener('focusin', onFocusIn);
  window.addEventListener('keydown', onKeyDown, true);
  window.addEventListener('keyup', onKeyUp, true);
  window.addEventListener('pointerdown', onPointerDown, true);
  window.addEventListener('pointermove', onPointerMove, { capture: true, passive: true });
  window.addEventListener('wheel', onWheel, { capture: true, passive: true });

  return () => {
    clearPressed();
    lastHoveredEl = null;
    observer?.disconnect();
    if (recoveryRafId !== null) {
      window.cancelAnimationFrame(recoveryRafId);
    }
    document.removeEventListener('focusin', onFocusIn);
    window.removeEventListener('keydown', onKeyDown, true);
    window.removeEventListener('keyup', onKeyUp, true);
    window.removeEventListener('pointerdown', onPointerDown, true);
    window.removeEventListener('pointermove', onPointerMove, { capture: true });
    window.removeEventListener('wheel', onWheel, { capture: true });
  };
}

/**
 * Tracks pointer hover intent WITHOUT moving DOM focus (CONCEPT 5.2).
 * Hover styling is handled by CSS `:hover` under `(hover: hover) and (pointer: fine)`,
 * while arrow keys pressed right after hovering start from the last hovered card.
 * Keeps the legacy `focusOnPointerMove` export name so unmigrated screens keep compiling.
 */
export function trackPointerHover(event: {
  currentTarget: HTMLElement;
  movementX?: number;
  movementY?: number;
  pointerType?: string;
}): void {
  if (event.pointerType === 'touch') return;
  if (event.movementX === 0 && event.movementY === 0) return;
  lastHoveredEl = event.currentTarget;
}

export function clearPointerHover(el?: HTMLElement | null): void {
  if (!el || lastHoveredEl === el) {
    lastHoveredEl = null;
  }
}

export function getLastHoveredElement(): HTMLElement | null {
  return lastHoveredEl;
}

export function focusOnPointerMove(event: {
  currentTarget: HTMLElement;
  movementX: number;
  movementY: number;
}): void {
  trackPointerHover(event);
}
