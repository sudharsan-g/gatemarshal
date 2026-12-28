import { createBrowserRouter } from 'react-router'
import { Layout } from './components/Layout'
import { GraphPage } from './pages/GraphPage'
import { OverviewPage } from './pages/OverviewPage'
import { NotFoundPage, Placeholder } from './pages/Placeholder'

export const router = createBrowserRouter([
  {
    path: '/',
    element: <Layout />,
    children: [
      { index: true, element: <OverviewPage /> },
      { path: 'graph', element: <GraphPage /> },
      { path: 'stories', element: <Placeholder title="Stories" /> },
      { path: 'stories/:key', element: <Placeholder title="Story" /> },
      { path: 'drifts', element: <Placeholder title="Drift history" /> },
      { path: 'rules', element: <Placeholder title="Rules" /> },
      { path: 'rules/:key', element: <Placeholder title="Rule" /> },
      { path: 'trends', element: <Placeholder title="Trends" /> },
      { path: 'release-notes', element: <Placeholder title="Release notes" /> },
      { path: 'release-notes/:sprint', element: <Placeholder title="Release notes" /> },
      { path: 'ask', element: <Placeholder title="Ask" /> },
      { path: '*', element: <NotFoundPage /> },
    ],
  },
])
