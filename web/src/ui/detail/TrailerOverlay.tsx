import { useCallback, useEffect, useRef, useState } from 'react';
import { useAppServices } from '../../services/appServices';
import { focusElement } from '../../nav/spatialNav';
import { KitButton } from '../kit/Controls';
import { ChevronLeftIcon, CloseIcon, PauseIcon } from '../kit/Icons';
import { PlexSpinner } from '../kit/Loading';
import { TrailerPlayer } from '../kit/trailerPlayer';

interface TrailerOverlayProps {
  open: boolean;
  title: string;
  discoverId: string | null;
  onDismiss: () => void;
}

/**
 * Full-screen unmuted trailer overlay using K1's TrailerPlayer (CONCEPT 4.7).
 * OK/Enter/Space/Click pauses or resumes; Back/Escape stops immediately and restores focus.
 */
export function TrailerOverlay({ open, title, discoverId, onDismiss }: TrailerOverlayProps) {
  const { trailerService, sessionStore } = useAppServices();
  const rootRef = useRef<HTMLDivElement | null>(null);
  const videoRef = useRef<HTMLVideoElement | null>(null);
  const playerRef = useRef<TrailerPlayer | null>(null);
  const returnFocusRef = useRef<HTMLElement | null>(null);

  const [loading, setLoading] = useState(true);
  const [unavailable, setUnavailable] = useState(false);
  const [paused, setPaused] = useState(false);

  if (playerRef.current === null) {
    playerRef.current = new TrailerPlayer();
  }

  const closeOverlay = useCallback(() => {
    playerRef.current?.stop();
    onDismiss();
  }, [onDismiss]);

  useEffect(() => {
    if (open) {
      returnFocusRef.current = document.activeElement as HTMLElement | null;
      return;
    }
    playerRef.current?.stop();
    const prev = returnFocusRef.current;
    returnFocusRef.current = null;
    if (prev && prev.isConnected) {
      prev.focus({ preventScroll: true });
    }
  }, [open]);

  useEffect(() => {
    const el = rootRef.current;
    if (!open || !el) return;
    const onDismissEvent = () => closeOverlay();
    el.addEventListener('reelhouse:dismiss', onDismissEvent);
    return () => el.removeEventListener('reelhouse:dismiss', onDismissEvent);
  }, [open, closeOverlay]);

  useEffect(() => {
    if (!open) return;
    const player = playerRef.current!;
    player.attach(videoRef.current);

    let cancelled = false;
    setLoading(true);
    setUnavailable(false);
    setPaused(false);

    const authToken = sessionStore.getState().authToken;
    const clientId = sessionStore.getOrCreateClientId();
    const id = discoverId?.trim() || null;

    if (!authToken || !id) {
      setLoading(false);
      setUnavailable(true);
      return () => {
        player.stop();
      };
    }

    const playFallback = async () => {
      const mp4 = await trailerService.resolveMp4Fallback(id, authToken, clientId);
      if (cancelled) return;
      if (!mp4) {
        setLoading(false);
        setUnavailable(true);
        return;
      }
      await player.play(mp4, authToken, {
        muted: false,
        onFirstFrame: () => {
          if (!cancelled) setLoading(false);
        },
        onEnded: () => {
          if (!cancelled) closeOverlay();
        },
        onError: () => {
          if (!cancelled) {
            setLoading(false);
            setUnavailable(true);
          }
        },
      });
    };

    void trailerService
      .resolveTrailer(id, authToken, clientId)
      .then((source) => {
        if (cancelled) return;
        if (!source) {
          setLoading(false);
          setUnavailable(true);
          return;
        }
        return player.play(source, authToken, {
          muted: false,
          onFirstFrame: () => {
            if (!cancelled) setLoading(false);
          },
          onEnded: () => {
            if (!cancelled) closeOverlay();
          },
          onError: () => {
            if (cancelled) return;
            if (source.kind === 'hls') {
              void playFallback();
            } else {
              setLoading(false);
              setUnavailable(true);
            }
          },
        });
      })
      .catch(() => {
        if (!cancelled) {
          setLoading(false);
          setUnavailable(true);
        }
      });

    return () => {
      cancelled = true;
      player.stop();
    };
  }, [open, discoverId, sessionStore, trailerService, closeOverlay]);

  useEffect(() => {
    if (!open) return;
    const target = unavailable
      ? rootRef.current?.querySelector<HTMLElement>('[data-focus-id="trailer-back"]') ?? null
      : rootRef.current?.querySelector<HTMLElement>('[data-focus-id="trailer-surface"]') ?? null;
    if (target) focusElement(target, { scroll: false });
  }, [open, unavailable]);

  useEffect(() => {
    const player = playerRef.current;
    return () => {
      player?.dispose();
    };
  }, []);

  if (!open) return null;

  const togglePlay = () => {
    if (loading || unavailable) return;
    const video = videoRef.current;
    if (!video) return;
    playerRef.current?.togglePlayPause();
    setPaused(!video.paused);
  };

  return (
    <div
      ref={rootRef}
      className="trailer-overlay"
      data-focus-modal="true"
      role="dialog"
      aria-modal="true"
      aria-label={`${title} trailer`}
      onKeyDown={(e) => {
        if (e.key === 'Escape' || e.key === 'Backspace') {
          e.preventDefault();
          e.stopPropagation();
          closeOverlay();
        } else if (e.key === ' ' || (e.key === 'Enter' && e.target === e.currentTarget)) {
          e.preventDefault();
          togglePlay();
        }
      }}
    >
      <video
        ref={videoRef}
        className="trailer-overlay-video"
        playsInline
        onPlay={() => setPaused(false)}
        onPause={() => setPaused(true)}
        onClick={togglePlay}
      />

      <button
        type="button"
        className="trailer-overlay-surface"
        data-focusable="true"
        data-focus-id="trailer-surface"
        aria-label={paused ? 'Resume trailer' : 'Pause trailer'}
        onClick={togglePlay}
      />

      <div className={`trailer-overlay-top${loading || paused || unavailable ? ' is-visible' : ''}`}>
        <span className="t-title-large">{title} · Trailer</span>
        <button
          type="button"
          className="kit-panel-close"
          data-focusable="true"
          data-focus-id="trailer-close"
          aria-label="Close trailer"
          onClick={closeOverlay}
        >
          <CloseIcon />
        </button>
      </div>

      {loading && (
        <div className="trailer-overlay-center">
          <PlexSpinner size={40} strokeWidth={3} label="Starting trailer" />
          <div className="t-body-large" style={{ color: 'var(--muted-aa)' }}>
            Starting trailer…
          </div>
        </div>
      )}

      {unavailable && (
        <div className="trailer-overlay-center">
          <div className="t-headline-medium">Trailer unavailable</div>
          <KitButton
            label="Back to title"
            icon={<ChevronLeftIcon />}
            variant="primary"
            focusId="trailer-back"
            onClick={closeOverlay}
          />
        </div>
      )}

      {!loading && !unavailable && paused && (
        <>
          <div className="trailer-overlay-pause-badge" aria-hidden="true">
            <PauseIcon />
          </div>
          <div className="trailer-overlay-hint t-label-medium">
            Press Enter or Space to resume · Escape to close
          </div>
        </>
      )}
    </div>
  );
}
