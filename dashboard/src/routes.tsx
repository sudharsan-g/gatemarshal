import { createBrowserRouter } from 'react-router'
import { Layout } from './components/Layout'
import { GraphPage } from './pages/GraphPage'
import { StoriesPage } from './pages/StoriesPage'
import { StoryPage } from './pages/StoryPage'
import { DriftsPage } from './pages/DriftsPage'
import { RulesPage } from './pages/RulesPage'
import { RulePage } from './pages/RulePage'
import { OverviewPage } from './pages/OverviewPage'
import { NotFoundPage, Placeholder } from './pages/Placeholder'

export const router = createBrowserRouter([
  {
    path: '/',
    element: <Layout />,
    children: [
      { index: true, element: <OverviewPage /> },
      { path: 'graph', element: <GraphPage /> },
      { path: 'stories', element: <StoriesPage /> },
      { path: 'stories/:key', element: <StoryPage /> },
      { path: 'drifts', element: <DriftsPage /> },
      { path: 'rules', element: <RulesPage /> },
      { path: 'rules/:key', element: <RulePage /> },
      { path: 'trends', element: <Placeholder title="Trends" /> },
      { path: 'release-notes', element: <Placeholder title="Release notes" /> },
      { path: 'release-notes/:sprint', element: <Placeholder title="Release notes" /> },
      { path: 'ask', element: <Placeholder title="Ask" /> },
      { path: '*', element: <NotFoundPage /> },
    ],
  },
])
