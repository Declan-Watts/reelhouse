import { createContext, createElement, useContext, useEffect, useState, type ReactNode } from 'react';

export type ReduceMotionPref = 'system' | 'on' | 'off';

function readSystemReducedMotion(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false;
  return window.matchMedia('(prefers-reduced-motion: reduce)').matches;
}

export function prefersReducedMotion(pref: ReduceMotionPref = 'system'): boolean {
  if (pref === 'on') return true;
  if (pref === 'off') return false;
  if (typeof document !== 'undefined') {
    const attr = document.documentElement.dataset.reduceMotion;
    if (attr === 'true') return true;
    if (attr === 'false') return false;
  }
  return readSystemReducedMotion();
}

const ReducedMotionContext = createContext<ReduceMotionPref>('system');

/** App-level provider; LP2 passes the persisted reduceMotion setting into [pref]. */
export function ReducedMotionProvider({
  pref = 'system',
  children,
}: {
  pref?: ReduceMotionPref;
  children: ReactNode;
}) {
  const effective = useReducedMotion(pref);

  useEffect(() => {
    if (typeof document === 'undefined') return;
    if (pref === 'system') {
      delete document.documentElement.dataset.reduceMotion;
    } else {
      document.documentElement.dataset.reduceMotion = effective ? 'true' : 'false';
    }
  }, [pref, effective]);

  return createElement(ReducedMotionContext.Provider, { value: pref }, children);
}

export function useReducedMotion(overridePref?: ReduceMotionPref): boolean {
  const contextPref = useContext(ReducedMotionContext);
  const pref = overridePref ?? contextPref;
  const [systemReduced, setSystemReduced] = useState<boolean>(() => readSystemReducedMotion());

  useEffect(() => {
    if (pref !== 'system') return;
    if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return;
    const mq = window.matchMedia('(prefers-reduced-motion: reduce)');
    setSystemReduced(mq.matches);
    const onChange = (event: MediaQueryListEvent) => setSystemReduced(event.matches);
    mq.addEventListener('change', onChange);
    return () => mq.removeEventListener('change', onChange);
  }, [pref]);

  if (pref === 'on') return true;
  if (pref === 'off') return false;
  return systemReduced;
}
