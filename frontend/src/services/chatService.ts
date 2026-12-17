import api from './api';
import type { ChatDraftPayload, ChatMessage } from '../types/chat';

export const chatService = {
  /**
   * Starts a new chat message processing job on the backend.
   * The backend answers 202 Accepted and streams the reply separately.
   */
  sendMessage: async (tripId: string, message: string, workspaceDraft?: ChatDraftPayload | null): Promise<void> => {
    // Fire and forget, backend drops into RabbitMQ
    await api.post(`/ai/chat`, {
      trip_id: tripId,
      message: message,
      itinerary_draft: workspaceDraft
    });
  },

  /**
   * Triggers the backend to commit the current draft to the database.
   */
  approveDraft: async (tripId: string): Promise<void> => {
    await api.post(`/ai/chat/${tripId}/approve`);
  },

  /**
   * Fetches the entire conversation history from the backend graph state.
   */
  getChatHistory: async (tripId: string): Promise<{ messages: ChatMessage[] }> => {
    const response = await api.get(`/ai/chat/${tripId}/history`);
    return response.data;
  }
};
