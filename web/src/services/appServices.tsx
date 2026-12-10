import { createContext, useContext, useEffect, useState, type ReactNode } from 'react';
import { SoundEngine } from '../audio/soundEngine';
import { AuthRecoveryCoordinator } from '../data/authRecoveryCoordinator';
import { CatalogRepository } from '../data/catalogRepository';
import { HomeSnapshotStore } from '../data/homeSnapshotStore';
import { StorageLibraryIndexCache, type LibraryIndexCache } from '../data/libraryIndexCache';
import { NetworkMonitor } from '../data/networkMonitor';
import { PlexAuthApi } from '../data/plexAuthApi';
import { PlexDiscoverApi } from '../data/plexDiscoverApi';
import { PlexServerApi } from '../data/plexServerApi';
import type { SelectedServer } from '../data/plexModels';
import { clearEntrySeeds } from '../nav/entrySeeds';
import { clearRouteFocus } from '../nav/spatialNav';
import { TrailerService } from '../data/plexTrailers';
import { ServerConnectionManager } from '../data/serverConnectionManager';
import { ServerDiscovery } from '../data/serverDiscovery';
import { SessionStore, type SessionState } from '../data/sessionStore';
import { TmdbApi } from '../data/tmdbApi';

export interface AppServices {
  readonly sessionStore: SessionStore;
  readonly authApi: PlexAuthApi;
  readonly serverDiscovery: ServerDiscovery;
  readonly serverApi: PlexServerApi;
  readonly discoverApi: PlexDiscoverApi;
  readonly trailerService: TrailerService;
  readonly catalog: CatalogRepository;
  readonly tmdbApi: TmdbApi;
  readonly soundEngine: SoundEngine;
  readonly networkMonitor: NetworkMonitor;
  readonly libraryIndexCache: LibraryIndexCache;
  readonly homeSnapshotStore: HomeSnapshotStore;
  readonly authRecovery: AuthRecoveryCoordinator;
  readonly connectionManager: ServerConnectionManager;
  readonly switchServer: () => string;
  readonly selectServer: (server: SelectedServer) => void;
}

function createAppServices(): AppServices {
  const sessionStore = new SessionStore();
  const networkMonitor = new NetworkMonitor();
  const libraryIndexCache = new StorageLibraryIndexCache();
  const homeSnapshotStore = new HomeSnapshotStore();
  const authApi = new PlexAuthApi();
  const serverDiscovery = new ServerDiscovery();
  const trailerService = new TrailerService();
  const soundEngine = new SoundEngine(sessionStore);

  let catalogRef: CatalogRepository | null = null;
  const authRecovery = new AuthRecoveryCoordinator({
    authApi,
    sessionActions: sessionStore,
    onInvalidateCaches: () => {
      catalogRef?.invalidateCache(true);
      homeSnapshotStore.clear();
      trailerService.clearCache();
    },
  });

  const connectionManager = new ServerConnectionManager({
    authApi,
    discovery: serverDiscovery,
    sessionActions: sessionStore,
    authRecovery,
  });

  const serverApi = new PlexServerApi({
    connectionManager,
    authRecovery,
  });

  const discoverApi = new PlexDiscoverApi({
    authRecovery,
  });

  const catalog = new CatalogRepository({
    serverApi,
    discoverApi,
    indexCache: libraryIndexCache,
    sessionProvider: async () => {
      const state = sessionStore.getState();
      if (!state.authToken) throw new Error('Not signed in to Plex');
      if (!state.selectedServer) throw new Error('No Plex server selected');
      return {
        authToken: state.authToken,
        server: state.selectedServer,
        clientId: sessionStore.getOrCreateClientId(),
      };
    },
  });
  catalogRef = catalog;

  let previousSession = sessionStore.getState();
  sessionStore.subscribe((session) => {
    const changed = session.authToken !== previousSession.authToken ||
      session.selectedServer?.id !== previousSession.selectedServer?.id;
    previousSession = session;
    if (changed) {
      clearRouteFocus('/');
      catalog.invalidateCache(!session.authToken);
      clearEntrySeeds();
    }
  });

  const selectServer = (server: SelectedServer) => {
    sessionStore.saveSelectedServer(server);
  };

  return {
    sessionStore,
    authApi,
    serverDiscovery,
    serverApi,
    discoverApi,
    trailerService,
    catalog,
    tmdbApi: new TmdbApi(),
    soundEngine,
    networkMonitor,
    libraryIndexCache,
    homeSnapshotStore,
    authRecovery,
    connectionManager,
    switchServer: () => '/servers?mode=switch',
    selectServer,
  };
}

const AppServicesContext = createContext<AppServices | null>(null);

let singletonServices: AppServices | null = null;
function getSingletonServices(): AppServices {
  if (!singletonServices) {
    singletonServices = createAppServices();
  }
  return singletonServices;
}

export function AppServicesProvider({ children }: { children: ReactNode }) {
  const [services] = useState<AppServices>(() => getSingletonServices());

  useEffect(() => {
    const unlock = () => services.soundEngine.unlock();
    window.addEventListener('pointerdown', unlock, { passive: true, once: true });
    window.addEventListener('keydown', unlock, { passive: true, once: true });
    return () => {
      window.removeEventListener('pointerdown', unlock);
      window.removeEventListener('keydown', unlock);
    };
  }, [services]);

  return <AppServicesContext.Provider value={services}>{children}</AppServicesContext.Provider>;
}

export function useAppServices(): AppServices {
  const ctx = useContext(AppServicesContext);
  if (!ctx) throw new Error('useAppServices must be used inside AppServicesProvider');
  return ctx;
}

export function useSession(): SessionState {
  const { sessionStore } = useAppServices();
  const [session, setSession] = useState<SessionState>(() => sessionStore.getState());
  useEffect(() => sessionStore.subscribe(setSession), [sessionStore]);
  return session;
}

export function useOnlineStatus(): boolean {
  const { networkMonitor } = useAppServices();
  const [online, setOnline] = useState<boolean>(() => networkMonitor.isOnline());
  useEffect(() => networkMonitor.subscribe(setOnline), [networkMonitor]);
  return online;
}

export function useAuthNotice(): [string | null, () => void] {
  const { authRecovery } = useAppServices();
  const [notice, setNotice] = useState<string | null>(() => authRecovery.getAuthNotice());
  useEffect(() => authRecovery.subscribeNotice(setNotice), [authRecovery]);
  return [notice, () => authRecovery.clearAuthNotice()];
}

export function useSoundsEnabled(): [boolean, () => void] {
  const { soundEngine } = useAppServices();
  const [enabled, setEnabled] = useState<boolean>(() => soundEngine.isEnabled());
  useEffect(() => soundEngine.subscribe(setEnabled), [soundEngine]);
  return [enabled, () => soundEngine.toggleEnabled()];
}

export function useTrailerPreviewsEnabled(): [boolean, () => void] {
  const { sessionStore } = useAppServices();
  const [enabled, setEnabled] = useState<boolean>(() => sessionStore.getTrailerPreviewsEnabled());
  useEffect(() => sessionStore.subscribeTrailerPreviews(setEnabled), [sessionStore]);
  return [enabled, () => sessionStore.toggleTrailerPreviewsEnabled()];
}
