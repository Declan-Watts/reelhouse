import { lazy, Suspense, useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import {
  BrowserRouter,
  Navigate,
  Route,
  Routes,
  useLocation,
  useNavigate,
  useNavigationType,
  type Location,
} from 'react-router-dom';
import type { ReduceMotion } from './data/reelhouseContracts';
import { isMainTabPathname, resolveBackAction } from './nav/backNavigation';
import { peekSeed } from './nav/entrySeeds';
import { entryFromLocation } from './nav/routes';
import {
  focusSelectedTab,
  focusTab,
  installSpatialNav,
  isTopTabsFocused,
} from './nav/spatialNav';
import { AppServicesProvider, useAppServices, useSession } from './services/appServices';
import { DetailScreen } from './ui/detail/DetailScreen';
import { MainShell } from './ui/MainShell';
import { ReducedMotionProvider, useReducedMotion } from './ui/kit/reducedMotion';
import { ServerPickerScreen } from './ui/picker/ServerPickerScreen';
import { PlayerScreen } from './ui/player/PlayerScreen';
import { SettingsScreen } from './ui/settings/SettingsScreen';
import { SignInScreen } from './ui/signin/SignInScreen';
import { TitleScreen } from './ui/title/TitleScreen';

const KitGallery = lazy(() => import('./ui/kit/KitGallery'));

function AppRoutes({ reduceMotion }: { reduceMotion: ReduceMotion }) {
  const session = useSession();
  const { soundEngine } = useAppServices();
  const navigate = useNavigate();
  const location = useLocation();
  const navigationType = useNavigationType();
  const reducedMotion = useReducedMotion();
  const { authToken, selectedServer } = session;
  const switchingServer = location.pathname === '/servers' &&
    new URLSearchParams(location.search).get('mode') === 'switch';
  const background = authToken && selectedServer && switchingServer
    ? (location.state as { background?: Location } | null)?.background
    : undefined;
  const pageLocation = background ?? location;
  const pageRef = useRef<HTMLDivElement>(null);
  const previousPath = useRef(pageLocation.pathname);
  const previousLocation = useRef(location);

  useLayoutEffect(() => {
    const page = pageRef.current;
    const from = previousPath.current;
    const to = pageLocation.pathname;
    previousPath.current = to;
    if (!page) return;
    const wasAnimating = page.hasAttribute('data-page-enter');
    if (reducedMotion || from !== to) page.removeAttribute('data-page-enter');
    if (reducedMotion || from === to || from.startsWith('/play/') || to.startsWith('/play/') ||
        (isMainTabPathname(from) && isMainTabPathname(to))) return;

    // Restart consecutive entrances without remounting the route subtree.
    if (wasAnimating) void page.offsetWidth;
    page.dataset.pageEnter = navigationType === 'POP' ? 'back' : 'forward';
  }, [navigationType, pageLocation.pathname, reducedMotion]);

  useLayoutEffect(() => {
    const from = previousLocation.current;
    previousLocation.current = location;
    const accountReturnKey = (from.state as { accountReturnKey?: string } | null)?.accountReturnKey;
    if (navigationType === 'POP' && from.pathname === '/settings' &&
      accountReturnKey === location.key) {
      document.querySelector<HTMLElement>('[data-focus-id="account-pill"]')?.focus({ preventScroll: true });
    }
  }, [location, navigationType]);

  const titleEntry = entryFromLocation(pageLocation);
  const titleSeed = titleEntry ? peekSeed(titleEntry.key) : undefined;
  const cancelPicker = useCallback(() => navigate(-1), [navigate]);
  const finishPicker = useCallback(() => navigate('/', { replace: true }), [navigate]);

  useEffect(() => {
    const cleanup = installSpatialNav({
      onSound: (sound) => soundEngine.play(sound),
      onBack: () => {
        const modals = document.querySelectorAll<HTMLElement>('[data-focus-modal="true"]');
        const modal = modals[modals.length - 1];
        // Let the focused screen handle Back first (e.g. Home: a row goes to the band, then the tabs).
        // A listener claims it by calling preventDefault on the cancelable 'reelhouse:back' event.
        const active = document.activeElement;
        if (
          !modal &&
          active &&
          !active.dispatchEvent(new CustomEvent('reelhouse:back', { bubbles: true, cancelable: true }))
        ) {
          return true;
        }
        const action = resolveBackAction({
          pathname: window.location.pathname,
          search: window.location.search,
          hasModal: Boolean(modal),
          topTabsFocused: isTopTabsFocused(),
        });

        switch (action.kind) {
          case 'close-modal':
            modal?.dispatchEvent(new CustomEvent('reelhouse:dismiss'));
            return true;
          case 'cancel-server-switch':
            cancelPicker();
            return true;
          case 'navigate-back':
            if (window.history.length > 1) {
              navigate(-1);
            } else {
              navigate('/');
            }
            return true;
          case 'exit-browse-genre':
            navigate(action.to);
            return true;
          case 'focus-selected-tab':
            return focusSelectedTab();
          case 'go-home-tab':
            focusTab('home');
            navigate('/', { state: { focusTab: 'home' } });
            return true;
          case 'none':
            return false;
        }
      },
    });
    return cleanup;
  }, [cancelPicker, navigate, soundEngine]);

  const picker = !authToken ? (
    <Navigate to="/signin" replace />
  ) : selectedServer && !switchingServer ? (
    <Navigate to="/" replace />
  ) : (
    <ServerPickerScreen
      mode={switchingServer ? 'switch' : 'onboarding'}
      onCancel={cancelPicker}
      onSelected={finishPicker}
    />
  );

  return (
    <>
      {/* Keep the previous screen laid out so its scroll position survives a cancelled switch. */}
      <div ref={pageRef} inert={Boolean(background)}>
        <Routes location={pageLocation}>
          <Route
            path="/signin"
            element={
              authToken && selectedServer ? (
                <Navigate to="/" replace />
              ) : authToken ? (
                <Navigate to="/servers" replace />
              ) : (
                <SignInScreen />
              )
            }
          />
          <Route path="/servers" element={picker} />
          <Route
            path="/detail/:key"
            element={
              !authToken ? (
                <Navigate to="/signin" replace />
              ) : !selectedServer ? (
                <Navigate to="/servers" replace />
              ) : (
                titleEntry ? <DetailScreen server={selectedServer} entry={titleEntry} seed={titleSeed} /> :
                  <Navigate to="/" replace />
              )
            }
          />
          <Route
            path="/title/:key"
            element={
              !authToken ? (
                <Navigate to="/signin" replace />
              ) : !selectedServer ? (
                <Navigate to="/servers" replace />
              ) : (
                titleEntry ? (
                  <TitleScreen server={selectedServer} authToken={authToken} discoverKey={titleEntry.key} seed={titleSeed} />
                ) : <Navigate to="/" replace />
              )
            }
          />
          <Route
            path="/play/:key"
            element={
              !authToken ? (
                <Navigate to="/signin" replace />
              ) : !selectedServer ? (
                <Navigate to="/servers" replace />
              ) : (
                <PlayerScreen key={selectedServer.id} server={selectedServer} />
              )
            }
          />
          <Route
            path="/settings"
            element={
              !authToken ? <Navigate to="/signin" replace /> :
              !selectedServer ? <Navigate to="/servers" replace /> :
              <SettingsScreen />
            }
          />
          <Route path="/kit" element={<Suspense fallback={null}><KitGallery /></Suspense>} />
          <Route
            path="/*"
            element={
              !authToken ? (
                <Navigate to="/signin" replace />
              ) : !selectedServer ? (
                <Navigate to="/servers" replace />
              ) : (
                <MainShell
                  key={selectedServer.id}
                  server={selectedServer}
                  authToken={authToken}
                  switchingServer={Boolean(background)}
                  reduceMotion={reduceMotion}
                />
              )
            }
          />
        </Routes>
      </div>
      {background && (
        <div style={{ position: 'fixed', inset: 0, zIndex: 60, overflow: 'auto' }}>
          {picker}
        </div>
      )}
    </>
  );
}

function AppRouter() {
  const { sessionStore } = useAppServices();
  const [reduceMotion, setReduceMotion] = useState(() => sessionStore.getPreferences().reduceMotion);
  useEffect(() => sessionStore.subscribePreferences((prefs) => setReduceMotion(prefs.reduceMotion)), [sessionStore]);

  return (
    <ReducedMotionProvider pref={reduceMotion}>
      <BrowserRouter>
        <AppRoutes reduceMotion={reduceMotion} />
      </BrowserRouter>
    </ReducedMotionProvider>
  );
}

export function App() {
  return (
    <AppServicesProvider>
      <AppRouter />
    </AppServicesProvider>
  );
}
