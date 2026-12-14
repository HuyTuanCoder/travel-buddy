import { useCallback, useEffect, useState } from 'react'
import { addExpense, deleteExpense, getTripExpenses, updateExpense } from '@/services/expenseService'
import type { ExpenseRequest, TripExpensesResponse } from '@/types/expenseTypes'

type Status = 'loading' | 'ready' | 'unavailable'

const EMPTY: TripExpensesResponse = { items: [], totals: [], count: 0 }

/**
 * A trip's charges and totals. The server computes the totals, so every change simply loads the list again:
 * two people adding at once can never leave a wrong sum on screen. A failed load shows as "unavailable" and
 * leaves the rest of the trip page alone.
 */
export function useExpenses(tripId: string) {
  const [data, setData] = useState<TripExpensesResponse>(EMPTY)
  const [status, setStatus] = useState<Status>('loading')

  const reload = useCallback(async () => {
    try {
      const loaded = await getTripExpenses(tripId)
      // Anything that is not the expected shape counts as a failed load
      if (!loaded || !Array.isArray(loaded.items) || !Array.isArray(loaded.totals)) throw new Error('bad shape')
      setData(loaded)
      setStatus('ready')
    } catch {
      setStatus('unavailable')
    }
  }, [tripId])

  useEffect(() => {
    reload()
  }, [reload])

  // These rethrow so the form can show the server's reason (for example "JPY has no decimals")
  const add = async (payload: ExpenseRequest) => {
    await addExpense(tripId, payload)
    await reload()
  }
  const update = async (expenseId: string, payload: ExpenseRequest) => {
    await updateExpense(tripId, expenseId, payload)
    await reload()
  }
  const remove = async (expenseId: string) => {
    await deleteExpense(tripId, expenseId)
    await reload()
  }

  return { data, status, reload, add, update, remove }
}
