/**
 * Relay proxy rules shared by server.ts and the app. Lives in src/server because the public
 * deploy copies only server.ts and src/server into the web container.
 */
export const DOWNLOADS_RETRY_PATH = '/v1/downloads/retry';
/** Largest request body the web proxy passes on to the relay: 100 ids of up to 200 chars. Matches the relay. */
export const RELAY_BODY_LIMIT = 24 * 1024;

/** The one method the web proxy allows for a relay path: POST only to try a download again. */
export function relayProxyMethod(relayPath: string): 'GET' | 'POST' {
  return relayPath === DOWNLOADS_RETRY_PATH ? 'POST' : 'GET';
}
