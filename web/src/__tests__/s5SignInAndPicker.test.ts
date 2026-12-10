import { describe, expect, it } from 'vitest';
import {
  applyProbeOutcome,
  formatServerOwnership,
  formatServerRowStatus,
  resolveCurrentConnectionKind,
  shouldAutoConnect,
} from '../ui/picker/serverPickerLogic';
import {
  computePinDeadlineMs,
  DEFAULT_PIN_LIFETIME_MS,
  formatPinCountdown,
  remainingPinMs,
  resolveOfflineReconnect,
} from '../ui/signin/signInLogic';

describe('S5 Sign-in & Server picker logic', () => {
  it('computes PIN deadline from expiresAt or expiresIn and formats countdown', () => {
    const created = 1_700_000_000_000;
    const expiresAt = new Date(created + 272_000).toISOString();

    expect(computePinDeadlineMs({ expiresAt, expiresIn: 900 }, created)).toBe(created + 272_000);
    expect(formatPinCountdown(remainingPinMs(created + 272_000, created))).toBe(
      'Code refreshes in 4:32',
    );

    expect(computePinDeadlineMs({ expiresAt: null, expiresIn: 180 }, created)).toBe(
      created + 180_000,
    );
    expect(formatPinCountdown(remainingPinMs(created + 180_000, created + 120_000))).toBe(
      'Code refreshes in 1:00',
    );

    expect(computePinDeadlineMs({ expiresAt: null, expiresIn: null }, created)).toBe(
      created + DEFAULT_PIN_LIFETIME_MS,
    );
    expect(formatPinCountdown(remainingPinMs(created, created + 10_000))).toBe(
      'Code refreshes in 0:00',
    );
  });

  it('formats server ownership for owned, shared with sourceTitle, and shared fallback', () => {
    expect(formatServerOwnership({ owned: true, sourceTitle: 'Me' })).toBe('Yours');
    expect(formatServerOwnership({ owned: false, sourceTitle: 'Sam' })).toBe('Shared by Sam');
    expect(formatServerOwnership({ owned: false, sourceTitle: '  ' })).toBe('Shared');
    expect(formatServerOwnership({ owned: false })).toBe('Shared');
  });

  it('enforces onboarding vs switch auto-connect, row status labels, and generation filtering', () => {
    expect(shouldAutoConnect('onboarding', 1)).toBe(true);
    expect(shouldAutoConnect('onboarding', 2)).toBe(false);
    expect(shouldAutoConnect('switch', 1)).toBe(false);

    expect(
      formatServerRowStatus({
        isCurrent: true,
        currentKind: 'local',
        probeStatus: 'available',
        isConnecting: false,
        failedConnect: false,
      }).text,
    ).toBe('Current · Local');

    expect(
      formatServerRowStatus({
        isCurrent: true,
        currentKind: 'remote',
        probeStatus: 'available',
        isConnecting: false,
        failedConnect: false,
      }).text,
    ).toBe('Current · Remote');

    expect(
      formatServerRowStatus({
        isCurrent: true,
        currentKind: 'relay',
        probeStatus: 'available',
        isConnecting: false,
        failedConnect: false,
      }).text,
    ).toBe('Current · Relay');

    expect(
      formatServerRowStatus({
        isCurrent: true,
        currentKind: null,
        probeStatus: 'available',
        isConnecting: false,
        failedConnect: false,
      }).text,
    ).toBe('Current');

    expect(
      formatServerRowStatus({
        isCurrent: false,
        currentKind: null,
        probeStatus: 'available',
        isConnecting: true,
        failedConnect: false,
      }),
    ).toEqual({ text: 'Connecting…', tone: 'checking', showSpinner: true });

    expect(
      formatServerRowStatus({
        isCurrent: false,
        currentKind: null,
        probeStatus: 'unreachable',
        isConnecting: false,
        failedConnect: true,
      }).text,
    ).toBe('Could not connect · Try again');

    expect(
      formatServerRowStatus({
        isCurrent: false,
        currentKind: null,
        probeStatus: 'checking',
        isConnecting: false,
        failedConnect: false,
      }).text,
    ).toBe('Checking…');

    expect(
      formatServerRowStatus({
        isCurrent: false,
        currentKind: null,
        probeStatus: 'notChecked',
        isConnecting: false,
        failedConnect: false,
      }).text,
    ).toBe('Not checked');

    const initial = { s1: 'checking' as const };
    const stale = applyProbeOutcome(initial, 4, 3, 's1', 'available');
    expect(stale.s1).toBe('checking');

    const fresh = applyProbeOutcome(initial, 4, 4, 's1', 'available');
    expect(fresh.s1).toBe('available');
  });

  it('resolves current server connectionKind from stored value or matched server connection', () => {
    const server = {
      id: 'srv-1',
      name: 'living-room-server',
      accessToken: 'tok',
      owned: false,
      sourceTitle: 'Sam Rivera',
      connections: [
        {
          protocol: 'https',
          address: '10.0.0.5',
          port: 32400,
          uri: 'https://10-0-0-5.abc.plex.direct:32400',
          local: true,
          relay: false,
          ipv6: false,
        },
        {
          protocol: 'https',
          address: '203.0.113.7',
          port: 32400,
          uri: 'https://203-0-113-7.abc.plex.direct:32400/',
          local: false,
          relay: false,
          ipv6: false,
        },
        {
          protocol: 'https',
          address: 'relay.plex.direct',
          port: 8443,
          uri: 'https://relay.plex.direct:8443',
          local: false,
          relay: true,
          ipv6: false,
        },
      ],
    };

    expect(
      resolveCurrentConnectionKind(
        { id: 'srv-1', baseUrl: 'https://unknown.example:32400', connectionKind: 'local' },
        [],
      ),
    ).toBe('local');

    expect(
      resolveCurrentConnectionKind(
        { id: 'srv-1', baseUrl: 'HTTPS://10-0-0-5.abc.plex.direct:32400/' },
        [server],
      ),
    ).toBe('local');

    expect(
      resolveCurrentConnectionKind(
        { id: 'srv-1', baseUrl: 'https://203-0-113-7.abc.plex.direct:32400' },
        [server],
      ),
    ).toBe('remote');

    expect(
      resolveCurrentConnectionKind(
        { id: 'srv-1', baseUrl: 'https://relay.plex.direct:8443' },
        [server],
      ),
    ).toBe('relay');

    const unknownKind = resolveCurrentConnectionKind(
      { id: 'srv-1', baseUrl: 'https://custom.example:32400' },
      [server],
    );
    expect(unknownKind).toBeNull();
    expect(
      formatServerRowStatus({
        isCurrent: true,
        currentKind: unknownKind,
        probeStatus: 'available',
        isConnecting: false,
        failedConnect: false,
      }).text,
    ).toBe('Current');
  });

  it('resolves offline reconnect action for interrupted sign-in with and without pending PIN', () => {
    const now = 1_700_000_100_000;
    expect(resolveOfflineReconnect(null, now)).toBe('restart');
    expect(resolveOfflineReconnect({ id: 1, code: 'ABCD', deadlineMs: now + 30_000 }, now)).toBe(
      'resume',
    );
    expect(resolveOfflineReconnect({ id: 1, code: 'ABCD', deadlineMs: now }, now)).toBe('expired');
    expect(resolveOfflineReconnect({ id: 1, code: 'ABCD', deadlineMs: now - 1_000 }, now)).toBe(
      'expired',
    );
  });
});
