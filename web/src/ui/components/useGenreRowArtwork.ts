import { useCallback, useEffect, useRef, useState } from 'react';
import { pickUniqueGenreArtPath } from '../../data/catalogRepository';
import { buildTranscodePhotoUrl, type SelectedServer } from '../../data/plexModels';
import { useAppServices } from '../../services/appServices';

export function useGenreRowArtwork(server: SelectedServer, rowKey: string) {
  const { catalog } = useAppServices();
  const [artByKey, setArtByKey] = useState<Record<string, string | null>>({});
  const usedPathsRef = useRef<Set<string>>(new Set());
  const requestedRef = useRef<Set<string>>(new Set());
  const genRef = useRef(0);

  useEffect(() => {
    genRef.current += 1;
    usedPathsRef.current = new Set();
    requestedRef.current = new Set();
    setArtByKey({});
  }, [server.id, rowKey]);

  const requestGenreArt = useCallback(
    (sectionId: string, genreId: string, genreTitle?: string) => {
      const tileKey = `${sectionId}:${genreId}`;
      if (requestedRef.current.has(tileKey)) return;
      requestedRef.current.add(tileKey);
      const gen = genRef.current;

      void catalog
        .genreArtCandidates(sectionId, genreId, genreTitle)
        .then((candidates) => {
          if (genRef.current !== gen) return;
          const chosen = pickUniqueGenreArtPath(candidates, usedPathsRef.current);
          if (chosen) {
            usedPathsRef.current.add(chosen);
          }
          setArtByKey((prev) => (prev[tileKey] === chosen ? prev : { ...prev, [tileKey]: chosen }));
        })
        .catch(() => {
          if (genRef.current !== gen) return;
          setArtByKey((prev) => (prev[tileKey] === null ? prev : { ...prev, [tileKey]: null }));
        });
    },
    // Re-create when server or row resets so visible tiles re-trigger observation
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [catalog, server.id, rowKey],
  );

  const getGenreImageUrl = useCallback(
    (sectionId: string, genreId: string): string | null => {
      const path = artByKey[`${sectionId}:${genreId}`];
      if (!path) return null;
      return buildTranscodePhotoUrl(server.baseUrl, path, server.accessToken, 400, 192);
    },
    [artByKey, server.accessToken, server.baseUrl],
  );

  return { requestGenreArt, getGenreImageUrl };
}
