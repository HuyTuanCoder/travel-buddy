import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { createBrowserRouter, RouterProvider } from 'react-router-dom'
import './index.css'

// Pages
import LandingPage from '@/pages/landing/LandingPage.tsx'
import LoginPage from '@/pages/auth/LoginPage.tsx'
import RegisterPage from '@/pages/auth/RegisterPage.tsx'
import UserProfilePage from '@/pages/user/profile/UserProfilePage'
import ItineraryListPage from '@/pages/user/itinerary/ItineraryListPage'
import ItineraryDetailPage from '@/pages/user/itinerary/ItineraryDetailPage'
import WorldPage from '@/pages/user/world/WorldPage'

// Route Protection Setup
import ProtectedRoute from '@/components/ProtectedRoute.tsx'
import { AuthProvider } from '@/contexts/AuthContext.tsx'
import { CurrentUserProvider } from '@/contexts/CurrentUserContext.tsx'
import RootLayout from '@/components/layout/RootLayout.tsx'
import RouteErrorPage, { NotFoundPanel } from '@/components/layout/RouteErrorPage.tsx'

const router = createBrowserRouter([
  {
    element: <RootLayout />,
    // Last resort: the layout itself (navbar) failed.
    errorElement: <RouteErrorPage />,
    children: [
      {
        // Page errors render here, inside the layout, so the navbar stays usable.
        errorElement: <RouteErrorPage />,
        children: [
          { path: '/', element: <LandingPage /> },
          { path: '/login', element: <LoginPage /> },
          { path: '/register', element: <RegisterPage /> },
          {
            element: <ProtectedRoute />,
            children: [
              { path: '/profile', element: <UserProfilePage /> },
              { path: '/trips', element: <ItineraryListPage /> },
              { path: '/world', element: <WorldPage /> },
              { path: '/trips/:id', element: <ItineraryDetailPage /> },
            ],
          },
          { path: '*', element: <NotFoundPanel /> },
        ],
      },
    ],
  },
])

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <AuthProvider>
      <CurrentUserProvider>
        <RouterProvider router={router} />
      </CurrentUserProvider>
    </AuthProvider>
  </StrictMode>,
)
