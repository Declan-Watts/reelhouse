import { useMemo, useState } from 'react';
import { GenreTile } from '../components/BadgeComponents';
import { TopTabs, type MainTab } from '../components/TopTabs';
import { BadgesRow } from './BadgesRow';
import { TitleArt } from './TitleArt';
import { ConfirmDialog } from './ConfirmDialog';
import { KitBadge, KitStatusDot } from './KitBadge';
import { BackButton, Chip, KitButton, KitIconButton, SegmentedControl } from './Controls';
import {
  AudioSubsIcon,
  Back10Icon,
  ChaptersIcon,
  CheckIcon,
  ChevronLeftIcon,
  ChevronRightIcon,
  CloseIcon,
  CloudIcon,
  EpisodesIcon,
  Forward10Icon,
  FullscreenIcon,
  InfoIcon,
  MoreIcon,
  NextIcon,
  PauseIcon,
  PlayIcon,
  PlusIcon,
  PopcornIcon,
  QualityIcon,
  SearchIcon,
  StarIcon,
  StartOverIcon,
  TomatoIcon,
  VolumeIcon,
} from './Icons';
import { PlexSpinner, SkeletonGroup, SkeletonLandscapeRow } from './Loading';
import { LandscapeCard, PosterCard } from './MediaCard';
import { OptionsSheet } from './OptionsSheet';
import { SidePanel } from './Overlay';
import { PosterRow } from './PosterRow';
import { ToastHost, useToastController } from './Toast';
import {
  formatDate,
  formatMediaBadges,
  formatRating,
  formatRuntime,
  formatTimeLeft,
  resumedAtToast,
  showProgressLabel,
  switchFailedMessage,
  Vocabulary,
} from './vocabulary';

/**
 * Unlinked lazy route `/kit` showcasing every K1 component and state with local fixtures.
 * Responsive at 1440, 1024 and 390 px with zero horizontal overflow.
 */
export default function KitGallery() {
  const [selectedTab, setSelectedTab] = useState<MainTab>('home');
  const [headerScrolled, setHeaderScrolled] = useState(false);
  const [segment, setSegment] = useState('movies');
  const [selectedChip, setSelectedChip] = useState('genres');
  const [showPanel, setShowPanel] = useState(false);
  const [showOptions, setShowOptions] = useState(false);
  const [showConfirm, setShowConfirm] = useState(false);
  const toast = useToastController();

  const ratings = useMemo(
    () =>
      [
        formatRating('rottentomatoes://image.rating.ripe', 9.2),
        formatRating('rottentomatoes://image.rating.upright', 9.5),
        formatRating('rottentomatoes://image.rating.rotten', 0),
        formatRating('imdb://image.rating', 7.8),
        formatRating('themoviedb://image.rating', 7.8),
      ].filter((r): r is NonNullable<typeof r> => r !== null),
    [],
  );

  const mediaBadges = useMemo(
    () =>
      formatMediaBadges({
        videoResolution: '4k',
        doviPresent: true,
        audioProfile: 'truehd atmos',
        audioChannels: 8,
        hasSdhSubtitle: true,
      }),
    [],
  );

  const icons = useMemo(
    () => [
      { name: 'Play', node: <PlayIcon /> },
      { name: 'Pause', node: <PauseIcon /> },
      { name: 'Back 10', node: <Back10Icon /> },
      { name: 'Fwd 10', node: <Forward10Icon /> },
      { name: 'Chapters', node: <ChaptersIcon /> },
      { name: 'Episodes', node: <EpisodesIcon /> },
      { name: 'Audio', node: <AudioSubsIcon /> },
      { name: 'Quality', node: <QualityIcon /> },
      { name: 'Info', node: <InfoIcon /> },
      { name: 'Start over', node: <StartOverIcon /> },
      { name: 'Next', node: <NextIcon /> },
      { name: 'Plus', node: <PlusIcon /> },
      { name: 'Check', node: <CheckIcon /> },
      { name: 'More', node: <MoreIcon /> },
      { name: 'Cloud', node: <CloudIcon /> },
      { name: 'Tomato', node: <TomatoIcon /> },
      { name: 'Popcorn', node: <PopcornIcon /> },
      { name: 'Star', node: <StarIcon /> },
      { name: 'Close', node: <CloseIcon /> },
      { name: 'Search', node: <SearchIcon /> },
      { name: 'Volume', node: <VolumeIcon /> },
      { name: 'Full', node: <FullscreenIcon /> },
    ],
    [],
  );

  const landscapeItems = useMemo(
    () => [
      {
        id: 'cw',
        title: 'Dune: Part Two',
        subtitle: '2024',
        progressFraction: 0.42,
        timeLeftLabel: formatTimeLeft(96 * 60_000),
      },
      {
        id: 'ep',
        title: 'Below Deck Mediterranean',
        subtitle: 'S1 E4 · Lovesick Danny',
        progressFraction: 0.25,
        episodeCodeLabel: 'S1 E4',
        timeLeftLabel: formatTimeLeft(34 * 60_000),
      },
      {
        id: 'done',
        title: 'Completed Episode',
        subtitle: 'S1 E3 · Watched',
        watched: true,
        episodeCodeLabel: 'S1 E3',
      },
    ],
    [],
  );

  const posterItems = useMemo(
    () => [
      { id: 'new', title: 'Arrival', subtitle: '2016', badgeLabel: Vocabulary.NEW },
      { id: 'watched', title: 'Blade Runner 2049', subtitle: 'Watched', watched: true },
      { id: 'progress', title: 'GoodFellas', subtitle: '1h 45m left', progressFraction: 0.35 },
      { id: 'cloud', title: 'Interstellar', subtitle: '2014', notOnServer: true },
      { id: 'show', title: 'The Bear', subtitle: showProgressLabel(3, 28, 3) },
    ],
    [],
  );

  const genreItems = useMemo(
    () => [
      { id: 'action', name: 'Action', count: 112 },
      { id: 'scifi', name: 'Sci-Fi', count: 64 },
      { id: 'drama', name: 'Drama', count: 189 },
      { id: 'comedy', name: 'Comedy', count: null },
    ],
    [],
  );

  return (
    <div className="kit-gallery" data-focus-content="true">
      <TopTabs
        selected={selectedTab}
        serverName="Home Server"
        accountName="Sam"
        scrolled={headerScrolled}
        onSelect={setSelectedTab}
        onAccount={() => setShowOptions(true)}
      />

      <section className="kit-gallery-section">
        <TitleArt title="Reelhouse Kit Gallery" />
        <div className="t-body-medium">
          {[formatRuntime(166 * 60_000), formatTimeLeft(49 * 60_000), formatDate('2016-05-24')]
            .filter(Boolean)
            .join(' · ')}
        </div>
        <BadgesRow ratings={ratings} contentRating="PG-13" mediaBadges={mediaBadges} />
      </section>

      <section className="kit-gallery-section">
        <h2 className="t-title-large">Controls & Overlays</h2>
        <div className="kit-gallery-wrap" data-focus-row="kit-buttons">
          <BackButton onClick={() => toast.show('Back pressed')} />
          <KitButton
            label={Vocabulary.RESUME}
            sublabel={formatTimeLeft(49 * 60_000)}
            icon={<PlayIcon />}
            variant="primary"
            progressFraction={0.64}
            onClick={() => toast.show(resumedAtToast(43 * 60_000 + 10_000))}
          />
          <KitButton
            label={Vocabulary.WATCHLIST}
            icon={<PlusIcon />}
            onClick={() =>
              toast.show(Vocabulary.TOAST_WATCHLIST_REMOVED, {
                actionLabel: Vocabulary.UNDO,
                onAction: () => toast.show(Vocabulary.TOAST_WATCHLIST_SAVED),
              })
            }
          />
          <KitButton
            label="Error toast"
            variant="ghost"
            onClick={() => toast.show("Couldn't remove", { actionLabel: Vocabulary.RETRY, onAction: () => {}, assertive: true })}
          />
          <KitButton label="Side panel" onClick={() => setShowPanel(true)} />
          <KitButton label="Options" onClick={() => setShowOptions(true)} />
          <KitButton label="Confirm" onClick={() => setShowConfirm(true)} />
          <KitButton
            label={headerScrolled ? 'Header: Solid' : 'Header: Clear'}
            variant="ghost"
            onClick={() => setHeaderScrolled((prev) => !prev)}
          />
          <KitButton
            label="Remove"
            variant="destructive"
            onClick={() => toast.show(Vocabulary.TOAST_WATCHLIST_REMOVED)}
          />
          <KitButton label="Unavailable" disabled onClick={() => {}} />
          <KitIconButton icon={<ChevronLeftIcon />} label="Previous" onClick={() => {}} />
          <KitIconButton icon={<ChevronRightIcon />} label="Next" onClick={() => {}} />
          <KitIconButton icon={<MoreIcon />} label="More options" onClick={() => setShowOptions(true)} />
        </div>

        <div className="kit-gallery-wrap" data-focus-row="kit-filters">
          <SegmentedControl
            ariaLabel="Library type"
            options={[
              { id: 'movies', label: 'Movies' },
              { id: 'shows', label: 'TV Shows' },
            ]}
            selectedId={segment}
            onSelect={setSegment}
          />
          <Chip label="Genres" selected={selectedChip === 'genres'} onClick={() => setSelectedChip('genres')} />
          <Chip label="All" selected={selectedChip === 'all'} onClick={() => setSelectedChip('all')} />
          <Chip label="Unwatched" selected={selectedChip === 'unwatched'} onClick={() => setSelectedChip('unwatched')} />
          <Chip label="Collections" selected={selectedChip === 'collections'} onClick={() => setSelectedChip('collections')} />
        </div>
      </section>

      <section className="kit-gallery-section">
        <h2 className="t-title-large">Badges and status (one style)</h2>
        <div className="kit-gallery-row" style={{ display: 'flex', flexWrap: 'wrap', gap: 10, alignItems: 'center' }}>
          <KitBadge label="4K" />
          <KitBadge label="PG-13" outlined />
          <KitBadge label="Ready to watch" tone="ready" icon={<CheckIcon />} />
          <KitBadge label="Looking" tone="wait" />
          <KitBadge label="Failed" tone="fail" />
          <span style={{ position: 'relative', display: 'inline-flex', gap: 10 }}>
            <KitBadge label="Requested" tone="wait" />
            <KitBadge label="49 min left" />
          </span>
        </div>
        <div style={{ display: 'flex', gap: 16, alignItems: 'center', marginTop: 12 }}>
          {(['neutral', 'ready', 'wait', 'fail'] as const).map((tone) => (
            <span key={tone} style={{ display: 'inline-flex', gap: 6, alignItems: 'center' }}>
              <KitStatusDot tone={tone} />
              <span className="t-body-large">{tone}</span>
            </span>
          ))}
        </div>
      </section>

      <PosterRow
        title="Landscape Cards"
        subtitle="Continue Watching & Episodes"
        items={landscapeItems}
        getKey={(item) => item.id}
        rowId="kit-landscape"
        variant="landscape"
        renderItem={(item) => (
          <LandscapeCard
            title={item.title}
            subtitle={item.subtitle}
            imageUrl={null}
            watched={item.watched}
            progressFraction={item.progressFraction}
            episodeCodeLabel={item.episodeCodeLabel}
            timeLeftLabel={item.timeLeftLabel}
            onClick={() => toast.show(`Opened ${item.title}`)}
            onOptions={() => setShowOptions(true)}
          />
        )}
      />

      <PosterRow
        title="Poster Cards"
        subtitle="States: New, Watched, Progress, Cloud, Fallback"
        items={posterItems}
        getKey={(item) => item.id}
        rowId="kit-posters"
        variant="posters"
        renderItem={(item) => (
          <PosterCard
            title={item.title}
            titleLines={2}
            subtitle={item.subtitle}
            imageUrl={null}
            watched={item.watched}
            progressFraction={item.progressFraction}
            notOnServer={item.notOnServer}
            badgeLabel={item.badgeLabel}
            onClick={() => toast.show(item.title)}
            onOptions={() => setShowOptions(true)}
          />
        )}
      />

      <PosterRow
        title="Genre Tiles"
        items={genreItems}
        getKey={(g) => g.id}
        rowId="kit-genres"
        variant="genres"
        renderItem={(g, idx) => (
          <GenreTile
            name={g.name}
            index={idx}
            count={g.count}
            onClick={() => toast.show(g.name)}
          />
        )}
      />

      <section className="kit-gallery-section">
        <div className="kit-gallery-wrap">
          <h2 className="t-title-large">Loading States</h2>
          <PlexSpinner size={24} strokeWidth={2.5} />
        </div>
      </section>
      <SkeletonGroup delayMs={0}>
        <SkeletonLandscapeRow count={2} showHeading={false} />
      </SkeletonGroup>

      <section className="kit-gallery-section">
        <h2 className="t-title-large">Icon Set</h2>
        <div className="kit-gallery-icons">
          {icons.map((ic) => (
            <span key={ic.name} className="kit-gallery-icon-pill">
              {ic.node}
              <span>{ic.name}</span>
            </span>
          ))}
        </div>
      </section>

      <SidePanel
        open={showPanel}
        title={Vocabulary.HUD_AUDIO_SUBTITLES}
        subtitle="Dune: Part Two"
        onDismiss={() => setShowPanel(false)}
      >
        <p className="t-body-medium">
          Side panel on desktop and bottom sheet on phone. Traps Tab and arrow focus and dismisses on Back.
        </p>
        <div style={{ marginTop: 12 }}>
          <KitButton label="Apply" variant="primary" onClick={() => setShowPanel(false)} />
        </div>
      </SidePanel>

      <OptionsSheet
        open={showOptions}
        title="Options"
        subtitle="Dune: Part Two"
        options={[
          {
            id: 'playing',
            label: 'English (US)',
            sublabel: 'TrueHD Atmos 7.1',
            aside: Vocabulary.ROW_PLAYING,
            applied: true,
            onClick: () => setShowOptions(false),
          },
          {
            id: 'applying',
            label: 'French (FR)',
            pending: true,
            onClick: () => {},
          },
          {
            id: 'error',
            label: 'Spanish (ES)',
            sublabel: switchFailedMessage('English (US)'),
            aside: Vocabulary.RETRY,
            error: true,
            onClick: () => setShowOptions(false),
          },
          {
            id: 'remove',
            label: 'Remove from Continue Watching',
            icon: <CloseIcon />,
            onClick: () => {
              setShowOptions(false);
              toast.show('Removed from Continue Watching', {
                actionLabel: Vocabulary.UNDO,
                onAction: () => {},
              });
            },
          },
        ]}
        onDismiss={() => setShowOptions(false)}
      />

      <ConfirmDialog
        open={showConfirm}
        title="Mark Season 1 watched?"
        body="10 episodes will be marked watched. S1 E4 loses its place."
        confirmLabel="Mark watched"
        onConfirm={() => {
          setShowConfirm(false);
          toast.show('Marked Season 1 watched');
        }}
        onCancel={() => setShowConfirm(false)}
      />

      <ToastHost controller={toast} />
    </div>
  );
}
