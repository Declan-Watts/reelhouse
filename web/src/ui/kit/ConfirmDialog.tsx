import { useEffect, useRef, useState } from 'react';
import { focusElement, getFocusableElements } from '../../nav/spatialNav';
import { KitButton } from './Controls';
import { useReducedMotion } from './reducedMotion';

const EXIT_MS = 120;

interface ConfirmDialogProps {
  open: boolean;
  title: string;
  body: string;
  confirmLabel: string;
  cancelLabel?: string;
  destructive?: boolean;
  onConfirm: () => void;
  onCancel: () => void;
}

/**
 * Confirmation dialog (200 ms pop-in, 120 ms out, 150 ms scrim).
 * Cancel receives initial focus so an accidental Enter never confirms a destructive action.
 * Listens for `reelhouse:dismiss` and restores focus to the trigger element on close.
 */
export function ConfirmDialog({
  open,
  title,
  body,
  confirmLabel,
  cancelLabel = 'Cancel',
  destructive = false,
  onConfirm,
  onCancel,
}: ConfirmDialogProps) {
  const reducedMotion = useReducedMotion();
  const [rendered, setRendered] = useState(open);
  const [closing, setClosing] = useState(false);
  const backdropRef = useRef<HTMLDivElement | null>(null);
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
      focusElement(prev, { scroll: false });
    } else if (prev.dataset.focusId) {
      const replacement = getFocusableElements().find((el) => el.dataset.focusId === prev.dataset.focusId);
      focusElement(replacement ?? null, { scroll: false });
    }
  }, [rendered]);

  useEffect(() => {
    const el = backdropRef.current;
    if (!rendered || !el) return;
    const onDismissEvent = () => onCancel();
    el.addEventListener('reelhouse:dismiss', onDismissEvent);
    return () => el.removeEventListener('reelhouse:dismiss', onDismissEvent);
  }, [rendered, onCancel]);

  useEffect(() => {
    if (!open || !rendered) return;
    const cancelBtn = backdropRef.current?.querySelector<HTMLElement>('[data-focus-id="confirm-cancel"]');
    if (cancelBtn) {
      focusElement(cancelBtn, { scroll: false });
    }
  }, [open, rendered]);

  if (!rendered) return null;

  return (
    <div
      ref={backdropRef}
      className={`kit-scrim${closing ? ' is-closing' : ''}`}
      data-focus-modal="true"
      role="alertdialog"
      aria-modal="true"
      aria-labelledby="kit-confirm-title"
      aria-describedby="kit-confirm-body"
      onClick={(e) => {
        if (e.target === e.currentTarget) onCancel();
      }}
    >
      <div className={`kit-dialog${closing ? ' is-closing' : ''}`}>
        <h3 id="kit-confirm-title" className="t-title-large">
          {title}
        </h3>
        <p id="kit-confirm-body" className="t-body-large">
          {body}
        </p>
        <div className="kit-dialog-actions" data-focus-row="confirm-actions">
          <KitButton
            label={cancelLabel}
            variant="primary"
            focusId="confirm-cancel"
            onClick={onCancel}
          />
          <KitButton
            label={confirmLabel}
            variant={destructive ? 'destructive' : 'secondary'}
            focusId="confirm-accept"
            onClick={onConfirm}
          />
        </div>
      </div>
    </div>
  );
}
