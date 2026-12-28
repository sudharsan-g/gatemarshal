import { useSearchParams } from 'react-router'

/** Filters kept in the address, so a filtered list can be shared or bookmarked. */
export function useFilter(name: string, fallback = 'all'): [string, (value: string) => void] {
  const [params, setParams] = useSearchParams()
  const value = params.get(name) ?? fallback
  const set = (v: string) =>
    setParams(
      (p) => {
        const next = new URLSearchParams(p)
        if (v === fallback || v === '') next.delete(name)
        else next.set(name, v)
        return next
      },
      { replace: true },
    )
  return [value, set]
}

export function matches(q: string, ...texts: (string | null | undefined)[]) {
  const needle = q.trim().toLowerCase()
  return !needle || texts.some((t) => t?.toLowerCase().includes(needle))
}

export function distinctSprints(items: { sprint: number | null }[]) {
  return [...new Set(items.map((i) => i.sprint).filter((s): s is number => s != null))].sort((a, b) => a - b)
}
