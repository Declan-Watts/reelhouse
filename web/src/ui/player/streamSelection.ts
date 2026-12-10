/** Tracks a server selection until its source has produced a frame. */
export class StreamSelection {
  private written = false;
  private stage: 'applying' | 'restoring' | 'settled' = 'applying';

  constructor(private readonly undoWrite: () => Promise<void>) {}

  markWritten() {
    this.written = true;
  }

  get applying() { return this.stage === 'applying'; }

  beginRollback() {
    if (!this.applying) return false;
    this.stage = 'restoring';
    return true;
  }

  commit() {
    if (!this.applying) return false;
    this.stage = 'settled';
    this.written = false;
    return true;
  }

  settle() {
    this.stage = 'settled';
  }

  async compensate() {
    if (!this.written) return;
    await this.undoWrite();
    this.written = false;
  }
}
