import cytoscape from 'cytoscape'
import { useEffect, useMemo, useRef, useState } from 'react'
import { Link } from 'react-router'
import { api } from '../api/client'
import type { Graph, GraphNode } from '../api/types'
import { useApi } from '../api/useApi'
import { plural, SERVICE_ORDER, sprintLabel } from '../components/format'
import { DriftBadge, Load, PageHeader, RuleStatus, ServiceTag, VerdictBadge } from '../components/ui'

type Filters = { service: string; sprint: string; rules: boolean; stories: boolean; drifts: boolean }

export function GraphPage() {
  const graph = useApi(api.graph, [])
  return (
    <>
      <PageHeader title="Graph">
        Services, the stories merged into them, the rules they set, and the drifts GateMarshal caught. Click a node for details.
      </PageHeader>
      <Load result={graph}>{(g) => <GraphView graph={g} />}</Load>
    </>
  )
}

function GraphView({ graph }: { graph: Graph }) {
  const [filters, setFilters] = useState<Filters>({ service: 'all', sprint: 'all', rules: true, stories: true, drifts: true })
  const [selected, setSelected] = useState<GraphNode | null>(null)
  const sprints = useMemo(
    () => [...new Set(graph.nodes.map((n) => n.sprint).filter((s): s is number => s != null))].sort((a, b) => a - b),
    [graph],
  )
  const visible = useMemo(() => filterGraph(graph, filters), [graph, filters])
  const byId = useMemo(() => new Map(graph.nodes.map((n) => [n.id, n])), [graph])

  return (
    <>
      <div className="filters" role="group" aria-label="Graph filters">
        <label>
          Service
          <select value={filters.service} onChange={(e) => setFilters({ ...filters, service: e.target.value })}>
            <option value="all">All services</option>
            {SERVICE_ORDER.map((s) => <option key={s} value={s}>{s}</option>)}
          </select>
        </label>
        <label>
          Sprint
          <select value={filters.sprint} onChange={(e) => setFilters({ ...filters, sprint: e.target.value })}>
            <option value="all">All sprints</option>
            {sprints.map((s) => <option key={s} value={s}>{sprintLabel(s)}</option>)}
          </select>
        </label>
        {(['stories', 'rules', 'drifts'] as const).map((k) => (
          <label key={k}>
            <input type="checkbox" checked={filters[k]} onChange={(e) => setFilters({ ...filters, [k]: e.target.checked })} />
            {k[0].toUpperCase() + k.slice(1)}
          </label>
        ))}
        <span className="muted" style={{ marginLeft: 'auto', fontSize: '0.85rem' }}>
          {visible.nodes.length} nodes · {visible.edges.length} links
        </span>
      </div>
      <div className="graph-layout">
        <div className="card graph-card">
          <CytoscapeGraph graph={visible} selectedId={selected?.id ?? null} onSelect={(id) => setSelected(id ? byId.get(id) ?? null : null)} />
          <Legend />
        </div>
        <aside className="card graph-panel" aria-live="polite">
          {selected ? <NodeDetails node={selected} graph={graph} /> : (
            <p className="muted">Select a service, story, rule or drift to see what it is and what it links to.</p>
          )}
        </aside>
      </div>
    </>
  )
}

/** Keeps the nodes the filters allow, plus the services and rules they link to, so nothing floats alone. */
function filterGraph(graph: Graph, f: Filters): Graph {
  const kindOn = (n: GraphNode) => n.kind === 'service' || (n.kind === 'rule' ? f.rules : n.kind === 'story' ? f.stories : f.drifts)
  const inService = (n: GraphNode) => f.service === 'all' || n.service === f.service
  const inSprint = (n: GraphNode) => f.sprint === 'all' || n.kind === 'service' || n.kind === 'rule' || String(n.sprint) === f.sprint
  let keep = new Set(graph.nodes.filter((n) => kindOn(n) && inSprint(n) && (n.kind === 'rule' || inService(n))).map((n) => n.id))
  // A rule shows when it binds the chosen service; with a sprint chosen, only when that sprint's stories touch it.
  const edges = graph.edges.filter((e) => keep.has(e.source) && keep.has(e.target))
  if (f.service !== 'all' || f.sprint !== 'all') {
    const linked = new Set<string>()
    for (const e of edges) {
      if (f.sprint !== 'all' ? e.kind === 'touches' || e.kind === 'on' : e.kind === 'binds') linked.add(e.target)
    }
    keep = new Set([...keep].filter((id) => !id.startsWith('rule:') || linked.has(id)))
  }
  return {
    nodes: graph.nodes.filter((n) => keep.has(n.id)),
    edges: graph.edges.filter((e) => keep.has(e.source) && keep.has(e.target)),
  }
}

function cssVar(name: string) {
  return getComputedStyle(document.documentElement).getPropertyValue(name).trim()
}

function useColorScheme() {
  const [dark, setDark] = useState(() => window.matchMedia('(prefers-color-scheme: dark)').matches)
  useEffect(() => {
    const m = window.matchMedia('(prefers-color-scheme: dark)')
    const on = () => setDark(m.matches)
    m.addEventListener('change', on)
    return () => m.removeEventListener('change', on)
  }, [])
  return dark
}

function style(): cytoscape.StylesheetJson {
  const c = {
    surface: cssVar('--surface-1'), text: cssVar('--text-primary'), muted: cssVar('--text-secondary'), edge: cssVar('--axis'),
    s1: cssVar('--series-1'), s2: cssVar('--series-2'), s3: cssVar('--series-3'), rule: cssVar('--series-7'),
    good: cssVar('--good'), warning: cssVar('--warning'), critical: cssVar('--critical'),
  }
  const service = ['payment-service', 'checkout-service', 'refund-service']
  const slot = [c.s1, c.s2, c.s3]
  return [
    { selector: 'node', style: { label: 'data(label)', color: c.text, 'font-size': 12, 'min-zoomed-font-size': 7, 'font-family': 'system-ui, sans-serif',
      'text-valign': 'bottom', 'text-margin-y': 4, 'text-wrap': 'ellipsis', 'text-max-width': '110px' } },
    { selector: 'node[kind = "service"]', style: { shape: 'round-rectangle', width: 132, height: 44, 'text-valign': 'center',
      'text-margin-y': 0, color: '#ffffff', 'font-size': 12, 'font-weight': 'bold', 'text-max-width': '124px' } },
    ...service.map((s, i) => ({ selector: `node[kind = "service"][service = "${s}"]`, style: { 'background-color': slot[i] } })),
    { selector: 'node[kind = "story"]', style: { shape: 'ellipse', width: 22, height: 22, 'background-color': c.surface, 'border-width': 3 } },
    ...service.map((s, i) => ({ selector: `node[kind = "story"][service = "${s}"]`, style: { 'border-color': slot[i] } })),
    { selector: 'node[kind = "rule"]', style: { shape: 'diamond', width: 18, height: 18, 'background-color': c.rule, 'font-size': 10, 'min-zoomed-font-size': 9, color: c.muted } },
    { selector: 'node[kind = "rule"][status = "awaiting_confirmation"]', style: { 'background-color': c.surface, 'border-width': 2, 'border-style': 'dashed', 'border-color': c.rule } },
    { selector: 'node[kind = "rule"][status = "dropped"], node[kind = "rule"][status = "removed"]', style: { 'background-color': c.muted, opacity: 0.55 } },
    { selector: 'node[kind = "drift"]', style: { shape: 'triangle', width: 20, height: 18, label: '', 'border-width': 2, 'border-color': c.surface } },
    { selector: 'node[kind = "drift"][status = "open"]', style: { 'background-color': c.critical } },
    { selector: 'node[kind = "drift"][status = "accepted"]', style: { 'background-color': c.warning } },
    { selector: 'node[kind = "drift"][status = "fixed"]', style: { 'background-color': c.good } },
    { selector: 'edge', style: { width: 1, 'line-color': c.edge, 'curve-style': 'straight', opacity: 0.8 } },
    { selector: 'edge[kind = "found"], edge[kind = "on"]', style: { 'line-style': 'dashed', 'line-color': c.critical, opacity: 0.6 } },
    { selector: '.faded', style: { opacity: 0.12 } },
    { selector: 'node.near[kind = "rule"]', style: { 'min-zoomed-font-size': 0, color: c.text } },
    { selector: 'node:selected', style: { 'min-zoomed-font-size': 0,  'overlay-color': c.text, 'overlay-opacity': 0.12, 'overlay-padding': 6 } },
  ]
}

/** Where each service sits; the others are placed around the first service they belong to. */
const CENTRES: Record<string, { x: number; y: number }> = {
  'payment-service': { x: -280, y: 110 },
  'checkout-service': { x: 280, y: 110 },
  'refund-service': { x: 0, y: -260 },
}

/**
 * A fixed layout: each service in its place, its stories in sprint order on an inner ring, its rules
 * on an outer ring, and each drift just outside the story it was found on. The same every time, so
 * people learn where things are.
 */
function positions(graph: Graph): Record<string, { x: number; y: number }> {
  const at: Record<string, { x: number; y: number }> = {}
  const centre = (service: string | null) => CENTRES[service ?? ''] ?? { x: 0, y: 360 }
  const ring = (ids: string[], service: string | null, radius: number, turn: number) => {
    const c = centre(service)
    ids.forEach((id, i) => {
      const a = turn + (2 * Math.PI * i) / Math.max(ids.length, 1)
      at[id] = { x: c.x + radius * Math.cos(a), y: c.y + radius * Math.sin(a) }
    })
  }
  const services = [...new Set(graph.nodes.map((n) => n.service))]
  for (const service of services) {
    const mine = (kind: string) => graph.nodes.filter((n) => n.kind === kind && n.service === service)
    const stories = mine('story').sort((a, b) => (a.sprint ?? 0) - (b.sprint ?? 0))
    ring(stories.map((n) => n.id), service, 105, -Math.PI / 2)
    ring(mine('rule').map((n) => n.id), service, 175, -Math.PI / 2 + Math.PI / Math.max(mine('rule').length, 1))
    const s = graph.nodes.find((n) => n.kind === 'service' && n.service === service)
    if (s) at[s.id] = centre(service)
  }
  // Drifts: outward from their story, fanned out evenly when a story has more than one.
  const found = graph.edges.filter((e) => e.kind === 'found')
  const total = new Map<string, number>()
  found.forEach((e) => total.set(e.target, (total.get(e.target) ?? 0) + 1))
  const seen = new Map<string, number>()
  for (const e of found) {
    const story = at[e.target]
    const drift = graph.nodes.find((n) => n.id === e.source)
    if (!story || !drift) continue
    const c = centre(drift.service)
    const k = seen.get(e.target) ?? 0
    seen.set(e.target, k + 1)
    const a = Math.atan2(story.y - c.y, story.x - c.x) + (k - ((total.get(e.target) ?? 1) - 1) / 2) * 0.7
    at[e.source] = { x: story.x + 42 * Math.cos(a), y: story.y + 42 * Math.sin(a) }
  }
  return at
}

function CytoscapeGraph({ graph, selectedId, onSelect }: { graph: Graph; selectedId: string | null; onSelect: (id: string | null) => void }) {
  const box = useRef<HTMLDivElement>(null)
  const cy = useRef<cytoscape.Core | null>(null)
  const select = useRef(onSelect)
  useEffect(() => {
    select.current = onSelect
  }, [onSelect])
  const dark = useColorScheme()

  useEffect(() => {
    if (!box.current) return
    const instance = cytoscape({
      container: box.current,
      elements: [
        ...graph.nodes.map((n) => ({ data: { ...n, label: n.kind === 'drift' ? '' : n.label } })),
        ...graph.edges.map((e, i) => ({ data: { id: `e${i}`, ...e } })),
      ],
      style: style(),
      layout: { name: 'preset', positions: positions(graph), padding: 30, fit: true },
      minZoom: 0.3, maxZoom: 2.5, wheelSensitivity: 0.25,
    })
    instance.on('tap', 'node', (e) => select.current(e.target.id()))
    instance.on('tap', (e) => { if (e.target === instance) select.current(null) })
    instance.on('mouseover', 'node', (e) => {
      const near = e.target.closedNeighborhood()
      instance.elements().not(near).addClass('faded')
      near.nodes().addClass('near')
    })
    instance.on('mouseout', 'node', () => instance.elements().removeClass('faded near'))
    cy.current = instance
    return () => {
      instance.destroy()
      cy.current = null
    }
  }, [graph])

  useEffect(() => {
    cy.current?.style(style())
  }, [dark])

  useEffect(() => {
    const instance = cy.current
    if (!instance) return
    instance.$(':selected').unselect()
    if (selectedId) instance.getElementById(selectedId).select()
  }, [selectedId, graph])

  return <div ref={box} className="graph-canvas" role="img" aria-label="Graph of services, stories, rules and drifts" />
}

function Legend() {
  return (
    <ul className="legend" aria-label="Legend">
      <li><span className="lg lg-service" aria-hidden /> Service</li>
      <li><span className="lg lg-story" aria-hidden /> Story</li>
      <li><span className="lg lg-rule" aria-hidden /> Rule</li>
      <li><span className="lg lg-rule-awaiting" aria-hidden /> Rule awaiting confirmation</li>
      <li><span className="lg lg-drift drift-bg-open" aria-hidden /> Drift open at merge</li>
      <li><span className="lg lg-drift drift-bg-accepted" aria-hidden /> Drift accepted</li>
      <li><span className="lg lg-drift drift-bg-fixed" aria-hidden /> Drift fixed</li>
    </ul>
  )
}

function NodeDetails({ node, graph }: { node: GraphNode; graph: Graph }) {
  const links = graph.edges.filter((e) => e.source === node.id || e.target === node.id)
  const linked = links.map((e) => graph.nodes.find((n) => n.id === (e.source === node.id ? e.target : e.source))).filter(Boolean) as GraphNode[]
  const count = (kind: string) => linked.filter((n) => n.kind === kind).length
  if (node.kind === 'service') {
    return (
      <>
        <p className="panel-kind">Service</p>
        <h3><ServiceTag service={node.ref} /></h3>
        <p>{plural(count('story'), 'story', 'stories')} · {plural(count('rule'), 'rule')}</p>
        <p><Link to={`/stories?service=${node.ref}`}>Its stories →</Link><br /><Link to={`/rules?service=${node.ref}`}>Its rules →</Link></p>
      </>
    )
  }
  if (node.kind === 'story') {
    return (
      <>
        <p className="panel-kind">Story · {sprintLabel(node.sprint)}</p>
        <h3 className="mono">{node.ref}</h3>
        <p><VerdictBadge verdict={node.status} checked={node.status != null} /></p>
        <p><ServiceTag service={node.service} /></p>
        <p>{plural(count('rule'), 'rule')} · {plural(count('drift'), 'drift')}</p>
        <p><Link to={`/stories/${node.ref}`}>Open the story →</Link></p>
      </>
    )
  }
  if (node.kind === 'rule') {
    return (
      <>
        <p className="panel-kind">Rule</p>
        <h3 className="mono" style={{ wordBreak: 'break-all' }}>{node.ref}</h3>
        <p><RuleStatus status={node.status} /></p>
        <p>Set or changed by {plural(count('story'), 'story', 'stories')}{count('drift') ? `; ${plural(count('drift'), 'drift')} on it` : ''}.</p>
        <p><Link to={`/rules/${node.ref}`}>Open the rule →</Link></p>
      </>
    )
  }
  return (
    <>
      <p className="panel-kind">Drift · {sprintLabel(node.sprint)}</p>
      <h3>{node.label}</h3>
      <p>{node.status && <DriftBadge status={node.status as 'open' | 'accepted' | 'fixed'} />}</p>
      <p>Found on <Link to={`/stories/${node.ref}`} className="mono">{node.ref}</Link></p>
    </>
  )
}
