import {
  useEffect, useRef, useState, type CSSProperties, type MouseEvent as ReactMouseEvent, type RefObject,
} from 'react';
import { itemPrimaryTitle, itemProgressFraction, type MediaItem, type SelectedServer } from '../../data/plexModels';
import { TitleArt } from '../kit/TitleArt';
import { InfoIcon, PlayIcon } from '../kit/Icons';
import { KitBadge } from '../kit/KitBadge';
import { homeCopy } from './homeCopy';
import {
  bandArtSize, bandFocusKey, bandResumeLine, homeEpisodeCode, homeTimeLeft, type BandCard, type TonightBand,
} from './tonightBand';
import { homeArtUrl } from './useHomeData';

const RESIZE_SETTLE_MS = 200;

/** Band card art sizes for this window (update after a resize settles). */
function useBandArtSizes() {
  const measure = () => {
    const dpr = window.devicePixelRatio || 1;
    return { resume: bandArtSize(window.innerWidth, true, dpr), pick: bandArtSize(window.innerWidth, false, dpr) };
  };
  const [sizes, setSizes] = useState(measure);
  useEffect(() => {
    let timer = 0;
    const onResize = () => {
      window.clearTimeout(timer);
      timer = window.setTimeout(() => setSizes((current) => {
        const next = measure();
        const same = next.resume.width === current.resume.width && next.pick.width === current.pick.width;
        return same ? current : next;
      }), RESIZE_SETTLE_MS);
    };
    window.addEventListener('resize', onResize);
    return () => { window.clearTimeout(timer); window.removeEventListener('resize', onResize); };
  }, []);
  return sizes;
}

interface TonightBandProps {
  band: TonightBand;
  server: SelectedServer;
  focusId: (key: string) => string;
  onPlay: (card: BandCard) => void;
  onOpen: (item: MediaItem) => void;
  onOptions: (card: BandCard) => void;
}

/**
 * H1 Tonight band, Google TV style (web mirror of TV `TonightBandHeader`): a labelled row of small
 * landscape cards low in the header. Every card is ONE focus stop: Enter plays; the options key opens
 * Details on a pick and the Continue Watching options on the resume card. A hovered pick shows Play
 * and Details buttons for the mouse (out of the keyboard order). The hero above shows the focused
 * card's title, reason and synopsis, and owns the backdrop.
 */
export function TonightBandView({ band, server, focusId, onPlay, onOpen, onOptions }: TonightBandProps) {
  const artSizes = useBandArtSizes();
  if (band.cards.length === 0) return null;
  return (
    <section className="home-band" aria-label={homeCopy.bandLabel}>
      <h2 className="home-band-label">{homeCopy.bandLabel}</h2>
      <div className="home-band-cards" data-focus-row="home-band">
        {band.cards.map((card) => card.resume ? (
          <ResumeCard key={card.id} card={card} server={server} focusId={focusId(bandFocusKey(card))}
            artSize={artSizes.resume}
            onPlay={() => onPlay(card)} onOptions={() => onOptions(card)} />
        ) : (
          <PickCard key={card.id} card={card} server={server} artSize={artSizes.pick}
            focusId={focusId(bandFocusKey(card))}
            onPlay={() => onPlay(card)} onDetails={() => onOpen(card.item)}
            onOptions={() => onOptions(card)} />
        ))}
      </div>
    </section>
  );
}

type ArtSize = { width: number; height: number };

/** Runs `handler` when spatial nav's options key (Menu, Shift+F10, M, I) fires on `ref`. */
function useOptionsKey(ref: RefObject<HTMLElement | null>, handler: (() => void) | undefined) {
  useEffect(() => {
    const element = ref.current;
    if (!element || !handler) return;
    const listener = () => handler();
    element.addEventListener('reelhouse:open-options', listener);
    return () => element.removeEventListener('reelhouse:open-options', listener);
  }, [handler, ref]);
}

/** Home title logos share one size, so the band, Continue cards and the hero reuse one download. */
export const HOME_LOGO_SIZE = { width: 420, height: 126 };

function BandTitle({ item, server }: { item: MediaItem; server: SelectedServer }) {
  return (
    <span className="home-band-title">
      <TitleArt title={itemPrimaryTitle(item)} logoUrl={homeArtUrl(server, item.clearLogoPath, HOME_LOGO_SIZE)} />
    </span>
  );
}

function ResumeCard({ card, server, focusId, artSize, onPlay, onOptions }: {
  card: BandCard;
  server: SelectedServer;
  focusId: string;
  artSize: ArtSize;
  onPlay: () => void;
  onOptions?: () => void;
}) {
  const button = useRef<HTMLButtonElement>(null);
  useOptionsKey(button, onOptions);
  const item = card.item;
  const line = bandResumeLine(item);
  const image = homeArtUrl(server, item.landscapePath ?? item.artPath, artSize);
  const progress = Math.min(1, Math.max(0, itemProgressFraction(item)));
  return (
    <button ref={button} type="button" className="media-card-frame home-band-card is-resume"
      data-band-card={card.id} data-focusable="true" data-focus-id={focusId}
      data-has-options={onOptions ? 'true' : undefined}
      aria-label={`${itemPrimaryTitle(item)}, ${line}`} onClick={onPlay}>
      {image && <img className="home-band-art" src={image} alt="" decoding="async" />}
      <span className="home-band-shade" aria-hidden="true" />
      <KitBadge className="home-band-badge" label={card.reason} />
      <span className="home-band-body"><BandTitle item={item} server={server} /></span>
      {progress > 0 && (
        <span className="home-continue-bar home-band-bar" aria-hidden="true">
          <i style={{ '--p': progress } as CSSProperties} />
        </span>
      )}
    </button>
  );
}

function PickCard({ card, server, artSize, focusId, onPlay, onDetails, onOptions }: {
  card: BandCard;
  server: SelectedServer;
  artSize: ArtSize;
  focusId: string;
  onPlay: () => void;
  onDetails: () => void;
  onOptions: () => void;
}) {
  const frame = useRef<HTMLDivElement>(null);
  useOptionsKey(frame, onOptions);
  const item = card.item;
  const title = itemPrimaryTitle(item);
  const playLabel = item.viewOffsetMs > 0 ? homeCopy.resume : homeCopy.play;
  const image = homeArtUrl(server, item.landscapePath ?? item.artPath, artSize);
  // The card is the one stop (Enter plays via spatial nav's click). The inner buttons are for the
  // mouse only: tabIndex -1 and no data-focusable, so neither Tab nor the arrows land on them.
  const mouseOnly = (action: () => void) => (event: ReactMouseEvent) => {
    event.stopPropagation();
    action();
  };
  return (
    <div ref={frame} role="button" tabIndex={0} className="media-card-frame home-band-card is-pick"
      data-band-card={card.id} data-focusable="true" data-focus-id={focusId} data-has-options="true"
      aria-label={`${title}, ${card.reason}. ${playLabel}`} onClick={onPlay}>
      {image && <img className="home-band-art" src={image} alt="" decoding="async" />}
      <span className="home-band-shade" aria-hidden="true" />
      <span className="home-band-body"><BandTitle item={item} server={server} /></span>
      <div className="home-band-actions">
        <button type="button" className="kit-btn is-primary home-band-play" tabIndex={-1} aria-label={playLabel}
          onClick={mouseOnly(onPlay)}>
          <PlayIcon />
        </button>
        <button type="button" className="kit-btn is-secondary home-band-details" tabIndex={-1}
          aria-label={homeCopy.details} onClick={mouseOnly(onDetails)}>
          <InfoIcon />
        </button>
      </div>
    </div>
  );
}

/** Badge on a Continue Watching card: "Resume S1 E4", or "Resume" for a film. */
export function continueBadgeLabel(item: MediaItem): string {
  const code = homeEpisodeCode(item);
  return code ? `${homeCopy.resume} ${code}` : homeCopy.resume;
}

/**
 * H1 Continue Watching card (TV `HomeContinueCard`): the title (logo or app font) on the art, no caption
 * line, the Resume badge, time left and the progress strip. Enter resumes; the options key opens
 * the card options.
 */
export function HomeContinueCard({ item, server, imageUrl, focusId, onClick, onOptions }: {
  item: MediaItem;
  server: SelectedServer;
  imageUrl: string | null;
  focusId: string;
  onClick: () => void;
  onOptions?: () => void;
}) {
  const button = useRef<HTMLButtonElement>(null);
  useOptionsKey(button, onOptions);
  const title = itemPrimaryTitle(item);
  const badge = continueBadgeLabel(item);
  const left = homeTimeLeft(item);
  const progress = Math.min(1, Math.max(0, itemProgressFraction(item)));
  return (
    <button ref={button} type="button" className="media-card-frame home-band-card home-continue-card"
      data-focusable="true" data-focus-id={focusId} data-has-options={onOptions ? 'true' : undefined}
      aria-label={[title, badge, left].filter(Boolean).join(', ')} onClick={onClick}>
      {imageUrl && <img className="home-band-art" src={imageUrl} alt="" decoding="async" loading="lazy" />}
      <span className="home-band-shade" aria-hidden="true" />
      <KitBadge className="home-band-badge" label={badge} />
      <span className="home-continue-foot">
        <BandTitle item={item} server={server} />
        {left && <span className="home-continue-left">{left}</span>}
      </span>
      {progress > 0 && (
        <span className="home-continue-bar" aria-hidden="true">
          <i style={{ '--p': progress } as CSSProperties} />
        </span>
      )}
    </button>
  );
}
