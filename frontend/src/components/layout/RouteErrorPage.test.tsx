import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter, Outlet, RouterProvider } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import RouteErrorPage, { NotFoundPanel } from './RouteErrorPage'

function Broken(): never {
  throw new Error('render failed')
}

/** Mirrors main.tsx: a layout, a pathless child with the error element, then the pages. */
function renderAt(path: string) {
  const router = createMemoryRouter(
    [
      {
        element: (
          <div>
            <nav>Navbar</nav>
            <Outlet />
          </div>
        ),
        children: [
          {
            errorElement: <RouteErrorPage />,
            children: [
              { path: '/trips', element: <p>My trips</p> },
              { path: '/broken', element: <Broken /> },
              { path: '*', element: <NotFoundPanel /> },
            ],
          },
        ],
      },
    ],
    { initialEntries: [path] },
  )
  return render(<RouterProvider router={router} />)
}

beforeEach(() => {
  vi.spyOn(console, 'error').mockImplementation(() => {})
})

describe('a page that crashes while rendering', () => {
  it('shows a recovery panel and keeps the navbar', () => {
    renderAt('/broken')
    expect(screen.getByRole('alert').textContent).toContain('Something went wrong on this page')
    expect(screen.getByText('Navbar')).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Reload page' })).toBeTruthy()
  })

  it('reports the error to the console, the hook for a future error tracker', () => {
    renderAt('/broken')
    expect(console.error).toHaveBeenCalledWith('A page crashed while rendering.', expect.any(Error))
  })

  it('lets the user go back to their trips', async () => {
    renderAt('/broken')
    await userEvent.click(screen.getByRole('link', { name: 'Go to my trips' }))
    expect(await screen.findByText('My trips')).toBeTruthy()
  })
})

describe('an address that matches no page', () => {
  it('says the page was not found, inside the layout', () => {
    renderAt('/nowhere')
    expect(screen.getByRole('alert').textContent).toContain('Page not found')
    expect(screen.getByText('Navbar')).toBeTruthy()
  })
})
