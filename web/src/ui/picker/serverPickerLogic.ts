import type { ConnectionKind, PlexServer, SelectedServer } from '../../data/plexModels';

export type PickerMode = 'onboarding' | 'switch';
export type ServerProbeStatus = 'notChecked' | 'checking' | 'available' | 'unreachable';
export type ServerStatusTone = 'current' | 'available' | 'checking' | 'unreachable' | 'neutral';

export interface ServerRowStatusDisplay {
  readonly text: string;
  readonly tone: ServerStatusTone;
  readonly showSpinner: boolean;
}

export function formatServerOwnership(server: Pick<PlexServer, 'owned' | 'sourceTitle'>): string {
  if (server.owned) return 'Yours';
  const owner = server.sourceTitle?.trim();
  return owner ? `Shared by ${owner}` : 'Shared';
}

function normalizeConnectionUri(uri: string | null | undefined): string {
  return (uri ?? '').trim().replace(/\/+$/, '').toLowerCase();
}

export function resolveCurrentConnectionKind(
  selectedServer: Pick<SelectedServer, 'id' | 'baseUrl' | 'connectionKind'> | null | undefined,
  servers: readonly PlexServer[],
): ConnectionKind | null {
  if (!selectedServer) return null;
  if (
    selectedServer.connectionKind === 'local' ||
    selectedServer.connectionKind === 'remote' ||
    selectedServer.connectionKind === 'relay'
  ) {
    return selectedServer.connectionKind;
  }
  const normalizedBase = normalizeConnectionUri(selectedServer.baseUrl);
  if (!normalizedBase) return null;
  const matchingServer = servers.find((s) => s.id === selectedServer.id);
  if (!matchingServer) return null;
  const matchingConn = matchingServer.connections.find(
    (c) => normalizeConnectionUri(c.uri) === normalizedBase,
  );
  if (!matchingConn) return null;
  if (matchingConn.relay) return 'relay';
  if (matchingConn.local) return 'local';
  return 'remote';
}

export function formatCurrentConnectionStatus(kind: ConnectionKind | null | undefined): string {
  if (kind === 'local') return 'Current · Local';
  if (kind === 'remote') return 'Current · Remote';
  if (kind === 'relay') return 'Current · Relay';
  return 'Current';
}

export function formatServerRowStatus(opts: {
  isCurrent: boolean;
  currentKind: ConnectionKind | null | undefined;
  probeStatus: ServerProbeStatus;
  isConnecting: boolean;
  failedConnect: boolean;
}): ServerRowStatusDisplay {
  if (opts.isConnecting) {
    return { text: 'Connecting…', tone: 'checking', showSpinner: true };
  }
  if (opts.failedConnect) {
    return { text: 'Could not connect · Try again', tone: 'unreachable', showSpinner: false };
  }
  if (opts.isCurrent) {
    return {
      text: formatCurrentConnectionStatus(opts.currentKind),
      tone: 'current',
      showSpinner: false,
    };
  }
  if (opts.probeStatus === 'checking') {
    return { text: 'Checking…', tone: 'checking', showSpinner: false };
  }
  if (opts.probeStatus === 'available') {
    return { text: 'Available', tone: 'available', showSpinner: false };
  }
  if (opts.probeStatus === 'unreachable') {
    return { text: 'Could not connect', tone: 'unreachable', showSpinner: false };
  }
  return { text: 'Not checked', tone: 'neutral', showSpinner: false };
}

export function shouldAutoConnect(mode: PickerMode, serverCount: number): boolean {
  return mode === 'onboarding' && serverCount === 1;
}

export function applyProbeOutcome(
  current: Readonly<Record<string, ServerProbeStatus>>,
  activeGeneration: number,
  resultGeneration: number,
  serverId: string,
  status: ServerProbeStatus,
): Record<string, ServerProbeStatus> {
  if (resultGeneration !== activeGeneration) return { ...current };
  return { ...current, [serverId]: status };
}

/** A3 server card: the connection line under the owner, with "Current" as a separate tag. */
export function formatServerCardStatus(opts: {
  isCurrent: boolean;
  currentKind: ConnectionKind | null | undefined;
  probeStatus: ServerProbeStatus;
  isConnecting: boolean;
  failedConnect: boolean;
}): ServerRowStatusDisplay {
  if (opts.isConnecting) return { text: 'Connecting…', tone: 'checking', showSpinner: true };
  if (opts.failedConnect) return { text: 'Could not connect', tone: 'unreachable', showSpinner: false };
  if (opts.isCurrent) {
    const kind =
      opts.currentKind === 'local'
        ? 'Local'
        : opts.currentKind === 'remote'
          ? 'Remote'
          : opts.currentKind === 'relay'
            ? 'Relay'
            : 'Connected';
    return { text: kind, tone: 'current', showSpinner: false };
  }
  if (opts.probeStatus === 'checking') return { text: 'Checking…', tone: 'checking', showSpinner: false };
  if (opts.probeStatus === 'available') return { text: 'Available', tone: 'available', showSpinner: false };
  if (opts.probeStatus === 'unreachable') return { text: 'Could not connect', tone: 'unreachable', showSpinner: false };
  return { text: 'Not checked', tone: 'neutral', showSpinner: false };
}
