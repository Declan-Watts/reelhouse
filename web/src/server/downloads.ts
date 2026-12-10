/** URL prefix for self-hosted TV downloads (APK, version.json, an install page). */
export const DOWNLOADS_PREFIX = '/download';

const DOWNLOAD_TYPES: Record<string, string> = {
  apk: 'application/vnd.android.package-archive',
  json: 'application/json; charset=utf-8',
  html: 'text/html; charset=utf-8',
  png: 'image/png',
  svg: 'image/svg+xml',
  jpg: 'image/jpeg',
};

/**
 * Maps a request path under /download/ to a file name relative to the download folder, or null.
 * Only plain names with a known type: no hidden files, no "..", no subfolders. "/download/" is
 * index.html. The caller still checks the file exists.
 */
export function downloadName(pathname: string): { name: string; type: string } | null {
  if (!pathname.startsWith(`${DOWNLOADS_PREFIX}/`)) return null;
  let name: string;
  try {
    name = decodeURIComponent(pathname.slice(DOWNLOADS_PREFIX.length + 1)) || 'index.html';
  } catch {
    return null;
  }
  if (!/^[A-Za-z0-9][A-Za-z0-9._-]*$/.test(name) || name.includes('..')) return null;
  const type = DOWNLOAD_TYPES[name.split('.').pop()!.toLowerCase()];
  return type ? { name, type } : null;
}
