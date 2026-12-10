import { describe, expect, it } from 'vitest';
import { formatServerCardStatus } from '../ui/picker/serverPickerLogic';
import {
  qualityHelp,
  reduceMotionHelp,
  reduceMotionLabel,
  serverHelp,
} from '../ui/settings/settingsHelpers';
import { AccountCopy } from '../ui/settings/accountCopy';

const base = { isCurrent: false, currentKind: null, probeStatus: 'notChecked' as const, isConnecting: false, failedConnect: false };

describe('A3 server card status', () => {
  it('splits Current from the connection line', () => {
    expect(formatServerCardStatus({ ...base, isCurrent: true, currentKind: 'local' })).toMatchObject({ text: 'Local', tone: 'current' });
    expect(formatServerCardStatus({ ...base, isCurrent: true })).toMatchObject({ text: 'Connected', tone: 'current' });
  });

  it('puts connecting and failures ahead of probe state', () => {
    expect(formatServerCardStatus({ ...base, isConnecting: true, failedConnect: true })).toMatchObject({ tone: 'checking', showSpinner: true });
    expect(formatServerCardStatus({ ...base, failedConnect: true, isCurrent: true })).toMatchObject({ text: 'Could not connect', tone: 'unreachable' });
    expect(formatServerCardStatus({ ...base, probeStatus: 'available' }).text).toBe('Available');
    expect(formatServerCardStatus({ ...base, probeStatus: 'unreachable' }).tone).toBe('unreachable');
  });
});

describe('A2 settings help line', () => {
  it('describes quality choices', () => {
    expect(qualityHelp('original').title).toBe('Original');
    expect(qualityHelp('1080p').title).toContain('1080p');
    expect(qualityHelp('1080p').body).toContain('Applies to new streams');
  });

  it('labels reduce motion modes', () => {
    expect(['system', 'on', 'off'].map((m) => reduceMotionLabel(m as 'system' | 'on' | 'off'))).toEqual(['System', 'On', 'Off']);
    expect(reduceMotionHelp('on').body).toMatch(/No route transitions/);
  });

  it('summarises the server and connection', () => {
    expect(serverHelp(null, null).body).toBe('OK to switch server.');
    expect(serverHelp({ id: 's', name: 'S', accessToken: '', owned: true, connections: [] }, 'remote').body).toBe(
      'Your library · Remote. OK to switch server.',
    );
  });

  it('keeps copy free of em dashes', () => {
    const text = Object.values(AccountCopy).filter((v) => typeof v === 'string').join(' ');
    expect(text).not.toContain('—');
  });
});
