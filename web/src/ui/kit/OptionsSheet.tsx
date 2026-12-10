import type { ReactNode } from 'react';
import { trackPointerHover } from '../../nav/spatialNav';
import { CheckIcon } from './Icons';
import { PlexSpinner } from './Loading';
import { SidePanel } from './Overlay';
import { Vocabulary } from './vocabulary';

export interface OptionItem {
  readonly id: string;
  readonly label: string;
  readonly sublabel?: string | null;
  readonly aside?: string | null;
  readonly icon?: ReactNode;
  readonly applied?: boolean;
  readonly pending?: boolean;
  readonly error?: boolean;
  readonly destructive?: boolean;
  readonly enabled?: boolean;
  readonly onClick: () => void;
}

interface OptionsSheetProps {
  open: boolean;
  title: string;
  subtitle?: string | null;
  options: readonly OptionItem[];
  onDismiss: () => void;
}

export function OptionsSheet({
  open,
  title,
  subtitle,
  options,
  onDismiss,
}: OptionsSheetProps) {
  return (
    <SidePanel open={open} title={title} subtitle={subtitle} onDismiss={onDismiss}>
      <div className="kit-options-list" role="menu">
        {options.map((item) => (
          <OptionRow key={item.id} item={item} />
        ))}
      </div>
    </SidePanel>
  );
}

export function OptionRow({ item }: { item: OptionItem }) {
  const disabled = item.enabled === false || Boolean(item.pending);
  const classes = [
    'kit-option-row',
    item.applied ? 'is-applied' : '',
    item.error ? 'is-error' : '',
    (item.destructive ?? (item.id === 'remove' || item.id === 'sign-out')) ? 'is-destructive' : '',
  ]
    .filter(Boolean)
    .join(' ');

  return (
    <button
      type="button"
      role="menuitem"
      className={classes}
      data-focusable="true"
      data-focus-id={`opt-${item.id}`}
      disabled={disabled}
      onClick={item.onClick}
      onPointerMove={trackPointerHover}
    >
      <span className={`kit-option-icon${item.applied ? ' is-applied' : ''}`} aria-hidden="true">
        {item.applied ? <CheckIcon /> : item.icon ?? null}
      </span>
      <span className="kit-option-label">
        <span>{item.label}</span>
        {item.sublabel && <span className="kit-option-sub">{item.sublabel}</span>}
      </span>
      {item.pending ? (
        <span className="kit-option-aside">
          <PlexSpinner size={14} strokeWidth={2} label={Vocabulary.ROW_APPLYING} />
          <span>{item.aside ?? Vocabulary.ROW_APPLYING}</span>
        </span>
      ) : item.aside ? (
        <span className="kit-option-aside">{item.aside}</span>
      ) : null}
    </button>
  );
}
