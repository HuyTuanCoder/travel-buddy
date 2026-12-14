import api from './api'
import type { ExpenseRequest, ExpenseResponse, TripExpensesResponse } from '@/types/expenseTypes'

// ==================== GET /expenses/trips/{tripId} ====================

export const getTripExpenses = async (tripId: string): Promise<TripExpensesResponse> => {
  try {
    const response = await api.get(`/expenses/trips/${tripId}`)
    return response.data as TripExpensesResponse
  } catch (error: any) {
    throw error.response?.data ?? error
  }
}

// ==================== POST /expenses/trips/{tripId}/items ====================

export const addExpense = async (tripId: string, payload: ExpenseRequest): Promise<ExpenseResponse> => {
  try {
    const response = await api.post(`/expenses/trips/${tripId}/items`, payload)
    return response.data as ExpenseResponse
  } catch (error: any) {
    throw error.response?.data ?? error
  }
}

// ==================== PUT /expenses/trips/{tripId}/items/{id} ====================

export const updateExpense = async (
  tripId: string,
  expenseId: string,
  payload: ExpenseRequest,
): Promise<ExpenseResponse> => {
  try {
    const response = await api.put(`/expenses/trips/${tripId}/items/${expenseId}`, payload)
    return response.data as ExpenseResponse
  } catch (error: any) {
    throw error.response?.data ?? error
  }
}

// ==================== DELETE /expenses/trips/{tripId}/items/{id} ====================

export const deleteExpense = async (tripId: string, expenseId: string): Promise<void> => {
  try {
    await api.delete(`/expenses/trips/${tripId}/items/${expenseId}`)
  } catch (error: any) {
    throw error.response?.data ?? error
  }
}
