import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Skeleton } from '@/components/ui/skeleton'
import { useItineraryListLogic } from './hooks/useItineraryListLogic'
import TripCard from './components/TripCard'
import CreateTripDialog from './components/CreateTripDialog'
import InvitationInbox from './components/InvitationInbox'

// ==================== Page ====================

export default function ItineraryListPage() {
  const {
    trips,
    visibleTrips,
    tabCounts,
    chips,
    tab,
    changeTab,
    query,
    setQuery,
    destination,
    setDestination,
    clearFilters,
    handleArchive,
    isLoading,
    error,
    isCreateOpen,
    setIsCreateOpen,
    createForm,
    updateCreateFields,
    handleCreate,
    isCreating,
    handleDelete,
    invitations,
    respondingId,
    handleRespondToInvitation,
  } = useItineraryListLogic()

  return (
    <main className="min-h-screen bg-slate-50 text-slate-900">
      <div className="mx-auto max-w-4xl px-6 py-12">
        {/* --- Page header --- */}
        <div className="flex items-center justify-between mb-10">
          <div>
            <p className="text-xs uppercase tracking-[0.2em] text-blue-600 mb-1">
              Travel Buddy
            </p>
            <h1 className="text-2xl font-semibold text-slate-900">
              Your trips
            </h1>
            <p className="text-sm text-slate-500 mt-1">
              Plan, organize, and explore together.
            </p>
          </div>
          <Button onClick={() => setIsCreateOpen(true)}>
            + New trip
          </Button>
        </div>

        {/* --- Error banner --- */}
        {error && (
          <div className="mb-6 rounded-2xl border border-amber-200 bg-amber-50 px-4 py-3 text-sm text-amber-800">
            {error}
          </div>
        )}

        {/* --- Trips other people invited this person to --- */}
        <InvitationInbox
          invitations={invitations}
          respondingId={respondingId}
          onRespond={handleRespondToInvitation}
        />

        {/* --- Loading skeletons --- */}
        {isLoading && (
          <div className="grid gap-4 sm:grid-cols-2">
            {[1, 2, 3, 4].map((i) => (
              <Skeleton key={i} className="h-36 rounded-2xl" />
            ))}
          </div>
        )}

        {/* --- Empty state --- */}
        {!isLoading && trips.length === 0 && (
          <div className="flex flex-col items-center justify-center py-24 text-center">
            <div className="text-5xl mb-4">🗺️</div>
            <h2 className="text-lg font-semibold text-slate-700">
              No trips yet
            </h2>
            <p className="text-sm text-slate-500 mt-1 max-w-xs">
              Create your first trip to start planning your next adventure
              with friends.
            </p>
            <Button className="mt-6" onClick={() => setIsCreateOpen(true)}>
              Create your first trip
            </Button>
          </div>
        )}

        {/* --- Tabs, search and destination chips --- */}
        {!isLoading && trips.length > 0 && (
          <div className="mb-6 space-y-3">
            <div className="flex flex-wrap items-center gap-3">
              <div className="inline-flex rounded-lg border border-slate-200 bg-white p-0.5" role="tablist">
                {(['active', 'archived'] as const).map((value) => (
                  <button
                    key={value}
                    role="tab"
                    aria-selected={tab === value}
                    onClick={() => changeTab(value)}
                    className={`rounded-md px-3 py-1.5 text-sm font-medium transition-colors ${
                      tab === value ? 'bg-blue-50 text-blue-700' : 'text-slate-500 hover:text-slate-700'
                    }`}
                  >
                    {value === 'active' ? 'Active' : 'Archived'} {tabCounts[value]}
                  </button>
                ))}
              </div>
              <Input
                value={query}
                onChange={(e) => setQuery(e.target.value)}
                placeholder="Search name or destination"
                aria-label="Search trips"
                className="max-w-xs bg-white"
              />
            </div>
            {chips.length > 0 && (
              <div className="flex flex-wrap items-center gap-2">
                <span className="text-xs text-slate-500">Destination</span>
                {chips.map((name) => (
                  <button
                    key={name}
                    aria-pressed={destination === name}
                    onClick={() => setDestination(destination === name ? '' : name)}
                    className={`rounded-full border px-3 py-1 text-xs transition-colors ${
                      destination === name
                        ? 'border-blue-300 bg-blue-50 text-blue-700'
                        : 'border-slate-200 bg-white text-slate-600 hover:border-slate-300'
                    }`}
                  >
                    {name}
                  </button>
                ))}
              </div>
            )}
          </div>
        )}

        {/* --- Nothing matches the tab, search or chip --- */}
        {!isLoading && trips.length > 0 && visibleTrips.length === 0 && (
          <div className="py-16 text-center text-sm text-slate-500">
            {query.trim() || destination ? (
              <>
                No trips match{query.trim() ? ` "${query.trim()}"` : ''}.{' '}
                <button className="text-blue-600 hover:underline" onClick={clearFilters}>
                  Clear filters
                </button>
              </>
            ) : tab === 'archived' ? (
              'Nothing archived.'
            ) : (
              'All your trips are archived.'
            )}
          </div>
        )}

        {/* --- Trip grid --- */}
        {!isLoading && visibleTrips.length > 0 && (
          <div className="grid gap-4 sm:grid-cols-2">
            {visibleTrips.map((trip) => (
              <TripCard
                key={trip.id}
                trip={trip}
                onDelete={handleDelete}
                onArchive={handleArchive}
              />
            ))}
          </div>
        )}
      </div>

      {/* --- Create dialog --- */}
      <CreateTripDialog
        open={isCreateOpen}
        onOpenChange={setIsCreateOpen}
        form={createForm}
        onFieldsChange={updateCreateFields}
        onSubmit={handleCreate}
        isSubmitting={isCreating}
      />
    </main>
  )
}


