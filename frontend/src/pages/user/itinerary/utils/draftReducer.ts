import type {
    ItineraryDayResponse,
    ItineraryDetailResponse,
    ModifiedStops,
    StopType,
    TripStopResponse,
} from '@/types/itineraryTypes';

export type DraftActionType =
    | 'add'
    | 'remove'
    | 'hard_remove'
    | 'update'
    | 'move'
    | 'add_day'
    | 'remove_day'
    | 'restore_day'
    | 'restore_stop'
    | 'swap_days';

/**
 * One change to the draft, from the page or from the AI.
 *
 * The AI names fields in snake_case and the page in camelCase, so a stop field can come under either name.
 */
export interface DraftAction {
    action: DraftActionType;
    id?: string;
    day_id?: string;
    day_number?: number;
    old_day_number?: number;
    new_day_number?: number;
    new_visit_order?: number | null;
    day_a?: number;
    day_b?: number;
    scheduled_date?: string | null;
    name?: string;
    place_name?: string;
    // Stop fields as the page names them
    googlePlaceId?: string;
    stopType?: string | null;
    userNotes?: string | null;
    arrivalTime?: string | null;
    departureTime?: string | null;
    estimatedCost?: number | string | null;
    // Stop fields as the AI names them
    google_place_id?: string;
    stop_type?: string | null;
    user_notes?: string | null;
    arrival_time?: string | null;
    departure_time?: string | null;
    estimated_cost?: number | string | null;
}

type StopFields = Partial<
    Pick<TripStopResponse, 'googlePlaceId' | 'stopType' | 'userNotes' | 'arrivalTime' | 'departureTime' | 'estimatedCost'>
>;

export const ensureDayExists = (draft: ItineraryDetailResponse, dayNum: number | undefined) => {
    if (dayNum === undefined) return undefined;
    let day = draft.days.find((d) => d.dayNumber === dayNum);
    if (!day) {
        const currentMax = draft.days.length > 0 ? Math.max(...draft.days.map((d) => d.dayNumber)) : 0;
        for (let i = currentMax + 1; i <= dayNum; i++) {
            draft.days.push({
                id: `ai-temp-day-${crypto.randomUUID()}`,
                dayNumber: i,
                scheduledDate: null,
                stops: [],
                isDraftDeleted: false
            });
        }
        day = draft.days.find((d) => d.dayNumber === dayNum);
    }
    return day;
};

/** Numbers the stops of a day 1, 2, 3… in their current order. */
export const renumberStops = (day: ItineraryDayResponse) => {
    day.stops = day.stops.map((stop, index) => ({ ...stop, visitOrder: index + 1 }));
};

const STOP_TYPES: readonly string[] = ['ATTRACTION', 'RESTAURANT', 'LODGING', 'TRANSIT'] satisfies StopType[];

const isStopType = (value: unknown): value is StopType => typeof value === 'string' && STOP_TYPES.includes(value);

/**
 * The page's value when it sent one, otherwise the AI's.
 *
 * The two senders differ in what "empty" means. The page sends `null` for a field the person cleared.
 * The AI's tools fill every field they were not asked to change with "", so "" means "leave it alone".
 */
const pick = <T>(appValue: T | undefined, aiValue: T | undefined): T | undefined => {
    if (appValue !== undefined) return appValue;
    if (aiValue !== undefined && aiValue !== '') return aiValue;
    return undefined;
};

/** Reads the stop fields an action wants to set, whoever sent it. A field it does not set stays out. */
const stopFields = (action: DraftAction): StopFields => {
    const fields: StopFields = {};

    const googlePlaceId = pick(action.googlePlaceId, action.google_place_id);
    if (googlePlaceId !== undefined) fields.googlePlaceId = googlePlaceId;
    const userNotes = pick(action.userNotes, action.user_notes);
    if (userNotes !== undefined) fields.userNotes = userNotes;
    const arrivalTime = pick(action.arrivalTime, action.arrival_time);
    if (arrivalTime !== undefined) fields.arrivalTime = arrivalTime;
    const departureTime = pick(action.departureTime, action.departure_time);
    if (departureTime !== undefined) fields.departureTime = departureTime;

    const cost = pick(action.estimatedCost, action.estimated_cost);
    if (cost === null) fields.estimatedCost = null;
    else if (cost !== undefined) {
        const parsed = parseFloat(String(cost));
        if (Number.isFinite(parsed)) fields.estimatedCost = parsed;
    }

    const stopType = pick(action.stopType, action.stop_type);
    // The server rejects any other type, which would make the whole draft impossible to save
    if (stopType !== undefined) fields.stopType = isStopType(stopType) ? stopType : 'ATTRACTION';

    return fields;
};

/** The page names a stop by its id; the AI only knows the place id. */
const findStopIndex = (day: ItineraryDayResponse, action: DraftAction): number => {
    if (action.id) return day.stops.findIndex((s) => s.id === action.id);
    if (!action.google_place_id) return -1;
    return day.stops.findIndex((s) => s.googlePlaceId === action.google_place_id);
};

const findStop = (day: ItineraryDayResponse, action: DraftAction): TripStopResponse | undefined =>
    day.stops[findStopIndex(day, action)];

const findDay = (draft: ItineraryDetailResponse, dayNumber: number | undefined) =>
    draft.days.find((d) => d.dayNumber === dayNumber);

const markAiModified = (modifiedStops: ModifiedStops, stopId: string) => {
    modifiedStops[stopId] = { ...modifiedStops[stopId], isAiModified: true };
};

export const applyDraftAction = (draft: ItineraryDetailResponse, action: DraftAction, modifiedStops: ModifiedStops) => {
    const type = action.action;

    if (type === 'add') {
        const targetDay = ensureDayExists(draft, action.day_number);
        if (targetDay) {
            const tempId = action.id || `ai-temp-${crypto.randomUUID()}`;
            const fields = stopFields(action);
            targetDay.stops.push({
                id: tempId,
                locationName: action.name || action.place_name || '',
                isDraftDeleted: false,
                ...fields,
                // The server refuses a stop without a place, so the draft cannot be saved until one is set
                googlePlaceId: fields.googlePlaceId ?? '',
                visitOrder: targetDay.stops.length + 1,
                stopType: fields.stopType || 'ATTRACTION',
                userNotes: fields.userNotes || '',
                arrivalTime: fields.arrivalTime || null,
                departureTime: fields.departureTime || null,
                estimatedCost: fields.estimatedCost ?? null,
            });
            renumberStops(targetDay);
            markAiModified(modifiedStops, tempId);
        }
    }
    else if (type === 'remove') {
        const targetDay = findDay(draft, action.day_number);
        if (targetDay) {
            const targetStop = findStop(targetDay, action);
            if (targetStop) {
                targetStop.isDraftDeleted = true; // Tombstone
                markAiModified(modifiedStops, targetStop.id);
            }
        }
    }
    else if (type === 'hard_remove') {
        const targetDay = findDay(draft, action.day_number);
        if (targetDay) {
            targetDay.stops = targetDay.stops.filter((s) => s.id !== action.id);
            renumberStops(targetDay);
        }
    }
    else if (type === 'update') {
        const targetDay = findDay(draft, action.day_number);
        if (targetDay) {
            const targetStop = findStop(targetDay, action);
            if (targetStop) {
                Object.assign(targetStop, stopFields(action));
                markAiModified(modifiedStops, targetStop.id);
            }
        }
    }
    else if (type === 'move') {
        const oldDay = findDay(draft, action.old_day_number);
        const newDay = ensureDayExists(draft, action.new_day_number);

        if (oldDay && newDay) {
            const targetIndex = findStopIndex(oldDay, action);
            if (targetIndex !== -1) {
                const [movedStop] = oldDay.stops.splice(targetIndex, 1);
                if (action.new_visit_order !== undefined && action.new_visit_order !== null) {
                    newDay.stops.splice(action.new_visit_order, 0, movedStop);
                } else {
                    newDay.stops.push(movedStop);
                }
                renumberStops(oldDay);
                renumberStops(newDay);
                markAiModified(modifiedStops, movedStop.id);
            }
        }
    }
    else if (type === 'add_day') {
        const targetDay = ensureDayExists(draft, action.day_number);
        if (targetDay && action.scheduled_date) {
            targetDay.scheduledDate = action.scheduled_date;
        }
    }
    else if (type === 'remove_day') {
        const targetDay = draft.days.find((d) => d.dayNumber === action.day_number || d.id === action.id);
        if (targetDay) targetDay.isDraftDeleted = true; // Tombstone
    }
    else if (type === 'restore_day') {
        const targetDay = draft.days.find((d) => d.dayNumber === action.day_number || d.id === action.id);
        if (targetDay) targetDay.isDraftDeleted = false; // Restore
    }
    else if (type === 'restore_stop') {
        const targetDay = draft.days.find((d) => d.dayNumber === action.day_number || d.id === action.day_id);
        if (targetDay) {
            const targetStop = findStop(targetDay, action);
            if (targetStop) targetStop.isDraftDeleted = false; // Restore
        }
    }
    else if (type === 'swap_days') {
        const dayAIndex = draft.days.findIndex((d) => d.dayNumber === action.day_a);
        const dayBIndex = draft.days.findIndex((d) => d.dayNumber === action.day_b);
        if (dayAIndex !== -1 && dayBIndex !== -1) {
            const temp = draft.days[dayAIndex].dayNumber;
            draft.days[dayAIndex].dayNumber = draft.days[dayBIndex].dayNumber;
            draft.days[dayBIndex].dayNumber = temp;
        }
    }
};
