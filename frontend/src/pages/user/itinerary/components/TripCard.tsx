import { useNavigate } from 'react-router-dom'
import { Card, CardContent, CardHeader } from '@/components/ui/card'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import type { ItinerarySummaryResponse } from '@/types/itineraryTypes'
import { countdownLabel, formatRange } from '../utils/tripDates'

// ==================== Props ====================

interface TripCardProps {
  trip: ItinerarySummaryResponse
  onDelete: (id: string) => void
  onArchive: (id: string, archived: boolean) => void
}

// ==================== Status badge color mapping ====================

const statusStyles: Record<string, string> = {
  DRAFT: 'bg-slate-100 text-slate-600 border-slate-200',
  UPCOMING: 'bg-emerald-50 text-emerald-700 border-emerald-200',
  ONGOING: 'bg-blue-50 text-blue-700 border-blue-200',
  COMPLETED: 'bg-amber-50 text-amber-700 border-amber-200',
  CANCELLED: 'bg-red-50 text-red-600 border-red-200',
}

const roleStyles: Record<string, string> = {
  OWNER: 'bg-blue-50 text-blue-700 border-blue-200',
  EDITOR: 'bg-violet-50 text-violet-700 border-violet-200',
  VIEWER: 'bg-slate-50 text-slate-500 border-slate-200',
}

// ==================== Component ====================

export default function TripCard({ trip, onDelete, onArchive }: TripCardProps) {
  const navigate = useNavigate()

  // The trip's own dates when it has them; otherwise when it was created
  const subtitle =
    trip.startDate && trip.endDate
      ? formatRange(trip.startDate, trip.endDate)
      : new Date(trip.createdAt).toLocaleDateString('en-US', { month: 'short', day: 'numeric', year: 'numeric' })
  const countdown = countdownLabel(trip)

  return (
    <Card
      className="group cursor-pointer transition-all duration-200 hover:shadow-md hover:border-slate-300"
      onClick={() => navigate(`/trips/${trip.id}`)}
    >
      <CardHeader className="flex flex-row items-start justify-between gap-4 pb-3">
        <div className="space-y-1.5 min-w-0">
          {/* Trip title — truncated if too long */}
          <h3 className="text-lg font-semibold text-slate-900 truncate">
            {trip.title}
          </h3>
          <p className="text-xs text-slate-500 truncate">
            {trip.destinationName && <span className="font-medium text-slate-600">{trip.destinationName} · </span>}
            {subtitle}
          </p>
        </div>

        {/* Actions dropdown — stops click propagation so card doesn't navigate */}
        <DropdownMenu>
          <DropdownMenuTrigger asChild onClick={(e) => e.stopPropagation()}>
            <Button
              variant="ghost"
              size="icon"
              className="h-8 w-8 opacity-0 group-hover:opacity-100 transition-opacity"
            >
              <span className="text-lg">⋯</span>
            </Button>
          </DropdownMenuTrigger>
          <DropdownMenuContent align="end" onClick={(e) => e.stopPropagation()}>
            <DropdownMenuItem onClick={() => navigate(`/trips/${trip.id}`)}>
              Open
            </DropdownMenuItem>
            <DropdownMenuItem onClick={() => onArchive(trip.id, !trip.archived)}>
              {trip.archived ? 'Restore' : 'Archive'}
            </DropdownMenuItem>
            {trip.role === 'OWNER' && (
              <DropdownMenuItem
                className="text-red-600 focus:text-red-600"
                onClick={() => onDelete(trip.id)}
              >
                Delete
              </DropdownMenuItem>
            )}
          </DropdownMenuContent>
        </DropdownMenu>
      </CardHeader>

      <CardContent className="pt-0">
        <div className="flex items-center gap-2">
          {/* Status badge */}
          <Badge
            variant="outline"
            className={statusStyles[trip.status] ?? ''}
          >
            {trip.status.toLowerCase()}
          </Badge>

          {/* Role badge */}
          <Badge
            variant="outline"
            className={roleStyles[trip.role] ?? ''}
          >
            {trip.role.toLowerCase()}
          </Badge>

          {/* How soon, or how far in */}
          {countdown && (
            <Badge variant="outline" className="border-blue-200 bg-white text-blue-700">
              {countdown}
            </Badge>
          )}

          {/* Timezone chip */}
          <span className="ml-auto text-xs text-slate-400 hidden sm:inline">
            {trip.timezone}
          </span>
        </div>
      </CardContent>
    </Card>
  )
}


