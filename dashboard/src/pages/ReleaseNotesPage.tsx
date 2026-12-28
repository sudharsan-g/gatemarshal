import { useState } from 'react'
import { Navigate, useNavigate, useParams } from 'react-router'
import { api } from '../api/client'
import type { ReleaseNote, ReleaseNotes } from '../api/types'
import { useApi } from '../api/useApi'
import { plural, SERVICE_ORDER, sprintLabel } from '../components/format'
import { Load, PageHeader, ServiceTag, StoryLink } from '../components/ui'

/** /release-notes goes to the latest sprint. */
export function LatestReleaseNotes() {
  const overview = useApi(api.overview, [])
  return <Load result={overview}>{(o) => <Navigate to={`/release-notes/${Math.max(...o.sprints)}`} replace />}</Load>
}

export function ReleaseNotesPage() {
  const { sprint = '' } = useParams()
  const n = Number(sprint)
  const navigate = useNavigate()
  const overview = useApi(api.overview, [])
  const notes = useApi(() => api.releaseNotes(n), [n])
  return (
    <>
      <PageHeader title={`Release notes · ${sprintLabel(n)}`}>
        What each service shipped this sprint, from the stories merged into it, with any drift that went out knowingly.
      </PageHeader>
      <div className="filters">
        <Load result={overview}>
          {(o) => (
            <label>
              Sprint
              <select value={sprint} onChange={(e) => navigate(`/release-notes/${e.target.value}`)}>
                {[...o.sprints].sort((a, b) => b - a).map((s) => <option key={s} value={s}>{sprintLabel(s)}</option>)}
              </select>
            </label>
          )}
        </Load>
        {notes.state === 'ready' && notes.data.notes.length > 0 && <CopyButton notes={notes.data} />}
      </div>
      <Load result={notes}>
        {(r) =>
          r.notes.length === 0 ? <p className="muted">Nothing was merged in this sprint.</p> : (
            <>
              {SERVICE_ORDER.concat(r.notes.map((x) => x.service ?? '').filter((s) => !SERVICE_ORDER.includes(s)))
                .filter((s, i, a) => a.indexOf(s) === i)
                .map((svc) => {
                  const mine = r.notes.filter((x) => (x.service ?? '') === svc)
                  if (mine.length === 0) return null
                  return (
                    <section key={svc} className="card notes-card">
                      <h2><ServiceTag service={svc || null} /> <span className="muted h-count">{plural(mine.length, 'change')}</span></h2>
                      <ul className="notes">
                        {mine.map((x) => (
                          <li key={x.storyKey}>
                            <p>{noteText(x)}</p>
                            <div className="meta small" style={{ marginBottom: 0 }}>
                              <StoryLink storyKey={x.storyKey} />
                              {x.pullRequestUrl && <a href={x.pullRequestUrl} target="_blank" rel="noreferrer">Pull request</a>}
                              {x.acceptedDrifts > 0 && <span className="tone-warning">! Ships with {plural(x.acceptedDrifts, 'accepted drift')}</span>}
                              {x.openDrifts > 0 && <span className="tone-critical">✕ Merged with {plural(x.openDrifts, 'open drift')}</span>}
                            </div>
                          </li>
                        ))}
                      </ul>
                    </section>
                  )
                })}
            </>
          )
        }
      </Load>
    </>
  )
}

function noteText(n: ReleaseNote) {
  return n.note || n.summary || n.storyKey
}

function asMarkdown(r: ReleaseNotes) {
  const lines = [`# Release notes: sprint ${r.sprint}`, '']
  const services = [...new Set(r.notes.map((n) => n.service ?? 'Other'))]
  for (const s of services) {
    lines.push(`## ${s}`, '')
    for (const n of r.notes.filter((x) => (x.service ?? 'Other') === s)) {
      const flags = [
        n.acceptedDrifts ? `ships with ${plural(n.acceptedDrifts, 'accepted drift')}` : '',
        n.openDrifts ? `merged with ${plural(n.openDrifts, 'open drift')}` : '',
      ].filter(Boolean)
      lines.push(`- ${noteText(n)} (${n.storyKey}${flags.length ? `; ${flags.join(', ')}` : ''})`)
    }
    lines.push('')
  }
  return lines.join('\n')
}

function CopyButton({ notes }: { notes: ReleaseNotes }) {
  const [done, setDone] = useState(false)
  return (
    <button
      type="button"
      onClick={() => navigator.clipboard.writeText(asMarkdown(notes)).then(() => { setDone(true); setTimeout(() => setDone(false), 2000) })}
    >
      {done ? 'Copied' : 'Copy as Markdown'}
    </button>
  )
}
