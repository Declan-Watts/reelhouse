import { useCallback, useEffect, useLayoutEffect, useRef, useState, type ReactNode } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import type { PlexServer } from '../../data/plexModels';
import { parseQualityId, type QualityId } from '../../data/plexPlayback';
import type { PlexIdentity, ReduceMotion } from '../../data/reelhouseContracts';
import { clearEntrySeeds } from '../../nav/entrySeeds';
import { focusElement, trackPointerHover } from '../../nav/spatialNav';
import {
  useAppServices,
  useSession,
  useSoundsEnabled,
  useTrailerPreviewsEnabled,
} from '../../services/appServices';
import { BackButton } from '../kit/Controls';
import { SidePanel } from '../kit/Overlay';
import { QUALITY_OPTIONS, Vocabulary } from '../kit/vocabulary';
import { AccountCopy } from './accountCopy';
import {
  ABOUT_LIBRARY_SCOPE,
  ABOUT_NON_AFFILIATION,
  ABOUT_PRIVACY_SUMMARY,
  formatAccountDisplayName,
  normalizeReduceMotion,
  qualityHelp,
  qualityShortLabel,
  reduceMotionHelp,
  reduceMotionLabel,
  REELHOUSE_VERSION,
  serverHelp,
  SETTINGS_HELP,
  type SettingsHelp,
  WEB_LICENCES,
} from './settingsHelpers';

type Choice = 'quality' | 'motion' | 'signout';
const HELP_REST_MS = 300;
const REDUCE_MOTION_MODES: readonly ReduceMotion[] = ['system', 'on', 'off'];

/**
 * A2 Settings: one dense list in two columns with section labels, values on the right,
 * small choices opening in place, a fixed help bar for the focused row and Sign out last.
 */
export function SettingsScreen() {
  const { authApi, catalog, homeSnapshotStore, sessionStore, switchServer, trailerService } = useAppServices();
  const { authToken, selectedServer } = useSession();
  const navigate = useNavigate();
  const location = useLocation();

  const [autoplayNext, setAutoplayNext] = useState(() => sessionStore.getPreferences().autoplayNext);
  const [reduceMotion, setReduceMotion] = useState<ReduceMotion>(() => sessionStore.getPreferences().reduceMotion);
  const [quality, setQuality] = useState<QualityId>(() => sessionStore.getPlaybackQuality());
  const [soundsEnabled, toggleSounds] = useSoundsEnabled();
  const [trailersEnabled, toggleTrailers] = useTrailerPreviewsEnabled();

  const [identity, setIdentity] = useState<PlexIdentity | null>(null);
  const [serverInfo, setServerInfo] = useState<PlexServer | null>(null);
  const [openChoice, setOpenChoice] = useState<Choice | null>(null);
  const [showAbout, setShowAbout] = useState(false);
  const [pendingHelp, setPendingHelp] = useState<SettingsHelp>(SETTINGS_HELP.autoplay);
  const [help, setHelp] = useState<SettingsHelp>(SETTINGS_HELP.autoplay);

  useEffect(() => {
    document.title = 'Settings · Reelhouse';
  }, []);

  useEffect(
    () =>
      sessionStore.subscribePreferences((prefs) => {
        setAutoplayNext(prefs.autoplayNext);
        setReduceMotion(prefs.reduceMotion);
      }),
    [sessionStore],
  );

  useEffect(() => {
    if (!authToken) return;
    const controller = new AbortController();
    const clientId = sessionStore.getOrCreateClientId();
    void authApi
      .fetchIdentity(clientId, authToken, controller.signal)
      .then((res) => {
        if (!controller.signal.aborted) setIdentity(res);
      })
      .catch(() => {});
    if (selectedServer?.id) {
      void authApi
        .fetchServers(clientId, authToken, controller.signal)
        .then((servers) => {
          if (!controller.signal.aborted) setServerInfo(servers.find((s) => s.id === selectedServer.id) ?? null);
        })
        .catch(() => {});
    }
    return () => controller.abort();
  }, [authApi, authToken, selectedServer?.id, sessionStore]);

  // The help line swaps only after focus rests 300 ms (held keys do not churn it).
  useEffect(() => {
    const timer = window.setTimeout(() => setHelp(pendingHelp), HELP_REST_MS);
    return () => window.clearTimeout(timer);
  }, [pendingHelp]);

  useEffect(() => {
    focusElement(document.querySelector<HTMLElement>('[data-focus-id="settings-autoplay"]'), { scroll: false });
  }, []);

  const focusRow = (id: string) => {
    window.requestAnimationFrame(() => {
      focusElement(document.querySelector<HTMLElement>(`[data-focus-id="${id}"]`), { scroll: false });
    });
  };

  const closeChoice = (choice: Choice) => {
    setOpenChoice(null);
    focusRow(`settings-${choice}`);
  };

  const handleBack = useCallback(() => {
    if (window.history.length > 1) navigate(-1);
    else navigate('/');
  }, [navigate]);

  const handleSwitchServer = useCallback(() => {
    navigate(switchServer(), { state: { background: location } });
  }, [location, navigate, switchServer]);

  const handleSignOut = useCallback(() => {
    catalog.invalidateCache(true);
    homeSnapshotStore.clear();
    clearEntrySeeds();
    trailerService.clearCache();
    sessionStore.signOut();
    navigate('/signin', { replace: true });
  }, [catalog, homeSnapshotStore, navigate, sessionStore, trailerService]);

  const toggleChoice = (choice: Choice) => setOpenChoice((cur) => (cur === choice ? null : choice));
  const helpOnFocus = (h: SettingsHelp) => () => setPendingHelp(h);
  const accountName = formatAccountDisplayName(identity, 'Plex account');

  return (
    <main className="settings-screen" data-focus-content="true">
      <header className="settings-header">
        <BackButton onClick={handleBack} focusId="settings-back" />
        <h1 className="settings-title">{AccountCopy.SETTINGS}</h1>
        <span className="settings-title-sub">{AccountCopy.SETTINGS_SUB}</span>
      </header>

      <div className="settings-columns">
        <div className="settings-col">
          <SectionLabel>Playback</SectionLabel>
          <ToggleRow
            id="settings-autoplay"
            label="Autoplay next episode"
            checked={autoplayNext}
            onToggle={() => sessionStore.setAutoplayNext(!autoplayNext)}
            onFocus={helpOnFocus(SETTINGS_HELP.autoplay)}
          />
          <ValueRow
            id="settings-quality"
            label="Default quality"
            value={qualityShortLabel(quality)}
            open={openChoice === 'quality'}
            onClick={() => toggleChoice('quality')}
            onFocus={helpOnFocus(qualityHelp(quality))}
          />
          {openChoice === 'quality' && (
            <InlineChoices
              options={QUALITY_OPTIONS.map((opt) => ({
                id: opt.id,
                label: opt.label,
                detail: opt.id === 'original' ? 'No limit' : opt.detail,
              }))}
              selectedId={quality}
              onFocusOption={(id) => setPendingHelp(qualityHelp(id))}
              onChoose={(id) => {
                const target = parseQualityId(id);
                sessionStore.setPlaybackQuality(target);
                setQuality(target);
                closeChoice('quality');
              }}
              onDismiss={() => closeChoice('quality')}
            />
          )}

          <SectionLabel top>Experience</SectionLabel>
          <ToggleRow
            id="settings-sounds"
            label="Navigation sounds"
            checked={soundsEnabled}
            onToggle={toggleSounds}
            onFocus={helpOnFocus(SETTINGS_HELP.sounds)}
          />
          <ToggleRow
            id="settings-trailers"
            label="Trailer previews"
            checked={trailersEnabled}
            onToggle={toggleTrailers}
            onFocus={helpOnFocus(SETTINGS_HELP.trailers)}
          />
          <ValueRow
            id="settings-motion"
            label="Reduce motion"
            value={reduceMotionLabel(reduceMotion)}
            open={openChoice === 'motion'}
            focusDown="settings-server"
            onClick={() => toggleChoice('motion')}
            onFocus={helpOnFocus(SETTINGS_HELP.reduceMotion)}
          />
          {openChoice === 'motion' && (
            <InlineChoices
              options={REDUCE_MOTION_MODES.map((m) => ({ id: m, label: reduceMotionLabel(m) }))}
              selectedId={reduceMotion}
              onFocusOption={(id) => setPendingHelp(reduceMotionHelp(normalizeReduceMotion(id)))}
              onChoose={(id) => {
                sessionStore.setReduceMotion(normalizeReduceMotion(id));
                closeChoice('motion');
              }}
              onDismiss={() => closeChoice('motion')}
            />
          )}
        </div>

        <div className="settings-col">
          <SectionLabel>Server and account</SectionLabel>
          <ValueRow
            id="settings-server"
            label="Server"
            value={selectedServer?.name ?? 'No server selected'}
            focusUp="settings-motion"
            onClick={handleSwitchServer}
            onFocus={helpOnFocus(serverHelp(serverInfo, selectedServer?.connectionKind))}
          />
          <div className="settings-row is-info">
            <span className="settings-row-label">Account</span>
            <span className="settings-row-value">{accountName}</span>
          </div>

          <SectionLabel top>About</SectionLabel>
          <div className="settings-row is-info">
            <span className="settings-row-label">Version</span>
            <span className="settings-row-value">Reelhouse {REELHOUSE_VERSION}</span>
          </div>
          <ValueRow
            id="settings-about"
            label="About and licences"
            onClick={() => setShowAbout(true)}
            onFocus={helpOnFocus(SETTINGS_HELP.about)}
          />
          <div className="settings-rule" />
          <ValueRow
            id="settings-signout"
            label={AccountCopy.SIGN_OUT}
            danger
            open={openChoice === 'signout'}
            onClick={() => toggleChoice('signout')}
            onFocus={helpOnFocus(SETTINGS_HELP.signOut)}
          />
          {openChoice === 'signout' && (
            <InlineChoices
              options={[
                { id: 'cancel', label: 'Cancel' },
                { id: 'signout', label: AccountCopy.SIGN_OUT, detail: 'Sign in again to return', danger: true },
              ]}
              selectedId="cancel"
              showCheck={false}
              onFocusOption={() => {}}
              onChoose={(id) => {
                if (id === 'signout') handleSignOut();
                else closeChoice('signout');
              }}
              onDismiss={() => closeChoice('signout')}
            />
          )}
        </div>
      </div>

      <div className="settings-helpbar" aria-live="polite">
        <span key={`${help.title}|${help.body}`} className="settings-help-text">
          <b>{help.title}</b>
          <span>{help.body}</span>
        </span>
      </div>

      <SidePanel open={showAbout} title="About and licences" onDismiss={() => setShowAbout(false)}>
        <div className="settings-about-list">
          <ReadRow title={`Reelhouse ${REELHOUSE_VERSION}`} body={ABOUT_NON_AFFILIATION} />
          <ReadRow title="Library" body={ABOUT_LIBRARY_SCOPE} />
          <ReadRow title="TMDB" body={Vocabulary.TMDB_ATTRIBUTION} />
          <ReadRow title="Privacy policy" body={ABOUT_PRIVACY_SUMMARY} />
          {WEB_LICENCES.map((entry) => (
            <ReadRow key={entry.name} title={entry.name} body={entry.licence} />
          ))}
        </div>
      </SidePanel>
    </main>
  );
}

function SectionLabel({ children, top = false }: { children: ReactNode; top?: boolean }) {
  return <div className={`settings-label${top ? ' is-spaced' : ''}`}>{children}</div>;
}

function ToggleRow({
  id,
  label,
  checked,
  onToggle,
  onFocus,
}: {
  id: string;
  label: string;
  checked: boolean;
  onToggle: () => void;
  onFocus: () => void;
}) {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      className="settings-row"
      data-focusable="true"
      data-focus-id={id}
      onClick={onToggle}
      onFocus={onFocus}
      onPointerMove={trackPointerHover}
    >
      <span className="settings-row-label">{label}</span>
      <span className={`settings-toggle${checked ? ' is-on' : ''}`} aria-hidden="true" />
    </button>
  );
}

function ValueRow({
  id,
  label,
  value,
  open = false,
  danger = false,
  focusUp,
  focusDown,
  onClick,
  onFocus,
}: {
  id: string;
  label: string;
  value?: string;
  open?: boolean;
  danger?: boolean;
  focusUp?: string;
  focusDown?: string;
  onClick: () => void;
  onFocus: () => void;
}) {
  return (
    <button
      type="button"
      className={`settings-row${open ? ' is-open' : ''}${danger ? ' is-danger' : ''}`}
      aria-expanded={open || undefined}
      data-focusable="true"
      data-focus-id={id}
      data-focus-up={focusUp}
      data-focus-down={open ? undefined : focusDown}
      onClick={onClick}
      onFocus={onFocus}
      onPointerMove={trackPointerHover}
    >
      <span className="settings-row-label">{label}</span>
      {value && <span className="settings-row-value">{value}</span>}
      {!danger && <ChevronIcon open={open} />}
    </button>
  );
}

interface ChoiceOption {
  readonly id: string;
  readonly label: string;
  readonly detail?: string;
  readonly danger?: boolean;
}

/** A2 f3: a short choice list opening in place. It is its own focus scope (trap) and Back closes it. */
function InlineChoices({
  options,
  selectedId,
  showCheck = true,
  onFocusOption,
  onChoose,
  onDismiss,
}: {
  options: readonly ChoiceOption[];
  selectedId: string;
  showCheck?: boolean;
  onFocusOption: (id: string) => void;
  onChoose: (id: string) => void;
  onDismiss: () => void;
}) {
  const ref = useRef<HTMLDivElement | null>(null);

  useLayoutEffect(() => {
    const el = ref.current;
    if (!el) return;
    const target = el.querySelector<HTMLElement>(`[data-choice-id="${CSS.escape(selectedId)}"]`);
    focusElement(target, { scroll: true });
    // Focus lands on the current choice only when the list opens.
  }, []);

  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    const onDismissEvent = () => onDismiss();
    el.addEventListener('reelhouse:dismiss', onDismissEvent);
    return () => el.removeEventListener('reelhouse:dismiss', onDismissEvent);
  }, [onDismiss]);

  return (
    <div ref={ref} className="settings-choices" role="listbox" data-focus-modal="true">
      {options.map((opt) => {
        const selected = opt.id === selectedId;
        return (
          <button
            key={opt.id}
            type="button"
            role="option"
            aria-selected={selected}
            className={`settings-choice${opt.danger ? ' is-danger' : ''}`}
            data-focusable="true"
            data-choice-id={opt.id}
            onClick={() => onChoose(opt.id)}
            onFocus={() => onFocusOption(opt.id)}
            onPointerMove={trackPointerHover}
          >
            <span className="settings-choice-check" aria-hidden="true">
              {selected && showCheck && <CheckIcon />}
            </span>
            <span className="settings-choice-label">{opt.label}</span>
            {opt.detail && <span className="settings-choice-detail">{opt.detail}</span>}
          </button>
        );
      })}
    </div>
  );
}

function ReadRow({ title, body }: { title: string; body: string }) {
  return (
    <div className="settings-read-row" tabIndex={-1} data-focusable="true">
      <div className="settings-read-title">{title}</div>
      <div className="settings-read-body">{body}</div>
    </div>
  );
}

function ChevronIcon({ open }: { open: boolean }) {
  return (
    <svg className="settings-row-chev" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth={1.9} strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d={open ? 'M8 10l4 4 4-4' : 'M10 7l5 5-5 5'} />
    </svg>
  );
}

function CheckIcon() {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth={1.9} strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="M5 12.5l4.5 4.5L19 7.5" />
    </svg>
  );
}
