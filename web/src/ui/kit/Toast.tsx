import { useEffect, useRef, useState } from 'react';
import { CheckIcon, InfoIcon } from './Icons';

export const TOAST_DURATION_INFO_MS = 2500;
export const TOAST_DURATION_UNDO_MS = 5000;

export interface ToastMessage {
  readonly id: number;
  readonly text: string;
  readonly actionLabel?: string;
  readonly onAction?: () => void;
  readonly durationMs: number;
  readonly assertive: boolean;
}

export interface ShowToastOptions {
  actionLabel?: string;
  onAction?: () => void;
  durationMs?: number;
  assertive?: boolean;
}

type ToastListener = (toast: ToastMessage | null) => void;

/** Single-slot toast controller matching TV's ToastController (CONCEPT 5.3). */
export class ToastController {
  private nextId = 1;
  private currentToast: ToastMessage | null = null;
  private readonly listeners = new Set<ToastListener>();

  get current(): ToastMessage | null {
    return this.currentToast;
  }

  subscribe(listener: ToastListener): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }

  show(text: string, options: ShowToastOptions = {}): number {
    const id = this.nextId++;
    const durationMs =
      options.durationMs ??
      (options.actionLabel ? TOAST_DURATION_UNDO_MS : TOAST_DURATION_INFO_MS);
    this.currentToast = {
      id,
      text,
      actionLabel: options.actionLabel,
      onAction: options.onAction,
      durationMs,
      assertive: Boolean(options.assertive),
    };
    this.emit();
    return id;
  }

  dismiss(id?: number): void {
    if (id !== undefined && this.currentToast?.id !== id) return;
    if (this.currentToast === null) return;
    this.currentToast = null;
    this.emit();
  }

  private emit(): void {
    for (const listener of this.listeners) {
      listener(this.currentToast);
    }
  }
}

export function useToastController(): ToastController {
  const ref = useRef<ToastController | null>(null);
  if (ref.current === null) {
    ref.current = new ToastController();
  }
  return ref.current;
}

/**
 * Top-centre toast host (drops 12 px down in 200 ms, polite for info, assertive for failures).
 */
export function ToastHost({ controller }: { controller: ToastController }) {
  const [toast, setToast] = useState<ToastMessage | null>(() => controller.current);

  useEffect(() => {
    setToast(controller.current);
    return controller.subscribe(setToast);
  }, [controller]);

  useEffect(() => {
    if (!toast || toast.durationMs <= 0) return;
    const timer = window.setTimeout(() => {
      controller.dismiss(toast.id);
    }, toast.durationMs);
    return () => window.clearTimeout(timer);
  }, [controller, toast]);

  if (!toast) return null;

  return (
    <div className="kit-toast-host">
      <div
        key={toast.id}
        className={`kit-toast${toast.assertive ? ' is-assertive' : ''}`}
        role={toast.assertive ? 'alert' : 'status'}
        aria-live={toast.assertive ? 'assertive' : 'polite'}
        aria-atomic="true"
      >
        <span className="kit-toast-badge" aria-hidden="true">
          {toast.assertive ? <InfoIcon /> : <CheckIcon />}
        </span>
        <span>{toast.text}</span>
        {toast.actionLabel && toast.onAction && (
          <button
            type="button"
            className="kit-toast-action"
            onClick={() => {
              const fn = toast.onAction;
              controller.dismiss(toast.id);
              fn?.();
            }}
          >
            {toast.actionLabel}
          </button>
        )}
      </div>
    </div>
  );
}
