import { createBrowserRouter } from 'react-router'
import { Layout } from './components/Layout'
import { GraphPage } from './pages/GraphPage'
import { StoriesPage } from './pages/StoriesPage'
import { StoryPage } from './pages/StoryPage'
import { DriftsPage } from './pages/DriftsPage'
import { RulesPage } from './pages/RulesPage'
import { RulePage } from './pages/RulePage'
import { LatestReleaseNotes, ReleaseNotesPage } from './pages/ReleaseNotesPage'
import { TrendsPage } from './pages/TrendsPage'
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
      { path: 'trends', element: <TrendsPage /> },
      { path: 'release-notes', element: <LatestReleaseNotes /> },
      { path: 'release-notes/:sprint', element: <ReleaseNotesPage /> },
      { path: 'ask', element: <Placeholder title="Ask" /> },
      { path: '*', element: <NotFoundPage /> },
    ],
  },
])
