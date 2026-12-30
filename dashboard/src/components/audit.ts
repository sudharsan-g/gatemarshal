import type { AuditEventType } from '../api/types'

/** What each audit event is called, with a tone and an icon so it never rests on colour alone. */
export const AUDIT_TYPES: Record<AuditEventType, { label: string; icon: string; tone: string }> = {
  check: { label: 'Check', icon: '◆', tone: 'muted' },
  check_failed: { label: 'Check failed', icon: '!', tone: 'warning' },
  rerun: { label: 'Re-run', icon: '↻', tone: 'muted' },
  accept: { label: 'Drift accepted', icon: '✓', tone: 'good' },
  approval_refused: { label: 'Approval refused', icon: '✕', tone: 'critical' },
  rule_confirmed: { label: 'Rule confirmed', icon: '✓', tone: 'good' },
  rule_dropped: { label: 'Rule dropped', icon: '−', tone: 'muted' },
  ledger: { label: 'Ledger', icon: '▤', tone: 'muted' },
  baseline: { label: 'Baseline', icon: '▦', tone: 'muted' },
}

export function formatTime(iso: string | null | undefined) {
  if (!iso) return ''
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  return d.toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' })
}

export function prLabel(repo: string | null, pr: number | null) {
  if (!repo) return ''
  const name = repo.slice(repo.indexOf('/') + 1)
  return pr == null ? name : `${name} #${pr}`
}

export function prUrl(repo: string | null, pr: number | null) {
  return repo && pr != null ? `https://github.com/${repo}/pull/${pr}` : null
}
