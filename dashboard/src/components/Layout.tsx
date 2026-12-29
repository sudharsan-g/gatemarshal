import { useEffect, useState } from 'react'
import { NavLink, Outlet } from 'react-router'
import { onSourceChange } from '../api/client'

const NAV = [
  { to: '/', label: 'Overview', end: true },
  { to: '/graph', label: 'Graph' },
  { to: '/stories', label: 'Stories' },
  { to: '/drifts', label: 'Drift history' },
  { to: '/rules', label: 'Rules' },
  { to: '/trends', label: 'Trends' },
  { to: '/release-notes', label: 'Release notes' },
  { to: '/audit', label: 'Audit log' },
  { to: '/ask', label: 'Ask' },
]

export function Layout() {
  const [usingSamples, setUsingSamples] = useState(false)
  useEffect(() => onSourceChange(setUsingSamples), [])
  return (
    <div className="shell">
      <aside className="sidebar">
        <div className="brand">
          <span className="brand-mark" aria-hidden>◆</span>
          <span>GateMarshal</span>
        </div>
        <nav aria-label="Dashboard">
          {NAV.map((n) => (
            <NavLink key={n.to} to={n.to} end={n.end} className={({ isActive }) => (isActive ? 'nav-link active' : 'nav-link')}>
              {n.label}
            </NavLink>
          ))}
        </nav>
        <p className="sidebar-foot">Business rules, the stories that set them, and the drifts caught on the way.</p>
      </aside>
      <main className="content">
        {usingSamples && (
          <div className="notice notice-info" role="status">
            Showing sample data: the GateMarshal backend isn&apos;t reachable or has no ledger set up (LEDGER_REPO).
          </div>
        )}
        <Outlet />
      </main>
    </div>
  )
}
