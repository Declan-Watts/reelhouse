import type { LibraryIndexEntry } from './plexModels';

export interface PersistedSectionIndex {
  changeStamp: string | null;
  entries: Record<string, LibraryIndexEntry>;
  complete?: boolean;
}

export interface PersistedLibraryIndex {
  serverId: string;
  savedAtMs: number;
  sections: Record<string, PersistedSectionIndex>;
  accountScope?: string;
}

export interface LibraryIndexCache {
  load(serverId: string): PersistedLibraryIndex | null;
  save(index: PersistedLibraryIndex): void;
  clear(serverId?: string): void;
}

const KEY_PREFIX = 'plexui_library_index_';
const MAX_STORAGE_BYTES = 1_500_000;

function safeStorage(): Storage | null {
  try {
    return typeof window !== 'undefined' ? window.localStorage : null;
  } catch {
    return null;
  }
}

export class StorageLibraryIndexCache implements LibraryIndexCache {
  private readonly storageProvider: () => Storage | null;

  constructor(storageProvider: () => Storage | null = safeStorage) {
    this.storageProvider = storageProvider;
  }

  load(serverId: string): PersistedLibraryIndex | null {
    const storage = this.storageProvider();
    if (!storage) return null;
    try {
      const raw = storage.getItem(`${KEY_PREFIX}${serverId}`);
      if (!raw) return null;
      const parsed = JSON.parse(raw) as Partial<PersistedLibraryIndex>;
      if (
        parsed.serverId !== serverId ||
        typeof parsed.savedAtMs !== 'number' ||
        typeof parsed.sections !== 'object' ||
        parsed.sections === null
      ) {
        return null;
      }
      return {
        serverId: parsed.serverId,
        savedAtMs: parsed.savedAtMs,
        sections: parsed.sections,
        accountScope: typeof parsed.accountScope === 'string' ? parsed.accountScope : undefined,
      };
    } catch {
      return null;
    }
  }

  save(index: PersistedLibraryIndex): void {
    const storage = this.storageProvider();
    if (!storage) return;
    try {
      const encoded = JSON.stringify(index);
      if (encoded.length > MAX_STORAGE_BYTES) return;
      storage.setItem(`${KEY_PREFIX}${index.serverId}`, encoded);
    } catch {
      // Ignore quota errors or private browsing storage restrictions.
    }
  }

  clear(serverId?: string): void {
    const storage = this.storageProvider();
    if (!storage) return;
    try {
      if (serverId) {
        storage.removeItem(`${KEY_PREFIX}${serverId}`);
        return;
      }
      const keysToRemove: string[] = [];
      for (let i = 0; i < storage.length; i++) {
        const key = storage.key(i);
        if (key && key.startsWith(KEY_PREFIX)) {
          keysToRemove.push(key);
        }
      }
      for (const key of keysToRemove) {
        storage.removeItem(key);
      }
    } catch {
      // Ignore storage errors.
    }
  }
}
