export const ensureDayExists = (draft: any, dayNum: number, itineraryId: string) => {
    let day = draft.days.find((d: any) => d.dayNumber === dayNum);
    if (!day) {
        const currentMax = draft.days.length > 0 ? Math.max(...draft.days.map((d: any) => d.dayNumber)) : 0;
        for (let i = currentMax + 1; i <= dayNum; i++) {
            draft.days.push({
                id: `ai-temp-day-${crypto.randomUUID()}`,
                itineraryId,
                dayNumber: i,
                scheduledDate: null,
                stops: [],
                isDraftDeleted: false
            });
        }
        day = draft.days.find((d: any) => d.dayNumber === dayNum);
    }
    return day;
};

/** Numbers the stops of a day 1, 2, 3… in their current order. */
export const renumberStops = (day: any) => {
    day.stops = day.stops.map((stop: any, index: number) => ({ ...stop, visitOrder: index + 1 }));
};

const STOP_TYPES = ['ATTRACTION', 'RESTAURANT', 'LODGING', 'TRANSIT'];

/** Stop field name in the app (what the page sends), then in an AI action. */
const FIELD_NAMES = [
    ['googlePlaceId', 'google_place_id'],
    ['stopType', 'stop_type'],
    ['userNotes', 'user_notes'],
    ['arrivalTime', 'arrival_time'],
    ['departureTime', 'departure_time'],
    ['estimatedCost', 'estimated_cost'],
];

/**
 * Reads the stop fields an action wants to set, whoever sent it.
 *
 * The two senders differ in what "empty" means. The page sends `null` for a field the person cleared.
 * The AI's tools fill every field they were not asked to change with "", so "" means "leave it alone".
 */
const stopFields = (action: any) => {
    const fields: Record<string, any> = {};
    for (const [appName, aiName] of FIELD_NAMES) {
        if (action[appName] !== undefined) fields[appName] = action[appName];
        else if (action[aiName] !== undefined && action[aiName] !== '') fields[appName] = action[aiName];
    }
    if (fields.estimatedCost != null) {
        const cost = parseFloat(fields.estimatedCost);
        if (Number.isFinite(cost)) fields.estimatedCost = cost;
        else delete fields.estimatedCost;
    }
    // The server rejects any other type, which would make the whole draft impossible to save
    if (fields.stopType !== undefined && !STOP_TYPES.includes(fields.stopType)) fields.stopType = 'ATTRACTION';
    return fields;
};

/** The page names a stop by its id; the AI only knows the place id. */
const findStopIndex = (day: any, action: any): number => {
    if (action.id) return day.stops.findIndex((s: any) => s.id === action.id);
    if (!action.google_place_id) return -1;
    return day.stops.findIndex((s: any) => s.googlePlaceId === action.google_place_id);
};

const findStop = (day: any, action: any) => day.stops[findStopIndex(day, action)];

export const applyDraftAction = (draft: any, action: any, modifiedStops: any, itineraryId: string) => {
    const type = action.action;
    
    if (type === 'add') {
        const targetDay = ensureDayExists(draft, action.day_number, itineraryId);
        if (targetDay) {
            const tempId = action.id || `ai-temp-${crypto.randomUUID()}`;
            const fields = stopFields(action);
            targetDay.stops.push({
                id: tempId,
                locationName: action.name || action.place_name || '',
                isDraftDeleted: false,
                ...fields,
                stopType: fields.stopType || 'ATTRACTION',
                userNotes: fields.userNotes || '',
                arrivalTime: fields.arrivalTime || null,
                departureTime: fields.departureTime || null,
                estimatedCost: fields.estimatedCost ?? null,
            });
            renumberStops(targetDay);
            if (!modifiedStops[tempId]) modifiedStops[tempId] = {};
            modifiedStops[tempId].isAiModified = true;
        }
    }
    else if (type === 'remove') {
        const targetDay = draft.days.find((d: any) => d.dayNumber === action.day_number);
        if (targetDay) {
            const targetStop = findStop(targetDay, action);
            if (targetStop) {
                targetStop.isDraftDeleted = true; // Tombstone
                if (!modifiedStops[targetStop.id]) modifiedStops[targetStop.id] = {};
                modifiedStops[targetStop.id].isAiModified = true;
            }
        }
    }
    else if (type === 'hard_remove') {
        const targetDay = draft.days.find((d: any) => d.dayNumber === action.day_number);
        if (targetDay) {
            targetDay.stops = targetDay.stops.filter((s: any) => s.id !== action.id);
            renumberStops(targetDay);
        }
    }
    else if (type === 'update') {
        const targetDay = draft.days.find((d: any) => d.dayNumber === action.day_number);
        if (targetDay) {
            const targetStop = findStop(targetDay, action);
            if (targetStop) {
                Object.assign(targetStop, stopFields(action));
                if (!modifiedStops[targetStop.id]) modifiedStops[targetStop.id] = {};
                modifiedStops[targetStop.id].isAiModified = true;
            }
        }
    }
    else if (type === 'move') {
        const oldDay = draft.days.find((d: any) => d.dayNumber === action.old_day_number);
        const newDay = ensureDayExists(draft, action.new_day_number, itineraryId);
        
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
                if (!modifiedStops[movedStop.id]) modifiedStops[movedStop.id] = {};
                modifiedStops[movedStop.id].isAiModified = true;
            }
        }
    }
    else if (type === 'add_day') {
        const targetDay = ensureDayExists(draft, action.day_number, itineraryId);
        if (targetDay && action.scheduled_date) {
            targetDay.scheduledDate = action.scheduled_date;
        }
    }
    else if (type === 'remove_day') {
        const targetDay = draft.days.find((d: any) => d.dayNumber === action.day_number || d.id === action.id);
        if (targetDay) targetDay.isDraftDeleted = true; // Tombstone
    }
    else if (type === 'restore_day') {
        const targetDay = draft.days.find((d: any) => d.dayNumber === action.day_number || d.id === action.id);
        if (targetDay) targetDay.isDraftDeleted = false; // Restore
    }
    else if (type === 'restore_stop') {
        const targetDay = draft.days.find((d: any) => d.dayNumber === action.day_number || d.id === action.day_id);
        if (targetDay) {
            const targetStop = findStop(targetDay, action);
            if (targetStop) targetStop.isDraftDeleted = false; // Restore
        }
    }
    else if (type === 'swap_days') {
        const dayAIndex = draft.days.findIndex((d: any) => d.dayNumber === action.day_a);
        const dayBIndex = draft.days.findIndex((d: any) => d.dayNumber === action.day_b);
        if (dayAIndex !== -1 && dayBIndex !== -1) {
            const temp = draft.days[dayAIndex].dayNumber;
            draft.days[dayAIndex].dayNumber = draft.days[dayBIndex].dayNumber;
            draft.days[dayBIndex].dayNumber = temp;
        }
    }
};
