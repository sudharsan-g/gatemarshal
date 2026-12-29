import { Link } from 'react-router'
import { api } from '../api/client'
import type { AuditEvent, AuditEventType } from '../api/types'
import { useApi } from '../api/useApi'
import { SearchFilter } from '../components/Filters'
import { matches, useFilter } from '../components/useFilter'
import { AUDIT_TYPES, formatTime, prLabel, prUrl } from '../components/audit'
import { shortSha } from '../components/format'
import { Load, PageHeader, StoryLink } from '../components/ui'

function TypeBadge({ type }: { type: AuditEventType }) {
  const t = AUDIT_TYPES[type] ?? { label: type, icon: '•', tone: 'muted' }
  return (
    <span className={`badge tone-${t.tone}`}>
      <span className="badge-icon" aria-hidden>{t.icon}</span>
      {t.label}
    </span>
  )
}

const prKey = (e: AuditEvent) => (e.repo && e.pullRequest != null ? `${e.repo}#${e.pullRequest}` : '')

export function AuditPage() {
  const events = useApi(api.audit, [])
  const [type, setType] = useFilter('type')
  const [pr, setPr] = useFilter('pr')
  const [q] = useFilter('q', '')
  return (
    <>
      <PageHeader title="Audit log">
        Every check GateMarshal ran, every drift a reviewer accepted and why, every approval it refused (from the PR
        author, a bot or someone who isn't a reviewer), every rule confirmed or dropped, and every merge recorded in the
        ledger. Open a check to see the prompt Claude got and what it answered.
      </PageHeader>
      <Load result={events}>
        {(all) => {
          const prs = [...new Set(all.map(prKey).filter(Boolean))].sort()
          const list = all
            .filter((e) => type === 'all' || e.type === type)
            .filter((e) => pr === 'all' || prKey(e) === pr)
            .filter((e) => matches(q, e.summary, e.reason, e.actor, e.storyKey, e.outcome, e.repo))
          return (
            <>
              <div className="filters">
                <label>
                  Event
                  <select value={type} onChange={(e) => setType(e.target.value)}>
                    <option value="all">Any event</option>
                    {(Object.keys(AUDIT_TYPES) as AuditEventType[]).map((t) => (
                      <option key={t} value={t}>{AUDIT_TYPES[t].label}</option>
                    ))}
                  </select>
                </label>
                <label>
                  Pull request
                  <select value={pr} onChange={(e) => setPr(e.target.value)}>
                    <option value="all">Any PR</option>
                    {prs.map((p) => <option key={p} value={p}>{p.slice(p.indexOf('/') + 1)}</option>)}
                  </select>
                </label>
                <SearchFilter placeholder="Who, reason or story" />
                <span className="muted count">{list.length} of {all.length}</span>
              </div>
              {all.length === 0 && <p className="muted">Nothing recorded yet. Events appear here as GateMarshal checks PRs.</p>}
              {all.length > 0 && list.length === 0 && <p className="muted">No events match.</p>}
              {list.length > 0 && (
                <table className="fixed-table">
                  <colgroup>
                    <col style={{ width: '13%' }} /><col style={{ width: '15%' }} /><col style={{ width: '15%' }} />
                    <col style={{ width: '11%' }} /><col style={{ width: '46%' }} />
                  </colgroup>
                  <thead><tr><th>When</th><th>Event</th><th>Pull request</th><th>Who</th><th>What happened</th></tr></thead>
                  <tbody>
                    {list.map((e, i) => {
                      const url = prUrl(e.repo, e.pullRequest)
                      return (
                        <tr key={`${e.at}-${i}`}>
                          <td className="small">{formatTime(e.at)}</td>
                          <td><TypeBadge type={e.type} /></td>
                          <td>
                            {url ? <a href={url} target="_blank" rel="noreferrer">{prLabel(e.repo, e.pullRequest)}</a> : prLabel(e.repo, e.pullRequest)}
                            <div className="small"><StoryLink storyKey={e.storyKey} />{e.headSha && <span className="muted mono"> {shortSha(e.headSha)}</span>}</div>
                          </td>
                          <td className="small">{e.actor ? `@${e.actor}` : <span className="muted">GateMarshal</span>}</td>
                          <td>
                            {e.summary}
                            {e.outcome && <span className="muted small"> · {e.outcome}</span>}
                            {e.reason && <div className="small">“{e.reason}”</div>}
                            {e.runId && <div className="small"><Link to={`/audit/runs/${e.runId}`}>Prompt and result</Link></div>}
                          </td>
                        </tr>
                      )
                    })}
                  </tbody>
                </table>
              )}
            </>
          )
        }}
      </Load>
    </>
  )
}
