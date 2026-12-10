import { describe, expect, it } from 'vitest';
import type { PlexServer } from '../data/plexModels';
import { SessionStore } from '../data/sessionStore';
import {
  ABOUT_LIBRARY_SCOPE,
  ABOUT_NON_AFFILIATION,
  accountInitial,
  formatAccountDisplayName,
  formatConnectionKindLabel,
  formatLibraryOwnerLine,
  normalizeReduceMotion,
  qualityShortLabel,
} from '../ui/settings/settingsHelpers';

describe('S5 Account menu & Settings helpers', () => {
  it('formats identity display names and initials with fallbacks', () => {
    expect(formatAccountDisplayName({ title: 'Alex', username: 'alex99' }, 'Home')).toBe('Alex');
    expect(formatAccountDisplayName({ title: ' ', username: 'alex99' }, 'Home')).toBe('alex99');
    expect(formatAccountDisplayName(null, 'Home')).toBe('Home');
    expect(accountInitial('alex')).toBe('A');
    expect(accountInitial('')).toBe('R');
  });

  it('formats ownership and connection kind labels', () => {
    const owned: PlexServer = {
      id: '1',
      name: 'Home',
      accessToken: 'tok',
      owned: true,
      connections: [],
    };
    const sharedWithOwner: PlexServer = {
      id: '2',
      name: 'Friend Box',
      accessToken: 'tok',
      owned: false,
      connections: [],
      sourceTitle: 'Jordan',
    };
    const sharedNoOwner: PlexServer = {
      id: '3',
      name: 'Other',
      accessToken: 'tok',
      owned: false,
      connections: [],
      sourceTitle: '  ',
    };

    expect(formatLibraryOwnerLine(owned)).toBe('Your library');
    expect(formatLibraryOwnerLine(sharedWithOwner)).toBe('Library of Jordan');
    expect(formatLibraryOwnerLine(sharedNoOwner)).toBe('Shared library');
    expect(formatLibraryOwnerLine(null)).toBeNull();

    expect(formatConnectionKindLabel('local')).toBe('Local');
    expect(formatConnectionKindLabel('remote')).toBe('Remote');
    expect(formatConnectionKindLabel('relay')).toBe('Relay');
    expect(formatConnectionKindLabel(null)).toBeNull();
  });

  it('normalizes invalid quality and reduce motion values safely', () => {
    expect(qualityShortLabel('invalid')).toBe('Original');
    expect(qualityShortLabel(null)).toBe('Original');
    expect(qualityShortLabel('720p')).toBe('Limit to 720p · 4 Mbps');
    expect(qualityShortLabel('1080p')).toBe('Limit to 1080p · 8 Mbps');

    expect(normalizeReduceMotion('bogus')).toBe('system');
    expect(normalizeReduceMotion('on')).toBe('on');
    expect(normalizeReduceMotion('off')).toBe('off');
  });

  it('includes required About copy with no em dashes', () => {
    expect(ABOUT_NON_AFFILIATION).toContain('not affiliated with Plex');
    expect(ABOUT_LIBRARY_SCOPE).toContain('movie and TV libraries');
    expect(ABOUT_NON_AFFILIATION).not.toContain('—');
    expect(ABOUT_LIBRARY_SCOPE).not.toContain('—');
  });

  it('persists all five settings across SessionStore relaunch', () => {
    const backing = new Map<string, string>();
    const fakeStorage = {
      getItem: (k: string) => backing.get(k) ?? null,
      setItem: (k: string, v: string) => {
        backing.set(k, v);
      },
      removeItem: (k: string) => {
        backing.delete(k);
      },
      clear: () => backing.clear(),
      key: (i: number) => [...backing.keys()][i] ?? null,
      get length() {
        return backing.size;
      },
    } as Storage;

    const prevWindow = globalThis.window;
    Object.defineProperty(globalThis, 'window', {
      value: { localStorage: fakeStorage },
      configurable: true,
    });
    try {
      const store1 = new SessionStore();
      store1.setAutoplayNext(false);
      store1.setPlaybackQuality('720p');
      store1.setSoundsEnabled(false);
      store1.setTrailerPreviewsEnabled(false);
      store1.setReduceMotion('on');

      const store2 = new SessionStore();
      expect(store2.getPreferences().autoplayNext).toBe(false);
      expect(store2.getPlaybackQuality()).toBe('720p');
      expect(store2.getSoundsEnabled()).toBe(false);
      expect(store2.getTrailerPreviewsEnabled()).toBe(false);
      expect(store2.getPreferences().reduceMotion).toBe('on');
    } finally {
      if (prevWindow === undefined) {
        delete (globalThis as Record<string, unknown>).window;
      } else {
        Object.defineProperty(globalThis, 'window', { value: prevWindow, configurable: true });
      }
    }
  });
});
