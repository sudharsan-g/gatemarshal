import type {
  AskAnswer, AuditEvent, CheckRun, Drift, Graph, Overview, ReleaseNotes, RuleDetail, RuleSummary, StoryDetail, StorySummary, Trend,
} from './types'

// The sample data (dashboard/src/mock/data, written by the backend's DashboardSamples) is used when
// VITE_MOCK=1, or when the backend can't be reached, so the dashboard always has something to show.
const samples = import.meta.glob('../mock/data/**/*.json', { import: 'default' })
const forceMock = import.meta.env.VITE_MOCK === '1'

export class ApiError extends Error {
  readonly status: number
  constructor(status: number, message: string) {
    super(message)
    this.status = status
  }
}

type SourceListener = (usingSamples: boolean) => void
const listeners = new Set<SourceListener>()
let usingSamples = forceMock

/** Tells the layout whether pages show sample data, to say so in a banner. */
export function onSourceChange(listener: SourceListener): () => void {
  listeners.add(listener)
  listener(usingSamples)
  return () => listeners.delete(listener)
}

function setSource(samplesNow: boolean) {
  if (samplesNow !== usingSamples) {
    usingSamples = samplesNow
    listeners.forEach((l) => l(samplesNow))
  }
}

async function sample<T>(path: string): Promise<T> {
  const load = samples[`../mock/data/${path}.json`]
  if (!load) throw new ApiError(404, `No sample data for ${path}.`)
  return (await load()) as T
}

async function get<T>(path: string): Promise<T> {
  if (forceMock) return sample<T>(path)
  let res: Response
  try {
    res = await fetch(`/api/dashboard/${path}`, { headers: { Accept: 'application/json' } })
  } catch {
    setSource(true)
    return sample<T>(path)
  }
  // 503: the backend runs but has no ledger set up; the samples stand in, as when it's down.
  // A dev server proxy answers 5xx when the backend isn't running.
  if (res.status >= 500) {
    setSource(true)
    return sample<T>(path)
  }
  if (!res.ok) {
    const body = (await res.json().catch(() => null)) as { message?: string } | null
    throw new ApiError(res.status, body?.message || `The dashboard API answered ${res.status}.`)
  }
  setSource(false)
  return (await res.json()) as T
}

/** Ask needs the backend (it runs Claude), so there is no sample to fall back to. */
async function ask(question: string): Promise<AskAnswer> {
  const offline = new ApiError(503, 'Ask needs the GateMarshal backend, which isn\'t reachable. Start it and try again.')
  if (forceMock) throw offline
  let res: Response
  try {
    res = await fetch('/api/dashboard/ask', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
      body: JSON.stringify({ question }),
    })
  } catch {
    throw offline
  }
  if (res.status === 502 || res.status === 504) throw offline
  const body = (await res.json().catch(() => null)) as (AskAnswer & { message?: string }) | null
  if (!res.ok || !body) throw new ApiError(res.status, body?.message || `Ask failed (${res.status}).`)
  return body
}

export const api = {
  ask,
  overview: () => get<Overview>('overview'),
  graph: () => get<Graph>('graph'),
  stories: () => get<StorySummary[]>('stories'),
  story: (key: string) => get<StoryDetail>(`stories/${encodeURIComponent(key)}`),
  rules: () => get<RuleSummary[]>('rules'),
  rule: (key: string) => get<RuleDetail>(`rules/${encodeURIComponent(key)}`),
  drifts: () => get<Drift[]>('drifts'),
  trends: () => get<Trend[]>('trends'),
  releaseNotes: (sprint: number) => get<ReleaseNotes>(`release-notes/${sprint}`),
  audit: () => get<AuditEvent[]>('audit'),
  runs: () => get<CheckRun[]>('audit/runs'),
  run: (id: string) => get<CheckRun>(`audit/runs/${encodeURIComponent(id)}`),
}
