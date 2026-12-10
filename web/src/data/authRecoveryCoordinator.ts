import { PlexHttpError } from './http';
import type { PlexAuthApi } from './plexAuthApi';
import type { SelectedServer } from './plexModels';

export interface AuthSessionActions {
  getAuthToken(): string | null;
  getSelectedServer(): SelectedServer | null;
  saveSelectedServer(server: SelectedServer): void;
  clearSelectedServer(): void;
  signOut(): void;
}

type NoticeListener = (notice: string | null) => void;

/**
 * Single-flight 401 handler for Web:
 * - Account / Discover 401: verifies against plex.tv/api/v2/user before signing out.
 * - Server 401: refreshes server tokens via plex.tv/api/v2/resources, updating the token
 *   if it rotated or clearing the selected server if shared access was revoked.
 */
export class AuthRecoveryCoordinator {
  private readonly authApi: PlexAuthApi;
  private readonly sessionActions: AuthSessionActions;
  private readonly onInvalidateCaches: () => void;

  private accountInFlight: Promise<boolean> | null = null;
  private serverInFlight: Promise<SelectedServer | null> | null = null;
  private notice: string | null = null;
  private readonly listeners = new Set<NoticeListener>();

  constructor(options: {
    authApi: PlexAuthApi;
    sessionActions: AuthSessionActions;
    onInvalidateCaches?: () => void;
  }) {
    this.authApi = options.authApi;
    this.sessionActions = options.sessionActions;
    this.onInvalidateCaches = options.onInvalidateCaches ?? (() => {});
  }

  getAuthNotice(): string | null {
    return this.notice;
  }

  consumeAuthNotice(): string | null {
    const current = this.notice;
    this.setNotice(null);
    return current;
  }

  clearAuthNotice(): void {
    this.setNotice(null);
  }

  subscribeNotice(listener: NoticeListener): () => void {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  }

  private setNotice(next: string | null): void {
    this.notice = next;
    for (const listener of this.listeners) {
      listener(next);
    }
  }

  async handleAccountUnauthorized(clientId: string, failedToken: string): Promise<boolean> {
    if (this.accountInFlight) return this.accountInFlight;
    const promise = (async (): Promise<boolean> => {
      const currentToken = this.sessionActions.getAuthToken();
      if (!currentToken || currentToken !== failedToken) return false;
      let valid: boolean;
      try {
        valid = await this.authApi.verifyToken(clientId, failedToken);
      } catch {
        // Transient network/5xx verifying token: never falsely sign out.
        return false;
      }
      if (!valid) {
        this.onInvalidateCaches();
        this.sessionActions.signOut();
        this.setNotice('Your Plex sign-in expired. Please sign in again.');
        return true;
      }
      return false;
    })();
    this.accountInFlight = promise;
    try {
      return await promise;
    } finally {
      if (this.accountInFlight === promise) {
        this.accountInFlight = null;
      }
    }
  }

  async handleServerUnauthorized(
    failedServer: SelectedServer,
    clientId: string,
  ): Promise<SelectedServer | null> {
    if (this.serverInFlight) return this.serverInFlight;
    const promise = (async (): Promise<SelectedServer | null> => {
      const latest = this.sessionActions.getSelectedServer();
      if (latest && latest.id === failedServer.id && latest.accessToken !== failedServer.accessToken) {
        return latest;
      }
      const authToken = this.sessionActions.getAuthToken();
      if (!authToken) return null;

      let servers;
      try {
        servers = await this.authApi.fetchServers(clientId, authToken);
      } catch (err) {
        if (err instanceof PlexHttpError && err.status === 401) {
          await this.handleAccountUnauthorized(clientId, authToken);
        }
        return null;
      }

      const match = servers.find((s) => s.id === failedServer.id);
      if (!match) {
        this.onInvalidateCaches();
        this.sessionActions.clearSelectedServer();
        this.setNotice(`Access to ${failedServer.name} is no longer available.`);
        return null;
      }

      if (match.accessToken !== failedServer.accessToken) {
        const updated: SelectedServer = {
          ...failedServer,
          name: match.name,
          accessToken: match.accessToken,
        };
        this.sessionActions.saveSelectedServer(updated);
        return updated;
      }
      // Token unchanged and access still shared: likely a transient 401, so retry once.
      return failedServer;
    })();
    this.serverInFlight = promise;
    try {
      return await promise;
    } finally {
      if (this.serverInFlight === promise) {
        this.serverInFlight = null;
      }
    }
  }
}
