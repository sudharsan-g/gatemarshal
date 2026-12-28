import { PageHeader } from '../components/ui'

export function Placeholder({ title }: { title: string }) {
  return <PageHeader title={title}>This page is on its way.</PageHeader>
}

export function NotFoundPage() {
  return <PageHeader title="Page not found">There is no dashboard page at this address.</PageHeader>
}
