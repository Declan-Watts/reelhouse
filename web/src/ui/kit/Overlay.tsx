import { useEffect, useRef, useState, type ReactNode } from 'react';
import { focusElement, getFocusableElements } from '../../nav/spatialNav';
import { CloseIcon } from './Icons';
import { useReducedMotion } from './reducedMotion';

const EXIT_MS = 180;

interface SidePanelProps {
  open: boolean;
  title: string;
  subtitle?: string | null;
  onDismiss: () => void;
  /** False draws the opaque panel alone, with no full-screen scrim behind it (DS-A, P12 player). */
  scrim?: boolean;
  children: ReactNode;
}

/**
 * Right-docked side panel on desktop/tablet and bottom sheet at <= 640 px.
 * Listens for `reelhouse:dismiss` from global Back handler, traps Tab and arrow focus,
 * keeps mounted during the 180 ms exit animation, and restores focus on close.
 */
export function SidePanel({ open, title, subtitle, onDismiss, scrim = true, children }: SidePanelProps) {
  const reducedMotion = useReducedMotion();
  const [rendered, setRendered] = useState(open);
  const [closing, setClosing] = useState(false);
  const panelRef = useRef<HTMLDivElement | null>(null);
  const returnFocusRef = useRef<HTMLElement | null>(null);

  useEffect(() => {
    if (open) {
      returnFocusRef.current = document.activeElement as HTMLElement | null;
      setRendered(true);
      setClosing(false);
      return;
    }
    if (!rendered) return;
    if (reducedMotion) {
      setRendered(false);
      setClosing(false);
      return;
    }
    setClosing(true);
    const timer = window.setTimeout(() => {
      setRendered(false);
      setClosing(false);
    }, EXIT_MS);
    return () => window.clearTimeout(timer);
  }, [open, rendered, reducedMotion]);

  useEffect(() => {
    if (rendered || !returnFocusRef.current) return;
    const prev = returnFocusRef.current;
    returnFocusRef.current = null;
    if (prev.isConnected) {
      prev.focus({ preventScroll: true });
    }
  }, [rendered]);

  useEffect(() => {
    const el = panelRef.current;
    if (!rendered || !el) return;
    const onDismissEvent = () => onDismiss();
    el.addEventListener('reelhouse:dismiss', onDismissEvent);
    return () => el.removeEventListener('reelhouse:dismiss', onDismissEvent);
  }, [rendered, onDismiss]);

  useEffect(() => {
    if (!open || !rendered) return;
    const el = panelRef.current;
    if (!el) return;
    const first = getFocusableElements(el)[0] ?? el.querySelector<HTMLElement>('button');
    if (first) {
      focusElement(first, { scroll: false });
    }
  }, [open, rendered]);

  if (!rendered) return null;

  return (
    <div
      ref={panelRef}
      className={`kit-panel-backdrop${scrim ? '' : ' is-bare'}${closing ? ' is-closing' : ''}`}
      data-focus-modal="true"
      role="dialog"
      aria-modal="true"
      aria-label={title}
      onClick={(e) => {
        if (e.target === e.currentTarget) onDismiss();
      }}
    >
      <div className={`kit-side-panel${closing ? ' is-closing' : ''}`}>
        <div className="kit-panel-grab" aria-hidden="true" />
        <div className="kit-panel-header">
          <div>
            <h3 className="t-headline-medium">{title}</h3>
            {subtitle && <div className="t-body-medium kit-panel-sub">{subtitle}</div>}
          </div>
          <button
            type="button"
            className="kit-panel-close"
            aria-label="Close"
            onClick={onDismiss}
          >
            <CloseIcon />
          </button>
        </div>
        {children}
      </div>
    </div>
  );
}

/** Cross-platform alias matching TV's Sheet / SidePanel contract. */
export const Sheet = SidePanel;
