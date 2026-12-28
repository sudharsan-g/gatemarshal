import { Link } from 'react-router'
import { api } from '../api/client'
import { useApi } from '../api/useApi'
import { sprintLabel } from '../components/format'
import { DriftBadge, Load, PageHeader, ServiceTag, StoryLink } from '../components/ui'

export function OverviewPage() {
  const overview = useApi(api.overview, [])
  const drifts = useApi(api.drifts, [])
  return (
    <>
      <PageHeader title="Overview">
        What production follows today, which story set each rule, and every drift GateMarshal caught.
      </PageHeader>
      <Load result={overview}>
        {(o) => (
          <>
            <div className="grid grid-stats">
              <Stat value={o.rules} label="Current rules" />
              <Stat value={o.rulesAwaiting} label="Rules awaiting confirmation" />
              <Stat value={o.stories} label="Stories in the ledger" />
              <Stat value={o.drifts} label="Drifts caught" />
              <Stat value={o.driftsOpen} label="Drifts merged open" />
            </div>
            <p className="muted" style={{ marginTop: '0.75rem' }}>
              Ledger <span className="mono">{o.ledgerRepo}</span> on <span className="mono">{o.branch}</span>.{' '}
              {o.baselineNote}
            </p>
            <h2>Services</h2>
            <div className="grid grid-3">
              {o.services.map((s) => (
                <div className="card" key={s.name}>
                  <h3><ServiceTag service={s.name} /></h3>
                  <p className="muted">{s.summary}</p>
                  <p style={{ fontSize: '0.9rem', marginBottom: 0 }}>
                    {s.squad} squad · Tech lead {s.techLead}
                    <br />
                    {s.rules} rules · {s.stories} stories
                  </p>
                </div>
              ))}
            </div>
          </>
        )}
      </Load>
      <h2>Latest drifts</h2>
      <Load result={drifts}>
        {(list) =>
          list.length === 0 ? (
            <p className="muted">No drifts recorded yet.</p>
          ) : (
            <table>
              <thead>
                <tr><th>Sprint</th><th>Story</th><th>Drift</th><th>Service</th><th>Outcome</th></tr>
              </thead>
              <tbody>
                {list.slice(0, 6).map((d, i) => (
                  <tr key={`${d.storyKey}-${i}`}>
                    <td>{sprintLabel(d.sprint)}</td>
                    <td><StoryLink storyKey={d.storyKey} /></td>
                    <td>{d.title}</td>
                    <td><ServiceTag service={d.service} /></td>
                    <td><DriftBadge status={d.status} /></td>
                  </tr>
                ))}
              </tbody>
            </table>
          )
        }
      </Load>
      <p style={{ marginTop: '0.75rem' }}><Link to="/drifts">All drifts →</Link></p>
    </>
  )
}

function Stat({ value, label }: { value: number; label: string }) {
  return (
    <div className="card">
      <div className="stat-value">{value}</div>
      <div className="stat-label">{label}</div>
    </div>
  )
}
