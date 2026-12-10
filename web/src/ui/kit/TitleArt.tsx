import { useCallback, useEffect, useState } from 'react';

/** How long a title slot may stay empty waiting for logo art before it settles on the text. */
export const TITLE_LOGO_TIMEOUT_MS = 700;
/** Title and Detail pages: the whole page is arriving and their bigger logo is rarely cached yet. */
export const TITLE_PAGE_LOGO_TIMEOUT_MS = 1500;

/** What a title slot shows: `nothing` until the first answer, then it never changes. */
export type TitleArtShown = 'nothing' | 'logo' | 'text';
export type TitleArtEvent = 'no-logo' | 'logo-decoded' | 'logo-failed' | 'timed-out';

/** Logo URLs decoded this session: they show on the first frame with no fade. */
const decodedLogos = new Set<string>();
const warmingLogos = new Set<string>();

/** The slot's first frame: text right away only when we already know the item has no logo. */
export function initialTitleArt(logoUrl: string | null | undefined, logoKnown: boolean): TitleArtShown {
  if (logoUrl && decodedLogos.has(logoUrl)) return 'logo';
  return logoKnown && !logoUrl?.trim() ? 'text' : 'nothing';
}

/**
 * First answer wins: once the slot shows the logo or the text it stays that way for this mount, so
 * a title never switches between the two (owner, R4: no flicker).
 */
export function nextTitleArt(current: TitleArtShown, event: TitleArtEvent): TitleArtShown {
  if (current !== 'nothing') return current;
  return event === 'logo-decoded' ? 'logo' : 'text';
}

/** Loads and decodes title logos ahead of time so their slots show them at once. */
export function warmTitleLogos(urls: ReadonlyArray<string | null | undefined>) {
  if (typeof Image === 'undefined') return;
  for (const url of urls) {
    if (!url || decodedLogos.has(url) || warmingLogos.has(url)) continue;
    warmingLogos.add(url);
    const image = new Image();
    image.decoding = 'async';
    image.src = url;
    image.decode()
      .then(() => { decodedLogos.add(url); })
      .catch(() => {})
      .finally(() => { warmingLogos.delete(url); });
  }
}

interface TitleArtProps {
  title: string;
  logoUrl?: string | null;
  /** False while the item's metadata (and so whether it has a logo) is still loading. */
  logoKnown?: boolean;
  className?: string;
  /** How long to wait for the logo before showing the text. */
  timeoutMs?: number;
}

interface Slot {
  shown: TitleArtShown;
  /** The logo URL that decoded, kept so a later metadata refresh never reloads it to blank. */
  url: string | null;
  instant: boolean;
}

/**
 * A title as its studio logo (clearLogo) when it has one, otherwise in the app font, in a slot that
 * keeps its size. With a logo the slot stays empty until the logo has decoded, then fades it in
 * (instant when already decoded); a failed or slow logo (TITLE_LOGO_TIMEOUT_MS) shows the text
 * instead. Logos fit inside the slot, bottom left, never cropped.
 */
export function TitleArt(props: TitleArtProps) {
  // State belongs to one title: a slot reused for another title starts over.
  return <TitleArtSlot key={props.title} {...props} />;
}

function TitleArtSlot({ title, logoUrl = null, logoKnown = true, className, timeoutMs = TITLE_LOGO_TIMEOUT_MS }: TitleArtProps) {
  const [slot, setSlot] = useState<Slot>(() => {
    const shown = initialTitleArt(logoUrl, logoKnown);
    return { shown, url: shown === 'logo' ? logoUrl : null, instant: true };
  });
  const settle = useCallback((event: TitleArtEvent, url: string | null = null, instant = false) => {
    setSlot((current) => {
      const shown = nextTitleArt(current.shown, event);
      return shown === current.shown ? current : { shown, url: shown === 'logo' ? url : null, instant };
    });
  }, []);

  useEffect(() => {
    const timer = window.setTimeout(() => settle('timed-out'), timeoutMs);
    return () => window.clearTimeout(timer);
  }, [settle, timeoutMs]);
  useEffect(() => {
    if (logoKnown && !logoUrl) settle('no-logo');
  }, [logoKnown, logoUrl, settle]);

  const src = slot.url ?? (slot.shown === 'nothing' ? logoUrl : null);
  const decoded = useCallback((url: string, instant: boolean) => {
    decodedLogos.add(url);
    settle('logo-decoded', url, instant);
  }, [settle]);
  // An image already in the browser's memory cache is complete before React can attach onLoad.
  const imgRef = useCallback((node: HTMLImageElement | null) => {
    if (node && src && node.complete && node.naturalWidth > 0) decoded(src, true);
  }, [decoded, src]);

  return (
    <div className={`kit-title-art${className ? ` ${className}` : ''}`} data-shown={slot.shown}>
      {slot.shown === 'text' && <span className="t-display-medium clamp-2">{title}</span>}
      {slot.shown === 'nothing' && <span className="kit-title-art-label">{title}</span>}
      {slot.shown !== 'text' && src && (
        <img
          ref={imgRef}
          src={src}
          alt={slot.shown === 'logo' ? title : ''}
          decoding="async"
          className={`kit-title-art-logo${slot.shown === 'logo' ? ' is-shown' : ''}${slot.instant ? ' is-instant' : ''}`}
          onLoad={() => decoded(src, false)}
          onError={() => settle('logo-failed')}
        />
      )}
    </div>
  );
}
