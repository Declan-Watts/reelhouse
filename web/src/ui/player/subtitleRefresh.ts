export type SubtitleRefresh = 'added' | 'pending' | 'failed';

export async function pollSubtitleTracks(
  previousTrackIds: ReadonlySet<number>,
  refresh: () => Promise<ReadonlySet<number>>,
  signal: AbortSignal,
): Promise<SubtitleRefresh | null> {
  let refreshed = false;
  for (const wait of [300, 600, 1200, 2000]) {
    if (signal.aborted) return null;
    await new Promise((resolve) => setTimeout(resolve, wait));
    if (signal.aborted) return null;
    try {
      const trackIds = await refresh();
      if (signal.aborted) return null;
      if ([...trackIds].some((id) => !previousTrackIds.has(id))) return 'added';
      refreshed = true;
    } catch {
      // The import was accepted. Keep polling independently of individual refresh failures.
    }
  }
  if (signal.aborted) return null;
  return refreshed ? 'pending' : 'failed';
}
