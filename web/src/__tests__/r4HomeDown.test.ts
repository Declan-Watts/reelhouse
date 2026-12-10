import { describe, expect, it } from 'vitest';
import { bandDownIndex, onBandDown } from '../ui/home/bandDown';

const span = (left: number, width = 200) => ({ left, right: left + width });
/** Band cards across the screen; a short first row of two cards on the left. */
const BAND_RIGHT = span(1400, 300);
const SHORT_ROW = [span(80), span(300)];
const FULL_ROW = [span(80), span(300), span(520), span(740), span(960), span(1180), span(1400), span(1620)];

describe('R4 web Home: Down from the Tonight band', () => {
  it('takes the card under the band card when the first row has one', () => {
    expect(bandDownIndex(BAND_RIGHT, FULL_ROW)).toBe(6);
    expect(bandDownIndex(span(80, 300), FULL_ROW)).toBe(0);
  });

  it('takes the nearest (last) card of a short first row', () => {
    expect(bandDownIndex(BAND_RIGHT, SHORT_ROW)).toBe(1);
  });

  it('has nothing to pick in an empty row', () => {
    expect(bandDownIndex(BAND_RIGHT, [])).toBe(-1);
  });

  it('lands in the first row with cards, not a fuller row below it', () => {
    const card = (s: { left: number; right: number }) => ({
      getBoundingClientRect: () => ({ ...s, top: 0, bottom: 100, width: s.right - s.left, height: 100 }),
      closest: () => null,
      span: s,
    });
    const row = (spans: { left: number; right: number }[]) => {
      const cards = spans.map(card);
      return { querySelectorAll: () => cards };
    };
    const page = { querySelectorAll: () => [row([]), row(SHORT_ROW), row(FULL_ROW)] } as unknown as HTMLElement;
    const origin = { closest: (sel: string) => (sel === '.home-band' ? {} : null), getBoundingClientRect: () => BAND_RIGHT };
    let prevented = false;
    let focused: unknown = null;
    const event = { detail: { direction: 'down' }, target: origin, preventDefault: () => { prevented = true; } } as unknown as Event;
    onBandDown(page, (el) => { focused = (el as unknown as { span: unknown }).span; })(event);
    expect(prevented).toBe(true);
    expect(focused).toBe(SHORT_ROW[1]);
  });

  it('leaves Up and moves outside the band to spatial nav', () => {
    let prevented = false;
    const page = { querySelectorAll: () => [] } as unknown as HTMLElement;
    const inBand = { closest: () => ({}) };
    const outside = { closest: () => null };
    for (const [direction, target] of [['up', inBand], ['down', outside]] as const) {
      onBandDown(page)({ detail: { direction }, target, preventDefault: () => { prevented = true; } } as unknown as Event);
    }
    expect(prevented).toBe(false);
  });
});
