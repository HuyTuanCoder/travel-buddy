import type { EditMode } from '../hooks/useItineraryDetailLogic'
import type { TripPermissions } from '../utils/permissions'
import Gated from './Gated'

/**
 * The Editing | Suggesting switch. Editing changes the trip (with Draft Mode, privately first); Suggesting turns
 * changes into suggestions. A choice that is not available is greyed out with the reason on hover.
 *
 * @param draftHasChanges a Draft with changes must be applied, discarded or suggested before switching
 * @param openCount how many open suggestions I have, shown beside Suggesting while Editing
 */
export default function EditModeSwitch({ mode, perms, draftHasChanges, openCount, onChange }: {
  mode: EditMode
  perms: TripPermissions
  draftHasChanges: boolean
  openCount: number
  onChange: (mode: EditMode) => void
}) {
  const editingReason = perms.editReason
  const suggestingReason = perms.suggestReason ?? (draftHasChanges ? 'Apply, discard or suggest your draft first' : null)

  const segment = (target: EditMode, label: string, reason: string | null, activeStyle: string) => {
    const active = mode === target
    return (
      <Gated reason={reason}>
        <button
          type="button"
          aria-pressed={active}
          disabled={!!reason}
          onClick={() => onChange(target)}
          className={`px-3 py-1 text-xs font-semibold rounded-full transition-colors disabled:opacity-50 disabled:cursor-not-allowed ${
            active ? activeStyle : 'text-slate-500 hover:text-slate-800'
          }`}
        >
          {label}
        </button>
      </Gated>
    )
  }

  return (
    <div role="group" aria-label="Editing or suggesting" className="flex items-center rounded-full border border-slate-200 bg-slate-50 p-0.5">
      {segment('EDITING', 'Editing', editingReason, 'bg-white text-slate-900 shadow-sm')}
      {segment(
        'SUGGESTING',
        mode === 'EDITING' && openCount > 0 ? `Suggesting (${openCount})` : 'Suggesting',
        suggestingReason,
        'bg-violet-600 text-white shadow-sm',
      )}
    </div>
  )
}
