import { useEffect, useState } from 'react'

type Info = { name: string; status: string }

// Placeholder page. The real layout, routing and pages come in T11 and later.
function App() {
  const [info, setInfo] = useState<Info | null>(null)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    fetch('/api/info')
      .then((res) => {
        if (!res.ok) throw new Error(`HTTP ${res.status}`)
        return res.json() as Promise<Info>
      })
      .then(setInfo)
      .catch((e: unknown) => setError(e instanceof Error ? e.message : String(e)))
  }, [])

  return (
    <main className="page">
      <h1>GateMarshal</h1>
      <p>Business-logic drift checks for pull requests.</p>
      <p className="status">
        Backend:{' '}
        {info ? `${info.name} (${info.status})` : error ? `not reachable (${error})` : 'checking…'}
      </p>
    </main>
  )
}

export default App
