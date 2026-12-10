import { useEffect, useRef, useState, useSyncExternalStore, type RefObject } from 'react';
import { downloadTitleKey, downloadViewer, emptyDownloadViewer, type DownloadItem, type DownloadViewer } from '../../data/downloads';
import { DOWNLOADS_ENABLED, DownloadArtwork, downloadsClient, type DownloadsResult } from '../../data/downloadsClient';
import type { CatalogRepository } from '../../data/catalogRepository';
import type { MediaItem, SelectedServer } from '../../data/plexModels';
import { useAppServices, useSession } from '../../services/appServices';

export const HOME_DOWNLOADS_REFRESH_MS = 15_000;
export const SCREEN_DOWNLOADS_REFRESH_MS = 5_000;

const visible = () => document.visibilityState === 'visible';

/** Polls the relay while mounted and the tab is visible; stops while hidden. */
export function useDownloads(intervalMs: number): DownloadsResult | null {
  const { authToken } = useSession();
  const state = useSyncExternalStore(downloadsClient.subscribe, downloadsClient.getState);
  useEffect(() => {
    if (!authToken || !DOWNLOADS_ENABLED) return;
    let timer: ReturnType<typeof setTimeout> | null = null;
    let busy = false;
    let stopped = false;
    const schedule = () => {
      if (!stopped && !busy && timer == null && visible()) timer = setTimeout(run, intervalMs);
    };
    const run = async () => {
      timer = null;
      if (stopped || busy || !visible()) return;
      busy = true;
      try {
        await downloadsClient.refresh(authToken);
      } finally {
        busy = false;
      }
      schedule();
    };
    const onVisibility = () => {
      if (visible()) {
        if (timer == null && !busy) void run();
      } else if (timer != null) {
        clearTimeout(timer);
        timer = null;
      }
    };
    void run();
    document.addEventListener('visibilitychange', onVisibility);
    return () => {
      stopped = true;
      if (timer != null) clearTimeout(timer);
      document.removeEventListener('visibilitychange', onVisibility);
    };
  }, [authToken, intervalMs]);
  return state;
}

/** The viewer's Plex names and watchlist, for sorting their titles first. */
export function useDownloadViewer(): DownloadViewer {
  const { authApi, catalog, sessionStore } = useAppServices();
  const { authToken } = useSession();
  const [viewer, setViewer] = useState<DownloadViewer>(emptyDownloadViewer);
  useEffect(() => {
    if (!authToken || !DOWNLOADS_ENABLED) return;
    let cancelled = false;
    void downloadsClient.viewer(authToken, async () => {
      const [identity, watchlist] = await Promise.all([
        authApi.fetchIdentity(sessionStore.getOrCreateClientId(), authToken).catch(() => null),
        catalog.watchlist().catch(() => [] as MediaItem[]),
      ]);
      return downloadViewer(identity, watchlist);
    }).then((next) => { if (!cancelled) setViewer(next); });
    return () => { cancelled = true; };
  }, [authApi, authToken, catalog, sessionStore]);
  return viewer;
}

const artworkByCatalog = new WeakMap<CatalogRepository, DownloadArtwork>();

function useDownloadArtwork(): DownloadArtwork {
  const { catalog } = useAppServices();
  let artwork = artworkByCatalog.get(catalog);
  if (!artwork) {
    artwork = new DownloadArtwork((query) => catalog.search(query));
    artworkByCatalog.set(catalog, artwork);
  }
  return artwork;
}

/** True once the element has come within a screen of the viewport (then stays true). */
function useNearViewport(ref: RefObject<HTMLElement | null>): boolean {
  const [near, setNear] = useState(false);
  useEffect(() => {
    const element = ref.current;
    if (near || !element) return;
    if (typeof IntersectionObserver === 'undefined') { setNear(true); return; }
    const observer = new IntersectionObserver(([entry]) => {
      if (entry?.isIntersecting) setNear(true);
    }, { rootMargin: '100% 50%' });
    observer.observe(element);
    return () => observer.disconnect();
  }, [near, ref]);
  return near;
}

/** The Plex title for this download, looked up once the card is near the viewport. */
export function useDownloadMatch(
  server: SelectedServer,
  item: DownloadItem,
  watchlist: readonly MediaItem[],
  ref: RefObject<HTMLElement | null>,
): MediaItem | null {
  const artwork = useDownloadArtwork();
  const [match, setMatch] = useState<MediaItem | null>(() => artwork.peek(server.id, item));
  const near = useNearViewport(ref);
  const latest = useRef({ item, watchlist });
  latest.current = { item, watchlist };
  const lookupKey = `${server.id}|${downloadTitleKey(item)}|${item.state === 'ready'}`;
  useEffect(() => {
    if (!near) return;
    let cancelled = false;
    void artwork.resolve(server.id, latest.current.item, latest.current.watchlist).then((found) => {
      if (!cancelled && found) setMatch(found);
    });
    return () => { cancelled = true; };
  }, [artwork, lookupKey, near, server.id]);
  return match;
}
