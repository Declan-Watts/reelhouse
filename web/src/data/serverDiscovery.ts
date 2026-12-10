import { buildPlexHeaders, PLEX_DEFAULT_DEVICE_NAME } from './plexClientHeaders';
import type {
  ConnectionKind,
  PlexConnectionDto,
  PlexServer,
  SelectedServer,
} from './plexModels';

function tierRank(connection: PlexConnectionDto): number {
  if (connection.relay) return 2;
  if (connection.local) return 0;
  return 1;
}

export function connectionKindOf(connection: PlexConnectionDto): ConnectionKind {
  if (connection.relay) return 'relay';
  if (connection.local) return 'local';
  return 'remote';
}

/**
 * Orders server connections strictly as local -> remote -> relay.
 * Within each tier, prefers HTTPS over HTTP and IPv4 over IPv6.
 */
export function sortConnections(connections: PlexConnectionDto[]): PlexConnectionDto[] {
  return connections
    .filter((c) => c.uri.trim().length > 0)
    .slice()
    .sort((a, b) => {
      const tierDiff = tierRank(a) - tierRank(b);
      if (tierDiff !== 0) return tierDiff;
      const protoA = a.protocol.toLowerCase() === 'https' ? 0 : 1;
      const protoB = b.protocol.toLowerCase() === 'https' ? 0 : 1;
      if (protoA !== protoB) return protoA - protoB;
      const ipv6A = a.ipv6 ? 1 : 0;
      const ipv6B = b.ipv6 ? 1 : 0;
      return ipv6A - ipv6B;
    });
}

export const DEFAULT_PROBE_TIMEOUT_MS = 4000;
export const DEFAULT_LOCAL_GRACE_WINDOW_MS = 600;

interface ProbeOutcome {
  rank: number;
  baseUri: string;
  kind: ConnectionKind;
  ok: boolean;
}

export class ServerDiscovery {
  private readonly deviceName: string;
  private readonly fetchFn: typeof fetch;
  private readonly probeTimeoutMs: number;
  private readonly localGraceWindowMs: number;
  private readonly clock: () => number;

  constructor(options?: {
    deviceName?: string;
    fetchFn?: typeof fetch;
    probeTimeoutMs?: number;
    localGraceWindowMs?: number;
    clock?: () => number;
  }) {
    this.deviceName = options?.deviceName ?? PLEX_DEFAULT_DEVICE_NAME;
    this.fetchFn = options?.fetchFn ?? ((input, init) => fetch(input, init));
    this.probeTimeoutMs = options?.probeTimeoutMs ?? DEFAULT_PROBE_TIMEOUT_MS;
    this.localGraceWindowMs = options?.localGraceWindowMs ?? DEFAULT_LOCAL_GRACE_WINDOW_MS;
    this.clock = options?.clock ?? (() => Date.now());
  }

  async resolveConnection(
    server: PlexServer,
    clientId: string,
    options?: { httpsOnly?: boolean; allowRelay?: boolean; signal?: AbortSignal },
  ): Promise<SelectedServer | null> {
    const signal = options?.signal;
    if (signal?.aborted) return null;
    const allowRelay = options?.allowRelay ?? true;
    const orderedAll = sortConnections(server.connections).filter((c) => allowRelay || !c.relay);
    const httpsOnly =
      options?.httpsOnly ??
      (typeof window !== 'undefined' && window.location.protocol === 'https:');
    const httpsOnlyList = orderedAll.filter((c) => c.uri.trim().toLowerCase().startsWith('https://'));
    const candidates = httpsOnly && httpsOnlyList.length > 0 ? httpsOnlyList : orderedAll;
    if (candidates.length === 0) return null;

    const batchController = new AbortController();

    return new Promise<SelectedServer | null>((resolve) => {
      let settled = false;
      let pendingLocal = candidates.filter((c) => connectionKindOf(c) === 'local').length;
      let pendingRemote = candidates.filter((c) => connectionKindOf(c) === 'remote').length;
      let pendingRelay = candidates.filter((c) => connectionKindOf(c) === 'relay').length;
      let bestRemote: ProbeOutcome | null = null;
      let bestRelay: ProbeOutcome | null = null;
      let graceTimer: ReturnType<typeof setTimeout> | null = null;

      const finish = (winner: ProbeOutcome | null) => {
        if (settled) return;
        settled = true;
        if (graceTimer !== null) {
          clearTimeout(graceTimer);
          graceTimer = null;
        }
        signal?.removeEventListener('abort', onAbort);
        batchController.abort();
        if (!winner) {
          resolve(null);
          return;
        }
        resolve({
          id: server.id,
          name: server.name,
          baseUrl: winner.baseUri,
          accessToken: server.accessToken,
          connectionKind: winner.kind,
          resolvedAtMs: this.clock(),
        });
      };

      const onAbort = () => finish(null);
      signal?.addEventListener('abort', onAbort, { once: true });

      const handleOutcome = (outcome: ProbeOutcome) => {
        if (settled) return;
        if (outcome.kind === 'local') pendingLocal -= 1;
        else if (outcome.kind === 'remote') pendingRemote -= 1;
        else pendingRelay -= 1;

        if (outcome.ok) {
          if (outcome.kind === 'local') {
            finish(outcome);
            return;
          }
          if (outcome.kind === 'remote') {
            if (!bestRemote || outcome.rank < bestRemote.rank) {
              bestRemote = outcome;
            }
            if (pendingLocal === 0) {
              finish(bestRemote);
              return;
            }
            if (graceTimer === null) {
              graceTimer = setTimeout(() => {
                if (!settled && bestRemote) {
                  finish(bestRemote);
                }
              }, this.localGraceWindowMs);
            }
          } else if (outcome.kind === 'relay') {
            if (!bestRelay || outcome.rank < bestRelay.rank) {
              bestRelay = outcome;
            }
          }
        }

        if (bestRemote && pendingLocal === 0) {
          finish(bestRemote);
          return;
        }
        if (bestRelay && pendingLocal === 0 && pendingRemote === 0) {
          finish(bestRelay);
          return;
        }
        if (pendingLocal === 0 && pendingRemote === 0 && pendingRelay === 0) {
          finish(bestRemote ?? bestRelay ?? null);
        }
      };

      candidates.forEach((conn, rank) => {
        const baseUri = conn.uri.trim().replace(/\/+$/, '');
        const kind = connectionKindOf(conn);
        void this.probeIdentity(baseUri, server.accessToken, clientId, batchController.signal)
          .then((ok) => handleOutcome({ rank, baseUri, kind, ok }))
          .catch(() => handleOutcome({ rank, baseUri, kind, ok: false }));
      });
    });
  }

  private async probeIdentity(
    baseUri: string,
    accessToken: string,
    clientId: string,
    batchSignal: AbortSignal,
  ): Promise<boolean> {
    if (batchSignal.aborted) return false;
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), this.probeTimeoutMs);
    const onBatchAbort = () => controller.abort();
    batchSignal.addEventListener('abort', onBatchAbort, { once: true });
    try {
      const response = await this.fetchFn(`${baseUri}/identity`, {
        method: 'GET',
        headers: buildPlexHeaders(clientId, this.deviceName, accessToken),
        signal: controller.signal,
      });
      return response.ok;
    } catch {
      return false;
    } finally {
      clearTimeout(timer);
      batchSignal.removeEventListener('abort', onBatchAbort);
    }
  }
}
