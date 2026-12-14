// Mirrors the DTOs of expense-service (ExpenseRequest, ExpenseResponse, TripExpensesResponse).
// Amounts travel as strings with the currency's own decimals ("24.50", "2400" for JPY) so they are never
// rounded as floats; they become numbers only to be shown.

export type ExpenseCategory = 'FOOD' | 'TRANSPORT' | 'STAY' | 'ACTIVITY' | 'SHOPPING' | 'OTHER'

export interface ExpenseResponse {
  id: string
  tripId: string
  description: string
  amount: string
  currency: string
  category: ExpenseCategory
  /** A plain calendar date (YYYY-MM-DD), or null */
  spentOn: string | null
  paidBy: string
  createdBy: string
  createdAt: string
  updatedAt: string
}

export interface CurrencyTotal {
  currency: string
  amount: string
}

export interface TripExpensesResponse {
  items: ExpenseResponse[]
  totals: CurrencyTotal[]
  count: number
}

export interface ExpenseRequest {
  description: string
  amount: string
  currency: string
  category?: ExpenseCategory
  spentOn?: string | null
  /** Defaults to the signed-in person; must be a member of the trip */
  paidBy?: string
}
