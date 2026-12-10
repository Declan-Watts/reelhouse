import { BrandMarkIcon } from './Icons';

interface FallbackTileProps {
  title: string;
  subtitle?: string | null;
  showText?: boolean;
}

/**
 * Branded fallback/loading tile shown while artwork loads or when artwork is missing/unavailable.
 * Pass `showText={false}` when a caption already appears below the card so titles are not repeated.
 */
export function FallbackTile({ title, subtitle, showText = true }: FallbackTileProps) {
  if (!showText) {
    return (
      <div className="kit-fallback-tile is-mark-only" aria-hidden="true">
        <BrandMarkIcon className="kit-fallback-brand is-centered" />
      </div>
    );
  }
  return (
    <div className="kit-fallback-tile" aria-hidden="true">
      <BrandMarkIcon className="kit-fallback-brand" />
      <div className="kit-fallback-copy">
        <span className="kit-fallback-title clamp-2">{title}</span>
        {subtitle && <span className="kit-fallback-sub clamp-1">{subtitle}</span>}
      </div>
    </div>
  );
}
