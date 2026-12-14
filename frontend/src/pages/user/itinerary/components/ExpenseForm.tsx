import { useEffect, useState } from 'react'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import type { ExpenseCategory, ExpenseRequest, ExpenseResponse } from '@/types/expenseTypes'
import { CATEGORIES, COMMON_CURRENCIES, parseAmount } from '../utils/money'

export interface PayerOption {
  userId: string
  label: string
}

interface Props {
  open: boolean
  onOpenChange: (open: boolean) => void
  /** The charge being edited, or null to add a new one */
  editing: ExpenseResponse | null
  /** Pre-selected currency for a new charge: the one used last on this trip */
  defaultCurrency: string
  payers: PayerOption[]
  currentUserId?: string
  onSubmit: (payload: ExpenseRequest) => Promise<void>
}

const selectClass =
  'h-8 w-full rounded-lg border border-input bg-transparent px-2.5 text-sm outline-none focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-ring/50'

/** Add or edit one charge. Checks the amount here for a quick answer; the server checks again. */
export default function ExpenseForm({ open, onOpenChange, editing, defaultCurrency, payers, currentUserId, onSubmit }: Props) {
  const [description, setDescription] = useState('')
  const [amount, setAmount] = useState('')
  const [currency, setCurrency] = useState(defaultCurrency)
  const [category, setCategory] = useState<ExpenseCategory>('OTHER')
  const [spentOn, setSpentOn] = useState('')
  const [paidBy, setPaidBy] = useState(currentUserId ?? '')
  const [errors, setErrors] = useState<{ description?: string; amount?: string; form?: string }>({})
  const [isSaving, setIsSaving] = useState(false)

  // Each opening starts from the charge being edited, or from a blank form. Keyed on `open` alone: the
  // parent builds its props anew on every render and depending on them would wipe what is being typed.
  useEffect(() => {
    if (!open) return
    setDescription(editing?.description ?? '')
    setAmount(editing?.amount ?? '')
    setCurrency(editing?.currency ?? defaultCurrency)
    setCategory(editing?.category ?? 'OTHER')
    setSpentOn(editing?.spentOn ?? '')
    setPaidBy(editing?.paidBy ?? currentUserId ?? '')
    setErrors({})
    setIsSaving(false)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open])

  const submit = async (event: React.FormEvent) => {
    event.preventDefault()
    const code = currency.trim().toUpperCase()
    const parsed = parseAmount(amount, code)
    const next = {
      description: description.trim() ? undefined : 'Enter a description',
      amount: parsed.error ?? undefined,
    }
    if (next.description || next.amount) {
      setErrors(next)
      return
    }
    setIsSaving(true)
    setErrors({})
    try {
      await onSubmit({
        description: description.trim(),
        amount: parsed.amount!,
        currency: code,
        category,
        spentOn: spentOn || null,
        paidBy: paidBy || undefined,
      })
      onOpenChange(false)
    } catch (err: any) {
      setErrors({ form: err?.message ?? 'Could not save the expense.' })
      setIsSaving(false)
    }
  }

  const known = (COMMON_CURRENCIES as readonly string[]).includes(currency)

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="sm:max-w-md">
        <DialogHeader>
          <DialogTitle>{editing ? 'Edit expense' : 'Add expense'}</DialogTitle>
          <DialogDescription>Everyone on the trip sees it and the total updates.</DialogDescription>
        </DialogHeader>
        <form className="space-y-4 pt-2" onSubmit={submit} noValidate>
          <div className="space-y-1.5">
            <Label htmlFor="expense-description">Description</Label>
            <Input
              id="expense-description"
              value={description}
              maxLength={120}
              onChange={(e) => setDescription(e.target.value)}
              aria-invalid={!!errors.description}
              placeholder="Ramen at Ichiran"
            />
            {errors.description && <p role="alert" className="text-xs text-red-600">{errors.description}</p>}
          </div>

          <div className="grid grid-cols-[1fr_7rem] gap-3">
            <div className="space-y-1.5">
              <Label htmlFor="expense-amount">Amount</Label>
              <Input
                id="expense-amount"
                inputMode="decimal"
                value={amount}
                onChange={(e) => setAmount(e.target.value)}
                aria-invalid={!!errors.amount}
                placeholder="0.00"
              />
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="expense-currency">Currency</Label>
              <select
                id="expense-currency"
                className={selectClass}
                value={known ? currency : 'OTHER'}
                onChange={(e) => setCurrency(e.target.value === 'OTHER' ? '' : e.target.value)}
              >
                {COMMON_CURRENCIES.map((code) => (
                  <option key={code} value={code}>{code}</option>
                ))}
                <option value="OTHER">Other…</option>
              </select>
            </div>
          </div>
          {!known && (
            <div className="space-y-1.5">
              <Label htmlFor="expense-currency-code">Currency code</Label>
              <Input
                id="expense-currency-code"
                value={currency}
                maxLength={3}
                onChange={(e) => setCurrency(e.target.value.toUpperCase())}
                placeholder="CHF"
              />
            </div>
          )}
          {errors.amount && <p role="alert" className="-mt-2 text-xs text-red-600">{errors.amount}</p>}

          <div className="grid grid-cols-2 gap-3">
            <div className="space-y-1.5">
              <Label htmlFor="expense-category">Category</Label>
              <select
                id="expense-category"
                className={selectClass}
                value={category}
                onChange={(e) => setCategory(e.target.value as ExpenseCategory)}
              >
                {CATEGORIES.map((c) => (
                  <option key={c.value} value={c.value}>{c.label}</option>
                ))}
              </select>
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="expense-date">Date (optional)</Label>
              <Input id="expense-date" type="date" value={spentOn} onChange={(e) => setSpentOn(e.target.value)} />
            </div>
          </div>

          <div className="space-y-1.5">
            <Label htmlFor="expense-paid-by">Paid by</Label>
            <select id="expense-paid-by" className={selectClass} value={paidBy} onChange={(e) => setPaidBy(e.target.value)}>
              {payers.map((p) => (
                <option key={p.userId} value={p.userId}>{p.label}</option>
              ))}
            </select>
          </div>

          {errors.form && <p role="alert" className="text-sm text-red-600">{errors.form}</p>}
          <DialogFooter className="gap-2 sm:gap-0">
            <Button type="button" variant="outline" onClick={() => onOpenChange(false)} disabled={isSaving}>
              Cancel
            </Button>
            <Button type="submit" disabled={isSaving}>
              {isSaving ? 'Saving...' : editing ? 'Save changes' : 'Add expense'}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  )
}
