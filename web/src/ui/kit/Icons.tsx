import { useId } from 'react';
import type { SVGProps } from 'react';

type IconProps = SVGProps<SVGSVGElement>;

function StrokeIcon({ children, ...props }: IconProps) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth={2}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
      {...props}
    >
      {children}
    </svg>
  );
}

function FillIcon({ children, ...props }: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true" {...props}>
      {children}
    </svg>
  );
}

export function BrandMarkIcon(props: IconProps) {
  // Reelhouse ribbon R on a cream tile. Master SVG: brand/mark.svg.
  const clip = `rh-mark-${useId().replace(/[^a-zA-Z0-9_-]/g, '')}`;
  return (
    <svg viewBox="0 0 512 512" aria-hidden="true" {...props}>
      <defs>
        <clipPath id={clip}>
          <path d="M206.5 376 A57 57 0 0 1 206.5 262 A125 125 0 0 1 297.4 301.1 L430.5 442 L273.7 442 L214.5 379.4 A11 11 0 0 0 206.5 376 Z" />
        </clipPath>
      </defs>
      <rect width="512" height="512" rx="112" fill="#F3E6D6" />
      <path
        fill="#0E0C0B"
        fillRule="evenodd"
        d="M88 71 H286 C360 71 409 120 409 190 C409 250 372 294 300 302 L186 302 V442 H88 Z M189 144 H262 C289 144 307 166 307 190 C307 214 289 235 262 235 H189 Z"
      />
      <g clipPath={`url(#${clip})`} fill="none" strokeWidth="39">
        <path stroke="#E0552A" d="M120 281 H206.5 A106 106 0 0 1 283.6 314.2 L430.8 470" />
        <path stroke="#F0A03A" d="M120 319 H206.5 A68 68 0 0 1 255.9 340.3 L378.5 470" />
        <path stroke="#5A2D1A" d="M120 357 H206.5 A30 30 0 0 1 228.3 366.4 L326.2 470" />
      </g>
    </svg>
  );
}

export function PlayIcon(props: IconProps) {
  return (
    <FillIcon {...props}>
      <path d="M7 5l12 7-12 7z" />
    </FillIcon>
  );
}

export function PauseIcon(props: IconProps) {
  return (
    <FillIcon {...props}>
      <path d="M6 5h4v14H6zM14 5h4v14h-4z" />
    </FillIcon>
  );
}

export function Back10Icon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M11 5L7 8l4 3" />
      <path d="M8 8h6a6 6 0 1 1-6 6" />
    </StrokeIcon>
  );
}

export function Forward10Icon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M13 5l4 3-4 3" />
      <path d="M16 8h-6a6 6 0 1 0 6 6" />
    </StrokeIcon>
  );
}

export function ChaptersIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M4 6h2M10 6h10M4 12h2M10 12h10M4 18h2M10 18h10" />
    </StrokeIcon>
  );
}

export function EpisodesIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <rect x="3" y="6" width="14" height="9" rx="1" />
      <path d="M7 19h14v-9" />
    </StrokeIcon>
  );
}

export function AudioSubsIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <rect x="3" y="6" width="18" height="12" rx="1.5" />
      <path d="M7 13h4M13 13h4M7 16h7" />
    </StrokeIcon>
  );
}

export function QualityIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M4 7h16M4 12h16M4 17h16M9 5v4M15 10v4M11 15v4" />
    </StrokeIcon>
  );
}

export function InfoIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <circle cx="12" cy="12" r="10" />
      <path d="M12 11v5M12 8h.01" />
    </StrokeIcon>
  );
}

export function StartOverIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M3 12a9 9 0 1 0 3-6.7" />
      <path d="M3 4v5h5" />
    </StrokeIcon>
  );
}

export function NextIcon(props: IconProps) {
  return (
    <FillIcon {...props}>
      <path d="M5 5l10 7-10 7zM17 5h2.5v14H17z" />
    </FillIcon>
  );
}

export function PlusIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M12 5v14M5 12h14" />
    </StrokeIcon>
  );
}

export function CheckIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M5 13l4.5 4.5L19 7" />
    </StrokeIcon>
  );
}

export function MoreIcon(props: IconProps) {
  return (
    <FillIcon {...props}>
      <circle cx="6.75" cy="12" r="1.75" />
      <circle cx="12" cy="12" r="1.75" />
      <circle cx="17.25" cy="12" r="1.75" />
    </FillIcon>
  );
}

export function CloudIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M6.5 18H18a4 4 0 0 0 .6-7.95A5.5 5.5 0 0 0 7.8 8.6 4.5 4.5 0 0 0 6.5 18z" />
    </StrokeIcon>
  );
}

export function TomatoIcon(props: IconProps) {
  return (
    <FillIcon {...props}>
      <path d="M12 6.5c-4.5 0-8 3.1-8 7.3C4 18.2 7.4 21 12 21s8-2.8 8-7.2c0-4.2-3.5-7.3-8-7.3zM11 3h2v4h-2z" />
    </FillIcon>
  );
}

export function PopcornIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M6 10l1.5 10h9L18 10z" />
      <path d="M7 10c-.5-2.5 1.5-4 3-3 .8-2 3.2-2 4 0 1.5-1 3.5.5 3 3" />
    </StrokeIcon>
  );
}

export function StarIcon(props: IconProps) {
  return (
    <FillIcon {...props}>
      <path d="M12 2.8l2.9 5.9 6.5.9-4.7 4.6 1.1 6.4L12 17.6l-5.8 3 1.1-6.4-4.7-4.6 6.5-.9z" />
    </FillIcon>
  );
}

export function CloseIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M6 6l12 12M18 6L6 18" />
    </StrokeIcon>
  );
}

export function ChevronLeftIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M15 5l-7 7 7 7" />
    </StrokeIcon>
  );
}

export function ChevronRightIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M9 5l7 7-7 7" />
    </StrokeIcon>
  );
}

export function ChevronDownIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M6 9l6 6 6-6" />
    </StrokeIcon>
  );
}

export function ChevronUpIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M6 15l6-6 6 6" />
    </StrokeIcon>
  );
}

export function SearchIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <circle cx="11" cy="11" r="7" />
      <path d="M16.2 16.2L20.5 20.5" />
    </StrokeIcon>
  );
}

export function VolumeIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M4 9h4l5-4v14l-5-4H4z" />
      <path d="M16.5 8.5a5 5 0 0 1 0 7M19 6a8.5 8.5 0 0 1 0 12" />
    </StrokeIcon>
  );
}

export function VolumeMutedIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M4 9h4l5-4v14l-5-4H4z" />
      <path d="M16.5 9.5L21 14M21 9.5L16.5 14" />
    </StrokeIcon>
  );
}

export function FullscreenIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M4 9V4h5M15 4h5v5M20 15v5h-5M9 20H4v-5" />
    </StrokeIcon>
  );
}

export function HomeIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M3 11l9-7 9 7" />
      <path d="M6 10v10h12V10" />
    </StrokeIcon>
  );
}

export function BrowseIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <rect x="4" y="4" width="6" height="6" />
      <rect x="14" y="4" width="6" height="6" />
      <rect x="4" y="14" width="6" height="6" />
      <rect x="14" y="14" width="6" height="6" />
    </StrokeIcon>
  );
}

export function WatchlistIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M6 4h12v16l-6-4-6 4z" />
    </StrokeIcon>
  );
}

export function AccountIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <circle cx="12" cy="8.5" r="3.5" />
      <path d="M5.5 19.5a6.5 6.5 0 0 1 13 0" />
    </StrokeIcon>
  );
}
