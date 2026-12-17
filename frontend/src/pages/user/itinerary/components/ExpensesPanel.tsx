import { useState } from 'react'
import { messageOf } from '@/services/errors'
import { Bed, Pencil, Receipt, ShoppingBag, Ticket, Trash2, TrainFront, Utensils, type LucideIcon } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Skeleton } from '@/components/ui/skeleton'
import type { ExpenseCategory, ExpenseRequest, ExpenseResponse, TripExpensesResponse } from '@/types/expenseTypes'
import type { ItineraryMemberResponse, MemberRole } from '@/types/itineraryTypes'
import DestructiveConfirmModal from './DestructiveConfirmModal'
import ExpenseForm, { type PayerOption } from './ExpenseForm'
import { CATEGORIES, formatMoney } from '../utils/money'

interface Props {
  data: TripExpensesResponse
  status: 'loading' | 'ready' | 'unavailable'
  members: ItineraryMemberResponse[]
  currentUserId?: string
  role: MemberRole
  onRetry: () => void
  onAdd: (payload: ExpenseRequest) => Promise<void>
  onUpdate: (expenseId: string, payload: ExpenseRequest) => Promise<void>
  onRemove: (expenseId: string) => Promise<void>
}

const ICONS: Record<ExpenseCategory, LucideIcon> = {
  FOOD: Utensils,
  TRANSPORT: TrainFront,
  STAY: Bed,
  ACTIVITY: Ticket,
  SHOPPING: ShoppingBag,
  OTHER: Receipt,
}

const categoryLabel = (c: ExpenseCategory) => CATEGORIES.find((x) => x.value === c)?.label ?? c

const dayLabel = (date: string) =>
  new Date(`${date}T00:00:00`).toLocaleDateString('en-US', { month: 'short', day: 'numeric' })

/**
 * The trip's money: the total in each currency, then every charge, newest first. Viewers only read.
 * Owners and editors add; a charge can be changed by the person who added it or by the owner.
 */
export default function ExpensesPanel({ data, status, members, currentUserId, role, onRetry, onAdd, onUpdate, onRemove }: Props) {
  const [isFormOpen, setIsFormOpen] = useState(false)
  const [editing, setEditing] = useState<ExpenseResponse | null>(null)
  const [deleting, setDeleting] = useState<ExpenseResponse | null>(null)
  // Why the last delete failed; the confirm dialog closes itself, so the reason shows in the panel
  const [deleteError, setDeleteError] = useState<string | null>(null)

  const canAdd = role === 'OWNER' || role === 'EDITOR'
  const canChange = (e: ExpenseResponse) => role === 'OWNER' || (role === 'EDITOR' && e.createdBy === currentUserId)

  const nameOf = (userId: string) => {
    if (userId === currentUserId) return 'You'
    const member = members.find((m) => m.userId === userId)
    return member ? member.displayName || member.email || member.userId : 'Former member'
  }

  const payers: PayerOption[] = members.map((m) => ({
    userId: m.userId,
    label: m.userId === currentUserId ? 'You' : m.displayName || m.email || m.userId,
  }))

  const openAdd = () => {
    setEditing(null)
    setIsFormOpen(true)
  }
  const openEdit = (expense: ExpenseResponse) => {
    setEditing(expense)
    setIsFormOpen(true)
  }

  const confirmDelete = async () => {
    if (!deleting) return
    setDeleteError(null)
    try {
      await onRemove(deleting.id)
    } catch (err) {
      setDeleteError(messageOf(err, 'Could not delete the expense.'))
    }
  }

  if (status === 'loading') {
    return (
      <div className="space-y-3">
        {[1, 2, 3].map((i) => <Skeleton key={i} className="h-14 rounded-lg" />)}
      </div>
    )
  }

  if (status === 'unavailable') {
    return (
      <div className="rounded-lg border border-amber-200 bg-amber-50 p-3 text-sm text-amber-800">
        Expenses are unavailable right now.{' '}
        <button className="font-medium underline" onClick={onRetry}>Retry</button>
      </div>
    )
  }

  return (
    <div className="space-y-4">
      {/* --- Totals: one figure per currency, never converted --- */}
      <div className="rounded-xl border border-slate-200 bg-white p-4">
        <p className="text-[11px] font-semibold uppercase tracking-wide text-slate-500">Total</p>
        {data.totals.length === 0 ? (
          <p className="mt-1 text-sm text-slate-500">No expenses yet</p>
        ) : (
          <div className="mt-1 flex flex-wrap items-baseline gap-x-5 gap-y-1">
            {data.totals.map((t) => (
              <span key={t.currency} className="text-2xl font-semibold text-slate-900" data-testid={`total-${t.currency}`}>
                {formatMoney(t.amount, t.currency)}
              </span>
            ))}
          </div>
        )}
        <p className="mt-1 text-xs text-slate-500">{data.count} {data.count === 1 ? 'charge' : 'charges'}</p>
        {canAdd && (
          <Button size="sm" className="mt-3" onClick={openAdd}>+ Add expense</Button>
        )}
      </div>

      {deleteError && <p role="alert" className="text-sm text-red-600">{deleteError}</p>}

      {/* --- Every charge, newest first --- */}
      <ul className="space-y-2">
        {data.items.map((e) => {
          const Icon = ICONS[e.category] ?? Receipt
          return (
            <li key={e.id} className="rounded-lg border border-slate-200 bg-white p-3">
              <div className="flex items-start gap-3">
                <Icon size={16} className="mt-0.5 shrink-0 text-slate-400" aria-hidden="true" />
                <div className="min-w-0 flex-1">
                  <div className="flex items-baseline justify-between gap-2">
                    <p className="truncate text-sm font-medium text-slate-900">{e.description}</p>
                    <p className="shrink-0 text-sm font-semibold text-slate-900">{formatMoney(e.amount, e.currency)}</p>
                  </div>
                  <p className="text-xs text-slate-500">
                    {categoryLabel(e.category)}
                    {e.spentOn ? ` · ${dayLabel(e.spentOn)}` : ''} · paid by {nameOf(e.paidBy)}
                  </p>
                </div>
              </div>
              {canChange(e) && (
                <div className="mt-2 flex justify-end gap-1">
                  <Button variant="ghost" size="sm" className="h-7 px-2 text-xs" aria-label={`Edit ${e.description}`} onClick={() => openEdit(e)}>
                    <Pencil size={12} className="mr-1" aria-hidden="true" />Edit
                  </Button>
                  <Button
                    variant="ghost"
                    size="sm"
                    className="h-7 px-2 text-xs text-red-600 hover:text-red-700"
                    aria-label={`Delete ${e.description}`}
                    onClick={() => setDeleting(e)}
                  >
                    <Trash2 size={12} className="mr-1" aria-hidden="true" />Delete
                  </Button>
                </div>
              )}
            </li>
          )
        })}
      </ul>

      <ExpenseForm
        open={isFormOpen}
        onOpenChange={setIsFormOpen}
        editing={editing}
        defaultCurrency={data.items[0]?.currency ?? 'USD'}
        payers={payers}
        currentUserId={currentUserId}
        onSubmit={(payload) => (editing ? onUpdate(editing.id, payload) : onAdd(payload))}
      />

      <DestructiveConfirmModal
        isOpen={!!deleting}
        onClose={() => setDeleting(null)}
        onConfirm={confirmDelete}
        title="Delete this expense?"
        description={
          deleting
            ? `${deleting.description} (${formatMoney(deleting.amount, deleting.currency)}) will be removed for everyone.`
            : ''
        }
      />
    </div>
  )
}
