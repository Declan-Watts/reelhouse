import { useEffect, useLayoutEffect, useRef, useState, type CSSProperties, type PointerEvent, type ReactNode, type RefObject } from 'react';
import { buildTranscodePhotoUrl, type PlexMetadataDto, type PlexPartDto, type SelectedServer } from '../../data/plexModels';
import { previewThumbnailUrl } from '../../data/playbackMetadata';
import { BadgesRow } from '../kit/BadgesRow';
import { KitButton } from '../kit/Controls';
import { FallbackTile } from '../kit/FallbackTile';
import { OptionRow } from '../kit/OptionsSheet';
import { useReducedMotion } from '../kit/reducedMotion';
import {
  AudioSubsIcon, Back10Icon, ChaptersIcon, ChevronLeftIcon, EpisodesIcon, Forward10Icon,
  FullscreenIcon, InfoIcon, MoreIcon, NextIcon, PauseIcon, PlayIcon, QualityIcon, StartOverIcon, VolumeIcon,
} from '../kit/Icons';
import { formatEndsAt, formatEpisodeCode, formatEpisodeJoined, formatPosition, formatRemainingPosition, formatRuntime,
  playingInSeconds } from '../kit/vocabulary';
import { playerBadges } from './playerDetails';
import { PlayerCopy } from './playerCopy';
import { nearChapterBreaks, playerMoreItems, trackSegments, type PlayerMoreItem } from './playerLayout';
import type { PlayerPanel } from './PlayerPanels';
import { scrubMultiplier, type HeldSeek } from './playbackSeek';

interface PlayerHudProps {
  item: PlexMetadataDto;
  server: SelectedServer;
  part: PlexPartDto | null;
  audioId: number | null;
  position: number;
  duration: number;
  buffered: number;
  sliderRef: RefObject<HTMLInputElement | null>;
  scrub: HeldSeek | null;
  dragOrigin?: number;
  visible: boolean;
  hasNext: boolean;
  playing: boolean;
  fullscreen: boolean;
  moreOpen: boolean;
  onMoreOpen: (open: boolean) => void;
  onBack: () => void;
  onPlay: () => void;
  onSeekBy: (amount: number) => void;
  onStartOver: () => void;
  onNext: () => void;
  onPanel: (panel: PlayerPanel, trigger: HTMLButtonElement) => void;
  onFullscreen: () => void;
  onSliderDown: (event: PointerEvent<HTMLInputElement>) => void;
  onSliderUp: (event: PointerEvent<HTMLInputElement>) => void;
  onSliderInput: (position: number) => void;
  onSliderCancel: () => void;
  onSliderBlur: () => void;
}

function Control({ label, icon, onClick, className = '', focusId, pressed }: {
  label: string;
  icon: ReactNode;
  onClick: (button: HTMLButtonElement) => void;
  className?: string;
  focusId?: string;
  pressed?: boolean;
}) {
  return <button type="button" className={`player-hud-action ${className}`} data-focusable="true" aria-label={label}
    data-focus-id={focusId} aria-expanded={pressed} title={label} onClick={(event) => onClick(event.currentTarget)}>
    {icon}
    <span>{label}</span>
  </button>;
}

const moreLabels: Record<PlayerMoreItem, string> = {
  chapters: PlayerCopy.CHAPTERS, episodes: PlayerCopy.EPISODES, quality: PlayerCopy.QUALITY,
  info: PlayerCopy.INFO, volume: PlayerCopy.VOLUME, 'start-over': PlayerCopy.START_OVER,
};
const moreIcons: Record<PlayerMoreItem, ReactNode> = {
  chapters: <ChaptersIcon />, episodes: <EpisodesIcon />, quality: <QualityIcon />,
  info: <InfoIcon />, volume: <VolumeIcon />, 'start-over': <StartOverIcon />,
};

/**
 * P12 two-row HUD: title block, the bar and times, then one control row with Play at the centre and a
 * quiet labelled group on the right. While a scrub is held the title fades and a large preview frame
 * (or a big time and chapter name) takes its place.
 */
export function PlayerHud({
  item, server, part, audioId, position, duration, buffered, sliderRef, scrub, dragOrigin,
  visible, hasNext, playing, fullscreen, moreOpen, onMoreOpen, onBack, onPlay, onSeekBy, onStartOver,
  onNext, onPanel, onFullscreen, onSliderDown, onSliderUp, onSliderInput, onSliderCancel, onSliderBlur,
}: PlayerHudProps) {
  const moreRef = useRef<HTMLButtonElement>(null);
  const menuRef = useRef<HTMLDivElement>(null);
  const chapters = item.chapters ?? [];
  const chapterIndex = chapters.reduce((latest, chapter, index) => chapter.startTimeOffset <= position ? index : latest, -1);
  const chapter = chapters[chapterIndex];
  const chapterName = chapter && (chapter.tag || `Chapter ${chapterIndex + 1}`);
  const title = item.grandparentTitle ?? item.title;
  const isEpisode = item.type === 'episode';
  const subline = [isEpisode ? formatEpisodeJoined(formatEpisodeCode(item.parentIndex, item.index), item.title) : item.year,
    chapterName].filter(Boolean).join(' · ');
  const remaining = Math.max(0, duration - position);
  const endsAt = new Date(Date.now() + remaining);
  const is24Hour = !new Intl.DateTimeFormat(undefined, { hour: 'numeric' }).resolvedOptions().hour12;
  const fraction = (time: number) => duration > 0 ? Math.min(1, Math.max(0, time / duration)) : 0;
  const percent = (time: number) => `${fraction(time) * 100}%`;
  const origin = scrub?.origin ?? dragOrigin;
  const scrubbing = origin !== undefined;
  // Gaps follow the playhead a minute at a time.
  const minute = Math.floor(position / 60_000);
  const segments = trackSegments(nearChapterBreaks(chapters.map((c) => c.startTimeOffset), minute * 60_000, duration), duration);
  const moreItems = playerMoreItems(chapters.length > 0, isEpisode && !!item.grandparentRatingKey);

  useLayoutEffect(() => {
    if (moreOpen) menuRef.current?.querySelector<HTMLButtonElement>('button')?.focus({ preventScroll: true });
  }, [moreOpen]);

  const choose = (choice: PlayerMoreItem) => {
    const trigger = moreRef.current;
    onMoreOpen(false);
    if (choice === 'start-over') {
      onStartOver();
      trigger?.focus({ preventScroll: true });
    } else if (trigger) onPanel(choice, trigger);
  };

  return (
    <div className={`player-overlay${visible ? '' : ' is-hidden'}${scrubbing ? ' is-scrubbing' : ''}`} inert={!visible}>
      <header className="player-top-bar">
        {/* Web keeps a visible Back for the mouse; it is never in the D-pad order. */}
        <button type="button" className="player-hud-action player-icon-only player-back" aria-label="Back" title="Back"
          tabIndex={-1} onClick={onBack}><ChevronLeftIcon /></button>
        <div className="player-phone-title"><strong>{title}</strong>{subline && <small>{subline}</small>}</div>
      </header>
      <div className="player-controls-bottom">
        <div className="player-title-slot">
          <div className="player-hud-title">
            <div><h1>{title}</h1>{subline && <p>{subline}</p>}</div>
            <BadgesRow mediaBadges={playerBadges(item, audioId)} />
          </div>
          {scrubbing && <ScrubPreview item={item} server={server} part={part} position={position}
            fraction={fraction(position)} chapterName={chapterName} />}
          {scrub && <div className="player-holding">
            {PlayerCopy.holding(scrub.key === 'ArrowRight' ? 1 : -1, scrubMultiplier(scrub.lastStep - scrub.startedAt))}
          </div>}
        </div>
        <div className={`player-timeline${scrubbing ? ' is-scrubbing' : ''}`}>
          <div className="player-timeline-art" aria-hidden="true">
            {segments.map(([from, to]) => {
              const span = Math.max(1, to - from);
              const fill = (time: number) => `${Math.min(1, Math.max(0, (time - from) / span)) * 100}%`;
              // 3 px gaps at the nearby chapter breaks (P12: chapters are gaps, only near the playhead).
              const cuts = (from > 0 ? 1 : 0) + (to < duration ? 1 : 0);
              return <i key={from} className="player-segment" style={{
                left: `calc(${percent(from)} + ${from > 0 ? 'var(--seg-gap) / 2' : '0px'})`,
                width: `calc(${(fraction(to) - fraction(from)) * 100}% - ${cuts} * var(--seg-gap) / 2)`,
              }}>
                <b className="player-buffered" style={{ width: fill(buffered) }} />
                <b className="player-played" style={{ width: fill(position) }} />
              </i>;
            })}
            {scrubbing && <i className="player-ghost" style={{ left: percent(origin) }} />}
            <i className="player-playhead" style={{ left: percent(position) }} />
          </div>
          <input ref={sliderRef} aria-label="Seek" aria-valuetext={`${formatPosition(position)}${chapterName ? ` · ${chapterName}` : ''}`}
            className="player-seek-input" type="range" min={0} max={duration || 1} step={1}
            value={Math.min(position, duration || 1)} disabled={!duration}
            onPointerDown={onSliderDown} onPointerUp={onSliderUp} onPointerCancel={onSliderCancel}
            onLostPointerCapture={onSliderCancel}
            onChange={(event) => onSliderInput(event.currentTarget.valueAsNumber)} onBlur={onSliderBlur} />
        </div>
        <div className="player-time-readout">
          <b>{formatPosition(position)}</b>
          {duration > 0 && <>
            <span className="player-ends-at">{formatEndsAt(endsAt.getHours(), endsAt.getMinutes(), is24Hour)}</span>
            <b>{formatRemainingPosition(remaining)}</b>
          </>}
        </div>
        <div className="player-controls-row">
          <span aria-hidden="true" />
          <div className="player-transport">
            <Control className="player-icon-only player-ten" label={PlayerCopy.BACK_10} icon={<Back10Icon />} onClick={() => onSeekBy(-10_000)} />
            <Control className="player-icon-only player-play-control" focusId="player-play" label={playing ? PlayerCopy.PAUSE : PlayerCopy.PLAY}
              icon={playing ? <PauseIcon /> : <PlayIcon />} onClick={onPlay} />
            <Control className="player-icon-only player-ten" label={PlayerCopy.FORWARD_10} icon={<Forward10Icon />} onClick={() => onSeekBy(10_000)} />
          </div>
          <div className="player-actions">
            <Control label={PlayerCopy.AUDIO_SUBTITLES} icon={<AudioSubsIcon />} onClick={(button) => onPanel('tracks', button)} />
            {hasNext && <Control label={PlayerCopy.NEXT_EPISODE} icon={<NextIcon />} onClick={onNext} />}
            <span className="player-more-anchor">
              <button ref={moreRef} type="button" className="player-hud-action player-more" data-focusable="true"
                aria-haspopup="menu" aria-expanded={moreOpen} onClick={() => onMoreOpen(!moreOpen)}>
                <MoreIcon /><span>{PlayerCopy.MORE}</span>
              </button>
              {moreOpen && <div ref={menuRef} className="player-more-menu" role="menu" aria-label={PlayerCopy.MORE}>
                {moreItems.map((choice) => <OptionRow key={choice} item={{
                  id: `more-${choice}`, label: moreLabels[choice], icon: moreIcons[choice], onClick: () => choose(choice),
                }} />)}
              </div>}
            </span>
            <Control className="player-icon-only player-fullscreen" label={fullscreen ? PlayerCopy.EXIT_FULL_SCREEN : PlayerCopy.FULL_SCREEN}
              icon={<FullscreenIcon />} onClick={onFullscreen} />
          </div>
          {scrub && <div className="player-scrub-hints" aria-hidden="true">
            <span><kbd>OK</kbd>{PlayerCopy.playFrom(formatPosition(scrub.positionMs))}</span>
            <span><kbd>Back</kbd>{PlayerCopy.returnTo(formatPosition(scrub.origin))}</span>
          </div>}
        </div>
      </div>
    </div>
  );
}

/** Large frame above the playhead. Loads only once the target rests 150 ms; while held only time and thumb move. */
function ScrubPreview({ item, server, part, position, fraction, chapterName }: {
  item: PlexMetadataDto;
  server: SelectedServer;
  part: PlexPartDto | null;
  position: number;
  fraction: number;
  chapterName?: string;
}) {
  const [rested, setRested] = useState(position);
  useEffect(() => {
    const timer = window.setTimeout(() => setRested(position), 150);
    return () => window.clearTimeout(timer);
  }, [position]);
  const bif = part ? previewThumbnailUrl(server, part, rested) : null;
  const restedChapter = (item.chapters ?? []).filter((c) => c.startTimeOffset <= rested).at(-1);
  const photo = bif ?? (restedChapter?.thumb
    ? buildTranscodePhotoUrl(server.baseUrl, restedChapter.thumb, server.accessToken, 800, 450) : null);
  return <div className={`player-preview${photo ? '' : ' is-text-only'}`} aria-hidden="true"
    style={{ '--preview-at': fraction } as CSSProperties}>
    {photo && <div className="player-preview-frame"><img src={photo} alt="" /></div>}
    <strong>{formatPosition(position)}</strong>
    {chapterName && <span>{chapterName}</span>}
  </div>;
}

interface UpNextContent {
  episode: PlexMetadataDto | null;
  ended: boolean;
  seconds: number | null;
  autoplay: boolean;
}

export function UpNext({ server, content, hud, onPlay, onWatchCredits, onExit, onRestoreFocus }: {
  server: SelectedServer;
  content: UpNextContent | null;
  hud: boolean;
  onPlay: () => void;
  onWatchCredits: () => void;
  onExit: () => void;
  onRestoreFocus: () => void;
}) {
  const ref = useRef<HTMLElement>(null);
  const lastVisible = useRef<UpNextContent | null>(null);
  const [exited, setExited] = useState(false);
  const [failedThumb, setFailedThumb] = useState<string | null>(null);
  const reduced = useReducedMotion();
  const shown = content ?? (!reduced && !exited ? lastVisible.current : null);
  const active = content !== null;

  useLayoutEffect(() => {
    if (content) {
      lastVisible.current = content;
      setExited(false);
    }
  }, [content]);
  useLayoutEffect(() => {
    if (active) {
      ref.current?.querySelector('button')?.focus({ preventScroll: true });
    } else if (lastVisible.current) {
      onRestoreFocus();
    }
  }, [active, content?.ended, content?.episode?.ratingKey, onRestoreFocus]);

  if (!shown) return null;
  const { episode, ended, seconds, autoplay } = shown;
  const thumb = episode?.thumb ? buildTranscodePhotoUrl(server.baseUrl, episode.thumb, server.accessToken, 300, 168) : null;
  const meta = [formatRuntime(episode?.duration ?? 0), seconds !== null ? playingInSeconds(seconds) : null].filter(Boolean).join(' · ');
  return (
    <aside ref={ref}
      className={`player-up-next${hud ? ' above-hud' : ''}${active ? '' : ' is-exiting'}`}
      aria-label={PlayerCopy.UP_NEXT}
      inert={!active} aria-hidden={!active || undefined}
      onAnimationEnd={(event) => {
        if (!active && event.target === event.currentTarget) setExited(true);
      }}>
      {episode ? <>
        <div className="player-up-next-head">
          <div className="player-up-next-art">
            {thumb && thumb !== failedThumb
              ? <img src={thumb} alt="" onError={() => setFailedThumb(thumb)} />
              : <FallbackTile title={episode.title} showText={false} />}
          </div>
          <div>
            <p>{PlayerCopy.upNextLine(formatEpisodeCode(episode.parentIndex, episode.index))}</p>
            <h3 className="clamp-2">{episode.title}</h3>
            {meta && <p>{meta}</p>}
          </div>
        </div>
        {seconds !== null
          ? <div className="player-drain" role="timer" aria-label={playingInSeconds(seconds)}>
            <i key={seconds} style={{ '--drain-from': seconds / 10, '--drain-to': Math.max(0, seconds - 1) / 10 } as CSSProperties} />
          </div>
          : <p className="player-up-next-note">{autoplay ? PlayerCopy.CHOOSE_NEXT : PlayerCopy.AUTOPLAY_OFF}</p>}
      </> : <h2>{PlayerCopy.UP_NEXT}</h2>}
      <div className="player-up-next-actions">
        {episode && <KitButton label={PlayerCopy.PLAY_NEXT} icon={<PlayIcon />} variant="primary" className="player-play-next" onClick={onPlay} />}
        {!ended && <KitButton label={PlayerCopy.WATCH_CREDITS} onClick={onWatchCredits} />}
        <KitButton label={PlayerCopy.BACK_TO_SHOW} onClick={onExit} />
      </div>
    </aside>
  );
}

/** "Still watching?" after three in a row: one opaque card over one flat dim layer. */
export function StillWatching({ episodes, show, onKeepWatching, onExit }: {
  episodes: number;
  show?: string | null;
  onKeepWatching: () => void;
  onExit: () => void;
}) {
  const ref = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    ref.current?.querySelector('button')?.focus({ preventScroll: true });
  }, []);
  return <div className="player-still-watching" role="dialog" aria-label={PlayerCopy.STILL_WATCHING}>
    <div ref={ref} className="player-still-card">
      <h2>{PlayerCopy.STILL_WATCHING}</h2>
      <p>{PlayerCopy.stillWatchingBody(episodes, show)}</p>
      <div className="player-up-next-actions">
        <KitButton label={PlayerCopy.KEEP_WATCHING} icon={<PlayIcon />} variant="primary" onClick={onKeepWatching} />
        <KitButton label={PlayerCopy.BACK_TO_SHOW} onClick={onExit} />
      </div>
    </div>
  </div>;
}
