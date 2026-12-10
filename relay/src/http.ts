/** What a POST route gets once the caller is a signed-in user who can see this server. */
export interface AuthedContext {
  /** sha256 of the Plex token: a stable per-user key that is safe to keep. */
  tokenHash: string;
  ip: string;
  now: () => number;
}

export function json(status: number, body: unknown, headers: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store', ...headers },
  });
}
