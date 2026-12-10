type OnlineListener = (online: boolean) => void;

export class NetworkMonitor {
  private readonly listeners = new Set<OnlineListener>();
  private online: boolean;
  private readonly handleOnline = () => this.setOnline(true);
  private readonly handleOffline = () => this.setOnline(false);

  constructor() {
    this.online = typeof navigator !== 'undefined' ? navigator.onLine !== false : true;
    if (typeof window !== 'undefined') {
      window.addEventListener('online', this.handleOnline);
      window.addEventListener('offline', this.handleOffline);
    }
  }

  isOnline(): boolean {
    return this.online;
  }

  subscribe(listener: OnlineListener): () => void {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  }

  private setOnline(next: boolean): void {
    if (this.online === next) return;
    this.online = next;
    for (const listener of this.listeners) {
      listener(next);
    }
  }

  dispose(): void {
    if (typeof window !== 'undefined') {
      window.removeEventListener('online', this.handleOnline);
      window.removeEventListener('offline', this.handleOffline);
    }
    this.listeners.clear();
  }
}
