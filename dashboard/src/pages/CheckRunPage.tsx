import { Link, useParams } from 'react-router'
import { api } from '../api/client'
import type { CheckRun } from '../api/types'
import { useApi } from '../api/useApi'
import { formatTime, prLabel, prUrl } from '../components/audit'
import { shortSha } from '../components/format'
import { Load, PageHeader, StoryLink, VerdictBadge } from '../components/ui'

function Block({ title, text, open }: { title: string; text: string | null; open?: boolean }) {
  if (!text) return null
  return (
    <details className="run-block" open={open}>
      <summary>{title} <span className="muted small">({text.length.toLocaleString()} characters)</span></summary>
      <pre className="code run-text">{text}</pre>
    </details>
  )
}

const json = (v: unknown) => (v == null ? null : JSON.stringify(v, null, 2))

/** The other runs of the same PR, newest first: the prompt history of every push. */
function History({ run }: { run: CheckRun }) {
  const runs = useApi(api.runs, [])
  return (
    <section>
      <h2>Every run of this PR</h2>
      <Load result={runs}>
        {(all) => {
          const same = all.filter((r) => r.repo === run.repo && r.pullRequest === run.pullRequest)
          if (same.length === 0) return <p className="muted">Only this run is saved.</p>
          return (
            <table className="fixed-table">
              <colgroup><col style={{ width: '24%' }} /><col style={{ width: '14%' }} /><col style={{ width: '22%' }} /><col style={{ width: '40%' }} /></colgroup>
              <thead><tr><th>When</th><th>Commit</th><th>Result</th><th>Answered by</th></tr></thead>
              <tbody>
                {same.map((r) => (
                  <tr key={r.id} aria-current={r.id === run.id ? 'true' : undefined}>
                    <td className="small">{r.id === run.id ? <strong>{formatTime(r.at)} (this run)</strong> : <Link to={`/audit/runs/${r.id}`}>{formatTime(r.at)}</Link>}</td>
                    <td className="mono small">{shortSha(r.headSha)}</td>
                    <td>{r.error ? <span className="badge tone-warning"><span className="badge-icon" aria-hidden>!</span>No result</span> : <VerdictBadge verdict={r.verdict} checked />}</td>
                    <td className="small muted">{r.engine}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )
        }}
      </Load>
    </section>
  )
}

export function CheckRunPage() {
  const { id = '' } = useParams()
  const run = useApi(() => api.run(id), [id])
  return (
    <Load result={run}>
      {(r) => {
        const url = prUrl(r.repo, r.pullRequest)
        return (
          <>
            <PageHeader title={<>Check run: {url ? <a href={url} target="_blank" rel="noreferrer">{prLabel(r.repo, r.pullRequest)}</a> : prLabel(r.repo, r.pullRequest)}</>}>
              <StoryLink storyKey={r.storyKey} /> · commit <span className="mono">{shortSha(r.headSha)}</span> · {formatTime(r.at)}
              {r.engine && <> · answered by {r.engine}</>}
            </PageHeader>
            <p>
              {r.error
                ? <span className="badge tone-warning"><span className="badge-icon" aria-hidden>!</span>No result</span>
                : <VerdictBadge verdict={r.verdict} checked />}
              {r.error && <span className="small"> {r.error}</span>}
            </p>
            <p className="muted small">
              The prompt exactly as GateMarshal sent it, Claude's answer as it came back, and the result posted on the PR after
              drifts without evidence were taken out. <Link to="/audit">Back to the audit log</Link>
            </p>
            <Block title="System prompt" text={r.system} />
            <Block title="User message: ledger rules, story, epic, PR, diff and files" text={r.user} />
            <Block title="Claude's answer" text={json(r.answer)} open />
            {json(r.posted) !== json(r.answer) && <Block title="Result posted on the PR" text={json(r.posted)} />}
            <History run={r} />
          </>
        )
      }}
    </Load>
  )
}
