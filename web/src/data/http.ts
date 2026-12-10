export type ApiTarget = 'plex_tv' | 'discover' | 'server';

export class PlexHttpError extends Error {
  readonly status: number;
  readonly target: ApiTarget;
  readonly path?: string;
  readonly retryAfterSeconds?: number;

  constructor(options: {
    status: number;
    target: ApiTarget;
    message: string;
    path?: string;
    retryAfterSeconds?: number;
  }) {
    super(options.message);
    this.name = 'PlexHttpError';
    this.status = options.status;
    this.target = options.target;
    this.path = options.path;
    this.retryAfterSeconds = options.retryAfterSeconds;
  }
}

export type PlexErrorKind =
  | 'OFFLINE'
  | 'SERVER_UNREACHABLE'
  | 'AUTH_EXPIRED'
  | 'SERVER_ACCESS_REVOKED'
  | 'UNKNOWN';

export function isAbortError(error: unknown): boolean {
  if (error instanceof DOMException && error.name === 'AbortError') return true;
  if (error instanceof Error && error.name === 'AbortError') return true;
  return false;
}

export function classifyPlexError(error: unknown, isOnline: boolean): PlexErrorKind {
  if (!isOnline) return 'OFFLINE';
  if (error instanceof PlexHttpError) {
    if (error.status === 401 && error.target === 'server') return 'SERVER_ACCESS_REVOKED';
    if (error.status === 401) return 'AUTH_EXPIRED';
    if (error.status === 403 && error.target === 'server') return 'SERVER_ACCESS_REVOKED';
    if (error.target === 'server' && error.status >= 502 && error.status <= 504) {
      return 'SERVER_UNREACHABLE';
    }
    return 'UNKNOWN';
  }
  if (error instanceof TypeError || isAbortError(error)) {
    return 'SERVER_UNREACHABLE';
  }
  return 'UNKNOWN';
}

export function userMessageForError(kind: PlexErrorKind, serverName?: string | null): string {
  switch (kind) {
    case 'OFFLINE':
      return 'No internet connection. Check your network and try again.';
    case 'SERVER_UNREACHABLE':
      return serverName && serverName.trim().length > 0
        ? `Could not reach ${serverName}. Make sure the server is online.`
        : 'Could not reach your Plex server.';
    case 'AUTH_EXPIRED':
      return 'Your Plex sign-in expired. Please sign in again.';
    case 'SERVER_ACCESS_REVOKED':
      return serverName && serverName.trim().length > 0
        ? `Access to ${serverName} is no longer available.`
        : 'Access to this server is no longer available.';
    case 'UNKNOWN':
      return serverName && serverName.trim().length > 0
        ? `Could not load your library from ${serverName}.`
        : 'Something went wrong. Please try again.';
  }
}

const RETRYABLE_GET_STATUSES = new Set([429, 502, 503, 504]);
const MAX_RETRY_AFTER_MS = 3000;

export function isConnectivityError(error: unknown): boolean {
  if (error instanceof PlexHttpError) {
    return error.status === 502 || error.status === 503 || error.status === 504;
  }
  if (isAbortError(error)) return true;
  if (error instanceof TypeError) return true;
  return error instanceof Error && /network|fetch|timeout|timed out|abort/i.test(error.message);
}

export function parseRetryAfterSeconds(response: Response): number | undefined {
  const raw = response.headers?.get('Retry-After')?.trim();
  if (!raw) return undefined;
  const parsed = Number(raw);
  return Number.isFinite(parsed) && parsed >= 0 ? parsed : undefined;
}

export interface FetchWithTimeoutOptions {
  timeoutMs?: number;
  signal?: AbortSignal;
}

export function fetchWithTimeout(
  fetchFn: typeof fetch,
  url: string,
  init: RequestInit,
  options?: FetchWithTimeoutOptions,
): Promise<Response> {
  return readWithTimeout(fetchFn, url, init, async (response) => response, options);
}

export async function readWithTimeout<T>(
  fetchFn: typeof fetch,
  url: string,
  init: RequestInit,
  read: (response: Response) => Promise<T>,
  options?: FetchWithTimeoutOptions,
): Promise<T> {
  const timeoutMs = options?.timeoutMs ?? 12_000;
  const externalSignal = options?.signal ?? init.signal ?? undefined;
  if (externalSignal?.aborted) {
    throw new DOMException('Request aborted', 'AbortError');
  }

  const controller = new AbortController();
  let timedOut = false;
  const timer =
    timeoutMs > 0
      ? setTimeout(() => {
          timedOut = true;
          controller.abort();
        }, timeoutMs)
      : null;

  const onExternalAbort = () => controller.abort();
  externalSignal?.addEventListener('abort', onExternalAbort, { once: true });

  try {
    return await read(await fetchFn(url, { ...init, signal: controller.signal }));
  } catch (err) {
    if (timedOut && !externalSignal?.aborted) {
      const timeoutError = new Error(`Request timed out after ${timeoutMs} ms`);
      timeoutError.name = 'TimeoutError';
      throw timeoutError;
    }
    throw err;
  } finally {
    if (timer !== null) clearTimeout(timer);
    externalSignal?.removeEventListener('abort', onExternalAbort);
  }
}

export async function retryIdempotentGet<T>(
  task: () => Promise<T>,
  options?: { maxAttempts?: number; signal?: AbortSignal },
): Promise<T> {
  const maxAttempts = options?.maxAttempts ?? 2;
  let attempt = 0;
  while (true) {
    if (options?.signal?.aborted) {
      throw new DOMException('Request aborted', 'AbortError');
    }
    try {
      return await task();
    } catch (error) {
      attempt += 1;
      const retryable =
        error instanceof PlexHttpError && RETRYABLE_GET_STATUSES.has(error.status);
      if (attempt >= maxAttempts || !retryable || options?.signal?.aborted) {
        throw error;
      }
      const retryAfterMs =
        error instanceof PlexHttpError && error.retryAfterSeconds !== undefined
          ? Math.min(MAX_RETRY_AFTER_MS, Math.max(0, error.retryAfterSeconds * 1000))
          : 250 + Math.floor(Math.random() * 150);
      await delayWithAbort(retryAfterMs, options?.signal);
    }
  }
}

function delayWithAbort(ms: number, signal?: AbortSignal): Promise<void> {
  if (ms <= 0) return Promise.resolve();
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      reject(new DOMException('Request aborted', 'AbortError'));
      return;
    }
    const timer = setTimeout(() => {
      signal?.removeEventListener('abort', onAbort);
      resolve();
    }, ms);
    const onAbort = () => {
      clearTimeout(timer);
      reject(new DOMException('Request aborted', 'AbortError'));
    };
    signal?.addEventListener('abort', onAbort, { once: true });
  });
}
