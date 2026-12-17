import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import type { AxiosRequestConfig, AxiosResponse, InternalAxiosRequestConfig } from 'axios'
import { beforeEach, describe, expect, it } from 'vitest'
import { applyDraftAction } from '@/pages/user/itinerary/utils/draftReducer'
import { makeTrip } from '@/test/fixtures'
import { expenseRecordFields, itWithExpenseJava, itWithJava, javaDto, javaEnum } from '@/test/javaContract'
import { COLLABORATION_MODES, SUGGESTION_KINDS, SUGGESTION_STATUSES } from '@/types/suggestionTypes'
import api from './api'
import { changePassword, loginUser, registerUser } from './authService'
import { chatService } from './chatService'
import * as expenses from './expenseService'
import * as destinations from './itinerary/destinationService'
import * as itinerary from './itinerary/itineraryService'
import * as members from './itinerary/memberService'
import { getMyProfile } from './userService'
import * as suggestions from './itinerary/suggestionService'
import * as timeline from './itinerary/timelineService'

// Axios hands each request to an "adapter" that does the network call. This one only records it.
let sent: AxiosRequestConfig[] = []
let respond: (config: InternalAxiosRequestConfig) => Promise<AxiosResponse>

beforeEach(() => {
  sent = []
  respond = (config) => Promise.resolve({ data: { ok: true }, status: 200, statusText: 'OK', headers: {}, config })
  api.defaults.adapter = (config) => {
    sent.push(config)
    return respond(config)
  }
})

// Stands in for any request body: `never` fits every parameter type
const body = { any: 'value' } as never

const requests: [string, () => Promise<unknown>, string, string][] = [
  ['registerUser', () => registerUser(body), 'post', '/auth/register'],
  ['loginUser', () => loginUser(body), 'post', '/auth/login'],
  ['changePassword', () => changePassword(body), 'put', '/auth/password'],
  ['createItinerary', () => itinerary.createItinerary(body), 'post', '/itineraries'],
  ['listItineraries', () => itinerary.listItineraries(), 'get', '/itineraries'],
  ['getItineraryDetail', () => itinerary.getItineraryDetail('t'), 'get', '/itineraries/t'],
  ['updateItinerary', () => itinerary.updateItinerary('t', body), 'put', '/itineraries/t'],
  ['deleteItinerary', () => itinerary.deleteItinerary('t'), 'delete', '/itineraries/t'],
  ['setItineraryArchived', () => itinerary.setItineraryArchived('t', true), 'put', '/itineraries/t/archive'],
  ['batchUpdateItinerary', () => itinerary.batchUpdateItinerary('t', body), 'post', '/itineraries/t/batch-update'],
  ['getTripExpenses', () => expenses.getTripExpenses('t'), 'get', '/expenses/trips/t'],
  ['addExpense', () => expenses.addExpense('t', body), 'post', '/expenses/trips/t/items'],
  ['updateExpense', () => expenses.updateExpense('t', 'e', body), 'put', '/expenses/trips/t/items/e'],
  ['deleteExpense', () => expenses.deleteExpense('t', 'e'), 'delete', '/expenses/trips/t/items/e'],
  ['listDestinations', () => destinations.listDestinations(), 'get', '/itineraries/destinations'],
  ['getMembers', () => members.getMembers('t'), 'get', '/itineraries/t/members'],
  ['inviteMember', () => members.inviteMember('t', body), 'post', '/itineraries/t/invitations'],
  ['listPendingInvitations', () => members.listPendingInvitations(), 'get', '/itineraries/invitations/pending'],
  ['getMyProfile', () => getMyProfile(), 'get', '/users/me'],
  ['respondToInvitation', () => members.respondToInvitation('i', body), 'put', '/itineraries/invitations/i/respond'],
  ['removeMember', () => members.removeMember('t', 'u'), 'delete', '/itineraries/t/members/u'],
  ['updateMemberRole', () => members.updateMemberRole('t', 'u', 'EDITOR'), 'put', '/itineraries/t/members/u/role'],
  ['transferOwnership', () => members.transferOwnership('t', 'u'), 'put', '/itineraries/t/members/u/transfer-ownership'],
  ['addDay', () => timeline.addDay('t', body), 'post', '/itineraries/t/days'],
  ['removeDay', () => timeline.removeDay('d'), 'delete', '/itineraries/days/d'],
  ['addStop', () => timeline.addStop('d', body), 'post', '/itineraries/days/d/stops'],
  ['updateStop', () => timeline.updateStop('s', body), 'put', '/itineraries/stops/s'],
  ['removeStop', () => timeline.removeStop('s'), 'delete', '/itineraries/stops/s'],
  ['reorderStops', () => timeline.reorderStops('d', body), 'put', '/itineraries/days/d/stops/reorder'],
  ['moveStop', () => timeline.moveStop('s', body), 'put', '/itineraries/stops/s/move'],
  ['swapDays', () => timeline.swapDays('t', body), 'put', '/itineraries/t/days/swap'],
  ['listSuggestions', () => suggestions.listSuggestions('t'), 'get', '/itineraries/t/suggestions'],
  ['upsertSuggestion', () => suggestions.upsertSuggestion('t', body), 'post', '/itineraries/t/suggestions'],
  ['sendSuggestions', () => suggestions.sendSuggestions('t'), 'post', '/itineraries/t/suggestions/send'],
  ['discardUnsentSuggestions', () => suggestions.discardUnsentSuggestions('t'), 'delete', '/itineraries/t/suggestions/unsent'],
  ['withdrawSuggestion', () => suggestions.withdrawSuggestion('s'), 'post', '/itineraries/suggestions/s/withdraw'],
  ['deleteSuggestion', () => suggestions.deleteSuggestion('s'), 'delete', '/itineraries/suggestions/s'],
  ['acceptSuggestion', () => suggestions.acceptSuggestion('s'), 'post', '/itineraries/suggestions/s/accept'],
  ['rejectSuggestion', () => suggestions.rejectSuggestion('s'), 'post', '/itineraries/suggestions/s/reject'],
  ['sendMessage', () => chatService.sendMessage('t', 'hi'), 'post', '/ai/chat'],
  ['approveDraft', () => chatService.approveDraft('t'), 'post', '/ai/chat/t/approve'],
  ['getChatHistory', () => chatService.getChatHistory('t'), 'get', '/ai/chat/t/history'],
]

describe('services', () => {
  it.each(requests)('%s calls the right endpoint', async (_name, call, method, url) => {
    await call()
    expect(sent).toHaveLength(1)
    expect([sent[0].method, sent[0].url]).toEqual([method, url])
  })

  it.each(requests.filter(([name]) => !['sendMessage', 'approveDraft', 'getChatHistory'].includes(name)))(
    '%s throws the server error body',
    async (_name, call) => {
      respond = () => Promise.reject({ response: { data: { message: 'nope' } } })
      await expect(call()).rejects.toEqual({ message: 'nope' })
      respond = () => Promise.reject(new Error('offline'))
      await expect(call()).rejects.toThrow('offline')
    },
  )

  it('adds the sign-in token to every request except login and register', async () => {
    localStorage.setItem('access_token', 'tok')
    await itinerary.listItineraries()
    await loginUser(body)
    await registerUser(body)
    expect(sent.map((config) => config.headers!.Authorization)).toEqual(['Bearer tok', undefined, undefined])
  })

  it('keeps the user signed in after other errors, and after a failed login', async () => {
    localStorage.setItem('access_token', 'tok')
    respond = (config) => Promise.reject({ config, response: { status: 403 } })
    await expect(itinerary.listItineraries()).rejects.toBeTruthy()
    respond = (config) => Promise.reject({ config, response: { status: 401, data: {} } })
    await expect(loginUser(body)).rejects.toBeTruthy()
    expect(localStorage.getItem('access_token')).toBe('tok')
  })

  it('[Bug #38] an expired token signs the user out', async () => {
    localStorage.setItem('access_token', 'expired')
    respond = () => Promise.reject({ response: { status: 401, data: { message: 'expired' } } })
    await expect(itinerary.listItineraries()).rejects.toBeTruthy()
    expect(localStorage.getItem('access_token')).toBeNull()
  })
})

describe('requests match the Java classes that receive them', () => {
  const stop = () => javaDto('BatchUpdateStopRequest')

  itWithJava('reads fields and enums from the Java source', () => {
    expect(javaDto('BatchUpdateDayRequest').required).toContain('id')
    expect(stop().required).toEqual(['id', 'googlePlaceId', 'stopType'])
    expect(javaEnum('StopType')).toContain('LODGING')
  })

  itWithJava('offers only stop types and roles the server knows', () => {
    expect(javaEnum('StopType')).toEqual(expect.arrayContaining(['ATTRACTION', 'RESTAURANT', 'LODGING', 'TRANSIT']))
    expect(javaEnum('MemberRole')).toEqual(expect.arrayContaining(['OWNER', 'EDITOR', 'VIEWER']))
  })

  itWithJava('offers the same suggestion kinds, statuses and collaboration modes as the server', () => {
    expect([...SUGGESTION_KINDS]).toEqual(javaEnum('SuggestionKind'))
    expect([...SUGGESTION_STATUSES]).toEqual(javaEnum('SuggestionStatus'))
    expect(COLLABORATION_MODES).toEqual(javaEnum('CollaborationMode'))
  })

  itWithJava('sends the suggestion request fields the server reads', () => {
    expect(javaDto('UpsertSuggestionRequest').fields).toEqual(['id', 'kind', 'targetId', 'content'])
    expect(javaDto('UpsertSuggestionRequest').required).toEqual(['kind', 'content'])
    expect(javaDto('UpdateItineraryRequest').fields).toContain('collaborationMode')
    // An invitation names the person by exactly one of these
    expect(javaDto('InviteRequest').fields).toEqual(['inviteeUserId', 'inviteeEmail', 'role'])
  })

  itWithJava('sends the destination and date fields the server reads, and gets them back', () => {
    const where = ['destinationName', 'destinationPlaceId', 'startDate', 'endDate']
    expect(javaDto('CreateItineraryRequest').fields).toEqual(expect.arrayContaining(where))
    expect(javaDto('UpdateItineraryRequest').fields).toEqual(expect.arrayContaining([...where, 'confirmRemoveDays']))
    for (const response of ['ItineraryResponse', 'ItinerarySummaryResponse', 'ItineraryDetailResponse']) {
      expect(javaDto(response).fields).toEqual(expect.arrayContaining(where))
    }
    // Dates are optional: only the title and timezone are required to create a trip
    expect(javaDto('CreateItineraryRequest').required).toEqual(['title', 'timezone'])
  })

  itWithJava('reads and sends the archive fields the server uses', () => {
    expect(javaDto('ArchiveRequest').fields).toEqual(['archived'])
    for (const response of ['ItinerarySummaryResponse', 'ItineraryDetailResponse']) {
      expect(javaDto(response).fields).toContain('archived')
    }
  })

  itWithJava('reads the destination fields the server sends', () => {
    const text = readFileSync(
      resolve(process.cwd(), '../backend-services/itinerary-service/src/main/java/com/travelbuddy/itineraryservice/dto/DestinationResponse.java'),
      'utf8',
    )
    expect(text).toMatch(/record DestinationResponse\(\s*String placeId,\s*String name,\s*String country,\s*Double latitude,\s*Double longitude,\s*List<Trip> trips\)/)
    expect(text).toMatch(/record Trip\(UUID id, String title, ItineraryStatus status, LocalDate startDate, LocalDate endDate\)/)
  })

  itWithExpenseJava('reads and sends the expense fields the server uses', () => {
    expect(expenseRecordFields('ExpenseRequest')).toEqual(
      ['description', 'amount', 'currency', 'category', 'spentOn', 'paidBy'],
    )
    expect(expenseRecordFields('ExpenseResponse')).toEqual(
      ['id', 'tripId', 'description', 'amount', 'currency', 'category', 'spentOn', 'paidBy', 'createdBy', 'createdAt', 'updatedAt'],
    )
    expect(expenseRecordFields('TripExpensesResponse')).toEqual(['items', 'totals', 'count'])
  })

  // The AI's add tool also allows UNKNOWN (ai-agent-fastapi/src/agent/tools/draft.py).
  itWithJava('[Bug #27] every stop type the AI may send can be saved', () => {
    const draft = makeTrip()
    applyDraftAction(draft, { action: 'add', day_number: 1, google_place_id: 'p', stop_type: 'UNKNOWN' }, {})
    expect(javaEnum('StopType')).toContain(draft.days[0].stops.at(-1)?.stopType)
  })
})
