import type Hls from 'hls.js';
import { buildTrailerPlaybackUrl, type TrailerSource } from '../../data/plexTrailers';
import { loadHls } from '../player/loadHls';

type VideoWithFrameCallback = HTMLVideoElement & {
  requestVideoFrameCallback?: (cb: () => void) => number;
  cancelVideoFrameCallback?: (id: number) => void;
};

export interface TrailerPlayOptions {
  muted?: boolean;
  onFirstFrame?: () => void;
  onEnded?: () => void;
  onError?: () => void;
}

/**
 * Reusable trailer player wrapping one HTMLVideoElement with lazy hls.js loading.
 * Supports muted background previews (Home) and unmuted trailer overlays (Title).
 * `stop()` halts playback immediately without waiting for timers.
 */
export class TrailerPlayer {
  private video: VideoWithFrameCallback | null = null;
  private hls: Hls | null = null;
  private frameCallbackId: number | null = null;
  private detachListeners: (() => void) | null = null;
  private generation = 0;

  attach(video: HTMLVideoElement | null): void {
    if (this.video === video) return;
    this.stop();
    this.video = video as VideoWithFrameCallback | null;
  }

  async play(
    source: TrailerSource,
    authToken: string,
    options: TrailerPlayOptions = {},
  ): Promise<void> {
    const gen = ++this.generation;
    const muted = options.muted ?? true;
    const hlsSupport = source.kind === 'hls' ? await loadHls().catch(() => null) : null;
    if (gen !== this.generation) return;

    this.releaseMedia();
    const video = this.video;
    if (!video) return;

    let playbackUrl: string;
    try {
      playbackUrl = buildTrailerPlaybackUrl(source, authToken);
    } catch {
      options.onError?.();
      return;
    }

    video.muted = muted;
    video.defaultMuted = muted;
    video.playsInline = true;
    video.loop = false;
    video.controls = false;

    let revealed = false;
    const reveal = () => {
      if (gen !== this.generation || revealed) return;
      revealed = true;
      options.onFirstFrame?.();
    };

    const onPlaying = () => {
      if (gen !== this.generation || revealed) return;
      if (typeof video.requestVideoFrameCallback === 'function') {
        this.frameCallbackId = video.requestVideoFrameCallback(() => {
          this.frameCallbackId = null;
          reveal();
        });
      } else {
        reveal();
      }
    };

    const onEnded = () => {
      if (gen !== this.generation) return;
      options.onEnded?.();
    };

    const onError = () => {
      if (gen !== this.generation) return;
      this.releaseMedia();
      options.onError?.();
    };

    video.addEventListener('playing', onPlaying);
    video.addEventListener('ended', onEnded);
    video.addEventListener('error', onError);
    this.detachListeners = () => {
      video.removeEventListener('playing', onPlaying);
      video.removeEventListener('ended', onEnded);
      video.removeEventListener('error', onError);
    };

    if (source.kind === 'hls') {
      if (hlsSupport?.Hls.isSupported()) {
        const { Hls: HlsCtor, workerPath } = hlsSupport;
        const hls = new HlsCtor({
          enableWorker: true,
          workerPath,
          lowLatencyMode: false,
          startFragPrefetch: true,
          capLevelToPlayerSize: true,
          startLevel: 0,
          maxBufferLength: 10,
          backBufferLength: 5,
        });
        this.hls = hls;
        hls.loadSource(playbackUrl);
        hls.attachMedia(video);
        hls.on(HlsCtor.Events.MANIFEST_PARSED, () => {
          if (gen !== this.generation) return;
          void video.play().catch(() => {});
        });
        hls.on(HlsCtor.Events.ERROR, (_event, data) => {
          if (data.fatal && gen === this.generation) {
            this.releaseMedia();
            options.onError?.();
          }
        });
      } else if (video.canPlayType('application/vnd.apple.mpegurl')) {
        video.src = playbackUrl;
        video.load();
        void video.play().catch(() => {});
      } else {
        this.releaseMedia();
        options.onError?.();
      }
    } else {
      video.src = playbackUrl;
      video.load();
      void video.play().catch(() => {});
    }
  }

  pause(): void {
    this.video?.pause();
  }

  resume(): void {
    void this.video?.play().catch(() => {});
  }

  togglePlayPause(): void {
    if (!this.video) return;
    if (this.video.paused) {
      this.resume();
    } else {
      this.pause();
    }
  }

  /** Immediately halts playback and invalidates any in-flight load. */
  stop(): void {
    this.generation += 1;
    this.releaseMedia();
  }

  dispose(): void {
    this.stop();
    this.video = null;
  }

  private releaseMedia(): void {
    if (this.detachListeners) {
      this.detachListeners();
      this.detachListeners = null;
    }
    const v = this.video;
    if (v && this.frameCallbackId !== null && typeof v.cancelVideoFrameCallback === 'function') {
      v.cancelVideoFrameCallback(this.frameCallbackId);
    }
    this.frameCallbackId = null;
    if (this.hls) {
      this.hls.destroy();
      this.hls = null;
    }
    if (v) {
      v.pause();
      v.removeAttribute('src');
      v.load();
    }
  }
}
