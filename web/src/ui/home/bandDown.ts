import { focusElement, getFocusableElements } from '../../nav/spatialNav';

interface Span {
  left: number;
  right: number;
}

/**
 * Which card of the first row Down from a band card lands on: the card under the band card's
 * centre, else the nearest one (for a short row, its last card). -1 when the row has no cards.
 */
export function bandDownIndex(from: Span, cards: readonly Span[]): number {
  const x = (from.left + from.right) / 2;
  let best = -1;
  let bestDistance = Number.POSITIVE_INFINITY;
  cards.forEach((card, index) => {
    const distance = x < card.left ? card.left - x : x > card.right ? x - card.right : 0;
    if (distance < bestDistance) {
      bestDistance = distance;
      best = index;
    }
  });
  return best;
}

/**
 * Down from the Tonight band always lands in the first Home row below it. Spatial nav scores by
 * distance and column overlap, so from a card on the right it could pass over a short first row
 * (its cards all on the left) to a card straight below in the second row. Listens on the page for
 * spatial nav's cancelable direction event and picks the target itself.
 */
export function onBandDown(page: HTMLElement, focus: (el: HTMLElement) => unknown = focusElement) {
  return (event: Event) => {
    if ((event as CustomEvent<{ direction: string }>).detail?.direction !== 'down') return;
    const origin = event.target as HTMLElement | null;
    if (!origin?.closest('.home-band')) return;
    for (const row of page.querySelectorAll<HTMLElement>('[data-home-row="true"]')) {
      const cards = getFocusableElements(row);
      if (cards.length === 0) continue;
      const index = bandDownIndex(origin.getBoundingClientRect(), cards.map((card) => card.getBoundingClientRect()));
      if (index < 0) return;
      event.preventDefault();
      focus(cards[index]!);
      return;
    }
  };
}
