import { useParams } from 'react-router'
import { api } from '../api/client'
import { useApi } from '../api/useApi'
import { shortSha, sprintLabel } from '../components/format'
import { DriftBadge, Load, PageHeader, RuleLink, RuleStatus, ServiceTag, VerdictBadge } from '../components/ui'

export function StoryPage() {
  const { key = '' } = useParams()
  const story = useApi(() => api.story(key), [key])
  return (
    <Load result={story}>
      {(d) => (
        <>
          <PageHeader title={<><span className="mono">{d.story.key}</span> {d.story.summary}</>} />
          <div className="meta">
            <ServiceTag service={d.story.service} />
            <span>{sprintLabel(d.story.sprint)}</span>
            {d.story.epic && <span>Epic <span className="mono">{d.story.epic}</span></span>}
            {d.story.status && <span>Jira: {d.story.status}</span>}
            {d.story.pullRequestUrl && <a href={d.story.pullRequestUrl} target="_blank" rel="noreferrer">Pull request #{d.story.pullRequestNumber}</a>}
            {d.mergedCommit && <span>Merged <span className="mono">{shortSha(d.mergedCommit)}</span>{d.mergedOn ? ` on ${d.mergedOn}` : ''}</span>}
          </div>
          <p><VerdictBadge verdict={d.story.verdict} checked={d.story.checked} /></p>
          {d.story.resolution && <p className="muted">{d.story.resolution}</p>}

          <h2>Drift history</h2>
          {!d.story.checked ? (
            <p className="muted">Merged before GateMarshal was installed; its rules were read from the code at the baseline.</p>
          ) : d.drifts.length === 0 ? (
            <p className="muted">GateMarshal found no drift between this story and its code.</p>
          ) : (
            <ol className="drift-list">
              {d.drifts.map((x, i) => (
                <li key={i} className="card">
                  <div className="drift-head">
                    <strong>{x.title}</strong>
                    <DriftBadge status={x.status} />
                  </div>
                  <div className="meta" style={{ marginBottom: 0 }}>
                    {x.type && <span>Type: {x.type}</span>}
                    {x.ruleKey && <span>Rule <RuleLink ruleKey={x.ruleKey} /></span>}
                  </div>
                  {x.status === 'accepted' && (
                    <p style={{ margin: '0.5rem 0 0' }}>Accepted by {x.by}{x.reason ? `: “${x.reason}”` : ''}</p>
                  )}
                </li>
              ))}
            </ol>
          )}

          <h2>Rules it set</h2>
          {d.rules.length === 0 ? <p className="muted">No rules.</p> : (
            <table>
              <thead><tr><th>Rule</th><th>What it says</th><th>Status</th></tr></thead>
              <tbody>
                {d.rules.map((r) => (
                  <tr key={r.key}>
                    <td><RuleLink ruleKey={r.key} /></td>
                    <td>{r.statement}</td>
                    <td><RuleStatus status={r.status} /></td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}

          {d.releaseNote && (<><h2>Release note</h2><p>{d.releaseNote}</p></>)}
          {d.storyText && (<><h2>The story</h2><div className="story-text">{d.storyText}</div></>)}
        </>
      )}
    </Load>
  )
}
