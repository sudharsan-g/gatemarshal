import type { ReactNode } from 'react'
import { Link } from 'react-router'
import type { Loaded } from '../api/useApi'
import type { DriftStatus } from '../api/types'
import { serviceColor } from './format'

export function ServiceTag({ service }: { service: string | null }) {
  if (!service) return null
  return (
    <span className="service-tag">
      <span className="swatch" style={{ background: serviceColor(service) }} aria-hidden />
      {service}
    </span>
  )
}

const DRIFT_STATUS: Record<DriftStatus, { icon: string; label: string }> = {
  open: { icon: '✕', label: 'Open at merge' },
  accepted: { icon: '!', label: 'Accepted' },
  fixed: { icon: '✓', label: 'Fixed' },
}

/** A drift's state: colour plus icon plus words, never colour alone. */
export function DriftBadge({ status }: { status: DriftStatus }) {
  const s = DRIFT_STATUS[status]
  return (
    <span className={`badge drift-${status}`}>
      <span className="badge-icon" aria-hidden>{s.icon}</span>
      {s.label}
    </span>
  )
}

const VERDICTS: Record<string, { icon: string; label: string; tone: string }> = {
  no_drift: { icon: '✓', label: 'Matched the story', tone: 'good' },
  drift: { icon: '✕', label: 'Drift found', tone: 'critical' },
  needs_clarification: { icon: '?', label: 'Needed clarification', tone: 'warning' },
}

export function VerdictBadge({ verdict, checked }: { verdict: string | null; checked: boolean }) {
  if (!checked) return <span className="badge tone-muted">Before GateMarshal</span>
  const v = verdict ? VERDICTS[verdict] : undefined
  if (!v) return <span className="badge tone-muted">Checked</span>
  return (
    <span className={`badge tone-${v.tone}`}>
      <span className="badge-icon" aria-hidden>{v.icon}</span>
      {v.label}
    </span>
  )
}

const RULE_STATUS: Record<string, { label: string; tone: string }> = {
  current: { label: 'Current', tone: 'good' },
  awaiting_confirmation: { label: 'Awaiting confirmation', tone: 'warning' },
  dropped: { label: 'Dropped', tone: 'muted' },
  removed: { label: 'Removed', tone: 'muted' },
  superseded: { label: 'Superseded', tone: 'muted' },
}

export function RuleStatus({ status }: { status: string | null }) {
  const s = (status && RULE_STATUS[status]) || { label: status ?? 'Unknown', tone: 'muted' }
  return <span className={`badge tone-${s.tone}`}>{s.label}</span>
}

export function StoryLink({ storyKey }: { storyKey: string | null }) {
  return storyKey ? <Link to={`/stories/${storyKey}`} className="mono">{storyKey}</Link> : null
}

export function RuleLink({ ruleKey }: { ruleKey: string | null }) {
  return ruleKey ? <Link to={`/rules/${ruleKey}`} className="mono">{ruleKey}</Link> : null
}

/** Shows a page's data once loaded, a quiet loading line before, and the error if it failed. */
export function Load<T>({ result, children }: { result: Loaded<T>; children: (data: T) => ReactNode }) {
  if (result.state === 'loading') return <p className="muted" role="status">Loading…</p>
  if (result.state === 'error') {
    return (
      <div className="notice notice-error" role="alert">
        {result.status === 404 ? 'Not found. ' : 'Could not load this page. '}
        {result.message}
      </div>
    )
  }
  return <>{children(result.data)}</>
}

export function PageHeader({ title, children }: { title: ReactNode; children?: ReactNode }) {
  return (
    <header className="page-header">
      <h1>{title}</h1>
      {children && <div className="page-lede">{children}</div>}
    </header>
  )
}
