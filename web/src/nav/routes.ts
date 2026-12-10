import type { Location } from 'react-router-dom';

export interface TitleEntry {
  key: string;
  seasonKey?: string;
  episodeKey?: string;
  openDetails?: boolean;
}

export function detailPath({ key, seasonKey, episodeKey, openDetails }: TitleEntry): string {
  const params = new URLSearchParams();
  if (seasonKey) params.set('season', seasonKey);
  if (episodeKey) params.set('episode', episodeKey);
  if (openDetails) params.set('details', '1');
  const query = params.toString();
  return `/detail/${encodeURIComponent(key)}${query ? `?${query}` : ''}`;
}

export function titlePath(key: string): string {
  return `/title/${encodeURIComponent(key)}`;
}

export function playPath(key: string, { fromStart = false }: { fromStart?: boolean } = {}): string {
  return `/play/${encodeURIComponent(key)}${fromStart ? '?fromStart=true' : ''}`;
}

export function entryFromLocation({ pathname, search }: Pick<Location, 'pathname' | 'search'>): TitleEntry | null {
  const match = /^\/(detail|title)\/([^/]+)\/?$/.exec(pathname);
  if (!match?.[2]) return null;
  try {
    const key = decodeURIComponent(match[2]);
    if (match[1] === 'title') return { key };
    const params = new URLSearchParams(search);
    return {
      key,
      seasonKey: params.get('season') || undefined,
      episodeKey: params.get('episode') || undefined,
      openDetails: params.get('details') === '1',
    };
  } catch {
    return null;
  }
}
