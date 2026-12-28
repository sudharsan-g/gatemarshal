import { useState } from 'react'
import type { Trend } from '../api/types'
import { serviceColor, sprintLabel } from './format'

const W = 760
const H = 300
const M = { top: 24, right: 16, bottom: 36, left: 40 }
const BAR = 24
const GAP = 2

/** Rounded 4px at the data end, square at the baseline. */
function columnPath(x: number, y: number, w: number, h: number) {
  const r = Math.min(4, h, w / 2)
  return `M${x},${y + h}V${y + r}Q${x},${y} ${x + r},${y}H${x + w - r}Q${x + w},${y} ${x + w},${y + r}V${y + h}Z`
}

/**
 * Drifts per service per sprint as grouped columns: one band per sprint, one column per service in
 * the fixed service order (so a service keeps its colour whatever the filter).
 */
export function DriftChart({ trends, services }: { trends: Trend[]; services: string[] }) {
  const [hover, setHover] = useState<{ t: Trend; x: number; y: number } | null>(null)
  const sprints = [...new Set(trends.map((t) => t.sprint))].sort((a, b) => a - b)
  const max = Math.max(1, ...trends.map((t) => t.drifts))
  const ticks = Array.from({ length: max + 1 }, (_, i) => i).filter((v) => max <= 6 || v % Math.ceil(max / 5) === 0)
  const plotW = W - M.left - M.right
  const plotH = H - M.top - M.bottom
  const band = plotW / Math.max(sprints.length, 1)
  const group = services.length * BAR + (services.length - 1) * GAP
  const y = (v: number) => M.top + plotH - (v / max) * plotH

  return (
    <div className="chart-wrap">
      <svg viewBox={`0 0 ${W} ${H}`} className="chart" role="img" aria-label="Drifts per service per sprint; the table below has the same numbers">
        {ticks.map((v) => (
          <g key={v}>
            <line x1={M.left} x2={W - M.right} y1={y(v)} y2={y(v)} className={v === 0 ? 'axis-line' : 'grid-line'} />
            <text x={M.left - 8} y={y(v)} className="tick" textAnchor="end" dominantBaseline="middle">{v}</text>
          </g>
        ))}
        <text x={M.left} y={12} className="tick">Drifts</text>
        {sprints.map((s, si) => {
          const x0 = M.left + si * band + (band - group) / 2
          return (
            <g key={s}>
              <text x={M.left + si * band + band / 2} y={H - M.bottom + 20} className="tick" textAnchor="middle">{sprintLabel(s)}</text>
              {services.map((svc, i) => {
                const t = trends.find((x) => x.sprint === s && x.service === svc)
                if (!t) return null
                const x = x0 + i * (BAR + GAP)
                const h = y(0) - y(t.drifts)
                const active = hover?.t === t
                return (
                  <g key={svc}>
                    {t.drifts > 0 && (
                      <>
                        <path d={columnPath(x, y(t.drifts), BAR, h)} fill={serviceColor(svc)} opacity={hover && !active ? 0.45 : 1} />
                        <text x={x + BAR / 2} y={y(t.drifts) - 6} className="bar-label" textAnchor="middle">{t.drifts}</text>
                      </>
                    )}
                    {/* Hit target: the column's whole slot, taller and wider than the mark. */}
                    <rect
                      x={x - GAP / 2} y={M.top} width={BAR + GAP} height={plotH} fill="transparent"
                      tabIndex={0} aria-label={`${svc}, ${sprintLabel(s)}: ${t.drifts} drifts`}
                      onMouseEnter={() => setHover({ t, x: x + BAR / 2, y: y(t.drifts) })}
                      onFocus={() => setHover({ t, x: x + BAR / 2, y: y(t.drifts) })}
                      onMouseLeave={() => setHover(null)} onBlur={() => setHover(null)}
                    />
                  </g>
                )
              })}
            </g>
          )
        })}
      </svg>
      {hover && (
        <div className="tooltip" style={{ left: `${(hover.x / W) * 100}%`, top: `${((hover.y - 18) / H) * 100}%` }} role="status">
          <div className="tooltip-title">
            <span className="swatch" style={{ background: serviceColor(hover.t.service) }} aria-hidden />
            {hover.t.service} · {sprintLabel(hover.t.sprint)}
          </div>
          <div><strong>{hover.t.drifts}</strong> drifts on {hover.t.checked} checked PRs</div>
          <div className="muted">{hover.t.fixed} fixed · {hover.t.accepted} accepted · {hover.t.open} open</div>
          {hover.t.clarifications > 0 && <div className="muted">{hover.t.clarifications} needed clarification</div>}
        </div>
      )}
      <ul className="legend chart-legend" aria-label="Services">
        {services.map((s) => (
          <li key={s}><span className="swatch" style={{ background: serviceColor(s) }} aria-hidden /> {s}</li>
        ))}
      </ul>
    </div>
  )
}
