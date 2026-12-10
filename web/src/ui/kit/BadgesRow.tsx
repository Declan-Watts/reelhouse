import { PopcornIcon, StarIcon, TomatoIcon } from './Icons';
import type { RatingDisplay } from './vocabulary';

interface BadgesRowProps {
  ratings?: readonly RatingDisplay[];
  contentRating?: string | null;
  mediaBadges?: readonly string[];
  className?: string;
}

export function RatingChip({ rating }: { rating: RatingDisplay }) {
  const kindClass =
    rating.kind === 'critic_ripe'
      ? 'is-ripe'
      : rating.kind === 'critic_rotten'
        ? 'is-rotten'
        : rating.kind === 'audience_upright'
          ? 'is-upright'
          : rating.kind === 'audience_spilled'
            ? 'is-spilled'
            : rating.kind === 'imdb'
              ? 'is-imdb'
              : 'is-tmdb';

  return (
    <span className={`kit-rating ${kindClass}`}>
      {(rating.kind === 'critic_ripe' || rating.kind === 'critic_rotten') && <TomatoIcon />}
      {(rating.kind === 'audience_upright' || rating.kind === 'audience_spilled') && <PopcornIcon />}
      {(rating.kind === 'imdb' || rating.kind === 'tmdb') && <StarIcon />}
      <span>{rating.valueText}</span>
      {rating.sourceLabel && <span className="kit-rating-src">{rating.sourceLabel}</span>}
    </span>
  );
}

export function BadgePill({ text, soft = true }: { text: string; soft?: boolean }) {
  return <span className={`kit-badge-pill${soft ? ' is-soft' : ''}`}>{text}</span>;
}

export function BadgesRow({
  ratings = [],
  contentRating,
  mediaBadges = [],
  className,
}: BadgesRowProps) {
  const cleanAge = contentRating?.trim() || null;
  if (ratings.length === 0 && !cleanAge && mediaBadges.length === 0) return null;

  return (
    <div className={`kit-badges-row${className ? ` ${className}` : ''}`}>
      {ratings.map((rating, idx) => (
        <RatingChip key={`${rating.kind}-${idx}`} rating={rating} />
      ))}
      {cleanAge && <BadgePill text={cleanAge} soft={false} />}
      {mediaBadges.map((label) => (
        <BadgePill key={label} text={label} soft />
      ))}
    </div>
  );
}
