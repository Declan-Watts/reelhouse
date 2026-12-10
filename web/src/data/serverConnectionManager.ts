import type { AuthRecoveryCoordinator, AuthSessionActions } from './authRecoveryCoordinator';
import { isAbortError, isConnectivityError, PlexHttpError } from './http';
import type { PlexAuthApi } from './plexAuthApi';
import type { SelectedServer } from './plexModels';
import type { ServerDiscovery } from './serverDiscovery';

export const DEFAULT_FAILOVER_COOLDOWN_MS = 15_000;
export const DEFAULT_RELAY_REPROBE_INTERVAL_MS = 10 * 60 * 1000;

/**
 * Shared single-flight server connection failover and relay re-probe manager for Web.
 */
export class ServerConnectionManager {
  private readonly authApi: PlexAuthApi;
  private readonly discovery: ServerDiscovery;
  private readonly sessionActions: AuthSessionActions;
  private readonly authRecovery?: AuthRecoveryCoordinator;
  private readonly failoverCooldownMs: number;
  private readonly relayReprobeIntervalMs: number;
  private readonly clock: () => number;

  private failoverInFlight: Promise<SelectedServer | null> | null = null;
  private relayInFlight: Promise<SelectedServer | null> | null = null;
  private lastFailoverKey: string | null = null;
  private lastFailoverAtMs = 0;
  private lastRelayAttemptAtMs = 0;

  constructor(options: {
    authApi: PlexAuthApi;
    discovery: ServerDiscovery;
    sessionActions: AuthSessionActions;
    authRecovery?: AuthRecoveryCoordinator;
    failoverCooldownMs?: number;
    relayReprobeIntervalMs?: number;
    clock?: () => number;
  }) {
    this.authApi = options.authApi;
    this.discovery = options.discovery;
    this.sessionActions = options.sessionActions;
    this.authRecovery = options.authRecovery;
    this.failoverCooldownMs = options.failoverCooldownMs ?? DEFAULT_FAILOVER_COOLDOWN_MS;
    this.relayReprobeIntervalMs = options.relayReprobeIntervalMs ?? DEFAULT_RELAY_REPROBE_INTERVAL_MS;
    this.clock = options.clock ?? (() => Date.now());
  }

  currentServerFor(server: SelectedServer): SelectedServer {
    const stored = this.sessionActions.getSelectedServer();
    return stored && stored.id === server.id ? stored : server;
  }

  async executeWithFailover<T>(
    server: SelectedServer,
    clientId: string,
    block: (activeServer: SelectedServer) => Promise<T>,
    signal?: AbortSignal,
  ): Promise<T> {
    const initial = this.currentServerFor(server);
    try {
      return await block(initial);
    } catch (error) {
      if (signal?.aborted || (isAbortError(error) && signal?.aborted)) {
        throw error;
      }
      if (error instanceof PlexHttpError && error.status === 401 && error.target === 'server') {
        const refreshed = await this.authRecovery?.handleServerUnauthorized(initial, clientId);
        if (refreshed) {
          return await block(refreshed);
        }
        throw error;
      }
      if (!isConnectivityError(error)) {
        throw error;
      }
      const refreshed = await this.refreshConnectionIfNeeded(initial, clientId, initial.baseUrl);
      if (refreshed) {
        return await block(refreshed);
      }
      throw error;
    }
  }

  async refreshConnectionIfNeeded(
    current: SelectedServer,
    clientId: string,
    failedBaseUrl: string = current.baseUrl,
  ): Promise<SelectedServer | null> {
    if (this.failoverInFlight) return this.failoverInFlight;
    const promise = (async (): Promise<SelectedServer | null> => {
      const latest = this.sessionActions.getSelectedServer();
      if (latest && latest.id === current.id && latest.baseUrl !== failedBaseUrl) {
        return latest;
      }

      const now = this.clock();
      const key = `${current.id}|${failedBaseUrl}`;
      if (this.lastFailoverKey === key && now - this.lastFailoverAtMs < this.failoverCooldownMs) {
        return null;
      }
      this.lastFailoverKey = key;
      this.lastFailoverAtMs = now;

      const token = this.sessionActions.getAuthToken();
      if (!token) return null;

      let servers;
      try {
        servers = await this.authApi.fetchServers(clientId, token);
      } catch (err) {
        if (err instanceof PlexHttpError && err.status === 401) {
          await this.authRecovery?.handleAccountUnauthorized(clientId, token);
        }
        return null;
      }

      const match = servers.find((s) => s.id === current.id);
      if (!match) return null;
      const resolved = await this.discovery.resolveConnection(match, clientId);
      if (!resolved) return null;
      this.sessionActions.saveSelectedServer(resolved);
      return resolved;
    })();

    this.failoverInFlight = promise;
    try {
      return await promise;
    } finally {
      if (this.failoverInFlight === promise) {
        this.failoverInFlight = null;
      }
    }
  }

  async reprobeIfRelay(
    current: SelectedServer,
    clientId: string,
  ): Promise<SelectedServer | null> {
    if (this.relayInFlight) return this.relayInFlight;
    const promise = (async (): Promise<SelectedServer | null> => {
      const latest = this.currentServerFor(current);
      if (latest.connectionKind !== 'relay') return null;
      const now = this.clock();
      const lastResolved = latest.resolvedAtMs ?? 0;
      if (now - lastResolved < this.relayReprobeIntervalMs) return null;
      if (now - this.lastRelayAttemptAtMs < this.relayReprobeIntervalMs) return null;
      this.lastRelayAttemptAtMs = now;

      const token = this.sessionActions.getAuthToken();
      if (!token) return null;

      let servers;
      try {
        servers = await this.authApi.fetchServers(clientId, token);
      } catch {
        return null;
      }
      const match = servers.find((s) => s.id === latest.id);
      if (!match) return null;
      const direct = await this.discovery.resolveConnection(match, clientId, { allowRelay: false });
      if (!direct) return null;
      this.sessionActions.saveSelectedServer(direct);
      return direct;
    })();

    this.relayInFlight = promise;
    try {
      return await promise;
    } finally {
      if (this.relayInFlight === promise) {
        this.relayInFlight = null;
      }
    }
  }
}
