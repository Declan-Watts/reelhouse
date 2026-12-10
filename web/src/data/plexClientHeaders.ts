export const PLEX_PRODUCT = 'Reelhouse';
export const PLEX_PLATFORM = 'Web';
export const PLEX_DEFAULT_DEVICE_NAME = 'Reelhouse Web';

export function buildPlexHeaders(
  clientId: string,
  deviceName: string,
  token?: string | null,
  extra?: Record<string, string>,
): Record<string, string> {
  const headers: Record<string, string> = {
    Accept: 'application/json',
    'X-Plex-Product': PLEX_PRODUCT,
    'X-Plex-Client-Identifier': clientId,
    'X-Plex-Device-Name': deviceName,
    'X-Plex-Platform': PLEX_PLATFORM,
    'X-Plex-Language': globalThis.navigator?.language?.split('-')[0] || 'en',
    ...extra,
  };
  if (token && token.trim().length > 0) {
    headers['X-Plex-Token'] = token;
  }
  return headers;
}
