import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import type { PlexIdentity } from '../../data/reelhouseContracts';
import { focusElement, trackPointerHover } from '../../nav/spatialNav';
import { useAppServices, useSession } from '../../services/appServices';
import { useReducedMotion } from '../kit/reducedMotion';
import { AccountCopy } from './accountCopy';
import { formatAccountDisplayName } from './settingsHelpers';
import { SignOutConfirmDialog } from './SignOutConfirmDialog';

export function SignOutIcon({ className }: { className?: string }) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth={1.9}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
      className={className}
    >
      <path d="M14 5h5v14h-5" />
      <path d="M10 8l-4 4 4 4M6 12h10" />
    </svg>
  );
}

export function AccountMenu({
  serverName,
  onSwitchServer,
  onOpenSettings,
  onSignOut,
  onDismiss,
}: {
  serverName: string;
  soundsEnabled: boolean;
  onToggleSounds: () => void;
  trailerPreviewsEnabled: boolean;
  onToggleTrailerPreviews: () => void;
  onSwitchServer: () => void;
  onOpenSettings: () => void;
  onSignOut: () => void;
  onDismiss: () => void;
}) {
  const { authApi, sessionStore } = useAppServices();
  const { authToken } = useSession();
  const reducedMotion = useReducedMotion();
  const [identity, setIdentity] = useState<PlexIdentity | null>(null);
  const [showSignOutConfirm, setShowSignOutConfirm] = useState(false);

  useEffect(() => {
    if (!authToken) return;
    const controller = new AbortController();
    void authApi
      .fetchIdentity(sessionStore.getOrCreateClientId(), authToken, controller.signal)
      .then((res) => {
        if (!controller.signal.aborted) setIdentity(res);
      })
      .catch(() => {});
    return () => controller.abort();
  }, [authApi, authToken, sessionStore]);

  const [closing, setClosing] = useState(false);
  const menuRef = useRef<HTMLDivElement | null>(null);

  // Back reverses the open (120 ms, from the pill's corner); then focus returns to the pill.
  const handleDismissMenu = useCallback(() => {
    if (closing) return;
    const finish = () => {
      onDismiss();
      // Two frames: HomeScreen restores its row anchor one frame after modalOpen drops; the pill wins.
      window.requestAnimationFrame(() => {
        window.requestAnimationFrame(() => {
          const pill = document.querySelector<HTMLElement>('[data-focus-id="account-pill"]');
          if (pill) focusElement(pill, { scroll: false });
        });
      });
    };
    if (reducedMotion) {
      finish();
      return;
    }
    setClosing(true);
    window.setTimeout(finish, MENU_MS);
  }, [closing, onDismiss, reducedMotion]);

  useEffect(() => {
    const el = menuRef.current;
    if (!el) return;
    const onDismissEvent = () => handleDismissMenu();
    el.addEventListener('reelhouse:dismiss', onDismissEvent);
    return () => el.removeEventListener('reelhouse:dismiss', onDismissEvent);
  }, [handleDismissMenu, showSignOutConfirm]);

  const displayName = formatAccountDisplayName(identity, 'Plex account');

  return (
    <>
      {!showSignOutConfirm && (
        <div
          ref={menuRef}
          className="account-menu-layer"
          data-focus-modal="true"
          onClick={(e) => {
            if (e.target === e.currentTarget) handleDismissMenu();
          }}
        >
          <div
            className={`account-menu${closing ? ' is-closing' : ''}`}
            role="menu"
            aria-label="Account"
          >
            <MenuItem focusId="account-switch-server" icon={<ServerIcon />} label={AccountCopy.SWITCH_SERVER} onClick={onSwitchServer} />
            <MenuItem focusId="account-settings" icon={<GearIcon />} label={AccountCopy.SETTINGS} onClick={onOpenSettings} />
            <MenuItem
              focusId="account-sign-out"
              icon={<SignOutIcon />}
              label={AccountCopy.SIGN_OUT}
              danger
              onClick={() => setShowSignOutConfirm(true)}
            />
            <div className="account-menu-foot">{AccountCopy.menuFooter(displayName, serverName)}</div>
          </div>
        </div>
      )}

      <SignOutConfirmDialog
        open={showSignOutConfirm}
        onConfirm={() => {
          setShowSignOutConfirm(false);
          onSignOut();
        }}
        onCancel={() => {
          setShowSignOutConfirm(false);
          window.requestAnimationFrame(() => {
            focusElement(document.querySelector<HTMLElement>('[data-focus-id="account-sign-out"]'), { scroll: false });
          });
        }}
      />
    </>
  );
}

const MENU_MS = 120;

function MenuItem({
  focusId,
  icon,
  label,
  danger = false,
  onClick,
}: {
  focusId: string;
  icon: ReactNode;
  label: string;
  danger?: boolean;
  onClick: () => void;
}) {
  return (
    <button
      type="button"
      role="menuitem"
      className={`account-menu-item${danger ? ' is-danger' : ''}`}
      data-focusable="true"
      data-focus-id={focusId}
      onClick={onClick}
      onPointerMove={trackPointerHover}
    >
      <span className="account-menu-icon" aria-hidden="true">{icon}</span>
      <span>{label}</span>
    </button>
  );
}

function ServerIcon() {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth={1.9} strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <rect x="4" y="4.5" width="16" height="6" rx="1.5" />
      <rect x="4" y="13.5" width="16" height="6" rx="1.5" />
      <path d="M7.5 7.5h.1M7.5 16.5h.1" />
    </svg>
  );
}

function GearIcon() {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth={1.9} strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <circle cx="12" cy="12" r="3" />
      <path d="M12 3.5v2.5M12 18v2.5M3.5 12H6M18 12h2.5M6 6l1.8 1.8M16.2 16.2L18 18M6 18l1.8-1.8M16.2 7.8L18 6" />
    </svg>
  );
}
