import type { SessionStore } from '../data/sessionStore';

export type NavSound = 'move' | 'bump' | 'select' | 'back';

const SOUND_URLS: Record<NavSound, string> = {
  move: '/sounds/nav_move.wav',
  bump: '/sounds/nav_bump.wav',
  select: '/sounds/nav_select.wav',
  back: '/sounds/nav_back.wav',
};

const MOVE_THROTTLE_MS = 60;

export class SoundEngine {
  private readonly sessionStore: SessionStore;
  private ctx: AudioContext | null = null;
  private readonly buffers = new Map<NavSound, AudioBuffer>();
  private loadingPromise: Promise<void> | null = null;
  private enabled: boolean;
  private mutedInPlayer = false;
  private lastMoveMs = 0;
  private readonly listeners = new Set<(enabled: boolean) => void>();

  constructor(sessionStore: SessionStore) {
    this.sessionStore = sessionStore;
    this.enabled = sessionStore.getSoundsEnabled();
  }

  isEnabled(): boolean {
    return this.enabled;
  }

  setEnabled(enabled: boolean): void {
    this.enabled = enabled;
    this.sessionStore.setSoundsEnabled(enabled);
    for (const listener of this.listeners) {
      listener(enabled);
    }
  }

  toggleEnabled(): boolean {
    this.setEnabled(!this.enabled);
    return this.enabled;
  }

  subscribe(listener: (enabled: boolean) => void): () => void {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  }

  setMutedInPlayer(muted: boolean): void {
    this.mutedInPlayer = muted;
  }

  unlock(): void {
    if (typeof window === 'undefined') return;
    if (!this.ctx) {
      const AudioCtx =
        window.AudioContext ||
        (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
      if (!AudioCtx) return;
      try {
        this.ctx = new AudioCtx();
      } catch {
        return;
      }
    }
    if (this.ctx.state === 'suspended') {
      void this.ctx.resume().catch(() => {});
    }
    if (!this.loadingPromise) {
      this.loadingPromise = this.preloadAll();
    }
  }

  play(sound: NavSound): void {
    if (!this.enabled || this.mutedInPlayer) return;
    const now = performance.now();
    if (sound === 'move') {
      if (now - this.lastMoveMs < MOVE_THROTTLE_MS) return;
      this.lastMoveMs = now;
    }

    this.unlock();
    const ctx = this.ctx;
    if (!ctx) return;

    const buffer = this.buffers.get(sound);
    if (!buffer) return;

    try {
      const source = ctx.createBufferSource();
      source.buffer = buffer;
      source.connect(ctx.destination);
      source.start(0);
    } catch {
      // Ignore Web Audio playback errors (e.g. before gesture unlock)
    }
  }

  private async preloadAll(): Promise<void> {
    const ctx = this.ctx;
    if (!ctx) return;
    const entries = Object.entries(SOUND_URLS) as Array<[NavSound, string]>;
    await Promise.all(
      entries.map(async ([name, url]) => {
        try {
          const response = await fetch(url);
          if (!response.ok) return;
          const arrayBuffer = await response.arrayBuffer();
          const audioBuffer = await ctx.decodeAudioData(arrayBuffer);
          this.buffers.set(name, audioBuffer);
        } catch {
          // Ignore sound preload errors in headless/offline environments
        }
      }),
    );
  }
}
