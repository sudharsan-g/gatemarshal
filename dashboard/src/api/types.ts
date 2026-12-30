// What the GateMarshal dashboard API returns (backend dashboard/DashboardDtos.java).

export type ServiceInfo = {
  name: string
  squad: string | null
  techLead: string | null
  summary: string | null
  rules: number
  stories: number
}

export type Overview = {
  ledgerRepo: string
  branch: string
  baselineSprint: number
  baselineNote: string | null
  sprints: number[]
  services: ServiceInfo[]
  stories: number
  rules: number
  rulesAwaiting: number
  drifts: number
  driftsOpen: number
}

export type NodeKind = 'service' | 'story' | 'rule' | 'drift'

export type GraphNode = {
  id: string
  kind: NodeKind
  label: string
  ref: string
  service: string | null
  sprint: number | null
  status: string | null
}

export type GraphEdge = {
  source: string
  target: string
  kind: 'in' | 'binds' | 'touches' | 'found' | 'on'
}

export type Graph = { nodes: GraphNode[]; edges: GraphEdge[] }

export type DriftStatus = 'fixed' | 'accepted' | 'open'

export type Drift = {
  storyKey: string
  storySummary: string | null
  service: string | null
  sprint: number | null
  title: string
  type: string | null
  status: DriftStatus
  ruleKey: string | null
  by: string | null
  reason: string | null
  pullRequestUrl: string | null
}

export type StorySummary = {
  key: string
  summary: string | null
  service: string | null
  sprint: number | null
  epic: string | null
  status: string | null
  resolution: string | null
  checked: boolean
  verdict: string | null
  drifts: number
  pullRequestUrl: string | null
  pullRequestNumber: number | null
}

export type RuleSummary = {
  key: string
  statement: string | null
  status: string | null
  storyKey: string | null
  services: string[]
  acceptedDrift: boolean
}

export type StoryDetail = {
  story: StorySummary
  storyText: string | null
  releaseNote: string | null
  mergedCommit: string | null
  mergedOn: string | null
  checkedCommit: string | null
  drifts: Drift[]
  rules: RuleSummary[]
}

export type TimelineEntry = {
  storyKey: string
  storySummary: string | null
  sprint: number | null
  statement: string | null
  status: string | null
}

export type RuleDetail = {
  rule: RuleSummary
  source: string | null
  codeFile: string | null
  codeStartLine: number | null
  codeEndLine: number | null
  codeUrl: string | null
  snippet: string | null
  timeline: TimelineEntry[]
  acceptedDrift: string | null
  confirmedBy: string | null
  confirmedOn: string | null
  extractedStatement: string | null
  droppedBy: string | null
  droppedReason: string | null
}

export type Trend = {
  sprint: number
  service: string
  checked: number
  drifts: number
  fixed: number
  accepted: number
  open: number
  clarifications: number
}

export type ReleaseNote = {
  storyKey: string
  summary: string | null
  service: string | null
  note: string | null
  resolution: string | null
  openDrifts: number
  acceptedDrifts: number
  pullRequestUrl: string | null
}

export type ReleaseNotes = { sprint: number; notes: ReleaseNote[] }

export type Citation = { kind: 'story' | 'rule' | 'trends'; ref: string; label: string | null }

export type AskAnswer = {
  question: string
  answer: string
  answered: boolean
  citations: Citation[]
  sourcesConsidered: number
  engine: string
  note: string | null
}

// Audit log (backend audit/AuditEventDto.java, CheckRunRecordDto.java), T41.

export type AuditEventType =
  | 'check' | 'check_failed' | 'rerun' | 'accept' | 'approval_refused' | 'rule_confirmed' | 'rule_dropped' | 'ledger' | 'baseline'

export type AuditEvent = {
  at: string
  type: AuditEventType
  repo: string | null
  pullRequest: number | null
  storyKey: string | null
  headSha: string | null
  actor: string | null
  outcome: string | null
  summary: string | null
  reason: string | null
  runId: string | null
}

export type CheckRun = {
  id: string
  at: string
  repo: string | null
  pullRequest: number | null
  storyKey: string | null
  headSha: string | null
  engine: string | null
  verdict: string | null
  error: string | null
  /** Only on a single run, not in the list. */
  system: string | null
  user: string | null
  answer: unknown
  posted: unknown
}
