import { createContext, useContext, useEffect, type RefObject } from 'react';
import type { ReduceMotion } from '../data/reelhouseContracts';

interface ShellState {
  headerScrolled: boolean;
  reduceMotion: ReduceMotion;
  setHeaderScrolled: (scrolled: boolean) => void;
}

export const ShellContext = createContext<ShellState>({
  headerScrolled: false,
  reduceMotion: 'system',
  setHeaderScrolled: () => {},
});

export function useReportScroll(ref: RefObject<HTMLElement | null>): void {
  const { setHeaderScrolled } = useContext(ShellContext);

  useEffect(() => {
    const target = ref.current;
    if (!target) return;
    const report = () => setHeaderScrolled(target.scrollTop > 8);
    report();
    target.addEventListener('scroll', report, { passive: true });
    return () => target.removeEventListener('scroll', report);
  }, [ref, setHeaderScrolled]);
}
