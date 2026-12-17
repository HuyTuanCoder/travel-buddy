import { useCallback, useEffect, useState } from 'react'
import { addExpense, deleteExpense, getTripExpenses, updateExpense } from '@/services/expenseService'
import type { ExpenseRequest, TripExpensesResponse } from '@/types/expenseTypes'

type Status = 'loading' | 'ready' | 'unavailable'

const EMPTY: TripExpensesResponse = { items: [], totals: [], count: 0 }

/** The trip's charges, or null when they could not be loaded. Anything not the expected shape counts as failed. */
const loadExpenses = async (tripId: string): Promise<TripExpensesResponse | null> => {
  try {
    const loaded = await getTripExpenses(tripId)
    if (!loaded || !Array.isArray(loaded.items) || !Array.isArray(loaded.totals)) return null
    return loaded
  } catch {
    return null
  }
}

/**
 * A trip's charges and totals. The server computes the totals, so every change simply loads the list again:
 * two people adding at once can never leave a wrong sum on screen. A failed load shows as "unavailable" and
 * leaves the rest of the trip page alone.
 */
export function useExpenses(tripId: string) {
  const [data, setData] = useState<TripExpensesResponse>(EMPTY)
  const [status, setStatus] = useState<Status>('loading')

  const show = useCallback((loaded: TripExpensesResponse | null) => {
    if (loaded) {
      setData(loaded)
      setStatus('ready')
    } else {
      setStatus('unavailable')
    }
  }, [])

  const reload = useCallback(async () => {
    show(await loadExpenses(tripId))
  }, [tripId, show])

  // First load for this trip. An answer that arrives after the page moved to another trip is dropped.
  useEffect(() => {
    let current = true
    loadExpenses(tripId).then((loaded) => {
      if (current) show(loaded)
    })
    return () => {
      current = false
    }
  }, [tripId, show])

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
