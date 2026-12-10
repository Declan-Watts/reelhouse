// Plex lets this server run only a limited number of video transcodes, and a session left behind
// by a closed tab keeps its slot for minutes, making the next start.m3u8 fail with a 400. Remember
// the sessions this browser starts so the player can stop any leftovers before playing again.

const STORAGE_KEY = 'plexui.transcodeSessions';
const MAX_REMEMBERED = 10;

export interface TrackedTranscodeSession {
  serverUrl: string;
  sessionId: string;
}

function storage(): Storage | null {
  try {
    return typeof window !== 'undefined' ? window.localStorage : null;
  } catch {
    return null;
  }
}

function read(): TrackedTranscodeSession[] {
  try {
    const raw = storage()?.getItem(STORAGE_KEY);
    if (!raw) return [];
    const parsed: unknown = JSON.parse(raw);
    return Array.isArray(parsed)
      ? parsed.filter(
          (s): s is TrackedTranscodeSession =>
            typeof s === 'object' &&
            s !== null &&
            typeof (s as TrackedTranscodeSession).serverUrl === 'string' &&
            typeof (s as TrackedTranscodeSession).sessionId === 'string',
        )
      : [];
  } catch {
    return [];
  }
}

function write(sessions: TrackedTranscodeSession[]): void {
  try {
    storage()?.setItem(STORAGE_KEY, JSON.stringify(sessions.slice(-MAX_REMEMBERED)));
  } catch {
    // Playback can continue in browsers with unavailable or full storage.
  }
}

export function rememberTranscodeSession(serverUrl: string, sessionId: string): void {
  write([...read().filter((s) => s.sessionId !== sessionId), { serverUrl, sessionId }]);
}

export function forgetTranscodeSession(sessionId: string): void {
  write(read().filter((s) => s.sessionId !== sessionId));
}

export function rememberedTranscodeSessions(serverUrl: string): string[] {
  return read()
    .filter((s) => s.serverUrl === serverUrl)
    .map((s) => s.sessionId);
}


// Shared across player mounts so a rapid Back and Play still waits for the previous stop.
export class PlaybackQueue {
  private tail: Promise<void> = Promise.resolve();

  awaitPrevious(): Promise<void> {
    return this.tail;
  }

  run(operation: () => Promise<void>): Promise<void> {
    const result = this.tail.then(operation);
    this.tail = result.catch(() => {});
    return result;
  }
}
