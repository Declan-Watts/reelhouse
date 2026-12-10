import type Hls from 'hls.js';
import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { useNavigate, useParams, useSearchParams } from 'react-router-dom';
import {
  buildTranscodePhotoUrl,
  isMetadataEpisode,
  type PlexMetadataDto,
  type SelectedServer,
} from '../../data/plexModels';
import {
  browserSupportsDirectPlay,
  directPlayUrl,
  getPrimaryPart,
  getSelectedAudioStreamId,
  getSelectedSubtitleStreamId,
  getSubtitleStreams,
  isRetryableStartStatus,
  PlaybackRequestError,
  TranscodeDecisionError,
  RECOVERY_DELAYS_MS,
  START_RETRY_DELAYS_MS,
  resolveEffectiveQuality,
  transcodeUrl,
  type QualityId,
  type SubtitleTranscodeMode,
  type TimelineState,
} from '../../data/plexPlayback';
import { PlaybackQueue } from '../../data/transcodeSessions';
import { peekSeed } from '../../nav/entrySeeds';
import { detailPath, playPath } from '../../nav/routes';
import type { TranscodeDecision } from '../../data/reelhouseContracts';
import { useAppServices } from '../../services/appServices';
import { noteHomePlaybackStopped } from '../home/homePlaybackReturn';
import { KitButton } from '../kit/Controls';
import { PlexSpinner } from '../kit/Loading';
import { ToastHost, useToastController } from '../kit/Toast';
import {
  audioToast, formatPosition, lastPositionLine,
  resumedAtToast, subtitlesToast, Vocabulary,
} from '../kit/vocabulary';
import { loadHls } from './loadHls';
import { stepHeldSeek, type HeldSeek } from './playbackSeek';
import { Forward10Icon } from '../kit/Icons';
import { PlayerCopy } from './playerCopy';
import { PlayerHud, StillWatching, UpNext } from './PlayerHud';
import { PlayerPanels, type PlayerPanel, type StreamChoice, type SwitchFailure } from './PlayerPanels';
import { postPlayCard, postPlayWindow, type PlayerOutput } from './playerDetails';
import { StreamSelection } from './streamSelection';

/** While playing, the HUD hides after this long without input (owner, 1.0.15). */
const PLAYER_HUD_IDLE_MS = 5000;

interface PlayerScreenProps {
  server: SelectedServer;
}

type PlaybackStatus = 'loading' | 'active' | 'ended' | 'failed';

const playbackQueue = new PlaybackQueue();

interface StreamAttempt {
  item: PlexMetadataDto;
  positionMs: number;
  shouldPlay: boolean;
  quality: QualityId;
  subtitleMode: SubtitleTranscodeMode;
  gen: number;
  startAttempt: number;
  recoveryAttempt: number;
  forceHls?: boolean;
  onReady?: () => void;
  onFailure?: () => void;
}

interface StreamTransaction {
  timer: number;
  compensate: () => Promise<void>;
}

function generateSessionId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `web-${Date.now()}-${Math.random().toString(16).slice(2)}`;
}

function withUpdatedStreamSelection(
  item: PlexMetadataDto,
  selection: { audioStreamId?: number; subtitleStreamId?: number },
): PlexMetadataDto {
  const media = item.media[0];
  const part = media?.parts[0];
  if (!media || !part) return item;

  const updatedStreams = part.streams.map((stream) => {
    if (selection.audioStreamId !== undefined && stream.streamType === 2) {
      return { ...stream, selected: stream.id === selection.audioStreamId };
    }
    if (selection.subtitleStreamId !== undefined && stream.streamType === 3) {
      return {
        ...stream,
        selected: selection.subtitleStreamId > 0 && stream.id === selection.subtitleStreamId,
      };
    }
    return stream;
  });

  const updatedPart = { ...part, streams: updatedStreams };
  const updatedMedia = { ...media, parts: [updatedPart, ...media.parts.slice(1)] };
  return { ...item, media: [updatedMedia, ...item.media.slice(1)] };
}

export function PlayerScreen({ server: displayedServer }: PlayerScreenProps) {
  // The route remounts for another server ID. The API resolves connection changes on use.
  const [server] = useState(displayedServer);
  const { key: ratingKeyParam } = useParams<{ key: string }>();
  const [searchParams] = useSearchParams();
  const ratingKey = ratingKeyParam ? decodeURIComponent(ratingKeyParam) : '';
  const fromStart = searchParams.get('fromStart') === 'true';

  const { serverApi, sessionStore, soundEngine, catalog } = useAppServices();
  const [autoplay, setAutoplay] = useState(() => sessionStore.getPreferences().autoplayNext);
  useEffect(() => sessionStore.subscribePreferences((value) => setAutoplay(value.autoplayNext)), [sessionStore]);
  const toast = useToastController();
  const screenRef = useRef<HTMLDivElement>(null);
  const sliderRef = useRef<HTMLInputElement>(null);
  const retryRef = useRef<HTMLDivElement>(null);
  const skipRef = useRef<HTMLButtonElement>(null);
  const transactionRef = useRef<StreamTransaction | null>(null);
  const failedCompensationRef = useRef<(() => Promise<void>) | null>(null);
  const scrubTimerRef = useRef<number | null>(null);
  const dragRef = useRef<{ position: number; origin: number; pointerId: number } | null>(null);
  const holdFrameRef = useRef(false);
  const advancedRef = useRef(false);
  const shuffleRef = useRef<{ serverId: string; key: string; remaining: PlexMetadataDto[] } | null>(null);
  const resumeToastRef = useRef<number | null>(null);
  const navigate = useNavigate();

  const videoRef = useRef<HTMLVideoElement | null>(null);
  const detachSourceRef = useRef<(() => void) | null>(null);
  const retryTimerRef = useRef<number | null>(null);
  const heldSeekRef = useRef<HeldSeek | null>(null);
  const sessionIdRef = useRef<string>(generateSessionId());
  const transcodeIdRef = useRef<string | null>(null);
  const streamOffsetMsRef = useRef<number>(0);
  const finishedRef = useRef<boolean>(false);
  const endedRef = useRef(false);
  const leavingRef = useRef<boolean>(false);
  const mountedRef = useRef<boolean>(true);
  const restartingRef = useRef<boolean>(false);
  const capturedPosMsRef = useRef<number>(0);
  const desiredPlayingRef = useRef<boolean>(true);
  const streamGenRef = useRef<number>(0);
  const timelineQueue = useMemo(() => new PlaybackQueue(), []);
  const reportedSessionRef = useRef<string | null>(null);
  const lastHeartbeatRef = useRef(0);
  const lastPingRef = useRef(0);
  const lastStateRef = useRef<TimelineState | null>(null);
  const hideHudTimerRef = useRef<number | null>(null);
  const itemRef = useRef<PlexMetadataDto | null>(null);

  const [item, setItem] = useState<PlexMetadataDto | null>(null);
  const [status, setStatus] = useState<PlaybackStatus>('loading');
  const [unsupportedDolbyVision, setUnsupportedDolbyVision] = useState(false);
  const [isSwitchingStream, setIsSwitchingStream] = useState(false);
  const [buffering, setBuffering] = useState(false);
  const [isPlaying, setIsPlaying] = useState(false);
  const [currentMs, setCurrentMs] = useState(0);
  const [durationMs, setDurationMs] = useState(0);
  const [hudVisible, setHudVisible] = useState(true);
  const [isMuted, setIsMuted] = useState(false);
  const [pending, setPending] = useState<StreamChoice | null>(null);
  const [switchFailure, setSwitchFailure] = useState<SwitchFailure | null>(null);
  const [output, setOutput] = useState<PlayerOutput | null>(null);
  const [scrub, setScrub] = useState<HeldSeek | null>(null);
  const [dragging, setDragging] = useState(false);
  const [bufferedMs, setBufferedMs] = useState(0);
  const [volume, setVolume] = useState(1);
  const [isFullscreen, setIsFullscreen] = useState(false);
  const [slow, setSlow] = useState(false);
  const [reload, setReload] = useState(0);
  const [episodes, setEpisodes] = useState<PlexMetadataDto[] | null>(null);
  const [episodesFailed, setEpisodesFailed] = useState(false);
  const [episodeAttempt, setEpisodeAttempt] = useState(0);
  const [watchCredits, setWatchCredits] = useState(false);
  const [nextTimedOut, setNextTimedOut] = useState(false);
  const [consecutive, setConsecutive] = useState(0);
  const [nextEpisode, setNextEpisode] = useState<PlexMetadataDto | null>(null);
  const [nextLoaded, setNextLoaded] = useState(false);
  const [upNextSeconds, setUpNextSeconds] = useState(10);

  const [activePanel, setActivePanel] = useState<PlayerPanel | null>(null);
  const [moreOpen, setMoreOpen] = useState(false);
  // Skip intro leaves after 10 s or on Back while the HUD is hidden (keyed by marker start).
  const [dismissedSkip, setDismissedSkip] = useState<number | null>(null);
  // The button a panel returns focus to when it closes (Audio and subtitles, or More for its items).
  const panelTriggerRef = useRef<HTMLButtonElement | null>(null);
  const [preferredQuality, setPreferredQuality] = useState<QualityId>(() =>
    sessionStore.getPlaybackQuality(),
  );
  const [selectedAudioId, setSelectedAudioId] = useState<number | null>(null);
  const [selectedSubtitleId, setSelectedSubtitleId] = useState<number>(0);

  const effectiveQualityRef = useRef<QualityId>('original');

  const effectiveQuality = item ? resolveEffectiveQuality(preferredQuality, item) : preferredQuality;
  const primaryPart = item ? getPrimaryPart(item) : null;
  const readyPathRef = useRef<PlayerOutput | null>(null);

  itemRef.current = item;
  effectiveQualityRef.current = effectiveQuality;

  // Silent nav sounds while video is playing, enabled when a player panel is open
  useEffect(() => {
    soundEngine.setMutedInPlayer(activePanel === null);
    return () => {
      soundEngine.setMutedInPlayer(false);
    };
  }, [activePanel, soundEngine]);

  const computePositionMs = useCallback((): number => {
    const video = videoRef.current;
    const videoPosMs =
      video && Number.isFinite(video.currentTime) ? Math.max(0, video.currentTime * 1000) : 0;
    return Math.floor(streamOffsetMsRef.current + videoPosMs);
  }, []);

  const computeDurationMs = useCallback((): number => {
    const currentItem = itemRef.current;
    if (currentItem?.duration && currentItem.duration > 0) return currentItem.duration;
    const video = videoRef.current;
    if (video && Number.isFinite(video.duration) && video.duration > 0) {
      return Math.floor(streamOffsetMsRef.current + video.duration * 1000);
    }
    return 0;
  }, []);

  const reportTimeline = useCallback(
    (state: TimelineState, ended = false) => {
      const currentItem = itemRef.current;
      const sessionId = state === 'stopped' ? reportedSessionRef.current : sessionIdRef.current;
      if (!currentItem || !sessionId) return Promise.resolve();
      const dur = computeDurationMs();
      const rawPos = restartingRef.current || !videoRef.current ? capturedPosMsRef.current : computePositionMs();
      const pos = ended && dur > 0 ? dur : dur > 0 ? Math.min(rawPos, dur) : rawPos;
      lastStateRef.current = state;
      lastHeartbeatRef.current = Date.now();
      reportedSessionRef.current = sessionId;
      const clientId = sessionStore.getOrCreateClientId();
      const timeline = timelineQueue.run(async () => {
        await serverApi.reportTimeline(
          server, clientId, sessionId, currentItem.ratingKey, state, pos, dur,
        ).catch(() => {});
      });
      if (state === 'stopped') {
        noteHomePlaybackStopped({ serverId: server.id, ratingKey, positionMs: pos, durationMs: dur, stopped: timeline });
      }
      return timeline;
    },
    [computeDurationMs, computePositionMs, ratingKey, server, serverApi, sessionStore, timelineQueue],
  );

  const stopCurrentTranscode = useCallback(async () => {
    const sessionId = transcodeIdRef.current;
    if (!sessionId) return;
    transcodeIdRef.current = null;
    await serverApi.stopTranscode(server, sessionStore.getOrCreateClientId(), sessionId).catch(() => {});
  }, [server, serverApi, sessionStore]);

  const clearSource = useCallback(() => {
    const detach = detachSourceRef.current;
    detachSourceRef.current = null;
    detach?.();
  }, []);

  const finishPlayback = useCallback(
    (ended = false) => {
      if (finishedRef.current) return;
      finishedRef.current = true;
      if (retryTimerRef.current !== null) {
        window.clearTimeout(retryTimerRef.current);
        retryTimerRef.current = null;
      }
      heldSeekRef.current = null;
      dragRef.current = null;
      const transaction = transactionRef.current;
      const failedCompensation = failedCompensationRef.current;
      transactionRef.current = null;
      failedCompensationRef.current = null;
      if (transaction) window.clearTimeout(transaction.timer);
      const timeline = reportTimeline('stopped', ended || endedRef.current);
      clearSource();
      void playbackQueue.run(async () => {
        await stopCurrentTranscode();
        await (transaction?.compensate ?? failedCompensation)?.().catch(() => {});
        await timeline;
      });
    },
    [clearSource, reportTimeline, stopCurrentTranscode],
  );

  const leave = useCallback(
    (
      next: PlexMetadataDto | null = null, complete = false, automatic = false, backToShow = false,
      shuffleQueue?: PlexMetadataDto[],
    ) => {
      if (leavingRef.current) return;
      leavingRef.current = true;
      streamGenRef.current += 1;
      setActivePanel(null);
      finishPlayback(complete);
      setConsecutive((count) => automatic ? count + 1 : 0);
      const show = itemRef.current?.grandparentRatingKey;
      const remaining = shuffleRef.current?.remaining;
      const queue = shuffleQueue ?? (next && remaining?.[0]?.ratingKey === next.ratingKey ? remaining.slice(1) : undefined);
      shuffleRef.current = next && queue ? { serverId: server.id, key: next.ratingKey, remaining: queue } : null;
      if (next) {
        advancedRef.current ||= complete || queue !== undefined;
        navigate(playPath(next.ratingKey, { fromStart: queue !== undefined }), { replace: true });
      } else if ((backToShow || advancedRef.current) && show) {
        navigate(detailPath({ key: show }), { replace: true });
      } else if (window.history.length > 1) {
        navigate(-1);
      } else {
        navigate('/', { replace: true });
      }
    },
    [finishPlayback, navigate, server],
  );

  const revealHud = useCallback(() => {
    setHudVisible(true);
    if (hideHudTimerRef.current !== null) window.clearTimeout(hideHudTimerRef.current);
    // Owner rule: while playing, 5 s without input hides the HUD even when a control has focus.
    hideHudTimerRef.current = window.setTimeout(() => {
      const video = videoRef.current;
      const screen = screenRef.current;
      if (!video?.paused && !screen?.querySelector('[data-focus-modal], .player-overlay:hover button:hover, .player-timeline:hover') &&
          !heldSeekRef.current && !dragRef.current) {
        const active = document.activeElement;
        if (active instanceof HTMLElement && active.closest('.player-overlay')) active.blur();
        setHudVisible(false);
      }
    }, PLAYER_HUD_IDLE_MS);
  }, []);

  const closePanel = useCallback(() => {
    setActivePanel(null);
    revealHud();
  }, [revealHud]);

  const attachMediaStream = useCallback(
    (stream: StreamAttempt) => {
      const { item: targetItem, positionMs, shouldPlay, quality, subtitleMode, gen } = stream;
      const isCurrent = () =>
        mountedRef.current && !leavingRef.current && !finishedRef.current && gen === streamGenRef.current;

      void playbackQueue.run(async () => {
        if (!isCurrent()) return;
        await stopCurrentTranscode();
        const video = videoRef.current;
        if (!video || !isCurrent()) return;

        const clientId = sessionStore.getOrCreateClientId();
        const sessionId = generateSessionId();
        sessionIdRef.current = sessionId;
        lastStateRef.current = null;
        const directPart = !stream.forceHls && quality === 'original' && subtitleMode === 'none'
          ? browserSupportsDirectPlay(targetItem)
          : null;
        let ready = false;
        let decision: TranscodeDecision | undefined;
        let hls: Hls | null = null;
        let attached = false;

        const publishOutput = () => {
          if (!isCurrent() || !ready) return;
          const level = hls?.levels[hls.currentLevel];
          const observed = {
            direct: !!directPart, decision,
            width: video.videoWidth, height: video.videoHeight,
            bitrate: level?.bitrate, videoCodec: level?.videoCodec, audioCodec: level?.audioCodec,
          };
          readyPathRef.current = observed;
          setOutput(observed);
        };

        const fail = (retryable: boolean) => {
          if (!isCurrent()) return;
          holdFrameRef.current = false;
          dragRef.current = null;
          heldSeekRef.current = null;
          setScrub(null);
          setDragging(false);
          const position = ready ? capturedPosMsRef.current : positionMs;
          const resumePlaying = ready ? desiredPlayingRef.current : shouldPlay;
          const recoveryAttempt = ready && position - positionMs >= 30_000 ? 0 : stream.recoveryAttempt;
          const delay = ready
            ? RECOVERY_DELAYS_MS[recoveryAttempt]
            : START_RETRY_DELAYS_MS[stream.startAttempt];
          const retryDirect = !!directPart && retryable && ready && recoveryAttempt === 0;
          const canRetry = !!directPart || (retryable && delay !== undefined);
          const retryGen = ++streamGenRef.current;
          restartingRef.current = true;
          capturedPosMsRef.current = position;
          desiredPlayingRef.current = resumePlaying;
          clearSource();
          setOutput(null);
          setCurrentMs(position);

          if (!canRetry) {
            if (!ready && stream.onFailure) {
              stream.onFailure();
              return;
            }
            void playbackQueue.run(stopCurrentTranscode);
            setIsSwitchingStream(false);
            setBuffering(false);
            setIsPlaying(false);
            setStatus('failed');
            return;
          }

          setIsSwitchingStream(true);
          void playbackQueue.run(async () => {
            await stopCurrentTranscode();
            if (retryGen !== streamGenRef.current || !mountedRef.current) return;
            retryTimerRef.current = window.setTimeout(() => {
              retryTimerRef.current = null;
              attachRef.current?.({
                ...stream,
                positionMs: position,
                shouldPlay: resumePlaying,
                gen: retryGen,
                forceHls: !retryDirect,
                startAttempt: ready || directPart ? 0 : stream.startAttempt + 1,
                recoveryAttempt: ready ? recoveryAttempt + 1 : recoveryAttempt,
              });
            }, directPart && !retryDirect ? 0 : delay);
          });
        };

        const onMetadata = () => {
          if (!isCurrent()) return;
          const requestedSec = positionMs / 1000;
          const fullDuration = (targetItem.duration ?? 0) / 1000;
          const hasFullTimeline = directPart || streamOffsetMsRef.current === 0 ||
            (fullDuration > 0 && video.duration >= fullDuration - 15) ||
            (requestedSec > 5 && video.currentTime >= requestedSec - 5);
          if (hasFullTimeline) streamOffsetMsRef.current = 0;
          const seekSec = Math.max(0, requestedSec - streamOffsetMsRef.current / 1000);
          if (seekSec > 0 && Number.isFinite(video.duration)) {
            video.currentTime = Math.min(video.duration, seekSec);
          }

        };

        const onReady = () => {
          if (ready || !isCurrent() || video.seeking || video.readyState < HTMLMediaElement.HAVE_CURRENT_DATA) return;
          ready = true;
          publishOutput();
          stream.onReady?.();
          if (resumeToastRef.current !== null) {
            toast.show(resumedAtToast(resumeToastRef.current));
            resumeToastRef.current = null;
          }
          restartingRef.current = false;
          setIsSwitchingStream(false);
          setBuffering(false);
          setStatus('active');
          capturedPosMsRef.current = computePositionMs();
          setCurrentMs(capturedPosMsRef.current);
          if (shouldPlay) {
            void video.play().catch(() => {
              if (!isCurrent()) return;
              desiredPlayingRef.current = false;
              setIsPlaying(false);
              setHudVisible(true);
              void reportTimeline('paused');
            });
          } else {
            video.pause();
            setIsPlaying(false);
            setHudVisible(true);
            void reportTimeline('paused');
          }
        };

        const onMediaError = () => {
          if (video.error?.code === MediaError.MEDIA_ERR_ABORTED) return;
          fail(!directPart || video.error?.code === MediaError.MEDIA_ERR_NETWORK);
        };

        try {
          if (directPart) {
            streamOffsetMsRef.current = 0;
          } else {
            const support = await loadHls().catch(() => null);
            if (!isCurrent()) return;
            if (support?.Hls.isSupported()) {
              const { Hls: HlsClient, workerPath } = support;
              hls = new HlsClient({
                enableWorker: true,
                workerPath,
                lowLatencyMode: false,
                backBufferLength: 30,
                manifestLoadPolicy: {
                  default: { ...HlsClient.DefaultConfig.manifestLoadPolicy.default, errorRetry: null, timeoutRetry: null },
                },
                playlistLoadPolicy: {
                  default: { ...HlsClient.DefaultConfig.playlistLoadPolicy.default, errorRetry: null, timeoutRetry: null },
                },
              });
              hls.on(HlsClient.Events.LEVEL_SWITCHED, publishOutput);
              hls.on(HlsClient.Events.ERROR, (_event, data) => {
                if (!data.fatal) return;
                const code = data.response?.code;
                fail(ready || (code !== undefined
                  ? isRetryableStartStatus(code)
                  : data.type === HlsClient.ErrorTypes.NETWORK_ERROR));
              });
            } else if (!video.canPlayType('application/vnd.apple.mpegurl')) {
              fail(false);
              return;
            }

            // Keep the attempt registered until the decision has settled and /stop has returned.
            transcodeIdRef.current = sessionId;
            const options = { quality, subtitles: subtitleMode };
            try {
              decision = await serverApi.fetchTranscodeDecision(server, clientId, targetItem.ratingKey, positionMs, sessionId, options);
            } catch (error) {
              const unsupported = error instanceof TranscodeDecisionError && error.unsupportedDolbyVision;
              if (unsupported && isCurrent() && !stream.onFailure) setUnsupportedDolbyVision(true);
              fail(!unsupported && (!(error instanceof PlaybackRequestError) || isRetryableStartStatus(error.status)));
              return;
            }
            if (isCurrent()) {
              streamOffsetMsRef.current = Math.floor(positionMs / 1000) * 1000;
            }
          }

          if (!isCurrent()) return;
          video.addEventListener('loadedmetadata', onMetadata, { once: true });
          video.addEventListener('loadeddata', onReady);
          video.addEventListener('seeked', onReady);
          video.addEventListener('canplay', onReady);
          video.addEventListener('timeupdate', onReady);
          video.addEventListener('resize', publishOutput);
          video.addEventListener('error', onMediaError);
          attached = true;
          detachSourceRef.current = () => {
            video.removeEventListener('loadedmetadata', onMetadata);
            video.removeEventListener('loadeddata', onReady);
            video.removeEventListener('seeked', onReady);
            video.removeEventListener('canplay', onReady);
            video.removeEventListener('timeupdate', onReady);
            video.removeEventListener('resize', publishOutput);
            video.removeEventListener('error', onMediaError);
            hls?.destroy();
            video.pause();
            video.removeAttribute('src');
            video.load();
          };
          const activeServer = serverApi.currentServerFor(server);
          const url = directPart ? directPlayUrl(activeServer, directPart) : transcodeUrl(
            activeServer, clientId, targetItem.ratingKey, positionMs, sessionId, { quality, subtitles: subtitleMode },
          );
          if (hls) {
            hls.loadSource(url);
            hls.attachMedia(video);
          } else {
            video.src = url;
            video.load();
          }
        } catch {
          fail(false);
        } finally {
          if (!attached) hls?.destroy();
        }
      });
    },
    [clearSource, computePositionMs, reportTimeline, server, serverApi, sessionStore, stopCurrentTranscode, toast],
  );
  const attachRef = useRef<typeof attachMediaStream | null>(null);
  attachRef.current = attachMediaStream;

  // Fetch item metadata, next episode, and kick off initial playback
  useEffect(() => {
    if (!ratingKey) {
      navigate('/', { replace: true });
      return;
    }

    mountedRef.current = true;
    finishedRef.current = false;
    endedRef.current = false;
    leavingRef.current = false;
    restartingRef.current = true;
    reportedSessionRef.current = null;
    lastPingRef.current = 0;
    lastStateRef.current = null;
    const initGen = ++streamGenRef.current;
    let cancelled = false;
    itemRef.current = null;
    const shuffle = shuffleRef.current;
    const shuffledRemaining = shuffle?.serverId === server.id && shuffle.key === ratingKey ? shuffle.remaining : null;
    if (!shuffledRemaining) shuffleRef.current = null;

    setStatus('loading');
    setUnsupportedDolbyVision(false);
    setBuffering(false);
    setIsPlaying(false);
    setIsSwitchingStream(false);
    setActivePanel(null);
    setPending(null);
    setSwitchFailure(null);
    setOutput(null);
    readyPathRef.current = null;
    setHudVisible(true);
    setEpisodes(null);
    setEpisodesFailed(false);
    setWatchCredits(false);
    setNextTimedOut(false);
    setItem(null);
    setNextEpisode(null);
    setNextLoaded(false);
    setUpNextSeconds(10);

    const clientId = sessionStore.getOrCreateClientId();
    const controller = new AbortController();
    catalog.mutations.cancelWatched(ratingKey);
    void Promise.all([
      playbackQueue.awaitPrevious().then(() => (
        cancelled ? null : serverApi.fetchMetadata(server, clientId, ratingKey, {
          includePlaybackDetails: true, signal: controller.signal,
        })
      )),
      playbackQueue.run(() => {
        if (cancelled) return Promise.resolve();
        return serverApi.stopLeftoverTranscodes(server, clientId);
      }),
    ])
      .then(([loaded]) => {
        if (!loaded || !mountedRef.current || initGen !== streamGenRef.current) return;
        const audioId = getSelectedAudioStreamId(loaded);
        const subId = getSelectedSubtitleStreamId(loaded);
        const prefQuality = sessionStore.getPlaybackQuality();
        const effQuality = resolveEffectiveQuality(prefQuality, loaded);

        itemRef.current = loaded;
        setItem(loaded);
        setDurationMs(loaded.duration ?? 0);
        setSelectedAudioId(audioId);
        setSelectedSubtitleId(subId);
        setPreferredQuality(prefQuality);

        const offset = fromStart ? 0 : (loaded.viewOffset ?? 0);
        const startMs = Math.max(0, offset - 5000);
        resumeToastRef.current = offset > 0 ? startMs : null;
        capturedPosMsRef.current = startMs;
        desiredPlayingRef.current = true;
        setCurrentMs(startMs);

        attachMediaStream({
          item: loaded,
          positionMs: startMs,
          shouldPlay: true,
          quality: effQuality,
          subtitleMode: subId > 0 ? 'burn' : 'none',
          gen: initGen,
          startAttempt: 0,
          recoveryAttempt: 0,
        });

        if (shuffledRemaining) {
          setNextEpisode(shuffledRemaining[0] ?? null);
          setNextLoaded(true);
        } else if (isMetadataEpisode(loaded)) {
          void serverApi
            .fetchNextEpisode(server, clientId, loaded)
            .then((next) => {
              if (!cancelled) {
                setNextEpisode(next);
                setNextLoaded(true);
              }
            })
            .catch(() => {
              if (!cancelled) {
                setNextLoaded(true);
              }
            });
        } else {
          setNextLoaded(true);
        }
      })
      .catch(() => {
        if (mountedRef.current && initGen === streamGenRef.current) {
          setStatus('failed');
        }
      });

    return () => {
      cancelled = true;
      controller.abort();
      mountedRef.current = false;
      streamGenRef.current += 1;
      finishPlayback();
      if (hideHudTimerRef.current !== null) {
        window.clearTimeout(hideHudTimerRef.current);
        hideHudTimerRef.current = null;
      }
    };
  }, [attachMediaStream, catalog, finishPlayback, fromStart, navigate, ratingKey, reload, server, serverApi, sessionStore]);

  // Closing the tab skips React cleanup; stop the transcode so it doesn't hold the server's slot.
  useEffect(() => {
    const onPageHide = () => {
      const sessionId = transcodeIdRef.current;
      // A departing tab cannot wait for a decision. Leave its record for the next launch.
      if (!sessionId || restartingRef.current) return;
      const clientId = sessionStore.getOrCreateClientId();
      void serverApi.stopTranscode(server, clientId, sessionId, { keepalive: true }).catch(() => {});
    };
    window.addEventListener('pagehide', onPageHide);
    return () => window.removeEventListener('pagehide', onPageHide);
  }, [server, serverApi, sessionStore]);

  // Persistent video element event listeners (stable across stream restarts)
  useEffect(() => {
    const video = videoRef.current;
    if (!video) return;

    const onPlay = () => {
      if (restartingRef.current || finishedRef.current || holdFrameRef.current) return;
      desiredPlayingRef.current = true;
      setIsPlaying(true);
      revealHud();
      if (lastStateRef.current !== 'playing') void reportTimeline('playing');
    };
    const onPause = () => {
      if (restartingRef.current || finishedRef.current || holdFrameRef.current || video.error || video.ended) return;
      desiredPlayingRef.current = false;
      setIsPlaying(false);
      setBuffering(false);
      setHudVisible(true);
      if (lastStateRef.current !== 'paused') void reportTimeline('paused');
    };
    const onTimeUpdate = () => {
      if (restartingRef.current || finishedRef.current || video.error) return;
      capturedPosMsRef.current = computePositionMs();
      if (!heldSeekRef.current && !dragRef.current) setCurrentMs(capturedPosMsRef.current);
      const ranges = video.buffered;
      if (ranges.length) {
        const index = Array.from({ length: ranges.length }, (_, i) => i)
          .find((i) => video.currentTime >= ranges.start(i) && video.currentTime <= ranges.end(i));
        setBufferedMs(index === undefined ? capturedPosMsRef.current : streamOffsetMsRef.current + ranges.end(index) * 1000);
      }
      const dur = computeDurationMs();
      if (dur > 0) setDurationMs(dur);
    };
    const onWaiting = () => {
      if (!video.paused && !finishedRef.current && !restartingRef.current) setBuffering(true);
    };
    const onCanPlay = () => setBuffering(false);
    const onEnded = () => {
      if (restartingRef.current || finishedRef.current) return;
      endedRef.current = true;
      setIsPlaying(false);
      setBuffering(false);
      setStatus('ended');
      if (itemRef.current && !isMetadataEpisode(itemRef.current)) leave(null, true);
    };

    video.addEventListener('play', onPlay);
    video.addEventListener('pause', onPause);
    video.addEventListener('timeupdate', onTimeUpdate);
    video.addEventListener('waiting', onWaiting);
    video.addEventListener('canplay', onCanPlay);
    video.addEventListener('playing', onCanPlay);
    video.addEventListener('ended', onEnded);

    return () => {
      video.removeEventListener('play', onPlay);
      video.removeEventListener('pause', onPause);
      video.removeEventListener('timeupdate', onTimeUpdate);
      video.removeEventListener('waiting', onWaiting);
      video.removeEventListener('canplay', onCanPlay);
      video.removeEventListener('playing', onCanPlay);
      video.removeEventListener('ended', onEnded);
    };
  }, [computeDurationMs, computePositionMs, leave, reportTimeline, revealHud]);

  const restartAt = useCallback((positionMs: number) => {
    const current = itemRef.current;
    if (!current || finishedRef.current || leavingRef.current) return;
    const shouldPlay = desiredPlayingRef.current;
    restartingRef.current = true;
    capturedPosMsRef.current = positionMs;
    setCurrentMs(positionMs);
    setIsSwitchingStream(true);
    setOutput(null);
    const gen = ++streamGenRef.current;
    clearSource();
    attachMediaStream({
      item: current, positionMs, shouldPlay, quality: effectiveQualityRef.current,
      subtitleMode: getSelectedSubtitleStreamId(current) > 0 ? 'burn' : 'none',
      gen, startAttempt: 0, recoveryAttempt: 0,
    });
  }, [attachMediaStream, clearSource]);

  const applyStreamChange = useCallback((choice: StreamChoice, label: string, previousLabel: string) => {
    const current = itemRef.current;
    if (!current || transactionRef.current || restartingRef.current || leavingRef.current || finishedRef.current) return;
    const oldPath = readyPathRef.current;
    const oldQuality = effectiveQualityRef.current;
    const positionMs = computePositionMs();
    const shouldPlay = desiredPlayingRef.current;
    const partId = getPrimaryPart(current)?.id;
    const clientId = sessionStore.getOrCreateClientId();
    const selection = choice.kind === 'audio' ? { audioStreamId: choice.value }
      : choice.kind === 'subtitles' ? { subtitleStreamId: choice.value } : {};
    if (choice.kind !== 'quality' && partId === undefined) return;
    const previous = choice.kind === 'audio' ? { audioStreamId: getSelectedAudioStreamId(current) ?? undefined }
      : choice.kind === 'subtitles' ? { subtitleStreamId: getSelectedSubtitleStreamId(current) } : {};
    if (choice.kind === 'audio' && previous.audioStreamId === undefined) return;
    const target = withUpdatedStreamSelection(current, selection);
    const quality = choice.kind === 'quality' ? choice.value : oldQuality;

    const update = new StreamSelection(async () => {
      if (partId !== undefined) await serverApi.selectPartStreams(server, clientId, partId, previous);
    });
    const active = () => transactionRef.current === transaction && mountedRef.current && !leavingRef.current;
    const compensate = () => update.compensate();

    const rollbackFailed = () => {
      if (!active()) return;
      window.clearTimeout(transaction.timer);
      transactionRef.current = null;
      update.settle();
      setPending(null);
      setIsSwitchingStream(false);
      setBuffering(false);
      setIsPlaying(false);
      setActivePanel(null);
      setStatus('failed');
      streamGenRef.current += 1;
      clearSource();
      failedCompensationRef.current = compensate;
      void playbackQueue.run(async () => {
        await stopCurrentTranscode();
        await compensate();
        if (failedCompensationRef.current === compensate) failedCompensationRef.current = null;
      }).catch(() => {});
    };

    const rollback = () => {
      if (!active() || !update.beginRollback()) return;
      window.clearTimeout(transaction.timer);
      const gen = ++streamGenRef.current;
      restartingRef.current = true;
      clearSource();
      transaction.timer = window.setTimeout(rollbackFailed, 15_000);
      void playbackQueue.run(async () => {
        await stopCurrentTranscode();
        try {
          await compensate();
        } catch {
          rollbackFailed();
          return;
        }
        if (!active()) return;
        attachMediaStream({
          item: current, positionMs, shouldPlay, quality: oldQuality,
          subtitleMode: getSelectedSubtitleStreamId(current) > 0 ? 'burn' : 'none',
          forceHls: oldPath?.direct === false,
          gen, startAttempt: 0, recoveryAttempt: 0,
          onFailure: rollbackFailed,
          onReady: () => {
            if (!active()) return;
            window.clearTimeout(transaction.timer);
            transactionRef.current = null;
            update.settle();
            setPending(null);
            setSwitchFailure({ choice, previousLabel });
          },
        });
      });
    };

    const transaction = { timer: window.setTimeout(rollback, 15_000), compensate };
    transactionRef.current = transaction;
    setSwitchFailure(null);
    setPending(choice);
    restartingRef.current = true;
    capturedPosMsRef.current = positionMs;
    setCurrentMs(positionMs);
    setOutput(null);
    clearSource();
    const gen = ++streamGenRef.current;

    void playbackQueue.run(async () => {
      await stopCurrentTranscode();
      if (!active() || !update.applying) return;
      if (partId !== undefined && choice.kind !== 'quality') {
        try {
          await serverApi.selectPartStreams(server, clientId, partId, selection);
          update.markWritten();
        } catch {
          rollback();
          return;
        }
      }
      if (!active() || !update.applying) return;
      attachMediaStream({
        item: target, positionMs, shouldPlay, quality,
        subtitleMode: getSelectedSubtitleStreamId(target) > 0 ? 'burn' : 'none',
        gen, startAttempt: 0, recoveryAttempt: 0,
        onFailure: rollback,
        onReady: () => {
          if (!active() || !update.commit()) return;
          window.clearTimeout(transaction.timer);
          transactionRef.current = null;
          setPending(null);
          itemRef.current = target;
          setItem(target);
          setSelectedAudioId(getSelectedAudioStreamId(target));
          setSelectedSubtitleId(getSelectedSubtitleStreamId(target));
          if (choice.kind === 'quality') {
            sessionStore.setPlaybackQuality(choice.value);
            setPreferredQuality(choice.value);
          }
          closePanel();
          toast.show(choice.kind === 'audio' ? audioToast(label)
            : choice.kind === 'subtitles' ? subtitlesToast(label) : label);
        },
      });
    });
  }, [attachMediaStream, clearSource, closePanel, computePositionMs, server, serverApi, sessionStore,
    stopCurrentTranscode, toast]);

  useEffect(() => {
    if (status !== 'active') return;
    const interval = window.setInterval(() => {
      if (finishedRef.current || restartingRef.current || holdFrameRef.current) return;
      const paused = !desiredPlayingRef.current;
      const now = Date.now();
      if (now - lastHeartbeatRef.current >= (paused ? 30_000 : 10_000)) {
        void reportTimeline(paused ? 'paused' : 'playing');
      }
      if (paused && transcodeIdRef.current && now - lastPingRef.current >= 30_000) {
        lastPingRef.current = now;
        const id = transcodeIdRef.current;
        const clientId = sessionStore.getOrCreateClientId();
        void serverApi.pingTranscode(server, clientId, id).catch(() => {});
      }
    }, 10_000);
    return () => window.clearInterval(interval);
  }, [status, reportTimeline, server, serverApi, sessionStore]);

  const playbackPosition = scrub?.origin ?? dragRef.current?.origin ?? currentMs;
  const postPlay = postPlayWindow(item?.markers ?? [], playbackPosition, !!item && isMetadataEpisode(item),
    status === 'ended', watchCredits);
  const upNext = postPlay.visible && ['active', 'ended'].includes(status) && !isSwitchingStream;
  const offeredEpisode = nextTimedOut ? null : nextEpisode;
  const card = postPlayCard(upNext, !!offeredEpisode, nextLoaded || nextTimedOut, autoplay, watchCredits, consecutive);
  const showStillWatching = card === 'still-watching';
  const skip = !activePanel && !scrub && !dragging && !isSwitchingStream && status === 'active' ? postPlay.skip : undefined;
  const skipShown = skip && (hudVisible || skip.startTimeOffset !== dismissedSkip) ? skip : undefined;

  useEffect(() => {
    if (!skip) return;
    const start = skip.startTimeOffset;
    const timer = window.setTimeout(() => setDismissedSkip(start), 10_000);
    return () => window.clearTimeout(timer);
  }, [skip?.startTimeOffset]); // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    if (!hudVisible) setMoreOpen(false);
  }, [hudVisible]);

  useEffect(() => {
    if (!upNext) {
      setUpNextSeconds(10);
      setNextTimedOut(false);
      return;
    }
    if (nextLoaded) return;
    const timer = window.setTimeout(() => setNextTimedOut(true), 3000);
    return () => window.clearTimeout(timer);
  }, [nextLoaded, upNext]);

  useEffect(() => {
    if (card !== 'countdown' || !offeredEpisode || activePanel || scrub || dragging) return;
    const timer = window.setTimeout(() => {
      if (document.hidden || finishedRef.current || leavingRef.current) return;
      if (upNextSeconds <= 1) leave(offeredEpisode, true, true);
      else setUpNextSeconds((seconds) => seconds - 1);
    }, 1000);
    return () => window.clearTimeout(timer);
  }, [activePanel, card, dragging, leave, offeredEpisode, scrub, upNextSeconds]);

  const togglePlayPause = useCallback(() => {
    const video = videoRef.current;
    if (!video || restartingRef.current || video.ended) return;
    revealHud();
    if (video.paused) void video.play().catch(() => {});
    else video.pause();
  }, [revealHud]);

  // Plex can only seek inside the buffered window of an offset transcode.
  const seekToMs = useCallback((targetMs: number) => {
    const video = videoRef.current;
    if (!video || restartingRef.current) return;
    const duration = computeDurationMs();
    const clamped = Math.max(0, duration > 0 ? Math.min(duration, targetMs) : targetMs);
    if (duration === 0 || clamped < duration) endedRef.current = false;
    const relative = Math.max(0, (clamped - streamOffsetMsRef.current) / 1000);
    const ranges = video.buffered;
    const buffered = clamped >= streamOffsetMsRef.current && Array.from({ length: ranges.length }, (_, i) => i)
      .some((i) => relative >= ranges.start(i) && relative <= ranges.end(i));
    if (transcodeIdRef.current && !buffered) {
      restartAt(clamped);
      return;
    }
    if (Number.isFinite(video.duration)) video.currentTime = Math.min(video.duration, relative);
    capturedPosMsRef.current = clamped;
    setCurrentMs(clamped);
    if (video.ended || status === 'ended') setStatus('active');
  }, [computeDurationMs, restartAt, status]);

  const holdFrame = useCallback(() => {
    holdFrameRef.current = true;
    videoRef.current?.pause();
  }, []);

  const endScrub = useCallback((commit: boolean) => {
    const gesture = dragRef.current ?? heldSeekRef.current;
    if (!gesture) return;
    const position = 'position' in gesture ? gesture.position : gesture.positionMs;
    dragRef.current = null;
    heldSeekRef.current = null;
    setScrub(null);
    setDragging(false);
    if (scrubTimerRef.current !== null) {
      window.clearTimeout(scrubTimerRef.current);
      scrubTimerRef.current = null;
    }
    if (commit) seekToMs(position);
    else setCurrentMs(gesture.origin);
    holdFrameRef.current = false;
    if (desiredPlayingRef.current && !restartingRef.current) void videoRef.current?.play().catch(() => {});
    revealHud();
  }, [revealHud, seekToMs]);

  const setPlayerVolume = useCallback((next: number) => {
    const video = videoRef.current;
    if (!video) return;
    video.volume = Math.max(0, Math.min(1, next));
    video.muted = false;
    setVolume(video.volume);
    setIsMuted(false);
  }, []);

  const toggleMute = useCallback(() => {
    const video = videoRef.current;
    if (video) {
      video.muted = !video.muted;
      setIsMuted(video.muted);
    }
  }, []);

  const toggleFullscreen = useCallback(() => {
    if (document.fullscreenElement) {
      void document.exitFullscreen().catch(() => {});
      return;
    }
    const screen = screenRef.current;
    const video = videoRef.current as (HTMLVideoElement & { webkitEnterFullscreen?: () => void }) | null;
    if (screen?.requestFullscreen) {
      void screen.requestFullscreen().catch(() => video?.webkitEnterFullscreen?.());
    } else video?.webkitEnterFullscreen?.();
  }, []);

  useEffect(() => {
    const measure = () => setIsFullscreen(document.fullscreenElement === screenRef.current);
    document.addEventListener('fullscreenchange', measure);
    return () => document.removeEventListener('fullscreenchange', measure);
  }, []);

  useEffect(() => {
    const focusPlay = () => window.requestAnimationFrame(() =>
      screenRef.current?.querySelector<HTMLButtonElement>('[data-focus-id="player-play"]')?.focus({ preventScroll: true }));
    const keydown = (event: KeyboardEvent) => {
      if (event.defaultPrevented || activePanel || event.ctrlKey || event.metaKey || event.altKey) return;
      const active = document.activeElement;
      const isBack = event.key === 'Escape' || event.key === 'Backspace';
      if (moreOpen) {
        // The More menu: Up/Down walk it, Back closes it and returns to More. OK clicks the row.
        const menu = Array.from(screenRef.current?.querySelectorAll<HTMLButtonElement>('.player-more-menu button') ?? []);
        if (isBack) {
          event.preventDefault();
          setMoreOpen(false);
          screenRef.current?.querySelector<HTMLButtonElement>('.player-more')?.focus({ preventScroll: true });
        } else if (event.key === 'ArrowUp' || event.key === 'ArrowDown') {
          event.preventDefault();
          const index = menu.indexOf(active as HTMLButtonElement);
          menu[Math.max(0, Math.min(menu.length - 1, index + (event.key === 'ArrowDown' ? 1 : -1)))]?.focus();
        } else if (/^Arrow/.test(event.key)) event.preventDefault();
        return;
      }
      if (isBack) {
        event.preventDefault();
        if (event.repeat) return;
        // Back order (P12): scrub, Skip intro, Up next, HUD, then leave. Panels handle their own Back.
        if (heldSeekRef.current || dragRef.current) endScrub(false);
        else if (skipShown && !hudVisible) {
          setDismissedSkip(skipShown.startTimeOffset);
          screenRef.current?.focus({ preventScroll: true });
        } else if (upNext || status === 'failed' || status === 'loading') leave(null, status === 'ended');
        else if (hudVisible) {
          if (active instanceof HTMLElement) active.blur();
          setHudVisible(false);
        } else leave();
        return;
      }
      if (event.repeat && event.key === 'Enter' && active instanceof HTMLButtonElement) {
        event.preventDefault();
        return;
      }
      if (status !== 'active' || restartingRef.current) return;
      const key = event.key.toLowerCase();
      if ((key === 'k' || key === ' ' || key === 'enter') && !(active instanceof HTMLButtonElement && key !== 'k')) {
        event.preventDefault();
        if (!event.repeat) {
          togglePlayPause();
          if (!hudVisible) focusPlay();
        }
      } else if (key === 'f' || key === 'm') {
        event.preventDefault();
        if (!event.repeat) (key === 'f' ? toggleFullscreen : toggleMute)();
      } else if (/^Arrow/.test(event.key)) {
        event.preventDefault();
        const horizontal = event.key === 'ArrowLeft' || event.key === 'ArrowRight';
        if (horizontal && skipShown && !hudVisible) return;
        if (horizontal && (!hudVisible || active === sliderRef.current || heldSeekRef.current)) {
          const current = heldSeekRef.current;
          const stepped = stepHeldSeek(current, event.key as HeldSeek['key'], event.repeat,
            event.timeStamp, computePositionMs(), durationMs);
          if (stepped) {
            if (!current) holdFrame();
            heldSeekRef.current = stepped;
            setScrub(stepped);
            setCurrentMs(stepped.positionMs);
            if (scrubTimerRef.current !== null) window.clearTimeout(scrubTimerRef.current);
            scrubTimerRef.current = window.setTimeout(() => endScrub(true), 600);
          }
          revealHud();
          if (!hudVisible) window.requestAnimationFrame(() => sliderRef.current?.focus({ preventScroll: true }));
          return;
        }
        if (!hudVisible) {
          // The HUD opens on Play.
          revealHud();
          focusPlay();
          return;
        }
        // Two rows: the bar, then the control row. The top-bar Back is for the mouse only.
        const row = Array.from(screenRef.current?.querySelectorAll<HTMLButtonElement>('.player-controls-row .player-hud-action') ?? [])
          .filter((button) => button.getClientRects().length > 0 && getComputedStyle(button).visibility === 'visible');
        const index = row.indexOf(active as HTMLButtonElement);
        const skipButton = skipRef.current;
        if (event.key === 'ArrowDown') {
          if (active === sliderRef.current || active === skipButton) focusPlay();
          else if (index < 0) setPlayerVolume(volume - 0.05);
        } else if (event.key === 'ArrowUp') {
          if (index >= 0) sliderRef.current?.focus();
          else if (active === sliderRef.current && skipButton) skipButton.focus();
          else if (active !== sliderRef.current) setPlayerVolume(volume + 0.05);
        } else if (index >= 0) row[Math.max(0, Math.min(row.length - 1, index + (key === 'arrowright' ? 1 : -1)))]?.focus();
        revealHud();
      }
    };
    const keyup = (event: KeyboardEvent) => {
      if (heldSeekRef.current?.key !== event.key) return;
      event.preventDefault();
      endScrub(true);
    };
    const onBlur = () => endScrub(false);
    window.addEventListener('keydown', keydown);
    window.addEventListener('keyup', keyup);
    window.addEventListener('blur', onBlur);
    return () => {
      window.removeEventListener('keydown', keydown);
      window.removeEventListener('keyup', keyup);
      window.removeEventListener('blur', onBlur);
    };
  }, [activePanel, computePositionMs, durationMs, endScrub, holdFrame, hudVisible, leave, moreOpen, revealHud, setPlayerVolume,
    skipShown, status, toggleFullscreen, toggleMute, togglePlayPause, upNext, volume]);

  useEffect(() => {
    // Keep the prompt actionable once shown. Input before the credits window resets the run.
    const reset = () => { if (!showStillWatching) setConsecutive(0); };
    window.addEventListener('keydown', reset, true);
    window.addEventListener('pointerdown', reset, true);
    window.addEventListener('pointermove', reset, true);
    return () => {
      window.removeEventListener('keydown', reset, true);
      window.removeEventListener('pointerdown', reset, true);
      window.removeEventListener('pointermove', reset, true);
    };
  }, [showStillWatching]);

  useEffect(() => {
    const exitOnBackground = () => {
      if (document.hidden && !finishedRef.current && !leavingRef.current) leave();
    };
    document.addEventListener('visibilitychange', exitOnBackground);
    return () => document.removeEventListener('visibilitychange', exitOnBackground);
  }, [leave]);

  useEffect(() => {
    if (status !== 'loading') return;
    setSlow(false);
    const timer = window.setTimeout(() => setSlow(true), 4000);
    return () => window.clearTimeout(timer);
  }, [status, reload]);

  useEffect(() => {
    if (status === 'failed') {
      setActivePanel(null);
      retryRef.current?.querySelector('button')?.focus({ preventScroll: true });
    }
  }, [status]);

  useEffect(() => {
    if (skipShown && !hudVisible) skipRef.current?.focus({ preventScroll: true });
  }, [skipShown, hudVisible]);

  useEffect(() => {
    if (activePanel !== 'episodes' || episodes !== null || !item?.grandparentRatingKey) return;
    const controller = new AbortController();
    setEpisodesFailed(false);
    void serverApi.fetchShowEpisodes(server, sessionStore.getOrCreateClientId(), item.grandparentRatingKey, controller.signal)
      .then((seasons) => setEpisodes(seasons.flatMap((season) => season.episodes).filter((episode) => episode.media.length)))
      .catch(() => { if (!controller.signal.aborted) setEpisodesFailed(true); });
    return () => controller.abort();
  }, [activePanel, episodeAttempt, episodes, item?.grandparentRatingKey, server, serverApi, sessionStore]);

  const seed = peekSeed(ratingKey);
  const art = item?.art ?? item?.grandparentArt ?? item?.thumb ?? seed?.artPath ?? seed?.posterPath;
  const backdrop = art ? buildTranscodePhotoUrl(displayedServer.baseUrl, art, displayedServer.accessToken, 1280, 720) : null;
  const title = item?.grandparentTitle ?? item?.title ?? seed?.title;
  const itemArtwork = item?.thumb;
  const itemTitle = item?.title;

  useEffect(() => {
    if (!('mediaSession' in navigator) || !itemTitle) return;
    const session = navigator.mediaSession;
    const controller = new AbortController();
    let objectUrl: string | undefined;
    session.metadata = new MediaMetadata({ title: itemTitle, artist: title === itemTitle ? undefined : title });
    if (itemArtwork) {
      const url = buildTranscodePhotoUrl(server.baseUrl, itemArtwork, server.accessToken, 384, 384);
      if (url) void fetch(url, { signal: controller.signal }).then((response) => {
        if (!response.ok) throw new Error();
        return response.blob();
      }).then((blob) => {
        if (controller.signal.aborted) return;
        objectUrl = URL.createObjectURL(blob);
        session.metadata = new MediaMetadata({ title: itemTitle, artist: title === itemTitle ? undefined : title,
          artwork: [{ src: objectUrl }] });
      }).catch(() => {});
    }
    const actions: [MediaSessionAction, MediaSessionActionHandler][] = [
      ['play', () => { if (!restartingRef.current) void videoRef.current?.play().catch(() => {}); }],
      ['pause', () => videoRef.current?.pause()],
      ['seekbackward', ({ seekOffset }) => seekToMs(computePositionMs() - 1000 * (seekOffset ?? 10))],
      ['seekforward', ({ seekOffset }) => seekToMs(computePositionMs() + 1000 * (seekOffset ?? 10))],
      ['seekto', ({ seekTime }) => { if (seekTime !== undefined) seekToMs(seekTime * 1000); }],
      ['stop', () => leave()],
    ];
    for (const [action, handler] of actions) {
      try { session.setActionHandler(action, handler); } catch { /* Browser support varies by action. */ }
    }
    return () => {
      controller.abort();
      if (objectUrl) URL.revokeObjectURL(objectUrl);
      session.metadata = null;
      for (const [action] of actions) {
        try { session.setActionHandler(action, null); } catch { /* Unsupported action. */ }
      }
    };
  }, [computePositionMs, itemArtwork, itemTitle, leave, seekToMs, server, title]);

  useEffect(() => {
    if ('mediaSession' in navigator) navigator.mediaSession.playbackState = isPlaying ? 'playing' : 'paused';
    return () => { if ('mediaSession' in navigator) navigator.mediaSession.playbackState = 'none'; };
  }, [isPlaying]);

  const retry = () => {
    if (!itemRef.current) {
      setReload((attempt) => attempt + 1);
      return;
    }
    const position = capturedPosMsRef.current;
    const compensate = failedCompensationRef.current;
    setStatus('active');
    if (!compensate) {
      restartAt(position);
      return;
    }
    setIsSwitchingStream(true);
    const gen = streamGenRef.current;
    void playbackQueue.run(async () => {
      if (!mountedRef.current || leavingRef.current || gen !== streamGenRef.current) return;
      try {
        await compensate();
        if (failedCompensationRef.current === compensate) failedCompensationRef.current = null;
        if (mountedRef.current && !leavingRef.current && gen === streamGenRef.current) restartAt(position);
      } catch {
        if (mountedRef.current && gen === streamGenRef.current) {
          setIsSwitchingStream(false);
          setStatus('failed');
        }
      }
    });
  };
  const seekBy = (delta: number) => {
    revealHud();
    seekToMs(computePositionMs() + delta);
  };
  const openPanel = (panel: PlayerPanel, trigger: HTMLButtonElement) => {
    endScrub(true);
    setMoreOpen(false);
    trigger.focus({ preventScroll: true });
    panelTriggerRef.current = trigger;
    setActivePanel(panel);
    revealHud();
  };
  const showHud = (status === 'active' || upNext) && (hudVisible || !!activePanel);
  const hudInteractive = showHud && !feedbackShown(status, pending, isSwitchingStream);
  // Closing any panel returns focus to the button that opened it, once the HUD can take focus again
  // (a quality or chapter change may restart the stream first).
  useEffect(() => {
    const trigger = panelTriggerRef.current;
    if (activePanel || !trigger || !hudInteractive) return;
    const frame = window.requestAnimationFrame(() => {
      if (trigger.isConnected && !trigger.closest('[inert]')) trigger.focus({ preventScroll: true });
      panelTriggerRef.current = null;
    });
    return () => window.cancelAnimationFrame(frame);
  }, [activePanel, hudInteractive]);
  const restoreUpNextFocus = useCallback(() => {
    const screen = screenRef.current;
    const focused = document.activeElement;
    if (screen?.querySelector('.kit-panel-backdrop') || leavingRef.current ||
        (focused !== document.body && !focused?.closest('.player-up-next'))) return;
    const target = screen?.querySelector<HTMLElement>('.player-hud-action.player-play-control:not([disabled])');
    if (target && !target.closest('[inert]')) target.focus({ preventScroll: true });
    else screen?.focus({ preventScroll: true });
  }, []);
  useLayoutEffect(() => {
    const screen = screenRef.current;
    const controls = screen?.querySelector('.player-controls-bottom');
    if (!screen || !controls || !showHud) return;
    const update = () => screen.style.setProperty('--player-controls-height', `${controls.getBoundingClientRect().height}px`);
    update();
    const observer = new ResizeObserver(update);
    observer.observe(controls);
    return () => observer.disconnect();
  }, [showHud, item]);
  const hasFrame = output !== null && (status === 'active' || status === 'ended');
  const feedback = feedbackShown(status, pending, isSwitchingStream);
  const showBuffering = status === 'active' && hasFrame && buffering && !feedback && !pending && !scrub && !dragging;

  return (
    <div ref={screenRef} className={`player-screen${showHud || upNext || skip || feedback ? '' : ' player-idle'}`}
      data-input-owner="player" data-player-active="true" tabIndex={-1}
      onPointerMove={revealHud} onFocusCapture={revealHud} onBlurCapture={revealHud}>
      <video ref={videoRef} className={`player-video${hasFrame ? ' has-frame' : ''}`}
        playsInline onClick={() => {
          revealHud();
          if (hudVisible && !activePanel && !matchMedia('(pointer: coarse)').matches) togglePlayPause();
        }} />
      {backdrop && <img className={`player-backdrop${hasFrame ? ' is-revealed' : ''}`} src={backdrop} alt="" />}

      {feedback && <div className="player-feedback" ref={retryRef}>
        {status !== 'failed' && <PlexSpinner />}
        {title && <h2>{title}</h2>}
        <p role={status === 'failed' ? 'alert' : 'status'}>
          {status === 'failed' ? Vocabulary.PLAYBACK_STOPPED
            : status === 'loading' ? slow ? 'Still getting this ready…' : 'Starting…' : 'Reconnecting'}
        </p>
        {status === 'failed' && <p>{unsupportedDolbyVision
          ? 'Plex can’t convert this Dolby Vision version for this browser.'
          : lastPositionLine(currentMs)}</p>}
        {isSwitchingStream && status === 'active' && <p>Resuming at {formatPosition(currentMs)}</p>}
        {status === 'failed' && <div className="player-recovery-actions">
          {!unsupportedDolbyVision && <KitButton label={Vocabulary.RETRY} variant="primary" onClick={retry} />}
          <KitButton label={Vocabulary.BACK_TO_TITLE} onClick={() => leave()} />
        </div>}
      </div>}

      {showBuffering && <PlayerBuffering hudVisible={showHud} />}

      {item && <PlayerHud
        item={item} server={server} part={primaryPart} audioId={selectedAudioId}
        position={currentMs} duration={durationMs} buffered={bufferedMs}
        sliderRef={sliderRef} scrub={scrub} dragOrigin={dragging ? dragRef.current?.origin : undefined}
        visible={showHud && !feedback} hasNext={!!nextEpisode}
        playing={isPlaying} fullscreen={isFullscreen} moreOpen={moreOpen} onMoreOpen={setMoreOpen}
        onBack={() => leave(null, status === 'ended')} onPlay={togglePlayPause} onSeekBy={seekBy}
        onStartOver={() => seekToMs(0)} onNext={() => nextEpisode && leave(nextEpisode, upNext)}
        onPanel={openPanel} onFullscreen={toggleFullscreen}
        onSliderDown={(event) => {
          if (restartingRef.current || !durationMs) return;
          endScrub(false);
          holdFrame();
          const position = computePositionMs();
          dragRef.current = { position, origin: position, pointerId: event.pointerId };
          event.currentTarget.setPointerCapture(event.pointerId);
          setDragging(true);
        }}
        onSliderInput={(position) => {
          if (dragRef.current) {
            dragRef.current.position = position;
            setCurrentMs(position);
          } else if (!heldSeekRef.current) seekToMs(position);
        }}
        onSliderUp={(event) => {
          if (dragRef.current?.pointerId !== event.pointerId) return;
          dragRef.current.position = event.currentTarget.valueAsNumber;
          endScrub(true);
        }}
        onSliderCancel={() => endScrub(false)}
        onSliderBlur={() => endScrub(!dragRef.current)}
      />}

      {skipShown && !feedback && <button ref={skipRef} type="button" className={`player-skip${showHud ? ' above-hud' : ''}`}
        data-focusable="true" onClick={() => seekToMs(skipShown.endTimeOffset)}>
        <Forward10Icon />{skipShown.type === 'intro' ? PlayerCopy.SKIP_INTRO : PlayerCopy.SKIP_CREDITS}</button>}

      <UpNext server={server} hud={showHud}
        content={card !== 'hidden' && card !== 'waiting' && !showStillWatching && !activePanel && !scrub && !dragging ? {
          episode: offeredEpisode, ended: status === 'ended',
          seconds: card === 'countdown' ? upNextSeconds : null, autoplay,
        } : null}
        onPlay={() => offeredEpisode && leave(offeredEpisode, true)}
        onWatchCredits={() => {
          setWatchCredits(true);
          setUpNextSeconds(10);
          revealHud();
        }}
        onExit={() => leave(null, status === 'ended', false, true)}
        onRestoreFocus={restoreUpNextFocus} />

      {showStillWatching && !activePanel && !scrub && !dragging && <StillWatching
        episodes={consecutive + 1} show={item?.grandparentTitle}
        onKeepWatching={() => offeredEpisode && leave(offeredEpisode, true)}
        onExit={() => leave(null, status === 'ended', false, true)} />}


      {item && <PlayerPanels panel={activePanel} item={item} server={server}
        onRefreshSubtitles={(loaded) => {
          const current = itemRef.current;
          if (!current || current.ratingKey !== loaded.ratingKey || leavingRef.current || transactionRef.current) {
            throw new Error('Playback changed during subtitle refresh');
          }
          const [media, ...other] = current.media;
          const part = media?.parts[0];
          const refreshedPart = getPrimaryPart(loaded);
          if (!media || !part || !refreshedPart || part.id !== refreshedPart.id) {
            throw new Error('Playback part changed during subtitle refresh');
          }
          const selected = getSelectedSubtitleStreamId(current);
          const subtitles = getSubtitleStreams(loaded).map((stream) => ({ ...stream, selected: stream.id === selected }));
          const updated = { ...part, streams: [...part.streams.filter((stream) => stream.streamType !== 3), ...subtitles] };
          const refreshed = { ...current, media: [{ ...media, parts: [updated, ...media.parts.slice(1)] }, ...other] };
          itemRef.current = refreshed;
          setItem(refreshed);
          return new Set(subtitles.flatMap(({ id }) => id === undefined ? [] : [id]));
        }}
        output={output} quality={effectiveQuality}
        audioId={selectedAudioId} subtitleId={selectedSubtitleId} pending={pending} failure={switchFailure}
        episodes={episodes} episodesFailed={episodesFailed} volume={volume} muted={isMuted}
        onChoose={applyStreamChange} onChapter={(position) => { seekToMs(position); closePanel(); }}
        onEpisode={(episode) => leave(episode)}
        onShuffle={() => {
          const queue = [...new Map(episodes?.filter((ep) => ep.ratingKey !== item.ratingKey)
            .map((ep) => [ep.ratingKey, ep])).values()];
          for (let i = queue.length - 1; i > 0; i--) {
            const j = Math.floor(Math.random() * (i + 1));
            [queue[i], queue[j]] = [queue[j]!, queue[i]!];
          }
          const [next, ...remaining] = queue;
          if (next) leave(next, false, false, false, remaining);
        }}
        onEpisodesRetry={() => setEpisodeAttempt((attempt) => attempt + 1)}
        onMute={toggleMute} onVolume={setPlayerVolume} onDismiss={closePanel} />}
      <ToastHost controller={toast} />
    </div>
  );
}

function feedbackShown(status: string, pending: StreamChoice | null, switching: boolean) {
  return status === 'failed' || status === 'loading' || (!pending && switching);
}

function PlayerBuffering({ hudVisible }: { hudVisible: boolean }) {
  const [showSpinner, setShowSpinner] = useState(false);
  const [showLabel, setShowLabel] = useState(false);
  useEffect(() => {
    const spinner = window.setTimeout(() => setShowSpinner(true), 400);
    const label = window.setTimeout(() => setShowLabel(true), 2000);
    return () => {
      window.clearTimeout(spinner);
      window.clearTimeout(label);
    };
  }, []);
  if (!showSpinner) return null;
  return <div data-player-buffering style={{
    position: 'absolute', zIndex: 2,
    top: `calc(var(--safe-top) + env(safe-area-inset-top, 0px) + ${hudVisible ? 48 : 0}px)`,
    right: 'var(--safe-h)', display: 'flex', alignItems: 'center', gap: 8,
    padding: '8px 12px', borderRadius: 'var(--r-pill)', background: '#000a',
    fontSize: '0.875rem', pointerEvents: 'none',
  }}>
    <PlexSpinner size={20} strokeWidth={2} label="Buffering" />
    {showLabel && <span aria-hidden="true">Buffering…</span>}
  </div>;
}
