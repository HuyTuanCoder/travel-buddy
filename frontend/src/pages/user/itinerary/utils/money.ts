import type { CurrencyTotal, ExpenseCategory } from '@/types/expenseTypes'

/** The currencies offered in the form; any other ISO code can be typed in. */
export const COMMON_CURRENCIES = ['USD', 'EUR', 'GBP', 'JPY', 'VND', 'AUD', 'CAD', 'THB'] as const

export const CATEGORIES: { value: ExpenseCategory; label: string }[] = [
  { value: 'FOOD', label: 'Food' },
  { value: 'TRANSPORT', label: 'Transport' },
  { value: 'STAY', label: 'Stay' },
  { value: 'ACTIVITY', label: 'Activity' },
  { value: 'SHOPPING', label: 'Shopping' },
  { value: 'OTHER', label: 'Other' },
]

/** The same limit the server enforces (a bigger number is refused there too). */
export const MAX_AMOUNT = 9_999_999.99

/** How many decimals a currency has: 2 for USD, 0 for JPY. Unknown codes count as 2. */
export function currencyDecimals(currency: string): number {
  try {
    return new Intl.NumberFormat('en-US', { style: 'currency', currency }).resolvedOptions().maximumFractionDigits ?? 2
  } catch {
    return 2
  }
}

/** "24.50" and "USD" become "$24.50"; "2400" and "JPY" become "¥2,400". */
export function formatMoney(amount: string, currency: string): string {
  try {
    return new Intl.NumberFormat('en-US', { style: 'currency', currency }).format(Number(amount))
  } catch {
    return `${amount} ${currency}`
  }
}

/** The trip header chip: the first two currencies, then how many more. */
export function totalsSummary(totals: CurrencyTotal[]): string {
  const shown = totals.slice(0, 2).map((t) => formatMoney(t.amount, t.currency))
  const more = totals.length - shown.length
  return more > 0 ? `${shown.join(' + ')} + ${more} more` : shown.join(' + ')
}

export type AmountResult = { amount: string; error: null } | { amount: null; error: string }

/**
 * Reads what a person typed ("12.5", " 2,400 ") into the string the server expects, or says what is wrong.
 * The server checks again; this only saves a round trip.
 */
export function parseAmount(input: string, currency: string): AmountResult {
  const text = input.trim().replace(/,/g, '')
  if (!text) return { amount: null, error: 'Enter an amount' }
  if (!/^\d+(\.\d+)?$/.test(text)) return { amount: null, error: 'Use digits and one decimal point' }
  const decimals = currencyDecimals(currency)
  const fraction = text.split('.')[1] ?? ''
  if (fraction.length > decimals) {
    return { amount: null, error: decimals === 0 ? `${currency} has no decimals` : `${currency} allows at most ${decimals} decimals` }
  }
  const value = Number(text)
  if (value <= 0) return { amount: null, error: 'Amount must be more than 0' }
  if (value > MAX_AMOUNT) return { amount: null, error: 'Amount must be at most 9,999,999.99' }
  return { amount: text, error: null }
}
