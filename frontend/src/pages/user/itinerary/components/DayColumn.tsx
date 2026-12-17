import { Fragment, useState } from 'react'
import { Droppable, type DraggableProvidedDragHandleProps } from '@hello-pangea/dnd'
import { RefreshCcw, GripVertical } from 'lucide-react'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Separator } from '@/components/ui/separator'
import StopCard from './StopCard'
import AddStopForm from './AddStopForm'
import DestructiveConfirmModal from './DestructiveConfirmModal'
import Gated from './Gated'
import { SuggestionCount, SuggestionRow, SuggestionTray, type ReviewContext } from './SuggestionTray'
import type { BoardMarks } from '../utils/suggestionBoard'
import type {
  ItineraryDayResponse,
  AddStopRequest,
  UpdateStopRequest,
} from '@/types/itineraryTypes'

// ==================== Props ====================

interface DayColumnProps {
  day: ItineraryDayResponse
  onRemoveDay: (dayId: string) => void
  onAddStop: (dayId: string, payload: AddStopRequest, placeName?: string) => void
  onUpdateStop: (stopId: string, payload: UpdateStopRequest) => void
  onRemoveStop: (stopId: string) => void
  isAddStopOpen: boolean
  onToggleAddStop: () => void
  modifiedStops?: Record<string, { isAiModified?: boolean; isUserModified?: boolean }>
  isDraftMode?: boolean
  onRestoreDay?: (dayId: string) => void
  onRestoreStop?: (stopId: string) => void
  onHardRemoveStop?: (stopId: string) => void
  dragHandleProps?: DraggableProvidedDragHandleProps | null
  /** Set when the person cannot change the trip: the controls grey out and show this on hover */
  readOnlyReason?: string | null
  /** What I am suggesting on this board, so the cards and the header can show it in purple */
  marks?: BoardMarks
  /** Other people's sent suggestions, and what is needed to decide on them */
  review?: ReviewContext
}

// ==================== Component ====================

export default function DayColumn({
  day,
  onRemoveDay,
  onAddStop,
  onUpdateStop,
  onRemoveStop,
  isAddStopOpen,
  onToggleAddStop,
  modifiedStops = {},
  isDraftMode,
  onRestoreDay,
  onRestoreStop,
  onHardRemoveStop,
  dragHandleProps,
  readOnlyReason,
  marks,
  review,
}: DayColumnProps) {
  const [isRemoveDayModalOpen, setIsRemoveDayModalOpen] = useState(false)
  // Format scheduled date if it exists
  const formattedDate = day.scheduledDate
    ? new Date(day.scheduledDate + 'T00:00:00').toLocaleDateString('en-US', {
        weekday: 'short',
        month: 'short',
        day: 'numeric',
      })
    : null



  return (
    <div className={`relative flex flex-col max-h-[70vh] rounded-2xl border bg-white p-5 transition-all ${day.isDraftDeleted ? 'opacity-50 border-slate-200 bg-slate-50' : 'border-slate-200'}`}>
      
      {/* If Day is Deleted, show Restore overlay */}
      {day.isDraftDeleted && onRestoreDay && (
        <div className="absolute inset-0 z-20 flex items-center justify-center bg-slate-50/50 rounded-2xl pointer-events-auto backdrop-blur-[1px]">
          <Button 
            variant="default" 
            size="lg" 
            className="bg-emerald-600 hover:bg-emerald-700 shadow-lg"
            onClick={() => onRestoreDay(day.id)}
          >
            <RefreshCcw size={16} className="mr-2" />
            Restore Day {day.dayNumber}
          </Button>
        </div>
      )}

      {/* --- Day header --- */}
      <div className={`flex items-center justify-between mb-4 ${day.isDraftDeleted ? 'pointer-events-none' : ''}`}>
        <div className="flex items-center gap-3">
          <div
            {...dragHandleProps}
            title={readOnlyReason ?? undefined}
            className={readOnlyReason ? 'cursor-not-allowed text-slate-200' : 'cursor-grab active:cursor-grabbing text-slate-300 hover:text-slate-500'}
          >
            <GripVertical size={18} />
          </div>
          <Badge variant="outline" className="bg-slate-50 text-slate-700 border-slate-200 font-semibold">
            Day {day.dayNumber}
          </Badge>
          {formattedDate && (
            <span className="text-sm text-slate-500">{formattedDate}</span>
          )}
          {(marks?.newDays.has(day.id) || marks?.changedDays.has(day.id)) && !day.isDraftDeleted && (
            <Badge variant="secondary" className="text-[9px] h-4 bg-violet-100 text-violet-700">
              {marks.newDays.has(day.id) ? 'Suggested day' : 'Suggestion'}
            </Badge>
          )}
        </div>

        {/* Day actions */}
        <div className="flex items-center gap-1">
          {review && review.waiting.onDay(day.id).length > 0 && (
            <SuggestionCount
              count={review.waiting.onDay(day.id).length}
              open={review.openTray === `day:${day.id}`}
              onClick={() => review.onToggleTray(`day:${day.id}`)}
            />
          )}
          <Gated reason={readOnlyReason}>
            <Button
              variant="ghost"
              size="sm"
              className="text-xs text-slate-500 hover:text-slate-700"
              onClick={onToggleAddStop}
              disabled={!!readOnlyReason}
            >
              + Stop
            </Button>
          </Gated>
          <Gated reason={readOnlyReason}>
            <Button
              variant="ghost"
              size="sm"
              className="text-xs text-red-400 hover:text-red-600"
              onClick={() => isDraftMode ? onRemoveDay(day.id) : setIsRemoveDayModalOpen(true)}
              disabled={!!readOnlyReason}
            >
              Remove
            </Button>
          </Gated>
        </div>
      </div>

      <Separator className="mb-4" />

      {review?.openTray === `day:${day.id}` && (
        <div className="mb-3">
          <SuggestionTray suggestions={review.waiting.onDay(day.id)} review={review} />
        </div>
      )}

      {/* --- Stops list --- */}
      <div className="flex-1 overflow-y-auto custom-scrollbar pr-2 -mr-2">
        {/* The drop area exists even with no stops, so one can be dragged onto an empty day */}
        <Droppable droppableId={day.id}>
          {(provided) => (
            <div
              className="space-y-3 pb-4 min-h-12"
              ref={provided.innerRef}
              {...provided.droppableProps}
            >
              {day.stops.length === 0 && !isAddStopOpen && (
                <p className="text-sm text-slate-400 italic py-4 text-center">
                  No stops yet. Click "+ Stop" to add one.
                </p>
              )}
              {day.stops.map((stop, index) => (
                <Fragment key={stop.id}>
                <StopCard
                  stop={stop}
                  index={index}
                  onUpdate={onUpdateStop}
                  onRemove={onRemoveStop}
                  onRestore={onRestoreStop}
                  onHardRemove={onHardRemoveStop}
                  isDraft={!!modifiedStops[stop.id]}
                  isDraftMode={isDraftMode}
                  isAiModified={modifiedStops[stop.id]?.isAiModified}
                  readOnlyReason={readOnlyReason}
                  suggestionMark={
                    marks?.newStops.has(stop.id) ? 'new'
                      : marks?.removedStops.has(stop.id) ? 'removed'
                      : marks?.changedStops.has(stop.id) ? 'changed'
                      : undefined
                  }
                  waitingCount={review?.waiting.onStop(stop.id).length}
                  isTrayOpen={review?.openTray === `stop:${stop.id}`}
                  onToggleTray={review && (() => review.onToggleTray(`stop:${stop.id}`))}
                />
                {review?.openTray === `stop:${stop.id}` && (
                  <SuggestionTray suggestions={review.waiting.onStop(stop.id)} review={review} />
                )}
                </Fragment>
              ))}
              {provided.placeholder}
            </div>
          )}
        </Droppable>

        {/* --- Stops others suggested adding, until someone decides --- */}
        {review && (
          <div className="space-y-1.5 pb-2">
            {review.waiting
              .newStopsOn(day.id)
              // While Suggesting my own are already on the board as cards
              .filter((suggestion) => !(suggestion.mine && review.ownOnBoard))
              .map((suggestion) => (
                <SuggestionRow key={suggestion.id} suggestion={suggestion} review={review} />
              ))}
          </div>
        )}

        {/* --- Inline add stop form --- */}
        {isAddStopOpen && (
          <div className="mt-4">
            <AddStopForm
              dayId={day.id}
              onAddStop={onAddStop}
              onCancel={onToggleAddStop}
            />
          </div>
        )}
      </div>
      
      <DestructiveConfirmModal 
        isOpen={isRemoveDayModalOpen} 
        onClose={() => setIsRemoveDayModalOpen(false)} 
        onConfirm={() => onRemoveDay(day.id)} 
        title={`Remove Day ${day.dayNumber}`}
        description="Are you sure you want to remove this day? This will permanently delete all stops on this day. This action cannot be undone."
      />
    </div>
  )
}


