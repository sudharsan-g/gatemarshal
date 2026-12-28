import { api } from '../api/client'
import { useApi } from '../api/useApi'
import { DriftChart } from '../components/DriftChart'
import { ServiceFilter } from '../components/Filters'
import { SERVICE_ORDER, sprintLabel } from '../components/format'
import { useFilter } from '../components/useFilter'
import { Load, PageHeader, ServiceTag } from '../components/ui'

export function TrendsPage() {
  const trends = useApi(api.trends, [])
  const [service] = useFilter('service')
  return (
    <>
      <PageHeader title="Trends">
        Drifts GateMarshal caught per service, sprint by sprint, since it was installed. Hover a column for how they ended.
      </PageHeader>
      <Load result={trends}>
        {(all) => {
          const services = SERVICE_ORDER.filter((s) => service === 'all' || s === service)
          const rows = all.filter((t) => services.includes(t.service))
          const sum = (k: 'checked' | 'drifts' | 'fixed' | 'accepted' | 'open' | 'clarifications') => rows.reduce((n, t) => n + t[k], 0)
          const drifts = sum('drifts')
          return (
            <>
              <div className="filters"><ServiceFilter /></div>
              <div className="grid grid-stats">
                <Stat value={sum('checked')} label="Pull requests checked" />
                <Stat value={drifts} label="Drifts caught" />
                <Stat value={sum('fixed')} label="Fixed before the merge" />
                <Stat value={sum('accepted')} label="Accepted with a reason" />
                <Stat value={sum('open')} label="Merged open" />
              </div>
              <h2>Drifts per service per sprint</h2>
              <div className="card">
                {rows.length === 0 ? <p className="muted">No checked pull requests yet.</p> : <DriftChart trends={rows} services={services} />}
              </div>
              <h2>As a table</h2>
              <table>
                <thead>
                  <tr>
                    <th>Sprint</th><th>Service</th><th className="num">PRs checked</th><th className="num">Drifts</th>
                    <th className="num">Fixed</th><th className="num">Accepted</th><th className="num">Open</th><th className="num">Clarifications</th>
                  </tr>
                </thead>
                <tbody>
                  {rows.map((t) => (
                    <tr key={`${t.sprint}-${t.service}`}>
                      <td>{sprintLabel(t.sprint)}</td>
                      <td><ServiceTag service={t.service} /></td>
                      <td className="num">{t.checked}</td>
                      <td className="num">{t.drifts}</td>
                      <td className="num">{t.fixed}</td>
                      <td className="num">{t.accepted}</td>
                      <td className="num">{t.open}</td>
                      <td className="num">{t.clarifications}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </>
          )
        }}
      </Load>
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
