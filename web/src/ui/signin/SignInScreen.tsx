import { useCallback, useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { buildPlexAuthUrl } from '../../data/plexAuthApi';
import { isPinExpired, isPinLinked } from '../../data/plexModels';
import { focusElement } from '../../nav/spatialNav';
import { useAppServices, useAuthNotice, useOnlineStatus } from '../../services/appServices';
import { KitButton } from '../kit/Controls';
import { BrandMarkIcon } from '../kit/Icons';
import { AccountCopy } from '../settings/accountCopy';
import {
  clearWebPendingPin,
  computePinDeadlineMs,
  DEFAULT_PIN_LIFETIME_MS,
  readWebPendingPin,
  resolveOfflineReconnect,
  saveWebPendingPin,
  type StoredWebPendingPin,
} from './signInLogic';

type SignInPhase = 'idle' | 'starting' | 'returning' | 'expired' | 'offline' | 'error';

const POLL_INTERVAL_MS = 1500;
const MAX_CONSECUTIVE_ERRORS = 3;

export function SignInScreen() {
  const { authApi, authRecovery, sessionStore } = useAppServices();
  const [authNotice] = useAuthNotice();
  const isOnline = useOnlineStatus();
  const navigate = useNavigate();

  const [phase, setPhase] = useState<SignInPhase>('idle');
  const [errorDetail, setErrorDetail] = useState<string | null>(null);
  const [hasPendingPin, setHasPendingPin] = useState(false);
  const activePinRef = useRef<StoredWebPendingPin | null>(null);
  const pollTimerRef = useRef<number | null>(null);
  const abortRef = useRef<AbortController | null>(null);
  const requestGenRef = useRef(0);
  const consecutiveErrorsRef = useRef(0);

  useEffect(() => {
    document.title = 'Sign in · Reelhouse';
  }, []);

  const stopPolling = useCallback(() => {
    requestGenRef.current += 1;
    if (pollTimerRef.current !== null) {
      window.clearTimeout(pollTimerRef.current);
      pollTimerRef.current = null;
    }
    abortRef.current?.abort();
    abortRef.current = null;
  }, []);

  const clearStoredPin = useCallback(() => {
    activePinRef.current = null;
    setHasPendingPin(false);
    clearWebPendingPin();
    sessionStore.clearPendingPin();
  }, [sessionStore]);

  const pollPendingPin = useCallback(
    async (pending: StoredWebPendingPin) => {
      stopPolling();
      const gen = requestGenRef.current;
      activePinRef.current = pending;
      setHasPendingPin(true);

      if (!navigator.onLine) {
        setPhase('offline');
        return;
      }

      if (Date.now() >= pending.deadlineMs) {
        clearStoredPin();
        setPhase('expired');
        return;
      }

      setPhase('returning');
      setErrorDetail(null);

      const controller = new AbortController();
      abortRef.current = controller;
      const clientId = sessionStore.getOrCreateClientId();

      try {
        const pin = await authApi.pollPin(clientId, pending.id, pending.code, controller.signal);
        if (controller.signal.aborted || gen !== requestGenRef.current) return;
        consecutiveErrorsRef.current = 0;

        if (pin && isPinLinked(pin) && pin.authToken) {
          clearStoredPin();
          sessionStore.saveAuthToken(pin.authToken);
          authRecovery.clearAuthNotice();
          navigate('/servers', { replace: true });
          return;
        }

        if (!pin || isPinExpired(pin) || Date.now() >= pending.deadlineMs) {
          clearStoredPin();
          setPhase('expired');
          return;
        }

        const remaining = pending.deadlineMs - Date.now();
        const delayMs = Math.min(POLL_INTERVAL_MS, Math.max(250, remaining));
        pollTimerRef.current = window.setTimeout(() => {
          void pollPendingPin(pending);
        }, delayMs);
      } catch {
        if (controller.signal.aborted || gen !== requestGenRef.current) return;
        if (!navigator.onLine) {
          setPhase('offline');
          return;
        }
        consecutiveErrorsRef.current += 1;
        if (consecutiveErrorsRef.current >= MAX_CONSECUTIVE_ERRORS) {
          setPhase('error');
          setErrorDetail('Could not connect to Plex. Check your internet connection and try again.');
          return;
        }
        pollTimerRef.current = window.setTimeout(() => {
          void pollPendingPin(pending);
        }, POLL_INTERVAL_MS);
      }
    },
    [authApi, authRecovery, clearStoredPin, navigate, sessionStore, stopPolling],
  );

  // Resume pending PIN on callback (?plexAuth=1) or mid-sign-in reload from sessionStorage.
  useEffect(() => {
    const params = new URLSearchParams(window.location.search);
    const returnedFromAuth = params.get('plexAuth') === '1';
    if (returnedFromAuth) {
      window.history.replaceState({}, '', window.location.pathname);
    }

    const fromSession = readWebPendingPin();
    const fallbackLegacy = sessionStore.getPendingPin();
    const pending: StoredWebPendingPin | null =
      fromSession ??
      (fallbackLegacy
        ? {
            id: fallbackLegacy.id,
            code: fallbackLegacy.code,
            deadlineMs: Date.now() + DEFAULT_PIN_LIFETIME_MS,
          }
        : null);

    if (pending) {
      if (Date.now() >= pending.deadlineMs) {
        clearStoredPin();
        setPhase('expired');
      } else {
        saveWebPendingPin(pending);
        void pollPendingPin(pending);
      }
    }

    return stopPolling;
  }, [clearStoredPin, pollPendingPin, sessionStore, stopPolling]);

  // Pause polling or cancel in-flight PIN creation when offline; resume, expire, or recover on reconnect.
  useEffect(() => {
    const pending = activePinRef.current;
    if (!isOnline) {
      if (phase === 'returning' || phase === 'starting') {
        stopPolling();
        setPhase('offline');
      }
      return;
    }
    if (phase === 'offline') {
      const action = resolveOfflineReconnect(pending, Date.now());
      if (action === 'resume' && pending) {
        void pollPendingPin(pending);
      } else if (action === 'expired') {
        clearStoredPin();
        setPhase('expired');
      } else {
        setErrorDetail(null);
        setPhase('idle');
      }
    }
  }, [clearStoredPin, isOnline, phase, pollPendingPin, stopPolling]);

  useEffect(() => {
    if (
      phase === 'idle' ||
      phase === 'expired' ||
      phase === 'error' ||
      (phase === 'offline' && !hasPendingPin)
    ) {
      const btn = document.querySelector<HTMLElement>('[data-focus-id="signin-primary"]');
      if (btn) focusElement(btn, { scroll: false });
    }
  }, [phase, hasPendingPin]);

  const startBrowserSignIn = async () => {
    if (phase === 'starting' || phase === 'returning') return;
    stopPolling();
    const gen = requestGenRef.current;
    consecutiveErrorsRef.current = 0;

    if (!navigator.onLine) {
      setPhase('offline');
      setHasPendingPin(activePinRef.current !== null);
      return;
    }

    setPhase('starting');
    setErrorDetail(null);

    const controller = new AbortController();
    abortRef.current = controller;

    try {
      const clientId = sessionStore.getOrCreateClientId();
      const createdAt = Date.now();
      const pin = await authApi.createPin(clientId, true, controller.signal);
      if (controller.signal.aborted || gen !== requestGenRef.current) return;
      const deadlineMs = computePinDeadlineMs(pin, createdAt);
      const stored: StoredWebPendingPin = { id: pin.id, code: pin.code, deadlineMs };
      saveWebPendingPin(stored);
      sessionStore.savePendingPin({ id: pin.id, code: pin.code });
      activePinRef.current = stored;
      setHasPendingPin(true);

      const forwardUrl = `${window.location.origin}/signin?plexAuth=1`;
      const authUrl = buildPlexAuthUrl(clientId, pin.code, forwardUrl);
      window.location.assign(authUrl);
    } catch {
      if (controller.signal.aborted || gen !== requestGenRef.current) return;
      clearStoredPin();
      if (!navigator.onLine) {
        setPhase('offline');
        return;
      }
      setPhase('error');
      setErrorDetail('Could not connect to Plex. Check your internet connection and try again.');
    }
  };

  const errorState =
    phase === 'error' || phase === 'expired' || (phase === 'offline' && !hasPendingPin);
  const errorTitle =
    phase === 'expired' ? AccountCopy.EXPIRED : phase === 'offline' ? AccountCopy.WAITING_CONNECTION : AccountCopy.CANT_REACH;
  const errorBody =
    phase === 'expired'
      ? 'Your Plex sign-in link timed out. Start again to get a new one.'
      : phase === 'offline'
        ? 'Connect to the internet to start sign-in with Plex.'
        : errorDetail ?? 'Could not connect to Plex. Try again.';

  // A3 Welcome wall: the promise on the left, the sign-in panel on the right. One focus stop.
  return (
    <main className="signin-screen">
      <WelcomeWall />
      <div className="signin-layout">
        <div className="signin-promise">
          <div className="signin-wordmark">
            <BrandMarkIcon className="signin-brand" />
            <span>Reelhouse</span>
          </div>
          <h1 className="signin-promise-title">{AccountCopy.PROMISE}</h1>
          <p className="signin-promise-sub">{AccountCopy.PROMISE_SUB}</p>
        </div>

        <section
          className={`signin-panel${errorState ? ' is-error' : ''}`}
          aria-label={AccountCopy.SIGN_IN}
        >
          {authNotice && (
            <p className="signin-notice" role="status" aria-live="polite">{authNotice}</p>
          )}

          {errorState ? (
            <div className="signin-swap" key="error" role="alert" aria-live="assertive">
              <div className="signin-error-title">
                <WarnIcon />
                {errorTitle}
              </div>
              <p className="signin-error-body">{errorBody}</p>
              <KitButton
                label={AccountCopy.TRY_AGAIN}
                focusId="signin-primary"
                onClick={() => void startBrowserSignIn()}
              />
            </div>
          ) : (
            <div className="signin-swap" key="ready">
              <div className="signin-panel-title">{AccountCopy.WEB_PANEL_TITLE}</div>
              <ol className="signin-steps">
                <li><i>1</i>{AccountCopy.WEB_STEP_1}</li>
                <li><i>2</i>{AccountCopy.WEB_STEP_2}</li>
                <li><i>3</i>{AccountCopy.WEB_STEP_3}</li>
              </ol>
              <div className="signin-panel-foot">
                {phase === 'idle' ? (
                  <KitButton
                    label={AccountCopy.SIGN_IN}
                    variant="primary"
                    focusId="signin-primary"
                    className="signin-primary-btn"
                    onClick={() => void startBrowserSignIn()}
                  />
                ) : (
                  <span className="signin-wait" role="status" aria-live="polite">
                    {phase === 'starting'
                      ? AccountCopy.OPENING
                      : phase === 'offline'
                        ? 'Sign-in will continue as soon as your connection returns.'
                        : AccountCopy.COMPLETING}
                  </span>
                )}
              </div>
            </div>
          )}
        </section>
      </div>
    </main>
  );
}

/** A3 wall: one still layer of poster-shaped tiles, darkened toward the reading side. Never animates. */
export function WelcomeWall({ dim = false }: { dim?: boolean }) {
  return (
    <div className={`signin-wall${dim ? ' is-dim' : ''}`} aria-hidden="true">
      <div className="signin-poster-wall">
        {Array.from({ length: 24 }, (_, index) => (
          <div key={index} className={`signin-wall-tile tone-${(index * 5) % 6}`} />
        ))}
      </div>
      <div className="signin-wall-scrim" />
    </div>
  );
}

function WarnIcon() {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth={1.9} strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="M12 4l9 16H3z" />
      <path d="M12 10v4.5M12 17v.1" />
    </svg>
  );
}
