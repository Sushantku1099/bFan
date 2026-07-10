import React, { createContext, useContext } from 'react';
import { useBroadLink } from './useBroadLink';

/**
 * Single shared instance of the bFan state hook.
 *
 * useBroadLink() uses useState internally, so calling it in more than one
 * component would create independent, unsynced state. Instead App mounts it
 * exactly once via BroadLinkProvider and every screen reads it through
 * useBroadLinkContext() -- they all see the same device / learned commands /
 * screen, so routing and the persistent remote profile stay consistent.
 */
type BroadLinkContextValue = ReturnType<typeof useBroadLink>;

const BroadLinkContext = createContext<BroadLinkContextValue | null>(null);

export function BroadLinkProvider({ children }: { children: React.ReactNode }) {
  const value = useBroadLink();
  return <BroadLinkContext.Provider value={value}>{children}</BroadLinkContext.Provider>;
}

export function useBroadLinkContext(): BroadLinkContextValue {
  const ctx = useContext(BroadLinkContext);
  if (!ctx) {
    throw new Error('useBroadLinkContext must be used within a BroadLinkProvider');
  }
  return ctx;
}
