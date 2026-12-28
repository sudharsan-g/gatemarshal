import { useEffect, useState } from 'react'

export type Loaded<T> =
  | { state: 'loading' }
  | { state: 'error'; message: string; status?: number }
  | { state: 'ready'; data: T }

/**
 * Loads data for a page; loads again when a key changes. Until the answer for the current keys
 * arrives, the result is loading, so a page never shows data for the previous story or rule.
 */
export function useApi<T>(load: () => Promise<T>, keys: unknown[]): Loaded<T> {
  const key = JSON.stringify(keys)
  const [answer, setAnswer] = useState<{ key: string; result: Loaded<T> } | null>(null)
  useEffect(() => {
    let live = true
    load()
      .then((data) => live && setAnswer({ key, result: { state: 'ready', data } }))
      .catch((e: unknown) => {
        if (!live) return
        const status = typeof e === 'object' && e !== null && 'status' in e ? Number((e as { status: number }).status) : undefined
        setAnswer({ key, result: { state: 'error', message: e instanceof Error ? e.message : String(e), status } })
      })
    return () => {
      live = false
    }
    // The keys stand for what load reads; load itself is a new function on every render.
    // oxlint-disable-next-line react-hooks/exhaustive-deps
  }, [key])
  return answer && answer.key === key ? answer.result : { state: 'loading' }
}
