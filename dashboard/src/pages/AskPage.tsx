import { useState, type FormEvent, type ReactNode } from 'react'
import { Link } from 'react-router'
import { api } from '../api/client'
import type { AskAnswer, Citation } from '../api/types'
import { PageHeader } from '../components/ui'

const EXAMPLES = [
  'How many times is a failed payment retried, and which story decided that?',
  'Which drifts were accepted, by whom and why?',
  'What is the refund window today, and how has it changed?',
  'Which service had the most drifts in sprint 7?',
]

type Turn = { id: number; question: string } & ({ state: 'asking' } | { state: 'done'; answer: AskAnswer } | { state: 'error'; message: string })

function citationPath(c: Citation) {
  if (c.kind === 'trends') return '/trends'
  return c.kind === 'rule' ? `/rules/${c.ref}` : `/stories/${c.ref}`
}

/** Turns [REF] in the answer into links, for the references the backend confirmed. */
function withLinks(text: string, citations: Citation[]): ReactNode[] {
  const byRef = new Map(citations.map((c) => [c.ref.toLowerCase(), c]))
  return text.split(/(\[[A-Za-z0-9][A-Za-z0-9._-]*\])/g).map((part, i) => {
    const c = byRef.get(part.slice(1, -1).toLowerCase())
    if (part.startsWith('[') && c) {
      return <Link key={i} to={citationPath(c)} className="cite mono">{c.ref}</Link>
    }
    return part
  })
}

export function AskPage() {
  const [question, setQuestion] = useState('')
  const [turns, setTurns] = useState<Turn[]>([])
  const busy = turns.some((t) => t.state === 'asking')

  const submit = async (q: string) => {
    const text = q.trim()
    if (!text || busy) return
    const id = Date.now()
    setTurns((t) => [{ id, question: text, state: 'asking' }, ...t])
    setQuestion('')
    try {
      const answer = await api.ask(text)
      setTurns((t) => t.map((x) => (x.id === id ? { id, question: text, state: 'done', answer } : x)))
    } catch (e) {
      const message = e instanceof Error ? e.message : String(e)
      setTurns((t) => t.map((x) => (x.id === id ? { id, question: text, state: 'error', message } : x)))
    }
  }
  const onSubmit = (e: FormEvent) => {
    e.preventDefault()
    void submit(question)
  }

  return (
    <>
      <PageHeader title="Ask the graph">
        Ask about the rules, the stories that set them and the drifts GateMarshal caught. Claude answers only from the
        ledger and cites each fact; click a citation to see the source.
      </PageHeader>
      <form className="card ask-form" onSubmit={onSubmit}>
        <label htmlFor="ask-q" className="visually-hidden">Question</label>
        <textarea
          id="ask-q" rows={2} maxLength={500} value={question} placeholder="e.g. Why does checkout cap the loyalty discount?"
          onChange={(e) => setQuestion(e.target.value)}
          onKeyDown={(e) => { if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); void submit(question) } }}
        />
        <div className="ask-actions">
          <span className="muted small">{question.length}/500 · Enter to ask, Shift+Enter for a new line</span>
          <button type="submit" className="primary" disabled={busy || !question.trim()}>{busy ? 'Asking…' : 'Ask'}</button>
        </div>
      </form>
      {turns.length === 0 && (
        <div className="examples">
          <p className="muted small">Try one of these:</p>
          {EXAMPLES.map((q) => <button key={q} type="button" className="example" onClick={() => void submit(q)}>{q}</button>)}
        </div>
      )}
      <div className="turns" aria-live="polite">
        {turns.map((t) => (
          <article key={t.id} className="card turn">
            <p className="turn-q">{t.question}</p>
            {t.state === 'asking' && <p className="muted" role="status">Reading the ledger…</p>}
            {t.state === 'error' && <div className="notice notice-error" role="alert">{t.message}</div>}
            {t.state === 'done' && (
              <>
                <div className="turn-a">{withLinks(t.answer.answer, t.answer.citations)}</div>
                {t.answer.note && <p className="notice notice-info small">{t.answer.note}</p>}
                {t.answer.citations.length > 0 && (
                  <div className="sources">
                    <span className="muted small">Sources</span>
                    <ul>
                      {t.answer.citations.map((c) => (
                        <li key={c.ref}><Link to={citationPath(c)}><span className="mono">{c.ref}</span>{c.label && c.label !== c.ref ? ` · ${c.label.replace(c.ref, '').trim()}` : ''}</Link></li>
                      ))}
                    </ul>
                  </div>
                )}
                <p className="muted small turn-meta">
                  {t.answer.answered ? 'Answered' : 'Not answered from the ledger'} · {t.answer.engine} · {t.answer.sourcesConsidered} ledger entries read
                </p>
              </>
            )}
          </article>
        ))}
      </div>
    </>
  )
}
