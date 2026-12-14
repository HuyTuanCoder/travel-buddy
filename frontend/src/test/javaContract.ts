/**
 * Reads the Java classes that receive the frontend's requests, so tests compare against the real
 * field names and enum values instead of a hand-written copy.
 */
import { existsSync, readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { it } from 'vitest'

const SERVICE = resolve(process.cwd(), '../backend-services/itinerary-service/src/main/java/com/travelbuddy/itineraryservice')

/** For tests that read Java: skipped, not failed, where only the frontend exists (its Docker image). */
export const itWithJava = it.skipIf(!existsSync(SERVICE))

const source = (path: string) => readFileSync(resolve(SERVICE, path), 'utf8')

/** Field names of a request class in dto/, and the ones marked @NotNull or @NotBlank. */
export function javaDto(name: string) {
  const fields: string[] = []
  const required: string[] = []
  let isRequired = false

  for (const line of source(`dto/${name}.java`).split('\n')) {
    if (/@(NotNull|NotBlank)/.test(line)) isRequired = true
    const field = line.match(/^\s*private\s+[\w<>]+\s+(\w+)\s*;/)
    if (field) {
      fields.push(field[1])
      if (isRequired) required.push(field[1])
      isRequired = false
    }
  }
  return { fields, required }
}

/** Constant names of a simple enum in model/. */
export function javaEnum(name: string): string[] {
  const body = source(`model/${name}.java`).match(/enum\s+\w+\s*\{([^}]*)\}/)
  if (!body) throw new Error(`No enum found in model/${name}.java`)
  return body[1]
    .replace(/\/\*[\s\S]*?\*\/|\/\/.*$/gm, '')
    .split(/[,;]/)
    .map((value) => value.trim())
    .filter(Boolean)
}

const EXPENSE_SERVICE = resolve(process.cwd(), '../backend-services/expense-service/src/main/java/com/travelbuddy/expenseservice')

/** For tests that read expense-service's Java. */
export const itWithExpenseJava = it.skipIf(!existsSync(EXPENSE_SERVICE))

/** Component names of a record in expense-service's dto/, in order. */
export function expenseRecordFields(name: string): string[] {
  const text = readFileSync(resolve(EXPENSE_SERVICE, `dto/${name}.java`), 'utf8')
  const header = text.match(new RegExp(`record\\s+${name}\\s*\\(([\\s\\S]*?)\\)\\s*\\{`))
  if (!header) throw new Error(`No record ${name} in expense-service dto/`)
  return header[1]
    .replace(/@\w+\((?:[^()"]|"[^"]*")*\)/g, '') // annotations with arguments, even ones containing commas
    .replace(/@\w+/g, '')
    .split(',')
    .map((part) => part.trim().split(/\s+/).pop()!)
    .filter(Boolean)
}
