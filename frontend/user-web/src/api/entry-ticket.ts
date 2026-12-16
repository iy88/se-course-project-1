/*
 * Anonymous entry ticket.
 *
 * The server pairs the entry cookie with a CSRF token and gives both the same expiry. Keeping the
 * token, its server expiry and a generation counter together lets the login flow decide whether the
 * cached token can still be posted, and lets sign-out drop a ticket so a response that arrives
 * afterwards cannot restore it. This module has no imports so every caller can share it.
 */

/** Refresh a little before the server expiry so a slow form still posts. */
export const ENTRY_SKEW_MS = 30_000;

export interface EntryTicket {
  token: string;
  /** Server expiry in epoch milliseconds; `NaN` when the value could not be parsed. */
  expiresAt: number;
}

let ticket: EntryTicket | null = null;
let generation = 0;

/** The ticket as received, even when it is already too old to post. */
export function currentEntryTicket(): EntryTicket | null {
  return ticket;
}

export function storeEntryTicket(context: { csrf_token: string; expires_at: string }): void {
  ticket = { token: context.csrf_token, expiresAt: Date.parse(context.expires_at) };
}

/** Drops the ticket and invalidates every read that started before this call. */
export function clearEntryTicket(): void {
  ticket = null;
  generation += 1;
}

export function entryTicketGeneration(): number {
  return generation;
}

/**
 * The cached ticket when one exists, carries a usable time and is not about to expire. A missing
 * entry, an unparseable expiry and an expired or nearly expired entry all report `null` so the
 * caller fetches a new context instead of replaying a token the server will reject.
 */
export function usableEntryTicket(now = Date.now()): EntryTicket | null {
  if (ticket === null || !Number.isFinite(ticket.expiresAt)) return null;
  return ticket.expiresAt - now > ENTRY_SKEW_MS ? ticket : null;
}
