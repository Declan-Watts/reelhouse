import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { itemOpenRoute, type MediaItem, type SelectedServer } from '../data/plexModels';
import type { PlexIdentity, ReduceMotion } from '../data/reelhouseContracts';
import { tabFromPathname } from '../nav/backNavigation';
import { clearEntrySeeds, putSeed, toSeed } from '../nav/entrySeeds';
import { focusElement, focusTab } from '../nav/spatialNav';
import { useAppServices, useSoundsEnabled, useTrailerPreviewsEnabled } from '../services/appServices';
import { BrowseScreen } from './browse/BrowseScreen';
import { MAIN_TABS, TopTabs, type MainTab } from './components/TopTabs';
import { DownloadsScreen } from './downloads/DownloadsScreen';
import { HomeScreen } from './home/HomeScreen';
import { SearchScreen } from './search/SearchScreen';
import { AccountMenu } from './settings/AccountMenu';
import { ShellContext } from './shellContext';
import { WatchlistScreen } from './watchlist/WatchlistScreen';

export { tabFromPathname };

interface MainShellProps {
  server: SelectedServer;
  authToken: string;
  switchingServer?: boolean;
  reduceMotion: ReduceMotion;
}

export function MainShell({
  server,
  authToken,
  switchingServer = false,
  reduceMotion,
}: MainShellProps) {
  const [showAccountMenu, setShowAccountMenu] = useState(false);
  const [headerScrolled, setHeaderScrolled] = useState(false);
  const [account, setAccount] = useState<{ token: string; identity: PlexIdentity }>();
  const identity = account?.token === authToken ? account.identity : undefined;
  const { authApi, catalog, sessionStore, trailerService, homeSnapshotStore, switchServer } = useAppServices();
  const [soundsEnabled, toggleSounds] = useSoundsEnabled();
  const [trailerPreviewsEnabled, toggleTrailerPreviews] = useTrailerPreviewsEnabled();
  const location = useLocation();
  const navigate = useNavigate();

  const selectedTab = tabFromPathname(location.pathname);
  const prevAccountMenuRef = useRef(showAccountMenu);
  const switchReturnFocus = useRef<{ key: string; target: HTMLElement | null } | null>(null);

  useEffect(() => {
    const controller = new AbortController();
    void authApi.fetchIdentity(sessionStore.getOrCreateClientId(), authToken, controller.signal)
      .then((identity) => {
        if (!controller.signal.aborted) setAccount({ token: authToken, identity });
      })
      .catch(() => {}); // Keep the server label when account data is unavailable.
    return () => controller.abort();
  }, [authApi, authToken, sessionStore]);

  useLayoutEffect(() => {
    setHeaderScrolled(false);
  }, [selectedTab, location.pathname, location.search]);

  useLayoutEffect(() => {
    if (switchingServer || !switchReturnFocus.current) return;
    const { key, target } = switchReturnFocus.current;
    switchReturnFocus.current = null;
    if (key === location.key && target?.isConnected) focusElement(target, { scroll: false });
  }, [location.key, switchingServer]);

  const handleSelectTab = (tab: MainTab) => {
    const entry = MAIN_TABS.find((t) => t.id === tab);
    if (entry) {
      navigate(entry.path);
    }
  };

  useLayoutEffect(() => {
    if (showAccountMenu) {
      focusElement(document.querySelector<HTMLElement>('[data-focus-id="account-switch-server"]'), {
        scroll: false,
      });
    } else if (prevAccountMenuRef.current) {
      focusElement(document.querySelector<HTMLElement>('[data-focus-id="account-pill"]'), { scroll: false });
    }
    prevAccountMenuRef.current = showAccountMenu;
  }, [showAccountMenu]);

  useLayoutEffect(() => {
    const requestedTab = (location.state as { focusTab?: string } | null)?.focusTab;
    if (requestedTab && requestedTab === selectedTab) {
      focusTab(requestedTab);
    }
  }, [location.key, location.state, selectedTab]);

  const closeMenu = () => {
    setShowAccountMenu(false);
  };

  const handleOpen = (item: MediaItem) => {
    putSeed(toSeed(item, item.clearLogoPath));
    navigate(itemOpenRoute(item));
  };

  const handleSwitchServer = () => {
    const target = showAccountMenu
      ? document.querySelector<HTMLElement>('[data-focus-id="account-pill"]')
      : document.querySelector<HTMLElement>('[data-focus-id="home-switch-server"]');
    switchReturnFocus.current = { key: location.key, target };
    setShowAccountMenu(false);
    navigate(switchServer(), { state: { background: location } });
  };

  const handleOpenDownloads = () => {
    navigate('/downloads');
  };

  const handleOpenSettings = () => {
    setShowAccountMenu(false);
    navigate('/settings', { state: { accountReturnKey: location.key } });
  };

  const handleSignOut = () => {
    setShowAccountMenu(false);
    catalog.invalidateCache(true);
    homeSnapshotStore.clear();
    clearEntrySeeds();
    trailerService.clearCache();
    sessionStore.signOut();
    navigate('/signin', { replace: true });
  };

  return (
    <ShellContext.Provider value={{ headerScrolled, setHeaderScrolled, reduceMotion }}>
      <div
        className={`plex-shell${selectedTab === 'home' ? ' plex-shell-home' : ''}`}
        data-scrolled={headerScrolled}
      >
        <TopTabs
          selected={selectedTab}
          serverName={server.name}
          scrolled={headerScrolled}
          accountName={identity?.title?.trim() || identity?.username}
          avatarUrl={identity?.thumb}
          onSelect={handleSelectTab}
          onAccount={() => setShowAccountMenu(true)}
        />

        {selectedTab === 'home' && (
          <HomeScreen
            server={server}
            authToken={authToken}
            modalOpen={showAccountMenu || switchingServer}
            onOpen={handleOpen}
            onSwitchServer={handleSwitchServer}
            onOpenDownloads={handleOpenDownloads}
          />
        )}
        {selectedTab === 'browse' && <BrowseScreen server={server} onOpen={handleOpen} />}
        {selectedTab === 'search' && <SearchScreen server={server} onOpen={handleOpen} />}
        {selectedTab === 'watchlist' && <WatchlistScreen server={server} onOpen={handleOpen} />}
        {selectedTab === 'downloads' && <DownloadsScreen server={server} onOpen={handleOpen} />}

        {showAccountMenu && (
          <AccountMenu
            serverName={server.name}
            soundsEnabled={soundsEnabled}
            onToggleSounds={toggleSounds}
            trailerPreviewsEnabled={trailerPreviewsEnabled}
            onToggleTrailerPreviews={toggleTrailerPreviews}
            onSwitchServer={handleSwitchServer}
            onOpenSettings={handleOpenSettings}
            onSignOut={handleSignOut}
            onDismiss={closeMenu}
          />
        )}
      </div>
    </ShellContext.Provider>
  );
}
