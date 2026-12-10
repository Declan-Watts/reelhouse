import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import type { PlexMetadataDto, SelectedServer } from '../../data/plexModels';
import { availableQualityOptions, getAudioStreams, getPrimaryPart, getSubtitleStreams, type QualityId } from '../../data/plexPlayback';
import { SegmentedControl, KitButton } from '../kit/Controls';
import { PlexSpinner } from '../kit/Loading';
import { OptionRow, type OptionItem } from '../kit/OptionsSheet';
import { SidePanel } from '../kit/Overlay';
import {
  formatEpisodeCode, formatEpisodeJoined, formatMediaBadges, formatPosition, playbackModeLabel, QUALITY_OPTIONS,
  switchFailedMessage, Vocabulary,
} from '../kit/vocabulary';
import { SearchIcon } from '../kit/Icons';
import { FindSubtitles, useSubtitleImport } from './OnlineSubtitles';
import { PlayerCopy } from './playerCopy';
import { codecLabel, decisionReason, decisionStreamLabel, orderedTracks, playbackMode, type PlayerOutput } from './playerDetails';

export type PlayerPanel = 'tracks' | 'quality' | 'chapters' | 'episodes' | 'info' | 'volume';

export const panelLabels: Record<PlayerPanel, string> = {
  tracks: PlayerCopy.AUDIO_SUBTITLES, quality: PlayerCopy.QUALITY, chapters: PlayerCopy.CHAPTERS,
  episodes: PlayerCopy.EPISODES, info: PlayerCopy.INFO, volume: PlayerCopy.VOLUME,
};

export type StreamChoice =
  | { kind: 'audio' | 'subtitles'; value: number }
  | { kind: 'quality'; value: QualityId };

export interface SwitchFailure {
  choice: StreamChoice;
  previousLabel: string;
}

export function choiceId(choice: StreamChoice) {
  return `${choice.kind}-${choice.value}`;
}

interface PlayerPanelsProps {
  panel: PlayerPanel | null;
  item: PlexMetadataDto;
  server: SelectedServer;
  onRefreshSubtitles: (item: PlexMetadataDto) => ReadonlySet<number>;
  output: PlayerOutput | null;
  quality: QualityId;
  audioId: number | null;
  subtitleId: number;
  pending: StreamChoice | null;
  failure: SwitchFailure | null;
  episodes: PlexMetadataDto[] | null;
  episodesFailed: boolean;
  volume: number;
  muted: boolean;
  onChoose: (choice: StreamChoice, label: string, previousLabel: string) => void;
  onChapter: (position: number) => void;
  onEpisode: (episode: PlexMetadataDto) => void;
  onShuffle: () => void;
  onEpisodesRetry: () => void;
  onVolume: (volume: number) => void;
  onMute: () => void;
  onDismiss: () => void;
}

export function PlayerPanels(props: PlayerPanelsProps) {
  const {
    panel, item, server, onRefreshSubtitles, output, quality, audioId, subtitleId, pending, failure, episodes, episodesFailed,
    volume, muted, onChoose, onChapter, onEpisode, onShuffle, onEpisodesRetry, onVolume, onMute, onDismiss,
  } = props;
  const subtitleImport = useSubtitleImport(item, server, onRefreshSubtitles);
  const [last, setLast] = useState(panel);
  const [group, setGroup] = useState('audio');
  const [findingSubtitles, setFindingSubtitles] = useState(false);
  const panelContent = useRef<HTMLDivElement>(null);
  const tracksScroll = useRef<number | null>(null);
  useEffect(() => {
    if (panel !== 'tracks') {
      setFindingSubtitles(false);
      tracksScroll.current = null;
    }
  }, [panel]);
  useLayoutEffect(() => {
    const content = panelContent.current;
    if (panel !== 'tracks' || !content || tracksScroll.current === null) return;
    if (findingSubtitles) {
      content.scrollTop = 0;
    } else {
      content.scrollTop = tracksScroll.current;
      content.querySelector<HTMLButtonElement>('[data-focus-id="opt-player-find-subtitles"]')?.focus({ preventScroll: true });
      tracksScroll.current = null;
    }
  }, [panel, findingSubtitles]);
  if (panel && last !== panel) setLast(panel);
  const shown = panel ?? last;
  if (!shown) return null;

  const backToTracks = () => setFindingSubtitles(false);
  const part = getPrimaryPart(item);
  const audioStreams = getAudioStreams(item);
  const currentAudio = audioStreams.find((s) => s.id === audioId);
  const audio = orderedTracks(audioStreams, currentAudio, navigator.language);
  const subtitles = orderedTracks(getSubtitleStreams(item), currentAudio, navigator.language);
  const audioLabel = audio.find((row) => row.id === audioId)?.label ?? Vocabulary.MODE_UNKNOWN;
  const subtitleLabel = subtitles.find((row) => row.id === subtitleId)?.label ?? 'Off';
  const cap = QUALITY_OPTIONS.find((option) => option.id === quality)!;
  const mode = output ? playbackModeLabel(playbackMode(output)) : 'Updating…';
  const resolution = output && output.width > 0 && output.height > 0 ? `${output.width} × ${output.height}` : undefined;
  const outputSize = resolution && output ? (output.height >= 2160 ? '4K' : `${output.height}p`) : undefined;
  const bitrate = output?.bitrate ? `${(output.bitrate / 1_000_000).toFixed(1)} Mbps` : undefined;
  const limit = quality === 'original' ? 'Your limit · Original' : `Your limit · ${quality} · ${cap.detail}`;

  const row = (
    choice: StreamChoice, label: string, previous: string, applied: boolean, detail?: string, nativeName?: string,
  ): OptionItem => {
    const id = choiceId(choice);
    const failed = failure && choiceId(failure.choice) === id;
    return {
      id, label, applied,
      pending: !!pending && choiceId(pending) === id,
      enabled: !pending && (choice.kind === 'quality' || part?.id !== undefined),
      error: !!failed,
      sublabel: failed ? switchFailedMessage(failure.previousLabel) : detail,
      // P12: the check alone means selected, so no "Playing" on the row.
      aside: failed ? Vocabulary.RETRY : nativeName,
      onClick: () => applied ? onDismiss() : onChoose(choice, label, previous),
    };
  };

  const status = pending ? Vocabulary.ROW_APPLYING : failure ? switchFailedMessage(failure.previousLabel) : null;
  const decision = output?.decision;
  const source = item.media[0];
  const container = part?.container ?? source?.container;
  const video = [codecLabel(source?.videoCodec), ...formatMediaBadges({ videoResolution: source?.videoResolution })];
  const audioFormat = [
    codecLabel(currentAudio?.codec ?? source?.audioCodec),
    ...formatMediaBadges({ audioChannels: currentAudio?.channels ?? source?.audioChannels }),
    currentAudio ? audioLabel : undefined,
  ];
  return (
    <div className={`player-panel-wrap panel-${shown}`}>
      <SidePanel open={panel !== null} title={panelLabels[shown]} subtitle={item.grandparentTitle ?? item.title}
        onDismiss={findingSubtitles ? backToTracks : onDismiss}>
        <div ref={panelContent} className="player-panel-content" data-scroll-vertical="true">
          {shown === 'tracks' && (findingSubtitles ? (panel === 'tracks' &&
            <FindSubtitles item={item} server={server} onClose={backToTracks} subtitleImport={subtitleImport} />
          ) : (
            <>
              <div className="player-track-tabs">
                <SegmentedControl ariaLabel="Track type" selectedId={group} onSelect={setGroup}
                  options={[{ id: 'audio', label: 'Audio' }, { id: 'subtitles', label: 'Subtitles' }]} />
              </div>
              <div className="player-track-groups" data-track-group={group}>
                <section className="player-track-audio">
                  <h4>Audio</h4>
                  {audio.length === 0 && <p>No audio tracks</p>}
                  {audio.map((track) => <OptionRow key={track.id} item={row(
                    { kind: 'audio', value: track.id }, track.label, audioLabel, track.id === audioId, track.detail, track.nativeName,
                  )} />)}
                </section>
                <section className="player-track-subtitles">
                  <h4>Subtitles</h4>
                  {subtitles.length === 0 ? <p>No subtitles available</p> : <>
                    <OptionRow item={row({ kind: 'subtitles', value: 0 }, 'Off', subtitleLabel, subtitleId === 0)} />
                    {subtitles.map((track) => <OptionRow key={track.id} item={row(
                      { kind: 'subtitles', value: track.id }, track.label, subtitleLabel, track.id === subtitleId, track.detail, track.nativeName,
                    )} />)}
                  </>}
                  {/* P12 f3: tracks first, Find subtitles online is the last row. */}
                  <div className="player-find-row">
                    <OptionRow item={{ id: 'player-find-subtitles', label: PlayerCopy.FIND_SUBTITLES, icon: <SearchIcon />,
                      enabled: !pending, onClick: () => {
                        tracksScroll.current = panelContent.current?.scrollTop ?? 0;
                        setFindingSubtitles(true);
                      } }} />
                  </div>
                </section>
              </div>
            </>
          ))}
          {shown === 'quality' && <>
            <p className="player-quality-now">
              {['Now playing', mode, outputSize, bitrate].filter(Boolean).join(' · ')}
            </p>
            <p className="player-muted">{limit}</p>
            {QUALITY_OPTIONS.filter((option) => availableQualityOptions(item).some((available) => available.id === option.id))
              .map((option) => <OptionRow key={option.id} item={row(
                { kind: 'quality', value: option.id }, option.label, cap.label, option.id === quality, option.detail,
              )} />)}
          </>}
          {shown === 'info' && <>
            <div className="player-info-columns">
              <InfoColumn title="Source" rows={[
                ['Container', container?.toUpperCase()],
                ['Video', video.filter(Boolean).join(' · ')],
                ['Audio', audioFormat.filter(Boolean).join(' · ')],
                ['Subtitles', subtitleLabel],
              ]} />
              {(decision || !output) && <InfoColumn title="Server decision" rows={[
                ['Playback', mode],
                ...(decision?.streams ?? []).map((stream) => {
                  const type = stream.streamType === 1 ? 'Video' : stream.streamType === 2 ? 'Audio' : 'Subtitles';
                  return [type, decisionStreamLabel(stream.decision, stream.codec)] as const;
                }),
                ['Reason', decision && decisionReason(decision)],
              ]} />}
              <InfoColumn title="Output" rows={output ? [
                ['Resolution', resolution],
                ['Bitrate', bitrate],
                ['Video', codecLabel(output.videoCodec)],
                ['Audio', codecLabel(output.audioCodec)],
              ] : [['Playback', 'Updating…']]} />
            </div>
            <p className="player-muted">{limit}</p>
          </>}
          {shown === 'chapters' && item.chapters?.map((chapter, index) => <OptionRow key={chapter.startTimeOffset} item={{
            id: `chapter-${index}`, label: chapter.tag || `Chapter ${index + 1}`,
            aside: formatPosition(chapter.startTimeOffset), onClick: () => onChapter(chapter.startTimeOffset),
          }} />)}
          {shown === 'episodes' && <>
            {episodes === null && (episodesFailed
              ? <KitButton label="Couldn't get episodes. Retry" onClick={onEpisodesRetry} />
              : <PlexSpinner size={24} />)}
            {episodes?.length === 0 && <p>No playable episodes</p>}
            {new Set(episodes?.map((episode) => episode.ratingKey).filter((key) => key !== item.ratingKey)).size > 1 &&
              <KitButton label="Shuffle episodes" onClick={onShuffle} />}
            {episodes?.map((episode) => {
              const current = episode.ratingKey === item.ratingKey;
              return <OptionRow key={episode.ratingKey} item={{
                id: episode.ratingKey, label: formatEpisodeJoined(formatEpisodeCode(episode.parentIndex, episode.index), episode.title),
                applied: current, onClick: () => current ? onDismiss() : onEpisode(episode),
              }} />;
            })}
          </>}
          {shown === 'volume' && <>
            <input className="player-volume-slider" type="range" min={0} max={1} step={0.05} value={muted ? 0 : volume}
              aria-label="Volume" aria-valuetext={`${Math.round((muted ? 0 : volume) * 100)} percent`}
              onChange={(event) => onVolume(event.currentTarget.valueAsNumber)} />
            <KitButton label={muted ? 'Unmute' : 'Mute'} onClick={onMute} />
          </>}
          {(shown === 'tracks' || shown === 'quality') && status && (
            <div className="player-sr-only" role={pending ? 'status' : 'alert'}>{status}</div>
          )}
        </div>
      </SidePanel>
    </div>
  );
}

function InfoColumn({ title, rows }: { title: string; rows: readonly (readonly [string, string | undefined])[] }) {
  const observed = rows.filter(([, value]) => value?.trim() && value.trim().toLowerCase() !== 'unknown');
  if (observed.length === 0) return null;
  return (
    <section>
      <h4>{title}</h4>
      <dl className="player-info-rows">
        {observed.map(([label, value], index) => (
          <div key={`${label}-${index}`}>
            <dt>{label}</dt>
            <dd>{value}</dd>
          </div>
        ))}
      </dl>
    </section>
  );
}
