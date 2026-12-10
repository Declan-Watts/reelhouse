import type { ReactNode } from 'react';

/**
 * Status meaning, one colour each (DS-A). Same tone for a badge, a dot and a progress fill.
 * Coral is never a status: it is the primary action and playback progress. Mirrors KitTone on TV.
 */
export type KitTone = 'neutral' | 'ready' | 'wait' | 'fail';

const toneClass = (tone: KitTone) => (tone === 'neutral' ? '' : ` is-${tone}`);

/** The one badge style: 24dp, 6dp corners, 14 semibold. `outlined` swaps the dark fill for a hairline. */
export function KitBadge({
  label,
  tone = 'neutral',
  outlined = false,
  icon,
  className,
}: {
  label: string;
  tone?: KitTone;
  outlined?: boolean;
  icon?: ReactNode;
  className?: string;
}) {
  const classes = `kit-badge${toneClass(tone)}${outlined ? ' is-line' : ''}${className ? ` ${className}` : ''}`;
  return (
    <span className={classes}>
      {icon}
      <span>{label}</span>
    </span>
  );
}

/** A small status dot in the tone colour (lists, the Downloads summary line). */
export function KitStatusDot({ tone }: { tone: KitTone }) {
  return <span className={`kit-status-dot${toneClass(tone)}`} aria-hidden="true" />;
}
