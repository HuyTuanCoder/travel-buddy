import { describe, expect, it } from 'vitest'
import { currencyDecimals, formatMoney, parseAmount, totalsSummary } from './money'

describe('formatMoney', () => {
  it('shows each currency with its own decimals', () => {
    expect(formatMoney('24.50', 'USD')).toBe('$24.50')
    expect(formatMoney('2400', 'JPY')).toBe('¥2,400')
    expect(formatMoney('1234567.8', 'EUR')).toBe('€1,234,567.80')
  })

  it('falls back to the plain amount for a code it does not know', () => {
    expect(formatMoney('5', '???')).toBe('5 ???')
  })
})

describe('currencyDecimals', () => {
  it('knows zero-decimal and two-decimal currencies', () => {
    expect(currencyDecimals('JPY')).toBe(0)
    expect(currencyDecimals('VND')).toBe(0)
    expect(currencyDecimals('USD')).toBe(2)
  })
})

describe('parseAmount', () => {
  it('accepts plain numbers, commas and spaces', () => {
    expect(parseAmount(' 2,400 ', 'JPY')).toEqual({ amount: '2400', error: null })
    expect(parseAmount('12.5', 'USD')).toEqual({ amount: '12.5', error: null })
    expect(parseAmount('9999999.99', 'USD').error).toBeNull()
  })

  it.each([
    ['', 'USD', 'Enter an amount'],
    ['abc', 'USD', 'Use digits and one decimal point'],
    ['-5', 'USD', 'Use digits and one decimal point'],
    ['1.2.3', 'USD', 'Use digits and one decimal point'],
    ['12.345', 'USD', 'USD allows at most 2 decimals'],
    ['5.5', 'JPY', 'JPY has no decimals'],
    ['0', 'USD', 'Amount must be more than 0'],
    ['0.00', 'USD', 'Amount must be more than 0'],
    ['10000000', 'USD', 'Amount must be at most 9,999,999.99'],
  ])('rejects %j in %s: %s', (input, currency, error) => {
    expect(parseAmount(input, currency)).toEqual({ amount: null, error })
  })
})

describe('totalsSummary', () => {
  it('joins up to two currencies and counts the rest', () => {
    const t = (currency: string, amount: string) => ({ currency, amount })
    expect(totalsSummary([])).toBe('')
    expect(totalsSummary([t('USD', '40')])).toBe('$40.00')
    expect(totalsSummary([t('JPY', '128400'), t('USD', '40')])).toBe('¥128,400 + $40.00')
    expect(totalsSummary([t('JPY', '1'), t('USD', '2'), t('EUR', '3')])).toBe('¥1 + $2.00 + 1 more')
  })
})
