import { Save } from 'lucide-react'
import type { TripPermissions } from '../utils/permissions'
import Gated from './Gated'

const plural = (count: number, word: string) => `${count} ${word}${count === 1 ? '' : 's'}`

const quietButton = 'text-xs font-semibold text-slate-500 hover:text-slate-700 bg-slate-100 hover:bg-slate-200 px-3 py-1.5 rounded-full transition-colors whitespace-nowrap disabled:opacity-50 disabled:pointer-events-none'

/**
 * The thin row under the Timeline's Day tabs that says where the person's changes are, and what can be done
 * with them. A Draft has Discard, Suggest instead and Apply to trip; suggestions have Discard all and Send.
 */
export type ChangeBarProps =
  | {
      kind: 'draft'
      /** How many changes the Draft holds */
      count: number
      perms: TripPermissions
      isApplying: boolean
      onDiscard: () => void
      onSuggestInstead: () => void
      onApply: () => void
    }
  | {
      kind: 'suggesting'
      /** Suggestions the others cannot see yet */
      unsent: number
      status: 'saved' | 'saving' | 'error'
      onDiscardAll: () => void
      onSend: () => void
    }

export default function ChangeBar(props: ChangeBarProps) {
  if (props.kind === 'draft') {
    const { count, perms, isApplying, onDiscard, onSuggestInstead, onApply } = props
    return (
      <div className="flex items-center justify-between gap-3 px-3 py-2 border-b border-blue-100 bg-blue-50/60 shrink-0">
        <div className="min-w-0">
          <p className="flex items-center gap-2 text-xs font-semibold text-blue-700">
            <span className="h-2 w-2 rounded-full bg-blue-500" />
            {plural(Math.max(count, 1), 'change')} only you can see
          </p>
          <p className="text-[11px] text-blue-600/80">Only you see these until you apply them or suggest them.</p>
        </div>
        <div className="flex items-center gap-2 shrink-0">
          <button onClick={onDiscard} className={quietButton}>Discard</button>
          <Gated reason={perms.suggestReason}>
            <button onClick={onSuggestInstead} disabled={!perms.canSuggest} className={quietButton}>
              Suggest instead
            </button>
          </Gated>
          <Gated reason={perms.editReason}>
            <button
              onClick={onApply}
              disabled={isApplying || !perms.canEdit}
              className="flex items-center text-xs font-semibold text-white bg-blue-600 hover:bg-blue-700 px-3 py-1.5 rounded-full transition-colors whitespace-nowrap shadow-sm disabled:opacity-50 disabled:pointer-events-none"
            >
              <Save size={12} className="mr-1.5" />
              {isApplying ? 'Applying...' : 'Apply to trip'}
            </button>
          </Gated>
        </div>
      </div>
    )
  }

  const { unsent, status, onDiscardAll, onSend } = props
  const saveText = status === 'saving' ? 'saving…' : status === 'error' ? 'not saved' : 'saved'
  return (
    <div className="flex items-center justify-between gap-3 px-3 py-2 border-b border-violet-100 bg-violet-50/60 shrink-0">
      <p className="flex items-center gap-2 text-xs font-semibold text-violet-700">
        <span className="h-2 w-2 rounded-full bg-violet-500" />
        {plural(unsent, 'unsent suggestion')} · {saveText}
      </p>
      <div className="flex items-center gap-2 shrink-0">
        <button onClick={onDiscardAll} disabled={unsent === 0} className={quietButton}>Discard all</button>
        <button
          onClick={onSend}
          disabled={unsent === 0}
          className="text-xs font-semibold text-white bg-violet-600 hover:bg-violet-700 px-3 py-1.5 rounded-full transition-colors whitespace-nowrap shadow-sm disabled:opacity-50 disabled:pointer-events-none"
        >
          {unsent > 0 ? `Send ${unsent}` : 'Send'}
        </button>
      </div>
    </div>
  )
}
