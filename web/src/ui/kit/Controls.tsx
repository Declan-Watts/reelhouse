import type { ReactNode } from 'react';
import { trackPointerHover } from '../../nav/spatialNav';
import { ChevronLeftIcon } from './Icons';

export type KitButtonVariant = 'primary' | 'secondary' | 'ghost' | 'destructive';

interface KitButtonProps {
  label: string;
  onClick: () => void;
  sublabel?: string | null;
  icon?: ReactNode;
  variant?: KitButtonVariant;
  progressFraction?: number | null;
  disabled?: boolean;
  focusId?: string;
  upTarget?: string;
  className?: string;
}

export function KitButton({
  label,
  onClick,
  sublabel,
  icon,
  variant = 'secondary',
  progressFraction,
  disabled = false,
  focusId,
  upTarget,
  className,
}: KitButtonProps) {
  const classes = ['kit-btn', `is-${variant}`, className ?? '']
    .filter(Boolean)
    .join(' ');
  const pct =
    progressFraction != null && progressFraction > 0
      ? `${Math.min(100, Math.max(0, progressFraction * 100)).toFixed(1)}%`
      : null;

  return (
    <button
      type="button"
      className={classes}
      data-focusable="true"
      data-focus-id={focusId}
      data-focus-up={upTarget}
      disabled={disabled}
      onClick={onClick}
      onPointerMove={trackPointerHover}
    >
      {icon}
      {sublabel ? (
        <span className="kit-btn-copy">
          <span>{label}</span>
          <span className="kit-btn-sub">{sublabel}</span>
        </span>
      ) : (
        <span>{label}</span>
      )}
      {pct && (
        <span className="kit-btn-meter" aria-hidden="true">
          <span style={{ width: pct }} />
        </span>
      )}
    </button>
  );
}

/** Round glass button for a single icon: pager chevrons, More, Close. */
export function KitIconButton({
  icon,
  label,
  onClick,
  disabled = false,
  focusId,
  className,
}: {
  icon: ReactNode;
  label: string;
  onClick: () => void;
  disabled?: boolean;
  focusId?: string;
  className?: string;
}) {
  return (
    <button
      type="button"
      className={['kit-icon-btn', className ?? ''].filter(Boolean).join(' ')}
      aria-label={label}
      data-focusable="true"
      data-focus-id={focusId}
      disabled={disabled}
      onClick={onClick}
      onPointerMove={trackPointerHover}
    >
      {icon}
    </button>
  );
}

export function BackButton({
  onClick,
  label = 'Back',
  focusId,
}: {
  onClick: () => void;
  label?: string;
  focusId?: string;
}) {
  return (
    <KitButton
      label={label}
      icon={<ChevronLeftIcon />}
      variant="ghost"
      onClick={onClick}
      focusId={focusId}
    />
  );
}

export interface SegmentOption {
  readonly id: string;
  readonly label: string;
}

export function SegmentedControl({
  options,
  selectedId,
  onSelect,
  ariaLabel,
  focusRowId,
}: {
  options: readonly SegmentOption[];
  selectedId: string;
  onSelect: (id: string) => void;
  ariaLabel?: string;
  focusRowId?: string;
}) {
  return (
    <div
      className="kit-seg"
      role="tablist"
      aria-label={ariaLabel}
      data-focus-row={focusRowId}
    >
      {options.map((opt) => {
        const isSelected = opt.id === selectedId;
        return (
          <button
            key={opt.id}
            type="button"
            role="tab"
            aria-selected={isSelected}
            className={`kit-seg-btn${isSelected ? ' is-selected' : ''}`}
            data-focusable="true"
            onClick={() => onSelect(opt.id)}
            onPointerMove={trackPointerHover}
          >
            {opt.label}
          </button>
        );
      })}
    </div>
  );
}

export function Chip({
  label,
  selected,
  onClick,
  icon,
  trailingIcon,
  focusId,
}: {
  label: string;
  selected: boolean;
  onClick: () => void;
  icon?: ReactNode;
  trailingIcon?: ReactNode;
  focusId?: string;
}) {
  return (
    <button
      type="button"
      className={`kit-chip${selected ? ' is-selected' : ''}`}
      aria-pressed={selected}
      data-focusable="true"
      data-focus-id={focusId}
      onClick={onClick}
      onPointerMove={trackPointerHover}
    >
      {icon}
      <span>{label}</span>
      {trailingIcon}
    </button>
  );
}
