import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { buildTranscodePhotoUrl, type SelectedServer } from '../../data/plexModels';
import { useAppServices, useTrailerPreviewsEnabled } from '../../services/appServices';
import { useReducedMotion } from '../kit/reducedMotion';
import { TrailerPlayer } from '../kit/trailerPlayer';

const TRAILER_DWELL_MS = 2500;
const TRAILER_OUT_MS = 300;
const BACKDROP_FADE_MS = 400;

interface PlexBackdropProps {
  imagePath: string | null | undefined;
  server: SelectedServer;
  fadeEnd?: number;
  debounceMs?: number;
  trailerGuidId?: string | null;
  trailerTargetKey?: string | null;
  trailerActive?: boolean;
  artworkIdentity?: string;
  /**
   * 'page' (default): the full-screen scrims Title and Detail use. 'hero': the Home header, which
   * draws its own left and bottom fades in home.css so the art stays clearly visible.
   */
  scrim?: 'page' | 'hero';
}

export function PlexBackdrop({
  imagePath,
  server,
  fadeEnd = 1,
  debounceMs = 0,
  trailerGuidId = null,
  trailerTargetKey = null,
  trailerActive = true,
  artworkIdentity,
  scrim = 'page',
}: PlexBackdropProps) {
  const { trailerService, sessionStore } = useAppServices();
  const [trailerPreviewsEnabled] = useTrailerPreviewsEnabled();
  const reducedMotion = useReducedMotion();

  const targetUrl = buildTranscodePhotoUrl(server.baseUrl, imagePath, server.accessToken, 1280, 720);
  const [displayedUrl, setDisplayedUrl] = useState<string | null>(targetUrl);
  const [previousUrl, setPreviousUrl] = useState<string | null>(null);
  const [loadedUrl, setLoadedUrl] = useState<string | null>(null);
  const clearPrevTimerRef = useRef<number | null>(null);

  const videoRef = useRef<HTMLVideoElement | null>(null);
  const playerRef = useRef<TrailerPlayer | null>(null);
  if (playerRef.current === null) {
    playerRef.current = new TrailerPlayer();
  }
  const [visibleDwell, setVisibleDwell] = useState<string | null>(null);
  const releaseTimer = useRef<number | null>(null);
  const lastTrailerArtwork = useRef(artworkIdentity);
  const visibleArtwork = useRef<string | undefined>(undefined);
  const [docVisible, setDocVisible] = useState<boolean>(
    () => typeof document === 'undefined' || document.visibilityState === 'visible',
  );

  useLayoutEffect(() => {
    const player = playerRef.current!;
    player.attach(videoRef.current);
    return () => {
      if (releaseTimer.current !== null) window.clearTimeout(releaseTimer.current);
      releaseTimer.current = null;
      player.dispose();
    };
  }, []);

  useEffect(() => {
    if (typeof document === 'undefined') return;
    const onVisibility = () => {
      const visible = document.visibilityState === 'visible';
      if (!visible) playerRef.current?.pause();
      setDocVisible(visible);
    };
    document.addEventListener('visibilitychange', onVisibility);
    return () => document.removeEventListener('visibilitychange', onVisibility);
  }, []);

  useEffect(() => {
    if (artworkIdentity !== undefined || targetUrl === displayedUrl) return;
    const apply = () => {
      if (clearPrevTimerRef.current !== null) {
        window.clearTimeout(clearPrevTimerRef.current);
        clearPrevTimerRef.current = null;
      }
      if (displayedUrl) {
        setPreviousUrl(displayedUrl);
      }
      setDisplayedUrl(targetUrl);
    };
    if (debounceMs <= 0) {
      apply();
      return;
    }
    const timer = window.setTimeout(apply, debounceMs);
    return () => window.clearTimeout(timer);
  }, [targetUrl, debounceMs, displayedUrl, artworkIdentity]);

  useEffect(() => {
    return () => {
      if (clearPrevTimerRef.current !== null) {
        window.clearTimeout(clearPrevTimerRef.current);
      }
    };
  }, []);

  const scheduleClearPrevious = useCallback(
    (forUrl: string) => {
      if (clearPrevTimerRef.current !== null) {
        window.clearTimeout(clearPrevTimerRef.current);
        clearPrevTimerRef.current = null;
      }
      if (reducedMotion) {
        setPreviousUrl((prev) => (prev === forUrl ? prev : null));
        return;
      }
      // Keep the old still underneath until the 400 ms linear cross-fade completes (no dark dip).
      clearPrevTimerRef.current = window.setTimeout(() => {
        clearPrevTimerRef.current = null;
        setPreviousUrl((prev) => (prev === forUrl ? prev : null));
      }, BACKDROP_FADE_MS + 40);
    },
    [reducedMotion],
  );

  const renderUrl = artworkIdentity === undefined ? displayedUrl : targetUrl;
  const imageKey = renderUrl ? `${artworkIdentity ?? ""}|${renderUrl}` : null;
  const imgRef = useCallback(
    (node: HTMLImageElement | null) => {
      if (node && imageKey && node.complete && node.naturalWidth > 0) {
        setLoadedUrl(imageKey);
        if (artworkIdentity === undefined && renderUrl) scheduleClearPrevious(renderUrl);
      }
    },
    [artworkIdentity, imageKey, renderUrl, scheduleClearPrevious],
  );

  const effectiveGuidId =
    trailerPreviewsEnabled && !reducedMotion && trailerActive && docVisible && trailerGuidId
      ? trailerGuidId.trim()
      : null;
  const dwellKey = effectiveGuidId
    ? `${trailerTargetKey ?? effectiveGuidId}::${effectiveGuidId}`
    : null;

  useLayoutEffect(() => {
    const player = playerRef.current!;
    const sameArtwork = artworkIdentity === lastTrailerArtwork.current;
    lastTrailerArtwork.current = artworkIdentity;
    if (releaseTimer.current !== null) window.clearTimeout(releaseTimer.current);
    releaseTimer.current = null;
    if (!dwellKey || !effectiveGuidId) {
      if (sameArtwork && !reducedMotion && artworkIdentity !== undefined) {
        player.pause();
        releaseTimer.current = window.setTimeout(() => player.stop(), TRAILER_OUT_MS);
      } else player.stop();
      return;
    }
    player.stop();
    const authToken = sessionStore.getState().authToken;
    if (!authToken) return;
    const clientId = sessionStore.getOrCreateClientId();

    let cancelled = false;
    let endTimer: number | null = null;

    const tryMp4Fallback = async () => {
      if (cancelled) return;
      const fallback = await trailerService.resolveMp4Fallback(effectiveGuidId, authToken, clientId);
      if (cancelled || !fallback) return;
      await player.play(fallback, authToken, {
        muted: true,
        onFirstFrame: () => {
          if (!cancelled) {
            visibleArtwork.current = artworkIdentity;
            setVisibleDwell(dwellKey);
          }
        },
        onEnded: () => {
          if (cancelled) return;
          setVisibleDwell(null);
          endTimer = window.setTimeout(() => {
            endTimer = null;
            player.stop();
          }, TRAILER_OUT_MS + 40);
        },
        onError: () => {
          if (!cancelled) setVisibleDwell(null);
        },
      });
    };

    const dwellTimer = window.setTimeout(() => {
      if (cancelled) return;
      void trailerService
        .resolveTrailer(effectiveGuidId, authToken, clientId)
        .then((source) => {
          if (cancelled || !source) return;
          return player.play(source, authToken, {
            muted: true,
            onFirstFrame: () => {
              if (!cancelled) {
                visibleArtwork.current = artworkIdentity;
                setVisibleDwell(dwellKey);
              }
            },
            onEnded: () => {
              if (cancelled) return;
              setVisibleDwell(null);
              endTimer = window.setTimeout(() => {
                endTimer = null;
                player.stop();
              }, TRAILER_OUT_MS + 40);
            },
            onError: () => {
              if (cancelled) return;
              setVisibleDwell(null);
              if (source.kind === 'hls') {
                void tryMp4Fallback();
              }
            },
          });
        })
        .catch(() => {});
    }, TRAILER_DWELL_MS);

    return () => {
      cancelled = true;
      window.clearTimeout(dwellTimer);
      if (endTimer !== null) {
        window.clearTimeout(endTimer);
        endTimer = null;
      }
      setVisibleDwell(null);
      player.pause();
    };
  }, [artworkIdentity, dwellKey, effectiveGuidId, reducedMotion, sessionStore, trailerService]);

  const stop1 = (0.22 * fadeEnd * 100).toFixed(1);
  const stop2 = (0.55 * fadeEnd * 100).toFixed(1);
  const stop3 = (fadeEnd * 100).toFixed(1);

  return (
    <div className={`plex-backdrop${scrim === 'hero' ? ' is-hero' : ''}`} aria-hidden="true">
      {artworkIdentity === undefined && previousUrl && previousUrl !== displayedUrl && (
        <img
          key={`prev-${previousUrl}`}
          src={previousUrl}
          alt=""
          className="plex-backdrop-img is-visible"
        />
      )}
      {renderUrl && (
        <img
          ref={imgRef}
          key={imageKey}
          src={renderUrl}
          alt=""
          decoding="async"
          fetchPriority={artworkIdentity === undefined ? undefined : "high"}
          className={`plex-backdrop-img${loadedUrl === imageKey ? ' is-visible' : ''}`}
          onLoad={() => {
            setLoadedUrl(imageKey);
            if (artworkIdentity === undefined) scheduleClearPrevious(renderUrl);
          }}
          onTransitionEnd={(e) => {
            if (artworkIdentity === undefined && e.propertyName === 'opacity' && loadedUrl === imageKey) {
              if (clearPrevTimerRef.current !== null) {
                window.clearTimeout(clearPrevTimerRef.current);
                clearPrevTimerRef.current = null;
              }
              setPreviousUrl(null);
            }
          }}
        />
      )}
      <video
        ref={videoRef}
        className={`plex-backdrop-video${dwellKey && visibleDwell === dwellKey ? ' is-visible' : ''}`}
        muted
        playsInline
        style={artworkIdentity !== visibleArtwork.current ? { visibility: "hidden" } : undefined}
      />
      <div className="plex-backdrop-scrim-h" />
      <div
        className="plex-backdrop-scrim-v"
        style={scrim === 'hero' ? undefined : {
          background: `linear-gradient(180deg, rgba(15,17,23,0.7) 0%, rgba(15,17,23,0.15) ${stop1}%, rgba(15,17,23,0.55) ${stop2}%, #0f1117 ${stop3}%)`,
        }}
      />
    </div>
  );
}
