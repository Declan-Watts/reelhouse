import { describe, expect, it, vi } from 'vitest';
import {
  TOAST_DURATION_INFO_MS,
  TOAST_DURATION_UNDO_MS,
  ToastController,
} from '../ui/kit/Toast';

describe('ToastController', () => {
  it('applies spec durations, single-slot replacement, and assertive flags', () => {
    const controller = new ToastController();
    const listener = vi.fn();
    const unsubscribe = controller.subscribe(listener);

    expect(controller.current).toBeNull();

    const infoId = controller.show('Saved to your watchlist');
    expect(controller.current?.id).toBe(infoId);
    expect(controller.current?.durationMs).toBe(TOAST_DURATION_INFO_MS);
    expect(controller.current?.assertive).toBe(false);

    const undoId = controller.show('Removed from your watchlist', {
      actionLabel: 'Undo',
      onAction: () => {},
    });
    expect(controller.current?.id).toBe(undoId);
    expect(controller.current?.durationMs).toBe(TOAST_DURATION_UNDO_MS);
    expect(controller.current?.actionLabel).toBe('Undo');

    // Dismissing an older id leaves the active toast intact.
    controller.dismiss(infoId);
    expect(controller.current?.id).toBe(undoId);

    const errId = controller.show("Couldn't remove. Retry", { assertive: true });
    expect(controller.current?.assertive).toBe(true);

    controller.dismiss(errId);
    expect(controller.current).toBeNull();
    expect(listener).toHaveBeenCalledTimes(4);

    unsubscribe();
  });
});
