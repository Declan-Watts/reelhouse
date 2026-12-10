export interface HomePlaybackStop {
  serverId: string;
  ratingKey: string;
  positionMs: number;
  durationMs: number;
  stopped: Promise<unknown>;
}

let lastStop: HomePlaybackStop | null = null;

export function noteHomePlaybackStopped(stop: HomePlaybackStop): void {
  lastStop = stop;
}

export function takeHomePlaybackStop(serverId: string): HomePlaybackStop | null {
  if (lastStop?.serverId !== serverId) return null;
  const stop = lastStop;
  lastStop = null;
  return stop;
}

export async function waitForHomePlaybackStop(stop: HomePlaybackStop): Promise<boolean> {
  let timer: ReturnType<typeof setTimeout> | undefined;
  try {
    return await Promise.race([
      stop.stopped.then(() => true, () => false),
      new Promise<false>((resolve) => { timer = setTimeout(() => resolve(false), 2000); }),
    ]);
  } finally {
    clearTimeout(timer);
  }
}
