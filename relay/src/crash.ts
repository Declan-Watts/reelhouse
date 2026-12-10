import { appendFile, rename, stat } from 'node:fs/promises';
import { join } from 'node:path';
import { json, type AuthedContext } from './http.ts';

/** A TV crash report after validation: only these fields, capped and scrubbed. */
export interface CrashReport {
  appVersion: string;
  versionCode: number;
  device: { manufacturer: string; model: string };
  android: number;
  at: string;
  thread: string;
  exception: { class: string; message: string };
  stack: string;
  screen: string | null;
  fatal: boolean;
}

/** One line in crashes.jsonl. `user` is the first 12 chars of the token hash, never the token. */
export interface CrashRecord extends CrashReport {
  receivedAt: string;
  user: string;
}

/** Stores one accepted crash report. A throw makes the route answer 503. */
export interface CrashSink {
  write(record: CrashRecord): Promise<void>;
}

const MAX_BODY_BYTES = 64 * 1024;
const REPORTS_PER_USER_PER_HOUR = 10;
const HOUR_MS = 60 * 60 * 1000;
const MAX_FILE_BYTES = 2 * 1024 * 1024;

// Same patterns as the TV (data/crash/CrashScrub.kt): `X-Plex-Token=...`, `token=...`, `authToken: "..."`,
// and any long hex or base64 run shortly after the word "token".
const TOKEN_VALUE = /(token["']?\s*[=:]\s*["']?)[^\s&"',;)}\]]+/gi;
const TOKEN_RUN = /(token\W{1,20})[A-Za-z0-9+/_-]{16,}={0,2}/gi;

/** Removes anything that looks like a token. */
export function scrub(text: string): string {
  return text.replace(TOKEN_VALUE, '$1[redacted]').replace(TOKEN_RUN, '$1[redacted]');
}

function str(value: unknown, max: number, required = true): string | undefined {
  if (typeof value === 'string') return scrub(value.slice(0, max * 2)).slice(0, max);
  if (!required && (value === undefined || value === null)) return '';
  return undefined;
}

function int(value: unknown, max: number): number | undefined {
  return Number.isInteger(value) && (value as number) >= 0 && (value as number) <= max ? (value as number) : undefined;
}

function record(value: unknown): Record<string, unknown> | undefined {
  return value && typeof value === 'object' && !Array.isArray(value) ? (value as Record<string, unknown>) : undefined;
}

/** Builds a report from an untrusted body: unknown fields dropped, strings capped. Undefined when the shape is wrong. */
export function parseCrashReport(body: unknown): CrashReport | undefined {
  const b = record(body);
  const device = record(b?.device);
  const exception = record(b?.exception);
  if (!b || !device || !exception) return undefined;
  const at = str(b.at, 40);
  const atMs = at === undefined ? NaN : Date.parse(at);
  const report = {
    appVersion: str(b.appVersion, 32),
    versionCode: int(b.versionCode, 2_100_000_000),
    device: { manufacturer: str(device.manufacturer, 64, false), model: str(device.model, 64, false) },
    android: int(b.android, 1000),
    at: Number.isNaN(atMs) ? undefined : new Date(atMs).toISOString(),
    thread: str(b.thread, 128, false),
    exception: { class: str(exception.class, 256), message: str(exception.message, 2000, false) },
    stack: str(b.stack, 16 * 1024),
    screen: b.screen === undefined || b.screen === null ? null : str(b.screen, 128),
    fatal: typeof b.fatal === 'boolean' ? b.fatal : undefined,
  };
  const missing = [
    report.appVersion, report.versionCode, report.device.manufacturer, report.device.model, report.android,
    report.at, report.thread, report.exception.class, report.exception.message, report.stack, report.screen,
    report.fatal,
  ].some((v) => v === undefined);
  return missing ? undefined : (report as CrashReport);
}

/** Reads at most `max` bytes of the body; undefined when it is longer. */
async function readCapped(request: Request, max: number): Promise<string | undefined> {
  const declared = Number(request.headers.get('content-length') ?? '0');
  if (declared > max) return undefined;
  if (!request.body) return '';
  const reader = request.body.getReader();
  const chunks: Uint8Array[] = [];
  let size = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    size += value.byteLength;
    if (size > max) {
      await reader.cancel();
      return undefined;
    }
    chunks.push(value);
  }
  return Buffer.concat(chunks).toString('utf8');
}

/**
 * Appends one JSON line per report to `<dir>/crashes.jsonl`. Past 2 MB the file becomes
 * crashes.1.jsonl (one old file kept). Writes run one at a time.
 */
export function createFileCrashSink(dir: string, maxBytes = MAX_FILE_BYTES): CrashSink {
  const file = join(dir, 'crashes.jsonl');
  const old = join(dir, 'crashes.1.jsonl');
  let queue: Promise<void> = Promise.resolve();
  return {
    write(line) {
      const run = queue.then(async () => {
        const size = await stat(file).then((s) => s.size, () => 0);
        if (size >= maxBytes) await rename(file, old);
        await appendFile(file, JSON.stringify(line) + '\n');
      });
      queue = run.catch(() => {});
      return run;
    },
  };
}

/** POST /v1/crash: one TV crash report from a signed-in user. */
export function createCrashHandler(options: { sink?: CrashSink; now: () => number }) {
  const windows = new Map<string, { count: number; resetAt: number }>();

  function overLimit(key: string): number {
    const t = options.now();
    let w = windows.get(key);
    if (!w || w.resetAt <= t) {
      if (windows.size > 5000) windows.clear();
      w = { count: 0, resetAt: t + HOUR_MS };
      windows.set(key, w);
    }
    w.count += 1;
    return w.count > REPORTS_PER_USER_PER_HOUR ? Math.ceil((w.resetAt - t) / 1000) : 0;
  }

  return async (request: Request, ctx: AuthedContext): Promise<Response> => {
    if (!options.sink) return json(503, { error: 'crash reports are not stored here' });
    const wait = overLimit(ctx.tokenHash);
    if (wait) return json(429, { error: 'too many crash reports' }, { 'Retry-After': String(wait) });

    const text = await readCapped(request, MAX_BODY_BYTES);
    if (text === undefined) return json(413, { error: 'report too large' });
    let body: unknown;
    try {
      body = JSON.parse(text);
    } catch {
      return json(400, { error: 'bad report' });
    }
    const report = parseCrashReport(body);
    if (!report) return json(400, { error: 'bad report' });

    try {
      await options.sink.write({
        receivedAt: new Date(options.now()).toISOString(),
        user: ctx.tokenHash.slice(0, 12),
        ...report,
      });
    } catch (e) {
      // The error code only (EACCES, ENOENT, ...): never the report.
      console.error(`crash sink failed: ${(e as { code?: string }).code ?? 'error'}`);
      return json(503, { error: 'crash reports cannot be stored right now' });
    }
    return json(202, { ok: true });
  };
}
