/*
 * Anonymous account-entry context.
 *
 * Login, registration and password reset are public write endpoints guarded by an entry cookie and
 * CSRF token (API-COM-AUTH-003). The ticket is reusable only until its server expiry, and signing
 * out drops it: a sign-in form that reopened a fresh page must not replay a token the server already
 * replaced. Reading the context also gives the anonymous screens the configured limits.
 */
import { readonly, ref } from "vue";
import { login, readEntryContext } from "../api/account";
import type { CurrentIdentity, EntryContext, EntryLimits, LoginRequest } from "../api/contracts";
import {
  clearEntryTicket,
  entryTicketGeneration,
  storeEntryTicket,
  usableEntryTicket,
} from "../api/entry-ticket";
import { ApiError } from "../api/errors";

const limits = ref<EntryLimits | null>(null);
let pending: Promise<EntryOutcome> | null = null;
let pendingGeneration = -1;

/** Either a postable token or the failure that stopped the public write. */
export type EntryOutcome = { ok: true; token: string } | { ok: false; error: unknown };

/** The two collaborators of the sign-in flow, injectable so the retry policy stays testable. */
export interface LoginDeps {
  ensure: (force: boolean) => Promise<EntryOutcome>;
  post: (
    payload: LoginRequest,
    idempotencyKey: string,
    csrfToken: string,
  ) => Promise<CurrentIdentity>;
}

const LIVE_LOGIN: LoginDeps = {
  ensure: (force) => ensureEntryTicket(readEntryContext, force),
  post: login,
};

/**
 * Reads one entry context unless a usable ticket is already cached. Concurrent callers share a
 * single request, and a failure clears the shared slot so the next attempt can read again instead of
 * being remembered as permanently ready.
 */
export function ensureEntryTicket(
  read: () => Promise<EntryContext> = readEntryContext,
  force = false,
): Promise<EntryOutcome> {
  const cached = force ? null : usableEntryTicket();
  if (cached) return Promise.resolve({ ok: true, token: cached.token });
  if (pending !== null && pendingGeneration === entryTicketGeneration()) return pending;

  const generation = entryTicketGeneration();
  const request = read()
    .then((context): EntryOutcome => {
      if (generation !== entryTicketGeneration()) {
        // The ticket was cleared while this read was in flight, for example by signing out.
        return { ok: false, error: superseded() };
      }
      limits.value = context.limits;
      storeEntryTicket(context);
      return { ok: true, token: context.csrf_token };
    })
    .catch((error: unknown): EntryOutcome => ({ ok: false, error }))
    .finally(() => {
      if (pending === request) {
        pending = null;
        pendingGeneration = -1;
      }
    });
  pending = request;
  pendingGeneration = generation;
  return request;
}

/** Ensures a postable entry ticket without ever rejecting; callers inspect the outcome. */
export function ensureEntryContext(): Promise<EntryOutcome> {
  return ensureEntryTicket();
}

/** Drops the cached ticket and the entry limits, e.g. when the account signs out. */
export function resetEntryContext(): void {
  clearEntryTicket();
  limits.value = null;
  pending = null;
  pendingGeneration = -1;
}

/**
 * Signs in with an entry ticket, refreshing it once and only when the server rejected it as stale.
 * The payload and the idempotency key are the same on both attempts, so a retried login is still one
 * operation for the server. Every other failure - wrong password, rate limiting, a network error or
 * an unrelated 403 - is returned after a single request.
 */
export async function loginWithEntry(
  payload: LoginRequest,
  idempotencyKey: string,
  deps: LoginDeps = LIVE_LOGIN,
): Promise<CurrentIdentity> {
  const entry = await deps.ensure(false);
  if (!entry.ok) throw entry.error;
  try {
    return await deps.post(payload, idempotencyKey, entry.token);
  } catch (caught) {
    if (!staleEntry(caught)) throw caught;
    const refreshed = await deps.ensure(true);
    if (!refreshed.ok) throw refreshed.error;
    return deps.post(payload, idempotencyKey, refreshed.token);
  }
}

/** Only a 403 with the documented CSRF code means the cached entry token was stale. */
function staleEntry(error: unknown): boolean {
  return error instanceof ApiError && error.status === 403 && error.code === "CSRF_INVALID";
}

function superseded(): ApiError {
  return new ApiError(0, "ENTRY_SUPERSEDED", "登录入口已失效，请重新提交。");
}

export const entryLimits = readonly(limits);

/** Password rule copy built from the server-provided limits. */
export function passwordRuleText(limitsValue: EntryLimits | null): string {
  if (!limitsValue) return "使用足够长度的密码";
  return `${limitsValue.password_min_length}—${limitsValue.password_max_length} 个字符`;
}
