import { useParams } from 'react-router'
import { api } from '../api/client'
import { useApi } from '../api/useApi'
import { sprintLabel } from '../components/format'
import { Load, PageHeader, RuleStatus, ServiceTag, StoryLink } from '../components/ui'

const SOURCES: Record<string, string> = {
  baseline: 'Read from the code at the baseline and confirmed by the tech lead',
  merged_pr: 'Recorded from a merged pull request',
}

export function RulePage() {
  const { key = '' } = useParams()
  const rule = useApi(() => api.rule(key), [key])
  return (
    <Load result={rule}>
      {(d) => (
        <>
          <PageHeader title={<span className="mono">{d.rule.key}</span>} />
          <div className="meta">
            <RuleStatus status={d.rule.status} />
            {d.rule.services.map((s) => <ServiceTag key={s} service={s} />)}
            {d.rule.storyKey && <span>Set by <StoryLink storyKey={d.rule.storyKey} /></span>}
            {d.source && <span>{SOURCES[d.source] ?? d.source}</span>}
          </div>

          <div className="card rule-now">
            <div className="panel-kind">{d.rule.status === 'current' ? 'What production follows today' : 'Last wording'}</div>
            <p className="rule-statement">{d.rule.statement}</p>
            {d.extractedStatement && d.extractedStatement !== d.rule.statement && (
              <p className="muted small">GateMarshal first read it as: “{d.extractedStatement}”</p>
            )}
            {d.confirmedBy && <p className="small">Confirmed by {d.confirmedBy}{d.confirmedOn ? ` on ${d.confirmedOn}` : ''}</p>}
            {d.droppedBy && <p className="small">Dropped by {d.droppedBy}{d.droppedReason ? `: “${d.droppedReason}”` : ''}</p>}
            {d.acceptedDrift && <p className="small tone-warning">Accepted drift: {d.acceptedDrift}</p>}
          </div>

          <h2>Where it lives</h2>
          {d.codeFile ? (
            <>
              <p>
                {d.codeUrl ? <a href={d.codeUrl} target="_blank" rel="noreferrer" className="mono">{d.codeFile}</a> : <span className="mono">{d.codeFile}</span>}
                {d.codeStartLine != null && (
                  <span className="muted"> · line {d.codeStartLine}{d.codeEndLine && d.codeEndLine !== d.codeStartLine ? `–${d.codeEndLine}` : ''}</span>
                )}
              </p>
              {d.snippet && <pre className="code">{d.snippet}</pre>}
            </>
          ) : <p className="muted">No code location recorded.</p>}

          <h2>Timeline</h2>
          {d.timeline.length === 0 ? <p className="muted">No history.</p> : (
            <ol className="timeline">
              {d.timeline.map((t, i) => (
                <li key={i} className={t.status === 'current' ? 'is-current' : ''}>
                  <div className="timeline-head">
                    <StoryLink storyKey={t.storyKey} />
                    <span className="muted">{sprintLabel(t.sprint)}</span>
                    <RuleStatus status={t.status} />
                  </div>
                  {t.storySummary && <div className="muted small">{t.storySummary}</div>}
                  <p>{t.statement}</p>
                </li>
              ))}
            </ol>
          )}
        </>
      )}
    </Load>
  )
}
