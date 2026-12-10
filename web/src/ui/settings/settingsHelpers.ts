import type { ConnectionKind, PlexServer } from '../../data/plexModels';
import { parseQualityId, type QualityId } from '../../data/plexPlayback';
import type { PlexIdentity, ReduceMotion } from '../../data/reelhouseContracts';
import { QUALITY_OPTIONS, Vocabulary, type QualityOptionDisplay } from '../kit/vocabulary';

// Injected by vite.config.ts from the TV app's versionName.
declare const __REELHOUSE_VERSION__: string;
export const REELHOUSE_VERSION = __REELHOUSE_VERSION__;
export const ABOUT_NON_AFFILIATION = 'Reelhouse is not affiliated with Plex.';
export const ABOUT_LIBRARY_SCOPE = 'Shows your movie and TV libraries.';
export const ABOUT_PRIVACY_SUMMARY =
  'Reelhouse connects directly to plex.tv and your Plex servers. It does not collect analytics or share your viewing history with third parties.';

export const WEB_LICENCES: readonly { readonly name: string; readonly licence: string }[] = [
  { name: 'React & React DOM', licence: 'MIT License' },
  { name: 'React Router', licence: 'MIT License' },
  { name: 'hls.js', licence: 'Apache License 2.0' },
  { name: 'Outfit Font', licence: 'SIL Open Font License 1.1' },
];

export function formatAccountDisplayName(
  identity: PlexIdentity | null | undefined,
  fallback: string,
): string {
  const title = identity?.title?.trim();
  if (title) return title;
  const username = identity?.username?.trim();
  if (username) return username;
  return fallback;
}

export function accountInitial(name: string): string {
  const first = name.trim().charAt(0);
  return first ? first.toUpperCase() : 'R';
}

export function formatLibraryOwnerLine(server: PlexServer | null | undefined): string | null {
  if (!server) return null;
  if (server.owned) return 'Your library';
  const owner = server.sourceTitle?.trim();
  return owner ? `Library of ${owner}` : 'Shared library';
}

export function formatConnectionKindLabel(
  kind: ConnectionKind | null | undefined,
): string | null {
  if (kind === 'local') return 'Local';
  if (kind === 'remote') return 'Remote';
  if (kind === 'relay') return 'Relay';
  return null;
}

export function qualityDisplayFor(id: string | null | undefined): QualityOptionDisplay {
  const normalized: QualityId = parseQualityId(id);
  return QUALITY_OPTIONS.find((q) => q.id === normalized) ?? QUALITY_OPTIONS[0]!;
}

export function qualityShortLabel(id: string | null | undefined): string {
  const normalized: QualityId = parseQualityId(id);
  const opt = qualityDisplayFor(normalized);
  if (normalized === 'original') return Vocabulary.QUALITY_ORIGINAL;
  return `${opt.label} · ${opt.detail}`;
}

export function normalizeReduceMotion(value: string | null | undefined): ReduceMotion {
  if (value === 'on' || value === 'off') return value;
  return 'system';
}

/** A2 help bar: the focused row's title and one plain sentence. */
export interface SettingsHelp {
  readonly title: string;
  readonly body: string;
}

export const SETTINGS_HELP = {
  autoplay: { title: 'Autoplay next episode', body: 'Plays the next episode after a 10 s countdown.' },
  sounds: { title: 'Navigation sounds', body: 'Plays subtle clicks as focus moves.' },
  trailers: { title: 'Trailer previews', body: 'Plays muted trailers on Home.' },
  reduceMotion: {
    title: 'Reduce motion',
    body: 'Removes route transitions, card scale and trailers. System follows the device setting.',
  },
  about: { title: 'About and licences', body: 'Version, TMDB attribution, privacy and licences.' },
  signOut: { title: 'Sign out', body: "You'll need to sign in with Plex again to browse your servers." },
} as const satisfies Record<string, SettingsHelp>;

export function qualityHelp(id: string | null | undefined): SettingsHelp {
  const normalized = parseQualityId(id);
  const opt = qualityDisplayFor(normalized);
  if (normalized === 'original') {
    return { title: opt.label, body: 'Plays the file as it is. Lower limits help on slow Wi-Fi. Applies to new streams.' };
  }
  return { title: `${opt.label} · ${opt.detail}`, body: 'The server converts files above this. Applies to new streams.' };
}

export function reduceMotionLabel(mode: ReduceMotion): string {
  return mode === 'on' ? 'On' : mode === 'off' ? 'Off' : 'System';
}

export function reduceMotionHelp(mode: ReduceMotion): SettingsHelp {
  if (mode === 'on') return { title: 'On', body: 'No route transitions, card scale or trailers.' };
  if (mode === 'off') return { title: 'Off', body: 'Full motion, even if the device asks for less.' };
  return { title: 'System', body: "Follows the device's accessibility setting." };
}

export function serverHelp(server: PlexServer | null | undefined, kind: ConnectionKind | null | undefined): SettingsHelp {
  const line = [formatLibraryOwnerLine(server), formatConnectionKindLabel(kind)].filter(Boolean).join(' · ');
  return { title: 'Server', body: line ? `${line}. OK to switch server.` : 'OK to switch server.' };
}
