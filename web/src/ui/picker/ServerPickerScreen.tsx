import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import type { PlexServer } from '../../data/plexModels';
import { clearEntrySeeds } from '../../nav/entrySeeds';
import { focusElement, trackPointerHover } from '../../nav/spatialNav';
import { useAppServices, useAuthNotice, useSession } from '../../services/appServices';
import { BackButton, KitButton } from '../kit/Controls';
import { BrandMarkIcon } from '../kit/Icons';
import { PlexSpinner, SkeletonBlock, SkeletonGroup } from '../kit/Loading';
import { AccountCopy } from '../settings/accountCopy';
import { WelcomeWall } from '../signin/SignInScreen';
import { SignOutConfirmDialog } from '../settings/SignOutConfirmDialog';
import {
  applyProbeOutcome,
  formatServerOwnership,
  formatServerCardStatus,
  resolveCurrentConnectionKind,
  shouldAutoConnect,
  type PickerMode,
  type ServerProbeStatus,
} from './serverPickerLogic';

interface ServerPickerScreenProps {
  mode?: PickerMode;
  onCancel?: () => void;
  onSelected?: () => void;
}

export function ServerPickerScreen({
  mode = 'onboarding',
  onCancel,
  onSelected,
}: ServerPickerScreenProps = {}) {
  const {
    authApi,
    serverDiscovery,
    sessionStore,
    catalog,
    homeSnapshotStore,
    trailerService,
    selectServer,
    authRecovery,
  } = useAppServices();
  const { selectedServer } = useSession();
  const [authNotice] = useAuthNotice();
  const navigate = useNavigate();

  const [isLoading, setIsLoading] = useState(true);
  const [servers, setServers] = useState<PlexServer[]>([]);
  const [probeStatuses, setProbeStatuses] = useState<Record<string, ServerProbeStatus>>({});
  const [connectingServerId, setConnectingServerId] = useState<string | null>(null);
  const [failedConnectIds, setFailedConnectIds] = useState<ReadonlySet<string>>(new Set());
  const [noServersFound, setNoServersFound] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [showSignOutConfirm, setShowSignOutConfirm] = useState(false);

  const generationRef = useRef(0);
  const loadAbortRef = useRef<AbortController | null>(null);
  const probeAbortRef = useRef<AbortController | null>(null);
  const hasFocusedListRef = useRef(false);
  const lastChosenIdRef = useRef<string | null>(null);

  const currentServerId = mode === 'switch' ? selectedServer?.id ?? null : null;
  const currentConnectionKind =
    mode === 'switch' ? resolveCurrentConnectionKind(selectedServer, servers) : null;

  useEffect(() => {
    document.title = mode === 'switch' ? 'Switch server · Reelhouse' : 'Choose a server · Reelhouse';
  }, [mode]);

  const abortAll = useCallback(() => {
    generationRef.current += 1;
    loadAbortRef.current?.abort();
    loadAbortRef.current = null;
    probeAbortRef.current?.abort();
    probeAbortRef.current = null;
  }, []);

  useLayoutEffect(() => () => abortAll(), [abortAll, mode]);

  const connectToServer = useCallback(
    async (server: PlexServer, clientId: string, requestGen: number, signal: AbortSignal) => {
      setConnectingServerId(server.id);
      setFailedConnectIds((prev) => {
        const next = new Set(prev);
        next.delete(server.id);
        return next;
      });
      setErrorMessage(null);

      let selected = null;
      try {
        selected = await serverDiscovery.resolveConnection(server, clientId, { signal });
      } catch {
        selected = null;
      }

      if (signal.aborted || requestGen !== generationRef.current) return;

      if (selected) {
        selectServer(selected);
        authRecovery.clearAuthNotice();
        if (onSelected) onSelected();
        else navigate('/', { replace: true });
      } else {
        setConnectingServerId(null);
        setProbeStatuses((prev) =>
          applyProbeOutcome(prev, generationRef.current, requestGen, server.id, 'unreachable'),
        );
        setFailedConnectIds((prev) => new Set(prev).add(server.id));
        const focusTargetRow = () => {
          const rowBtn = document.querySelector<HTMLElement>(
            `[data-focus-id="server-${CSS.escape(server.id)}"]`,
          );
          if (rowBtn) focusElement(rowBtn, { scroll: false });
        };
        focusTargetRow();
        window.requestAnimationFrame(focusTargetRow);
      }
    },
    [authRecovery, navigate, onSelected, selectServer, serverDiscovery],
  );

  const startBackgroundProbes = useCallback(
    (found: PlexServer[], activeId: string | null, clientId: string, probeGen: number) => {
      probeAbortRef.current?.abort();
      const candidates = found.filter((s) => s.id !== activeId);
      if (candidates.length === 0) return;

      const controller = new AbortController();
      probeAbortRef.current = controller;

      setProbeStatuses((prev) => {
        let next = { ...prev };
        for (const srv of candidates) {
          next = applyProbeOutcome(next, generationRef.current, probeGen, srv.id, 'checking');
        }
        return next;
      });

      for (const srv of candidates) {
        void serverDiscovery
          .resolveConnection(srv, clientId, { signal: controller.signal })
          .then((resolved) => {
            if (controller.signal.aborted || probeGen !== generationRef.current) return;
            setProbeStatuses((prev) =>
              applyProbeOutcome(
                prev,
                generationRef.current,
                probeGen,
                srv.id,
                resolved ? 'available' : 'unreachable',
              ),
            );
          })
          .catch(() => {
            if (controller.signal.aborted || probeGen !== generationRef.current) return;
            setProbeStatuses((prev) =>
              applyProbeOutcome(prev, generationRef.current, probeGen, srv.id, 'unreachable'),
            );
          });
      }
    },
    [serverDiscovery],
  );

  const loadServers = useCallback(async () => {
    const authToken = sessionStore.getState().authToken;
    if (!authToken) {
      navigate('/signin', { replace: true });
      return;
    }

    abortAll();
    const requestGen = generationRef.current;
    const controller = new AbortController();
    loadAbortRef.current = controller;

    hasFocusedListRef.current = false;
    setIsLoading(true);
    setConnectingServerId(null);
    setFailedConnectIds(new Set());
    setNoServersFound(false);
    setErrorMessage(null);

    try {
      const clientId = sessionStore.getOrCreateClientId();
      const found = await authApi.fetchServers(clientId, authToken, controller.signal);
      if (controller.signal.aborted || requestGen !== generationRef.current) return;

      if (found.length === 0) {
        setServers([]);
        setIsLoading(false);
        setNoServersFound(true);
        return;
      }

      if (shouldAutoConnect(mode, found.length) && found[0]) {
        const sole = found[0];
        setServers(found);
        setProbeStatuses({ [sole.id]: 'notChecked' });
        setIsLoading(false);
        lastChosenIdRef.current = sole.id;
        await connectToServer(sole, clientId, requestGen, controller.signal);
        return;
      }

      const initialProbes: Record<string, ServerProbeStatus> = {};
      for (const srv of found) {
        initialProbes[srv.id] = srv.id === currentServerId ? 'available' : 'notChecked';
      }
      setServers(found);
      setProbeStatuses(initialProbes);
      setIsLoading(false);
      startBackgroundProbes(found, currentServerId, clientId, requestGen);
    } catch {
      if (controller.signal.aborted || requestGen !== generationRef.current) return;
      setIsLoading(false);
      setErrorMessage('Could not load your Plex servers.');
    }
  }, [
    abortAll,
    authApi,
    connectToServer,
    currentServerId,
    mode,
    navigate,
    sessionStore,
    startBackgroundProbes,
  ]);

  useEffect(() => {
    void loadServers();
  }, [loadServers]);

  useEffect(() => {
    if (isLoading) return;
    if (servers.length > 0 && !hasFocusedListRef.current) {
      const targetId =
        lastChosenIdRef.current ??
        (currentServerId && servers.some((s) => s.id === currentServerId)
          ? currentServerId
          : servers[0]?.id);
      if (targetId) {
        const el = document.querySelector<HTMLElement>(
          `[data-focus-id="server-${CSS.escape(targetId)}"]`,
        );
        if (el) {
          hasFocusedListRef.current = true;
          focusElement(el, { scroll: false });
        }
      }
    } else if (servers.length === 0 && (noServersFound || errorMessage)) {
      const retry = document.querySelector<HTMLElement>('[data-focus-id="picker-retry"]');
      if (retry) focusElement(retry, { scroll: false });
    }
  }, [currentServerId, errorMessage, isLoading, noServersFound, servers]);

  const handleCancel = () => {
    abortAll();
    if (onCancel) onCancel();
    else navigate(-1);
  };

  const handleSelectRow = (server: PlexServer) => {
    if (connectingServerId !== null) return;
    lastChosenIdRef.current = server.id;
    abortAll();
    const requestGen = generationRef.current;
    const controller = new AbortController();
    loadAbortRef.current = controller;
    const clientId = sessionStore.getOrCreateClientId();
    void connectToServer(server, clientId, requestGen, controller.signal);
  };

  const handleConfirmSignOut = () => {
    setShowSignOutConfirm(false);
    abortAll();
    catalog.invalidateCache(true);
    homeSnapshotStore.clear();
    clearEntrySeeds();
    trailerService.clearCache();
    sessionStore.signOut();
    navigate('/signin', { replace: true });
  };

  const heading = isLoading
    ? AccountCopy.FINDING_SERVERS
    : noServersFound
      ? AccountCopy.NO_SERVERS
      : mode === 'switch'
        ? AccountCopy.SWITCH_SERVER
        : AccountCopy.CHOOSE_SERVER;
  const showEmpty = servers.length === 0 && (noServersFound || Boolean(errorMessage));

  // A3 server pick: large cards, Left/Right between servers, OK connects, Down to Sign out.
  return (
    <main className="picker-screen" data-focus-content="true">
      <WelcomeWall dim />
      <div className="picker-content">
        <header className="picker-head">
          {mode === 'switch' && <BackButton onClick={handleCancel} focusId="picker-back" />}
          <div className="signin-wordmark picker-wordmark">
            <BrandMarkIcon className="signin-brand" />
            <span>Reelhouse</span>
          </div>
          <h1 className="picker-heading">{heading}</h1>
          <p
            className="picker-sub"
            role={authNotice ? 'status' : undefined}
            aria-live={authNotice ? 'polite' : undefined}
          >
            {authNotice ?? (noServersFound ? AccountCopy.NO_SERVERS_BODY : AccountCopy.PICK_SUB)}
          </p>
        </header>

        {isLoading ? (
          <SkeletonGroup delayMs={0}>
            <div className="server-cards">
              {[0, 1, 2].map((i) => (
                <SkeletonBlock key={i} width="calc(268 * var(--u))" height="calc(200 * var(--u))" radius="calc(16 * var(--u))" />
              ))}
            </div>
          </SkeletonGroup>
        ) : showEmpty ? (
          <div className="picker-empty-block" role={errorMessage ? 'alert' : undefined}>
            {errorMessage && <p className="picker-error">{errorMessage}</p>}
            <KitButton
              label="Try again"
              variant="primary"
              focusId="picker-retry"
              onClick={() => void loadServers()}
            />
          </div>
        ) : (
          <div className="server-cards" data-focus-row="picker-servers">
            {servers.map((server) => {
              const isCurrent = mode === 'switch' && server.id === currentServerId;
              const status = formatServerCardStatus({
                isCurrent,
                currentKind: currentConnectionKind,
                probeStatus: probeStatuses[server.id] ?? 'notChecked',
                isConnecting: connectingServerId === server.id,
                failedConnect: failedConnectIds.has(server.id),
              });
              const disabled = connectingServerId !== null && connectingServerId !== server.id;

              return (
                <button
                  key={server.id}
                  type="button"
                  className="server-card"
                  disabled={disabled}
                  data-focusable="true"
                  data-focus-id={`server-${server.id}`}
                  onClick={() => handleSelectRow(server)}
                  onPointerMove={trackPointerHover}
                >
                  <ServerIcon />
                  <span className="server-card-name">{server.name}</span>
                  <span className="server-card-owner">{formatServerOwnership(server)}</span>
                  <span className="server-card-foot">
                    <span
                      className={`server-card-status is-${status.tone}`}
                      role={status.tone === 'unreachable' ? 'alert' : undefined}
                    >
                      {status.showSpinner ? (
                        <PlexSpinner size={14} strokeWidth={2} label="Connecting" />
                      ) : (
                        <span className="server-status-dot" aria-hidden="true" />
                      )}
                      <span>{status.text}</span>
                    </span>
                    {isCurrent && <span className="server-card-current">{AccountCopy.CURRENT}</span>}
                  </span>
                </button>
              );
            })}
          </div>
        )}

        {!isLoading && (
          <div className="picker-footer">
            <span>{AccountCopy.NOT_RIGHT_ACCOUNT}</span>
            <KitButton
              label={AccountCopy.SIGN_OUT}
              variant="ghost"
              focusId="picker-signout"
              className="picker-signout-btn"
              onClick={() => setShowSignOutConfirm(true)}
            />
          </div>
        )}
      </div>

      <SignOutConfirmDialog
        open={showSignOutConfirm}
        onConfirm={handleConfirmSignOut}
        onCancel={() => setShowSignOutConfirm(false)}
      />
    </main>
  );
}

function ServerIcon() {
  return (
    <svg className="server-card-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth={1.9} strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <rect x="4" y="4.5" width="16" height="6" rx="1.5" />
      <rect x="4" y="13.5" width="16" height="6" rx="1.5" />
      <path d="M7.5 7.5h.1M7.5 16.5h.1" />
    </svg>
  );
}
