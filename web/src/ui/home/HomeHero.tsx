import { useEffect, useLayoutEffect, useRef, useState, type RefObject } from 'react';
import { itemPrimaryTitle, metadataToMediaItem, type SelectedServer } from '../../data/plexModels';
import { trailerGuidIdForMediaItem } from '../../data/plexTrailers';
import { useAppServices } from '../../services/appServices';
import { PlexBackdrop } from '../components/PlexBackdrop';
import { TitleArt, warmTitleLogos } from '../kit/TitleArt';
import { homeCopy } from './homeCopy';
import { heroArtPath, type BandCard, type HomeHero } from './tonightBand';
import { HOME_LOGO_SIZE } from './TonightBand';
import { homeArtUrl } from './useHomeData';

/** Focus (or the mouse) must rest this long before the hero follows it (MOTION-SPEC 4.5, `--mo-rest`). */
const HERO_REST_MS = 300;
/** Cards each side of the focused one whose logos are warmed, so the hero logo is usually ready. */
export const LOGO_NEIGHBOURS = 3;

/** Focus ids of the cards each side of the focused one in its row, the focused one included. */
export function neighbourFocusIds(ids: readonly string[], focusedId: string, radius = LOGO_NEIGHBOURS): string[] {
  const index = ids.indexOf(focusedId);
  return index < 0 ? [] : ids.slice(Math.max(0, index - radius), index + radius + 1);
}

interface HomeHeroProps {
  pageRef: RefObject<HTMLElement | null>;
  server: SelectedServer;
  /** Hero for a focus id, or null to keep the current one (genre tiles). */
  resolve: (focusId: string) => HomeHero | null;
  fallback: HomeHero | null;
  /** The band's resume card and its focus id: the trailer only plays while it holds focus. */
  resume: BandCard | null;
  resumeFocusId: string | null;
  modalOpen: boolean;
}

/**
 * Google TV style Home header (web mirror of TV `HomeHeroLayer`): the focused title's art fills the
 * top of the screen, right-aligned with only a left and bottom fade, and its logo, reason/meta line
 * and synopsis sit on the left. It follows keyboard focus and the mouse anywhere on Home once they
 * rest 300 ms. Sticky inside the Home scroller, never focusable.
 */
export function HomeHeroView({ pageRef, server, resolve, fallback, resume, resumeFocusId, modalOpen }: HomeHeroProps) {
  const { serverApi, sessionStore } = useAppServices();
  const [focusedId, setFocusedId] = useState<string | null>(null);
  const [hero, setHero] = useState<HomeHero | null>(null);
  const [windowFocused, setWindowFocused] = useState(() => document.hasFocus());
  const [showGuid, setShowGuid] = useState<{ id: string; guid: string | null } | null>(null);

  // Home re-renders while it scrolls; read the latest resolver so the rest timer survives that.
  const resolveRef = useRef(resolve);
  useLayoutEffect(() => { resolveRef.current = resolve; }, [resolve]);
  const serverRef = useRef(server);
  useLayoutEffect(() => { serverRef.current = server; }, [server]);

  // Follow focus and hover; a held key keeps moving focus, so the timer keeps restarting.
  useEffect(() => {
    const page = pageRef.current;
    if (!page) return;
    let timer = 0;
    let pending: string | null = null;
    let pointer = { x: -1, y: -1 };
    const follow = (target: EventTarget | null) => {
      const id = (target as HTMLElement | null)?.closest<HTMLElement>('[data-focus-id]')?.dataset.focusId;
      // Only a card with a hero restarts the wait (a genre tile or a gap keeps the current one).
      const next = id && id !== pending ? resolveRef.current(id) : null;
      if (!id || !next) return;
      pending = id;
      window.clearTimeout(timer);
      timer = window.setTimeout(() => { pending = null; setHero(next); }, HERO_REST_MS);
    };
    // Warm the logos of the focused card's row neighbours: the hero shows them next.
    const warmNeighbours = (card: HTMLElement, id: string) => {
      const row = card.closest<HTMLElement>('[data-focus-row]');
      if (!row) return;
      const ids = Array.from(row.querySelectorAll<HTMLElement>('[data-focus-id]'), (el) => el.dataset.focusId ?? '');
      warmTitleLogos(neighbourFocusIds(ids, id).map((neighbour) => {
        const item = resolveRef.current(neighbour)?.item;
        return item ? homeArtUrl(serverRef.current, item.clearLogoPath, HOME_LOGO_SIZE) : null;
      }));
    };
    const onFocus = (event: FocusEvent) => {
      const card = (event.target as HTMLElement | null)?.closest<HTMLElement>('[data-focus-id]');
      const id = card?.dataset.focusId;
      setFocusedId(id ?? null);
      if (card && id) warmNeighbours(card, id);
      follow(event.target);
    };
    // Real mouse movement only: the browser re-sends pointer events when the page scrolls under a
    // still pointer, which must not pull the hero away from keyboard focus.
    const onPointer = (event: PointerEvent) => {
      if (event.pointerType !== 'mouse' || (event.clientX === pointer.x && event.clientY === pointer.y)) return;
      pointer = { x: event.clientX, y: event.clientY };
      follow(event.target);
    };
    page.addEventListener('focusin', onFocus);
    page.addEventListener('pointermove', onPointer);
    return () => {
      window.clearTimeout(timer);
      page.removeEventListener('focusin', onFocus);
      page.removeEventListener('pointermove', onPointer);
    };
  }, [pageRef]);

  useLayoutEffect(() => {
    const onBlur = () => setWindowFocused(false);
    const onFocus = () => setWindowFocused(true);
    window.addEventListener('blur', onBlur);
    window.addEventListener('focus', onFocus);
    return () => {
      window.removeEventListener('blur', onBlur);
      window.removeEventListener('focus', onFocus);
    };
  }, []);

  const trailerActive = Boolean(resume && focusedId && focusedId === resumeFocusId) && windowFocused && !modalOpen;
  // Episodes rarely carry their own trailer: borrow the show's, fetched once the card is focused.
  const ownGuid = resume ? trailerGuidIdForMediaItem(resume.item) : null;
  const resumeId = resume?.id ?? null;
  const needsShowGuid = Boolean(resume?.item.type === 'episode' && !ownGuid && trailerActive &&
    showGuid?.id !== resumeId);
  useEffect(() => {
    if (!needsShowGuid || !resumeId) return;
    const controller = new AbortController();
    const clientId = sessionStore.getOrCreateClientId();
    void serverApi.fetchShowHeader(server, clientId, resumeId, controller.signal).then((header) => {
      if (!controller.signal.aborted) {
        setShowGuid({ id: resumeId, guid: trailerGuidIdForMediaItem(metadataToMediaItem(header.metadata)) });
      }
    }).catch(() => {});
    return () => controller.abort();
  }, [needsShowGuid, resumeId, server, serverApi, sessionStore]);

  const shown = hero ?? fallback;
  if (!shown) return null;
  const showsResume = Boolean(resume && shown.item.ratingKey === resume.item.ratingKey);
  const trailerGuid = ownGuid ?? (showGuid && showGuid.id === resumeId ? showGuid.guid : null);
  const item = shown.item;
  const title = itemPrimaryTitle(item);
  return (
    <div className="home-hero" aria-hidden="true">
      <div className="home-hero-art">
        <PlexBackdrop imagePath={heroArtPath(shown)} server={server} scrim="hero"
          trailerGuidId={showsResume ? trailerGuid : null} trailerTargetKey={resumeId}
          trailerActive={showsResume && trailerActive} />
      </div>
      <div className="home-hero-text">
        <div key={`${item.ratingKey}:${shown.reason ?? ''}`} className="home-hero-swap">
          <span className="home-hero-title">
            <TitleArt title={title} logoUrl={homeArtUrl(server, item.clearLogoPath, HOME_LOGO_SIZE)} />
          </span>
          {(shown.reason || shown.line) && (
            <p className="home-hero-line">
              {shown.reason && <span className="home-hero-reason">{shown.reason}</span>}
              {shown.reason && shown.line && <span className="home-hero-sep">|</span>}
              {shown.line}
            </p>
          )}
          {shown.synopsis && <p className="home-hero-synopsis">{shown.synopsis}</p>}
          {shown.hint && (
            <p className="home-hero-hint">{shown.hint === 'resume' ? homeCopy.hintResume : homeCopy.hintPick}</p>
          )}
        </div>
      </div>
    </div>
  );
}
