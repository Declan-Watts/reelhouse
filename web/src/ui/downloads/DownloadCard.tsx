import { useRef } from 'react';
import type { DownloadItem } from '../../data/downloads';
import type { MediaItem, SelectedServer } from '../../data/plexModels';
import { PosterCard } from '../kit/MediaCard';
import { Vocabulary } from '../kit/vocabulary';
import { homeArtUrl } from '../home/useHomeData';
import { downloadBadge, downloadOpenTarget, downloadProgressFraction, downloadStateLine } from './downloadsLogic';
import { useDownloadMatch } from './useDownloads';

const POSTER_SIZE = { width: 300, height: 450 };

/** Poster card for a download: title, then the state line on up to two lines. */
export function DownloadCard({
  item,
  server,
  watchlist,
  focusId,
  upTarget,
  fluid = false,
  onOpen,
  onNotFound,
}: {
  item: DownloadItem;
  server: SelectedServer;
  watchlist: readonly MediaItem[];
  focusId: string;
  upTarget?: string;
  fluid?: boolean;
  onOpen: (item: MediaItem) => void;
  onNotFound: () => void;
}) {
  const ref = useRef<HTMLDivElement>(null);
  const match = useDownloadMatch(server, item, watchlist, ref);
  const line = downloadStateLine(item);
  return (
    <div ref={ref} className={`download-card${fluid ? ' is-fluid' : ''}`} data-download-state={item.state}>
      <PosterCard
        title={item.title}
        subtitle={line}
        imageUrl={match?.posterPath ? homeArtUrl(server, match.posterPath, POSTER_SIZE) : null}
        fluid={fluid}
        progressFraction={downloadProgressFraction(item)}
        badgeLabel={downloadBadge(item)}
        showCaption={false}
        focusId={focusId}
        upTarget={upTarget}
        onClick={() => {
          const target = downloadOpenTarget(item, match);
          if (target) onOpen(target);
          else onNotFound();
        }}
      />
      <DownloadCaption title={item.title} line={line} failed={item.state === 'failed'} />
    </div>
  );
}

/** Last card in the Home row: opens the Downloads tab. */
export function DownloadsSeeAllCard({ focusId, upTarget, onClick }: { focusId: string; upTarget?: string; onClick: () => void }) {
  return (
    <div className="download-card">
      <PosterCard title={Vocabulary.DOWNLOADS_SEE_ALL} imageUrl={null} showCaption={false}
        focusId={focusId} upTarget={upTarget} onClick={onClick} />
      <DownloadCaption title={Vocabulary.DOWNLOADS_SEE_ALL} line={Vocabulary.DOWNLOADS} failed={false} />
    </div>
  );
}

function DownloadCaption({ title, line, failed }: { title: string; line: string; failed: boolean }) {
  return (
    <div className="media-card-caption download-card-caption" aria-hidden="true">
      <span className="media-card-title download-card-title">{title}</span>
      <span className={`media-card-subtitle download-card-line${failed ? ' is-failed' : ''}`}>{line}</span>
    </div>
  );
}
