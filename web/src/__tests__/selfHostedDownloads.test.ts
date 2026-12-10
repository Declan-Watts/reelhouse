import { describe, expect, it } from 'vitest';
import { downloadName } from '../server/downloads';

describe('self-hosted /download/ folder', () => {
  it('serves the APK, feed and install page with the right types', () => {
    expect(downloadName('/download/tv.apk')).toEqual({ name: 'tv.apk', type: 'application/vnd.android.package-archive' });
    expect(downloadName('/download/version.json')?.type).toContain('application/json');
    expect(downloadName('/download/')?.name).toBe('index.html');
  });

  it('refuses unknown types, hidden files, subfolders and escapes', () => {
    for (const bad of [
      '/download/notes.txt', '/download/.env', '/download/.git/config.json', '/download/../package.json',
      '/download/%2e%2e/package.json', '/download/a/b.apk', '/download/%2Fetc%2Fpasswd.json', '/downloadx/tv.apk',
      '/download/%E0%A4%A.apk',
    ]) {
      expect(downloadName(bad), bad).toBeNull();
    }
  });
});
