import { api } from '../api/client'
import { useApi } from '../api/useApi'
import { SearchFilter, ServiceFilter, SprintFilter } from '../components/Filters'
import { distinctSprints, matches, useFilter } from '../components/useFilter'
import { sprintLabel } from '../components/format'
import { Load, PageHeader, ServiceTag, StoryLink, VerdictBadge } from '../components/ui'

export function StoriesPage() {
  const stories = useApi(api.stories, [])
  const [service] = useFilter('service')
  const [sprint] = useFilter('sprint')
  const [q] = useFilter('q', '')
  return (
    <>
      <PageHeader title="Stories">Every story merged into the services, with what GateMarshal found on its pull request.</PageHeader>
      <Load result={stories}>
        {(all) => {
          const list = all
            .filter((s) => service === 'all' || s.service === service)
            .filter((s) => sprint === 'all' || String(s.sprint) === sprint)
            .filter((s) => matches(q, s.key, s.summary, s.epic))
            .sort((a, b) => (b.sprint ?? 0) - (a.sprint ?? 0) || a.key.localeCompare(b.key, undefined, { numeric: true }))
          return (
            <>
              <div className="filters">
                <ServiceFilter />
                <SprintFilter sprints={distinctSprints(all)} />
                <SearchFilter placeholder="Key or summary" />
                <span className="muted count">{list.length} of {all.length}</span>
              </div>
              <table>
                <thead>
                  <tr><th>Story</th><th>Summary</th><th>Service</th><th>Sprint</th><th>GateMarshal</th><th className="num">Drifts</th></tr>
                </thead>
                <tbody>
                  {list.map((s) => (
                    <tr key={s.key}>
                      <td><StoryLink storyKey={s.key} /></td>
                      <td>{s.summary}</td>
                      <td><ServiceTag service={s.service} /></td>
                      <td>{sprintLabel(s.sprint)}</td>
                      <td><VerdictBadge verdict={s.verdict} checked={s.checked} /></td>
                      <td className="num">{s.checked ? s.drifts : '–'}</td>
                    </tr>
                  ))}
                  {list.length === 0 && <tr><td colSpan={6} className="muted">No stories match.</td></tr>}
                </tbody>
              </table>
            </>
          )
        }}
      </Load>
    </>
  )
}
