import { ConfirmDialog } from '../kit/ConfirmDialog';

/**
 * Shared sign-out confirmation used from both the Account menu and Settings (CONCEPT 4.10).
 * Cancel receives initial focus so an accidental Enter never signs the user out.
 */
export function SignOutConfirmDialog({
  open,
  onConfirm,
  onCancel,
}: {
  open: boolean;
  onConfirm: () => void;
  onCancel: () => void;
}) {
  return (
    <ConfirmDialog
      open={open}
      title="Sign out?"
      body="You'll need to sign in with Plex again to browse your servers."
      confirmLabel="Sign out"
      cancelLabel="Cancel"
      destructive
      onConfirm={onConfirm}
      onCancel={onCancel}
    />
  );
}
