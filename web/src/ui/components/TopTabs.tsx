import { useEffect, useRef, useState } from 'react';
import { trackPointerHover } from '../../nav/spatialNav';
import {
  AccountIcon,
  BrandMarkIcon,
  BrowseIcon,
  ChevronDownIcon,
  HomeIcon,
  SearchIcon,
  WatchlistIcon,
} from '../kit/Icons';
import { useReducedMotion } from '../kit/reducedMotion';
import { DOWNLOADS_ENABLED } from '../../data/downloadsClient';
import { DownloadIcon } from '../downloads/DownloadIcon';

export type MainTab = 'home' | 'browse' | 'search' | 'watchlist' | 'downloads';

export const MAIN_TABS: ReadonlyArray<{ readonly id: MainTab; readonly label: string; readonly path: string }> = [
  { id: 'home', label: 'Home', path: '/' },
  { id: 'browse', label: 'Browse', path: '/browse' },
  { id: 'search', label: 'Search', path: '/search' },
  { id: 'watchlist', label: 'Watchlist', path: '/watchlist' },
  { id: 'downloads', label: 'Downloads', path: '/downloads' },
];

/** Tabs this build shows: Downloads only when the downloads relay is set up. */
export const SHOWN_TABS = DOWNLOADS_ENABLED ? MAIN_TABS : MAIN_TABS.filter((tab) => tab.id !== 'downloads');

const TAB_SETTLE_MS = 150;

interface TopTabsProps {
  selected: MainTab;
  serverName: string;
  onSelect: (tab: MainTab) => void;
  onAccount: () => void;
  scrolled?: boolean;
  accountName?: string | null;
  avatarUrl?: string | null;
}

function TabIcon({ id }: { id: MainTab }) {
  switch (id) {
    case 'home':
      return <HomeIcon />;
    case 'browse':
      return <BrowseIcon />;
    case 'search':
      return <SearchIcon />;
    case 'watchlist':
      return <WatchlistIcon />;
    case 'downloads':
      return <DownloadIcon />;
  }
}

export function TopTabs({
  selected,
  serverName: _serverName,
  onSelect,
  onAccount,
  scrolled = false,
  accountName = null,
  avatarUrl = null,
}: TopTabsProps) {
  const barRef = useRef<HTMLElement | null>(null);
  const settleTimerRef = useRef<number | null>(null);
  const reducedMotion = useReducedMotion();

  useEffect(() => {
    const bar = barRef.current;
    if (!bar) return;
    const clearPending = () => {
      if (settleTimerRef.current !== null) {
        window.clearTimeout(settleTimerRef.current);
        settleTimerRef.current = null;
      }
    };
    const onArrowFocus = (event: Event) => {
      const target = event.target as HTMLElement | null;
      const tabId = target?.getAttribute('data-tab-id') as MainTab | null;
      clearPending();
      if (tabId && tabId !== selected) {
        if (reducedMotion) {
          onSelect(tabId);
        } else {
          settleTimerRef.current = window.setTimeout(() => {
            settleTimerRef.current = null;
            onSelect(tabId);
          }, TAB_SETTLE_MS);
        }
      }
    };
    bar.addEventListener('plex-tab-arrow-focus', onArrowFocus);
    return () => {
      clearPending();
      bar.removeEventListener('plex-tab-arrow-focus', onArrowFocus);
    };
  }, [selected, onSelect, reducedMotion]);

  const displayName = accountName?.trim() || null;
  const initial = displayName ? ([...displayName][0] ?? '').toUpperCase() : '';
  const [failedAvatar, setFailedAvatar] = useState<string | null>(null);
  const image = avatarUrl?.trim();

  return (
    <>
      <nav
        ref={barRef}
        className={`top-tabs${scrolled ? ' is-scrolled' : ''}`}
        aria-label="Primary navigation"
        data-focus-group="top-tabs"
        data-focus-row="top-tabs"
      >
        <div className="top-tabs-brand-wrap">
          <BrandMarkIcon className="top-tabs-brand" />
          <span className="top-tabs-wordmark">Reelhouse</span>
        </div>

        <div className="top-tabs-list">
          {SHOWN_TABS.map((tab) => {
            const isSelected = tab.id === selected;
            return (
              <button
                key={tab.id}
                type="button"
                className={`top-tab-btn${isSelected ? ' is-selected' : ''}`}
                data-focusable="true"
                data-focus-id={`tab-${tab.id}`}
                data-tab-id={tab.id}
                data-selected-tab={isSelected ? 'true' : undefined}
                data-focus-down="first-content"
                aria-current={isSelected ? 'page' : undefined}
                onClick={() => {
                  if (settleTimerRef.current !== null) {
                    window.clearTimeout(settleTimerRef.current);
                    settleTimerRef.current = null;
                  }
                  if (!isSelected) onSelect(tab.id);
                }}
                onPointerMove={trackPointerHover}
              >
                <span className="top-tab-label">{tab.label}</span>
                <span className="top-tab-underline" />
              </button>
            );
          })}
        </div>

        <div className="top-tabs-spacer" />

        <button
          type="button"
          className="account-pill"
          data-focusable="true"
          data-focus-id="account-pill"
          data-focus-down="first-content"
          aria-haspopup="dialog"
          aria-label={displayName ? `Account: ${displayName}` : 'Account'}
          onClick={onAccount}
          onPointerMove={trackPointerHover}
        >
          <span className="account-pill-avatar" aria-hidden="true">
            {initial ? (
              <span>{initial}</span>
            ) : (
              <AccountIcon className="account-pill-icon" style={{ width: '62%', height: '62%' }} />
            )}
            {image && image !== failedAvatar && (
              <img src={image} alt="" onError={() => setFailedAvatar(image)} />
            )}
          </span>
          <span className="account-pill-name">{displayName ?? 'Account'}</span>
          <ChevronDownIcon className="account-pill-chevron" />
        </button>
      </nav>

      {/* Phone bottom tab bar (visible <= 640px) */}
      <nav className="bottom-tab-bar" aria-label="Bottom navigation">
        {SHOWN_TABS.map((tab) => {
          const isSelected = tab.id === selected;
          return (
            <button
              key={tab.id}
              type="button"
              className={`bottom-tab-btn${isSelected ? ' is-selected' : ''}`}
              aria-current={isSelected ? 'page' : undefined}
              onClick={() => {
                if (!isSelected) onSelect(tab.id);
              }}
            >
              <TabIcon id={tab.id} />
              <span>{tab.label}</span>
            </button>
          );
        })}
      </nav>
    </>
  );
}
