/** The services in their fixed order; the order is what gives each its colour (categorical slots 1-3). */
export const SERVICE_ORDER = ['payment-service', 'checkout-service', 'refund-service']

export function serviceSlot(service: string | null | undefined): number {
  const i = SERVICE_ORDER.indexOf(service ?? '')
  return i < 0 ? 0 : i + 1
}

export function serviceColor(service: string | null | undefined): string {
  const slot = serviceSlot(service)
  return slot ? `var(--series-${slot})` : 'var(--text-secondary)'
}

export function sprintLabel(sprint: number | null | undefined) {
  return sprint == null ? 'No sprint' : `Sprint ${sprint}`
}

export function shortSha(sha: string | null | undefined) {
  return sha ? sha.slice(0, 7) : ''
}

/** "1 rule", "3 rules". */
export function plural(n: number, one: string, many = `${one}s`) {
  return `${n} ${n === 1 ? one : many}`
}
