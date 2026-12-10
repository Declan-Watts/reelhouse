import {
  fetchWithTimeout,
  parseRetryAfterSeconds,
  PlexHttpError,
  retryIdempotentGet,
} from './http';
import { buildPlexHeaders, PLEX_DEFAULT_DEVICE_NAME, PLEX_PRODUCT } from './plexClientHeaders';
import {
  parsePinResponse,
  parseServerResources,
  type PlexPinResponse,
  type PlexServer,
} from './plexModels';

import type { PlexIdentity } from './reelhouseContracts';

export const PLEX_TV_BASE_URL = 'https://plex.tv';
const AUTH_TIMEOUT_MS = 12_000;

export function buildPlexAuthUrl(clientId: string, code: string, forwardUrl: string): string {
  const params = new URLSearchParams();
  params.set('clientID', clientId);
  params.set('code', code);
  params.set('context[device][product]', PLEX_PRODUCT);
  params.set('forwardUrl', forwardUrl);
  return `https://app.plex.tv/auth#?${params.toString()}`;
}

export class PlexAuthApi {
  private readonly deviceName: string;
  private readonly baseUrl: string;
  private readonly fetchFn: typeof fetch;

  constructor(options?: {
    deviceName?: string;
    baseUrl?: string;
    fetchFn?: typeof fetch;
  }) {
    this.deviceName = options?.deviceName ?? PLEX_DEFAULT_DEVICE_NAME;
    this.baseUrl = (options?.baseUrl ?? PLEX_TV_BASE_URL).replace(/\/+$/, '');
    this.fetchFn = options?.fetchFn ?? ((input, init) => fetch(input, init));
  }

  async createPin(
    clientId: string,
    strong = true,
    signal?: AbortSignal,
  ): Promise<PlexPinResponse> {
    const response = await fetchWithTimeout(
      this.fetchFn,
      `${this.baseUrl}/api/v2/pins?strong=${strong ? 'true' : 'false'}`,
      {
        method: 'POST',
        headers: buildPlexHeaders(clientId, this.deviceName),
      },
      { timeoutMs: AUTH_TIMEOUT_MS, signal },
    );
    const body = await response.text();
    if (!response.ok) {
      throw new PlexHttpError({
        status: response.status,
        target: 'plex_tv',
        message: `Failed to create Plex PIN (HTTP ${response.status})`,
        path: '/api/v2/pins',
        retryAfterSeconds: parseRetryAfterSeconds(response),
      });
    }
    return parsePinResponse(body);
  }

  async pollPin(
    clientId: string,
    pinId: number,
    code?: string,
    signal?: AbortSignal,
  ): Promise<PlexPinResponse | null> {
    const url = new URL(`${this.baseUrl}/api/v2/pins/${pinId}`);
    if (code) {
      url.searchParams.set('code', code);
    }
    const response = await fetchWithTimeout(
      this.fetchFn,
      url.toString(),
      {
        method: 'GET',
        headers: buildPlexHeaders(clientId, this.deviceName),
      },
      { timeoutMs: AUTH_TIMEOUT_MS, signal },
    );
    if (response.status === 404) return null;
    const body = await response.text();
    if (!response.ok) {
      throw new PlexHttpError({
        status: response.status,
        target: 'plex_tv',
        message: `Failed to check Plex PIN (HTTP ${response.status})`,
        path: `/api/v2/pins/${pinId}`,
        retryAfterSeconds: parseRetryAfterSeconds(response),
      });
    }
    return parsePinResponse(body);
  }

  async fetchServers(
    clientId: string,
    userToken: string,
    signal?: AbortSignal,
  ): Promise<PlexServer[]> {
    return retryIdempotentGet(
      async () => {
        const response = await fetchWithTimeout(
          this.fetchFn,
          `${this.baseUrl}/api/v2/resources?includeHttps=1&includeRelay=1`,
          {
            method: 'GET',
            headers: buildPlexHeaders(clientId, this.deviceName, userToken),
          },
          { timeoutMs: AUTH_TIMEOUT_MS, signal },
        );
        const body = await response.text();
        if (!response.ok) {
          throw new PlexHttpError({
            status: response.status,
            target: 'plex_tv',
            message: `Failed to load Plex servers (HTTP ${response.status})`,
            path: '/api/v2/resources',
            retryAfterSeconds: parseRetryAfterSeconds(response),
          });
        }
        return parseServerResources(body, userToken);
      },
      { signal },
    );
  }

  async fetchIdentity(clientId: string, userToken: string, signal?: AbortSignal): Promise<PlexIdentity> {
    return retryIdempotentGet(async () => {
      const response = await fetchWithTimeout(
        this.fetchFn,
        `${this.baseUrl}/api/v2/user`,
        { headers: buildPlexHeaders(clientId, this.deviceName, userToken) },
        { timeoutMs: 10_000, signal },
      );
      if (!response.ok) {
        throw new PlexHttpError({
          status: response.status,
          target: 'plex_tv',
          message: `Failed to load Plex identity (HTTP ${response.status})`,
          path: '/api/v2/user',
          retryAfterSeconds: parseRetryAfterSeconds(response),
        });
      }
      const { username, title, thumb } = await response.json() as Record<string, unknown>;
      return {
        username: typeof username === 'string' ? username : undefined,
        title: typeof title === 'string' ? title : undefined,
        thumb: typeof thumb === 'string' ? thumb : undefined,
      };
    }, { signal });
  }

  /**
   * Verifies whether userToken is still valid against plex.tv/api/v2/user.
   * Returns false only on HTTP 401; throws on network or 5xx errors so transient
   * outages never sign the user out.
   */
  async verifyToken(
    clientId: string,
    userToken: string,
    signal?: AbortSignal,
  ): Promise<boolean> {
    const response = await fetchWithTimeout(
      this.fetchFn,
      `${this.baseUrl}/api/v2/user`,
      {
        method: 'GET',
        headers: buildPlexHeaders(clientId, this.deviceName, userToken),
      },
      { timeoutMs: 10_000, signal },
    );
    if (response.status === 401) return false;
    if (!response.ok) {
      throw new PlexHttpError({
        status: response.status,
        target: 'plex_tv',
        message: `Failed to verify Plex session (HTTP ${response.status})`,
        path: '/api/v2/user',
        retryAfterSeconds: parseRetryAfterSeconds(response),
      });
    }
    return true;
  }
}
