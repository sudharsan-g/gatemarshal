import { api } from '../api/client'
import type { DriftStatus } from '../api/types'
import { useApi } from '../api/useApi'
import { SearchFilter, ServiceFilter, SprintFilter } from '../components/Filters'
import { distinctSprints, matches, useFilter } from '../components/useFilter'
import { plural, sprintLabel } from '../components/format'
import { DriftBadge, Load, PageHeader, RuleLink, ServiceTag, StoryLink } from '../components/ui'

const STATUSES: { value: DriftStatus | 'all'; label: string }[] = [
  { value: 'all', label: 'Any outcome' },
  { value: 'open', label: 'Open at merge' },
  { value: 'accepted', label: 'Accepted' },
  { value: 'fixed', label: 'Fixed' },
]

export function DriftsPage() {
  const drifts = useApi(api.drifts, [])
  const [service] = useFilter('service')
  const [sprint] = useFilter('sprint')
  const [status, setStatus] = useFilter('status')
  const [q] = useFilter('q', '')
  return (
    <>
      <PageHeader title="Drift history">
        Every place where a pull request's code didn't match its story, and how it ended: fixed before the merge,
        accepted by a reviewer with a reason, or merged open.
      </PageHeader>
      <Load result={drifts}>
        {(all) => {
          const list = all
            .filter((d) => service === 'all' || d.service === service)
            .filter((d) => sprint === 'all' || String(d.sprint) === sprint)
            .filter((d) => status === 'all' || d.status === status)
            .filter((d) => matches(q, d.title, d.storyKey, d.storySummary, d.ruleKey, d.reason))
          const sprints = [...new Set(list.map((d) => d.sprint))]
          return (
            <>
              <div className="filters">
                <ServiceFilter />
                <SprintFilter sprints={distinctSprints(all)} />
                <label>
                  Outcome
                  <select value={status} onChange={(e) => setStatus(e.target.value)}>
                    {STATUSES.map((s) => <option key={s.value} value={s.value}>{s.label}</option>)}
                  </select>
                </label>
                <SearchFilter placeholder="Drift, story or rule" />
                <span className="muted count">{list.length} of {all.length}</span>
              </div>
              {list.length === 0 && <p className="muted">No drifts match.</p>}
              {sprints.map((s) => {
                const inSprint = list.filter((d) => d.sprint === s)
                return (
                  <section key={String(s)}>
                    <h2>{sprintLabel(s)} <span className="muted h-count">{plural(inSprint.length, 'drift')}</span></h2>
                    <table className="fixed-table">
                      <colgroup><col style={{ width: '20%' }} /><col style={{ width: '34%' }} /><col style={{ width: '20%' }} /><col style={{ width: '14%' }} /><col style={{ width: '12%' }} /></colgroup>
                      <thead><tr><th>Story</th><th>Drift</th><th>Rule</th><th>Service</th><th>Outcome</th></tr></thead>
                      <tbody>
                        {inSprint.map((d, i) => (
                          <tr key={`${d.storyKey}-${i}`}>
                            <td><StoryLink storyKey={d.storyKey} /><div className="muted small">{d.storySummary}</div></td>
                            <td>
                              {d.title}
                              {d.type && <div className="muted small">Type: {d.type}</div>}
                              {d.status === 'accepted' && <div className="small">Accepted by {d.by}{d.reason ? `: “${d.reason}”` : ''}</div>}
                            </td>
                            <td><RuleLink ruleKey={d.ruleKey} /></td>
                            <td><ServiceTag service={d.service} /></td>
                            <td><DriftBadge status={d.status} /></td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </section>
                )
              })}
            </>
          )
        }}
      </Load>
    </>
  )
}
