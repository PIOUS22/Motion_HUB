export type Stage = 'detected' | 'downloading' | 'downloaded' | 'verified' | 'installing' | 'installed' | 'confirmed';

export type UpdateState =
  | { kind: 'upToDate' }
  | { kind: Stage; target: string; percent?: number }
  | { kind: 'failed'; target: string; at: Stage; reason: string };

// Every event except retry must come from the backend, never from a button click or timer.
export type UpdateEvent =
  | { type: 'checked'; latest: string; installed: string }
  | { type: 'progress'; percent: number }
  | { type: 'downloaded' }
  | { type: 'verified' }        // SHA-256 matched
  | { type: 'installStarted' }
  | { type: 'installerExited' } // exit code 0, not yet proof of success
  | { type: 'versionRead'; version: string }
  | { type: 'failed'; reason: string }
  | { type: 'retry' };

export function reduce(s: UpdateState, e: UpdateEvent): UpdateState {
  if (e.type === 'checked') {
    if (s.kind !== 'upToDate' && s.kind !== 'detected' && s.kind !== 'confirmed') return s;
    return e.latest === e.installed ? { kind: 'upToDate' } : { kind: 'detected', target: e.latest };
  }
  if (s.kind === 'upToDate') return s;
  const { target } = s;
  if (s.kind === 'failed') return e.type === 'retry' ? { kind: 'detected', target } : s;

  switch (e.type) {
    case 'progress':
      return s.kind === 'detected' || s.kind === 'downloading'
        ? { kind: 'downloading', target, percent: e.percent } : s;
    case 'downloaded':
      return s.kind === 'detected' || s.kind === 'downloading' ? { kind: 'downloaded', target } : s;
    case 'verified':
      return s.kind === 'downloaded' ? { kind: 'verified', target } : s;
    case 'installStarted':
      return s.kind === 'verified' ? { kind: 'installing', target } : s;
    case 'installerExited':
      return s.kind === 'installing' ? { kind: 'installed', target } : s;
    case 'versionRead':
      if (s.kind !== 'installed') return s;
      return e.version === target
        ? { kind: 'confirmed', target }
        : { kind: 'failed', target, at: 'installed', reason: `Device still reports ${e.version}` };
    case 'failed':
      return s.kind === 'confirmed' ? s : { kind: 'failed', target, at: s.kind, reason: e.reason };
    default:
      return s;
  }
}
