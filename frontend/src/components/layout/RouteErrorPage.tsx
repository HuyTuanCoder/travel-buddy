import { useEffect } from 'react'
import { Link, isRouteErrorResponse, useRouteError } from 'react-router-dom'
import { AlertTriangle, Compass } from 'lucide-react'
import { Button } from '@/components/ui/button'

/**
 * Shown in place of a page that crashed while rendering, or for an address that matches no page.
 *
 * Mounted as the router's error element, so one broken page never blanks the whole app:
 * the navbar stays, and the user can reload or go back to their trips.
 * This is also the single place a future error tracker hooks into.
 */
export default function RouteErrorPage() {
  const error = useRouteError()
  const notFound = isRouteErrorResponse(error) && error.status === 404

  useEffect(() => {
    if (!notFound) console.error('A page crashed while rendering.', error)
  }, [error, notFound])

  return notFound ? <NotFoundPanel /> : <CrashPanel />
}

/** Used both by the error element and by the catch-all route for unknown addresses. */
export function NotFoundPanel() {
  return (
    <Panel
      icon={<Compass className="size-6 text-slate-500" aria-hidden="true" />}
      title="Page not found"
      body="This address doesn't lead anywhere. It may have been moved, or the link was mistyped."
    >
      <Button asChild>
        <Link to="/trips">Go to my trips</Link>
      </Button>
    </Panel>
  )
}

function CrashPanel() {
  return (
    <Panel
      icon={<AlertTriangle className="size-6 text-amber-600" aria-hidden="true" />}
      title="Something went wrong on this page"
      body="Your saved trips are safe. Reload the page to try again, or go back to your trips."
    >
      <Button onClick={() => window.location.reload()}>Reload page</Button>
      <Button variant="outline" asChild>
        <Link to="/trips">Go to my trips</Link>
      </Button>
    </Panel>
  )
}

function Panel({ icon, title, body, children }: {
  icon: React.ReactNode
  title: string
  body: string
  children: React.ReactNode
}) {
  return (
    <main className="flex flex-1 items-center justify-center p-8">
      <div role="alert" className="max-w-md w-full rounded-xl border border-slate-200 bg-white p-8 text-center shadow-sm">
        <div className="mx-auto mb-4 flex size-12 items-center justify-center rounded-full bg-slate-100">{icon}</div>
        <h1 className="text-lg font-semibold text-slate-900">{title}</h1>
        <p className="mt-2 text-sm text-slate-600">{body}</p>
        <div className="mt-6 flex justify-center gap-2">{children}</div>
      </div>
    </main>
  )
}
