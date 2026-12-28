import { api } from '../api/client'
import { useApi } from '../api/useApi'
import { SearchFilter, ServiceFilter } from '../components/Filters'
import { matches, useFilter } from '../components/useFilter'
import { Load, PageHeader, RuleLink, RuleStatus, StoryLink } from '../components/ui'

export function RulesPage() {
  const rules = useApi(api.rules, [])
  const [service] = useFilter('service')
  const [status, setStatus] = useFilter('status')
  const [q] = useFilter('q', '')
  return (
    <>
      <PageHeader title="Rules">The business rules in the ledger: what each says today and the story that set it.</PageHeader>
      <Load result={rules}>
        {(all) => {
          const statuses = [...new Set(all.map((r) => r.status ?? 'unknown'))].sort()
          const list = all
            .filter((r) => service === 'all' || r.services.includes(service))
            .filter((r) => status === 'all' || r.status === status)
            .filter((r) => matches(q, r.key, r.statement, r.storyKey))
          return (
            <>
              <div className="filters">
                <ServiceFilter />
                <label>
                  Status
                  <select value={status} onChange={(e) => setStatus(e.target.value)}>
                    <option value="all">Any status</option>
                    {statuses.map((s) => <option key={s} value={s}>{s.replace(/_/g, ' ')}</option>)}
                  </select>
                </label>
                <SearchFilter placeholder="Key or wording" />
                <span className="muted count">{list.length} of {all.length}</span>
              </div>
              <table>
                <thead><tr><th>Rule</th><th>What it says</th><th>Set by</th><th>Status</th></tr></thead>
                <tbody>
                  {list.map((r) => (
                    <tr key={r.key}>
                      <td><RuleLink ruleKey={r.key} />{r.acceptedDrift && <div className="small tone-warning">Has an accepted drift</div>}</td>
                      <td>{r.statement}</td>
                      <td><StoryLink storyKey={r.storyKey} /></td>
                      <td><RuleStatus status={r.status} /></td>
                    </tr>
                  ))}
                  {list.length === 0 && <tr><td colSpan={4} className="muted">No rules match.</td></tr>}
                </tbody>
              </table>
            </>
          )
        }}
      </Load>
    </>
  )
}
