import { useEffect, useRef, useState } from 'react';
import { getSubtitleStreams } from '../../data/plexPlayback';
import type { PlexMetadataDto, SelectedServer } from '../../data/plexModels';
import { useAppServices } from '../../services/appServices';
import { KitButton } from '../kit/Controls';
import { PlexSpinner } from '../kit/Loading';
import { OptionRow } from '../kit/OptionsSheet';
import { Vocabulary } from '../kit/vocabulary';
import { pollSubtitleTracks, type SubtitleRefresh } from './subtitleRefresh';

interface OnlineSubtitle {
  key: string;
  title?: string;
  displayTitle?: string;
  providerTitle?: string;
  format?: string;
}

function readResults(value: unknown): OnlineSubtitle[] {
  const response = value as { MediaContainer?: { Stream?: unknown[] } } | null;
  const results = new Map<string, OnlineSubtitle>();
  for (const value of response?.MediaContainer?.Stream ?? []) {
    if (!value || typeof value !== 'object') continue;
    const { key, title, displayTitle, providerTitle, format } = value as Partial<OnlineSubtitle>;
    if (typeof key !== 'string' || !key.trim() || results.has(key)) continue;
    results.set(key, {
      key,
      title: typeof title === 'string' ? title : undefined,
      displayTitle: typeof displayTitle === 'string' ? displayTitle : undefined,
      providerTitle: typeof providerTitle === 'string' ? providerTitle : undefined,
      format: typeof format === 'string' ? format : undefined,
    });
  }
  return [...results.values()];
}

export function useSubtitleImport(
  item: PlexMetadataDto,
  server: SelectedServer,
  onRefresh: (item: PlexMetadataDto) => ReadonlySet<number>,
) {
  const { serverApi, sessionStore } = useAppServices();
  const importRef = useRef<AbortController | null>(null);
  const [downloading, setDownloading] = useState<string | null>(null);
  const [importNote, setImportNote] = useState<string | null>(null);
  const [acceptedTrackIds, setAcceptedTrackIds] = useState<ReadonlySet<number> | null>(null);
  const [refreshResult, setRefreshResult] = useState<SubtitleRefresh | null>(null);

  useEffect(() => {
    setDownloading(null);
    setAcceptedTrackIds(null);
    setImportNote(null);
    setRefreshResult(null);
    return () => {
      importRef.current?.abort();
      importRef.current = null;
    };
  }, [item.ratingKey, server.id]);

  async function importOrRefresh(result?: OnlineSubtitle) {
    if (importRef.current) return;
    const previousIds = result
      ? new Set(getSubtitleStreams(item).flatMap(({ id }) => id === undefined ? [] : [id]))
      : acceptedTrackIds;
    if (!previousIds) return;
    const clientId = sessionStore.getOrCreateClientId();
    const controller = new AbortController();
    importRef.current = controller;
    const { signal } = controller;
    setImportNote(null);
    setRefreshResult(null);
    try {
      if (result) {
        setDownloading(result.key);
        setImportNote('Downloading subtitles…');
        try {
          await serverApi.downloadOnlineSubtitle(server, clientId, item.ratingKey, result.key, signal);
        } catch {
          if (!signal.aborted) setImportNote("Couldn't download subtitles.");
          return;
        }
        if (signal.aborted) return;
        setImportNote(null);
        setDownloading(null);
        setAcceptedTrackIds(previousIds);
      }
      const outcome = await pollSubtitleTracks(previousIds, async () => {
        const refreshed = await serverApi.fetchMetadata(server, clientId, item.ratingKey, { signal });
        signal.throwIfAborted();
        return onRefresh(refreshed);
      }, signal);
      if (!signal.aborted) {
        setRefreshResult(outcome);
        if (outcome === 'added') setAcceptedTrackIds(null);
      }
    } finally {
      if (importRef.current === controller) importRef.current = null;
      if (!signal.aborted) setDownloading(null);
    }
  }

  const note = importNote ?? (refreshResult === 'added' ? 'Subtitles added. Choose a track in Audio & Subtitles.'
    : refreshResult === 'pending' ? 'Download accepted. Your server is still adding the track.'
    : refreshResult === 'failed' ? "Download accepted. Couldn't refresh the subtitle list."
    : acceptedTrackIds ? 'Refreshing subtitle tracks…' : null);

  return {
    note, downloading, importOrRefresh,
    canDownload: downloading === null && acceptedTrackIds === null,
    canRefresh: acceptedTrackIds !== null && refreshResult !== null,
  };
}

export function FindSubtitles({ item, server, onClose, subtitleImport }: {
  item: PlexMetadataDto;
  server: SelectedServer;
  onClose: () => void;
  subtitleImport: ReturnType<typeof useSubtitleImport>;
}) {
  const { serverApi, sessionStore } = useAppServices();
  const back = useRef<HTMLDivElement>(null);
  const language = /^[a-z]{2}$/i.test(navigator.language.split('-')[0] ?? '') ? navigator.language.split('-')[0]! : 'en';
  const [attempt, setAttempt] = useState(0);
  const [results, setResults] = useState<OnlineSubtitle[] | null>(null);
  const [searchFailed, setSearchFailed] = useState(false);
  const ratingKey = item.ratingKey;
  const clientId = sessionStore.getOrCreateClientId();

  useEffect(() => {
    back.current?.querySelector('button')?.focus({ preventScroll: true });
  }, []);
  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;
    setSearchFailed(false);
    setResults(null);
    void serverApi.searchOnlineSubtitles(server, clientId, ratingKey, language, signal)
      .then((data: unknown) => { if (!signal.aborted) setResults(readResults(data)); })
      .catch(() => { if (!signal.aborted) setSearchFailed(true); });
    return () => controller.abort();
  }, [attempt, clientId, language, ratingKey, server, serverApi]);

  const { note, downloading, importOrRefresh, canDownload, canRefresh } = subtitleImport;
  return <div ref={back} className="player-online-subtitles">
    <KitButton label="Back to tracks" onClick={onClose} />
    <h4>Find subtitles online</h4>
    <p>{new Intl.DisplayNames([navigator.language], { type: 'language' }).of(language)}</p>
    {searchFailed ? <>
      <p role="alert">Couldn&apos;t search for subtitles.</p>
      <KitButton label={Vocabulary.RETRY} onClick={() => setAttempt((count) => count + 1)} />
    </> : results === null ? <PlexSpinner size={24} /> : results.length === 0 && <p>No subtitles found.</p>}
    {note && <p role="status">{note}</p>}
    {canRefresh && <KitButton label="Retry refresh" onClick={() => void importOrRefresh()} />}
    {results?.map((result, index) => <OptionRow key={result.key} item={{
      id: `online-subtitle-${index}`, label: result.title?.trim() || result.displayTitle || 'Subtitle',
      sublabel: [result.providerTitle, result.format?.toUpperCase()].filter(Boolean).join(' · '),
      aside: 'Download', enabled: canDownload, pending: downloading === result.key,
      onClick: () => void importOrRefresh(result),
    }} />)}
  </div>;
}
