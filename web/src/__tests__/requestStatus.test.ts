import { describe, expect, it } from 'vitest';
import {
  answerCancelRequest,
  finishRequestStatus,
  isRequestStatusRequested,
  isRequestStatusUpdating,
  pressRequestStatus,
} from '../ui/title/requestStatus';

describe('RequestStatusTest', () => {
  it('shows requested only after success', () => {
    const pending = pressRequestStatus('Available');
    expect(pending).toBe('Requesting');
    expect(isRequestStatusUpdating(pending)).toBe(true);
    expect(isRequestStatusRequested(pending)).toBe(false);
    expect(pressRequestStatus(pending)).toBe(pending);
    expect(finishRequestStatus(pending, false)).toBe('Available');
    expect(finishRequestStatus(pending, true)).toBe('Requested');
  });

  it('requires confirmation to cancel and keeps requested until success', () => {
    const prompt = pressRequestStatus('Requested');
    expect(prompt).toBe('ConfirmingCancel');
    expect(isRequestStatusRequested(prompt)).toBe(true);
    expect(answerCancelRequest(prompt, false)).toBe('Requested');

    const cancelling = answerCancelRequest(prompt, true);
    expect(cancelling).toBe('Cancelling');
    expect(isRequestStatusRequested(cancelling)).toBe(true);
    expect(isRequestStatusUpdating(cancelling)).toBe(true);
    expect(pressRequestStatus(cancelling)).toBe(cancelling);
    expect(finishRequestStatus(cancelling, false)).toBe('Requested');
    expect(finishRequestStatus(cancelling, true)).toBe('Available');
  });

  it('cannot cancel without opening the prompt', () => {
    expect(answerCancelRequest('Requested', true)).toBe('Requested');
    expect(answerCancelRequest('Available', true)).toBe('Available');
  });
});
