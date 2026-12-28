import { SERVICE_ORDER, sprintLabel } from './format'
import { useFilter } from './useFilter'

export function ServiceFilter() {
  const [service, setService] = useFilter('service')
  return (
    <label>
      Service
      <select value={service} onChange={(e) => setService(e.target.value)}>
        <option value="all">All services</option>
        {SERVICE_ORDER.map((s) => <option key={s} value={s}>{s}</option>)}
      </select>
    </label>
  )
}

export function SprintFilter({ sprints }: { sprints: number[] }) {
  const [sprint, setSprint] = useFilter('sprint')
  return (
    <label>
      Sprint
      <select value={sprint} onChange={(e) => setSprint(e.target.value)}>
        <option value="all">All sprints</option>
        {sprints.map((s) => <option key={s} value={String(s)}>{sprintLabel(s)}</option>)}
      </select>
    </label>
  )
}

export function SearchFilter({ placeholder }: { placeholder: string }) {
  const [q, setQ] = useFilter('q', '')
  return (
    <label>
      <span className="visually-hidden">Search</span>
      <input type="search" placeholder={placeholder} value={q} onChange={(e) => setQ(e.target.value)} />
    </label>
  )
}
