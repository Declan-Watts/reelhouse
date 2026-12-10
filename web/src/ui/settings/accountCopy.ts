/** Round 2 ACCOUNT copy (sign-in, server pick, account menu, settings). TV mirror: ui/settings/AccountCopy.kt. */
export const AccountCopy = {
  PROMISE: 'Watch your Plex library like a streaming app.',
  PROMISE_SUB: 'Your server, rows that know what you watch, and requests that arrive on their own.',
  WEB_PANEL_TITLE: 'Sign in with your Plex account',
  WEB_STEP_1: 'Choose Sign in with Plex',
  WEB_STEP_2: 'Sign in on the Plex page',
  WEB_STEP_3: 'You come back here, to your library',
  SIGN_IN: 'Sign in with Plex',
  OPENING: 'Opening Plex sign-in…',
  COMPLETING: 'Completing sign-in…',
  TRY_AGAIN: 'Try again',
  CANT_REACH: "Can't reach Plex",
  WAITING_CONNECTION: 'Waiting for connection',
  EXPIRED: 'Sign-in expired',

  CHOOSE_SERVER: 'Choose a server',
  SWITCH_SERVER: 'Switch server',
  FINDING_SERVERS: 'Finding your servers',
  NO_SERVERS: 'No servers found',
  PICK_SUB: 'Your library comes from here. You can switch later from the account menu.',
  NO_SERVERS_BODY:
    'Make sure your Plex Media Server is running and signed in to this Plex account, or ask a server owner to share a library with you.',
  NOT_RIGHT_ACCOUNT: 'Not the right account?',
  CURRENT: 'Current',

  SETTINGS: 'Settings',
  SETTINGS_SUB: 'Playback, motion and about',
  SIGN_OUT: 'Sign out',
  menuFooter: (account: string, server: string) => `${account} on ${server}`,
} as const;
