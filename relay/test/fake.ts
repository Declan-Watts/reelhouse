import radarrHistory from './fixtures/radarr-history.json';
import radarrQueue from './fixtures/radarr-queue.json';
import seerrApproved from './fixtures/seerr-approved.json';
import seerrPending from './fixtures/seerr-pending.json';
import seerrTitles from './fixtures/seerr-titles.json';
import sonarrHistory from './fixtures/sonarr-history.json';
import sonarrQueue from './fixtures/sonarr-queue.json';
import type { UpstreamConfig } from '../src/upstream.ts';

export const NOW = Date.parse('2026-12-08T12:00:00Z');
export const MACHINE_ID = 'machine-abc';
export const GOOD_TOKEN = 'fake-token-good';
export const OTHER_SERVER_TOKEN = 'fake-token-other';

export const upstream: UpstreamConfig = {
  radarr: { url: 'http://radarr.test', key: 'fake-radarr-key' },
  sonarr: { url: 'http://sonarr.test/', key: 'fake-sonarr-key' },
  overseerr: { url: 'http://seerr.test', key: 'fake-seerr-key' },
};

export interface Call {
  url: string;
  headers: Headers;
}

/** Routes requests to fixtures. `down` names hosts that fail; `plexDown` makes plex.tv fail. */
export function fakeFetch(options: { down?: string[]; plexDown?: boolean } = {}) {
  const calls: Call[] = [];
  const ok = (body: unknown) => new Response(JSON.stringify(body), { status: 200 });
  const fn = async (input: string, init?: RequestInit): Promise<Response> => {
    const url = new URL(input);
    const headers = new Headers(init?.headers);
    calls.push({ url: input, headers });
    if (options.down?.includes(url.host)) throw new Error('connect ECONNREFUSED');

    if (url.host === 'plex.tv') {
      if (options.plexDown) return new Response('down', { status: 502 });
      const token = headers.get('x-plex-token');
      if (token !== GOOD_TOKEN && token !== OTHER_SERVER_TOKEN) return new Response('', { status: 401 });
      if (url.pathname === '/api/v2/user') return ok({ id: 1, username: 'owner_user' });
      const id = token === GOOD_TOKEN ? MACHINE_ID : 'someone-elses-server';
      return ok([{ name: 'Phone', clientIdentifier: 'phone-1', provides: 'client' }, { name: 'Plex', clientIdentifier: id, provides: 'server' }]);
    }

    const key = headers.get('x-api-key');
    if (!key?.startsWith('fake-')) return new Response('', { status: 401 });
    const route = `${url.host}${url.pathname}`;
    if (route === 'radarr.test/api/v3/queue') return ok(radarrQueue);
    if (route === 'radarr.test/api/v3/history/since') return ok(radarrHistory);
    if (route === 'sonarr.test/api/v3/queue') return ok(sonarrQueue);
    if (route === 'sonarr.test/api/v3/history/since') return ok(sonarrHistory);
    if (route === 'seerr.test/api/v1/request') {
      const filter = url.searchParams.get('filter');
      if (filter === 'failed') return ok({ ...seerrApproved, results: [] });
      return ok(filter === 'pending' ? seerrPending : seerrApproved);
    }
    const title = /^seerr\.test\/api\/v1\/(movie|tv)\/(\d+)$/.exec(route);
    const found = title && (seerrTitles as Record<string, unknown>)[`${title[1]}:${title[2]}`];
    if (found) return ok(found);
    return new Response('not found', { status: 404 });
  };
  return { fn, calls };
}
