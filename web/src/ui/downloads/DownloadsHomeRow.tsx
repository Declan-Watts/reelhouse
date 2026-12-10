import { useMemo } from 'react';
import { homeDownloads, viewerOwns, type DownloadItem } from '../../data/downloads';
import type { MediaItem, SelectedServer } from '../../data/plexModels';
import { PosterRow } from '../kit/PosterRow';
import { Vocabulary } from '../kit/vocabulary';
import { DownloadCard, DownloadsSeeAllCard } from './DownloadCard';
import { HOME_DOWNLOADS_REFRESH_MS, useDownloadViewer, useDownloads } from './useDownloads';

export const ROW_DOWNLOADS = 'downloads';
const SEE_ALL = 'see_all';

/**
 * The viewer's own titles for the Home "Downloading" row, polled every 15 s while Home is shown.
 * Empty when none of theirs is on its way, and when the relay is out of reach (the row then hides).
 */
export function useHomeDownloads(): { items: DownloadItem[]; watchlist: readonly MediaItem[] } {
  const result = useDownloads(HOME_DOWNLOADS_REFRESH_MS);
  const viewer = useDownloadViewer();
  const items = useMemo(() => result?.kind === 'loaded'
    ? homeDownloads(result.snapshot, (item) => viewerOwns(viewer, item), Date.now()) : [], [result, viewer]);
  return { items, watchlist: viewer.watchlist };
}

/** Home "Downloading" row. Its last card opens the Downloads tab. */
export function DownloadsHomeRow({
  items,
  watchlist,
  server,
  focusId,
  upTarget,
  onOpen,
  onOpenAll,
}: {
  items: readonly DownloadItem[];
  watchlist: readonly MediaItem[];
  server: SelectedServer;
  focusId: (key: string) => string;
  upTarget?: string;
  onOpen: (item: MediaItem) => void;
  onOpenAll: () => void;
}) {
  if (items.length === 0) return null;
  const cards: Array<DownloadItem | null> = [...items, null];
  return (
    <div data-home-row="true" className="home-downloads">
      <PosterRow title={Vocabulary.DOWNLOADS_ROW} items={cards} rowId={ROW_DOWNLOADS}
        getKey={(item) => item?.id ?? SEE_ALL}
        renderItem={(item) => item ? (
          <DownloadCard item={item} server={server} watchlist={watchlist} focusId={focusId(item.id)}
            upTarget={upTarget} onOpen={onOpen} onNotFound={onOpenAll} />
        ) : (
          <DownloadsSeeAllCard focusId={focusId(SEE_ALL)} upTarget={upTarget} onClick={onOpenAll} />
        )}
      />
    </div>
  );
}
