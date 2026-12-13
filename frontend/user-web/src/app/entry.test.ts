/*
 * Anonymous entry ticket and sign-in retry policy.
 *
 * The ticket is only reusable until its server expiry, a failed read must stay retryable, a response
 * that arrives after sign-out must be discarded, and the sign-in POST may be repeated once and only
 * for a stale-CSRF rejection.
 */
import assert from "node:assert/strict";
import { beforeEach, describe, it } from "node:test";
import type { CurrentIdentity, EntryContext, LoginRequest } from "../api/contracts";
import { storeEntryTicket, usableEntryTicket } from "../api/entry-ticket";
import { ApiError } from "../api/errors";
import {
  ensureEntryTicket,
  loginWithEntry,
  resetEntryContext,
  type EntryOutcome,
  type LoginDeps,
} from "./entry";

const LIMITS = {
  email_code_length: 6,
  code_ttl_seconds: 600,
  resend_interval_seconds: 60,
  password_min_length: 8,
  password_max_length: 64,
  display_name_max_length: 24,
};

const FUTURE = "2099-01-01T00:00:00Z";

const CREDENTIALS: LoginRequest = { email: "buyer@example.invalid", password: "Secret12345" };

function context(token: string, expiresAt = FUTURE): EntryContext {
  return { csrf_token: token, expires_at: expiresAt, limits: LIMITS };
}

function identity(): CurrentIdentity {
  return { account: { account_id: "7" } } as CurrentIdentity;
}

/** A promise whose settlement this test controls. */
function deferred<T>(): { promise: Promise<T>; resolve(value: T): void } {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((done) => {
    resolve = done;
  });
  return { promise, resolve };
}

function live(ensure: LoginDeps["ensure"], post: LoginDeps["post"]) {
  const ensured: boolean[] = [];
  const posted: { key: string; token: string }[] = [];
  const value: LoginDeps = {
    ensure: (force) => {
      ensured.push(force);
      return ensure(force);
    },
    post: (payload, idempotencyKey, token) => {
      posted.push({ key: idempotencyKey, token });
      return post(payload, idempotencyKey, token);
    },
  };
  return { ensured, posted, value };
}

beforeEach(() => {
  resetEntryContext();
});

describe("entry ticket", () => {
  it("shares one read between concurrent callers and reuses the cached ticket", async () => {
    let reads = 0;
    const read = async () => {
      reads += 1;
      return context("token-1");
    };

    const [first, second] = await Promise.all([ensureEntryTicket(read), ensureEntryTicket(read)]);
    assert.deepEqual(first, { ok: true, token: "token-1" });
    assert.deepEqual(second, { ok: true, token: "token-1" });
    assert.equal(reads, 1);

    assert.deepEqual(await ensureEntryTicket(read), { ok: true, token: "token-1" });
    assert.equal(reads, 1);
  });

  it("keeps a failed read retryable instead of reporting the entry as ready", async () => {
    let reads = 0;
    const read = async () => {
      reads += 1;
      if (reads === 1) throw new ApiError(503, "DEPENDENCY_UNAVAILABLE", "服务暂不可用");
      return context("token-2");
    };

    const failed = await ensureEntryTicket(read);
    assert.equal(failed.ok, false);
    assert.deepEqual(await ensureEntryTicket(read), { ok: true, token: "token-2" });
    assert.equal(reads, 2);
  });

  it("fetches a new context when the cached ticket is expired or expires too soon", async () => {
    storeEntryTicket({
      csrf_token: "stale",
      expires_at: new Date(Date.now() - 1_000).toISOString(),
    });
    assert.equal(usableEntryTicket(), null);

    let reads = 0;
    const read = async () => {
      reads += 1;
      return context("fresh");
    };
    assert.deepEqual(await ensureEntryTicket(read), { ok: true, token: "fresh" });
    assert.equal(reads, 1);

    resetEntryContext();
    storeEntryTicket({
      csrf_token: "almost",
      expires_at: new Date(Date.now() + 10_000).toISOString(),
    });
    assert.equal(usableEntryTicket(), null, "the 30 second margin must force a refresh");
    assert.deepEqual(await ensureEntryTicket(read), { ok: true, token: "fresh" });
    assert.equal(reads, 2);
  });

  it("discards a read that completes after sign-out", async () => {
    const late = deferred<EntryContext>();
    const call = ensureEntryTicket(() => late.promise);

    resetEntryContext();
    late.resolve(context("late-token"));

    assert.equal((await call).ok, false);
    assert.equal(usableEntryTicket(), null);
  });

  it("forces a new read even while a usable ticket is cached", async () => {
    storeEntryTicket({ csrf_token: "cached", expires_at: FUTURE });
    assert.equal(usableEntryTicket()?.token, "cached");

    let reads = 0;
    const read = async () => {
      reads += 1;
      return context("renewed");
    };
    assert.deepEqual(await ensureEntryTicket(read, true), { ok: true, token: "renewed" });
    assert.equal(reads, 1);
  });
});

describe("sign-in retry policy", () => {
  it("repeats the same request once with a refreshed ticket after a stale CSRF rejection", async () => {
    let attempts = 0;
    const calls = live(
      async (force): Promise<EntryOutcome> => ({ ok: true, token: force ? "token-2" : "token-1" }),
      async () => {
        attempts += 1;
        if (attempts === 1) throw new ApiError(403, "CSRF_INVALID", "entry token is stale");
        return identity();
      },
    );

    const signed = await loginWithEntry(CREDENTIALS, "key-1", calls.value);

    assert.equal(signed.account.account_id, "7");
    assert.deepEqual(calls.ensured, [false, true]);
    assert.deepEqual(calls.posted, [
      { key: "key-1", token: "token-1" },
      { key: "key-1", token: "token-2" },
    ]);
  });

  it("does not retry a wrong password, rate limiting, a network failure or an unrelated 403", async () => {
    for (const failure of [
      new ApiError(401, "CREDENTIALS_INVALID", "邮箱或密码不正确。"),
      new ApiError(403, "ACTION_NOT_ALLOWED", "当前身份不能执行该操作。"),
      new ApiError(429, "RATE_LIMITED", "请求过于频繁。"),
      new ApiError(0, "NETWORK_UNAVAILABLE", "网络不可用。"),
    ]) {
      const calls = live(
        async () => ({ ok: true, token: "token-1" }),
        async () => {
          throw failure;
        },
      );

      await assert.rejects(
        () => loginWithEntry(CREDENTIALS, "key-2", calls.value),
        (error) => error === failure,
      );
      assert.equal(calls.posted.length, 1, `${failure.code} must not be retried`);
      assert.deepEqual(calls.ensured, [false]);
    }
  });

  it("returns the second stale rejection without a third request", async () => {
    const calls = live(
      async (force): Promise<EntryOutcome> => ({ ok: true, token: force ? "token-2" : "token-1" }),
      async () => {
        throw new ApiError(403, "CSRF_INVALID", "entry token is stale");
      },
    );

    await assert.rejects(
      () => loginWithEntry(CREDENTIALS, "key-3", calls.value),
      (error: unknown) => error instanceof ApiError && error.code === "CSRF_INVALID",
    );
    assert.deepEqual(calls.ensured, [false, true]);
    assert.equal(calls.posted.length, 2);
  });

  it("stops before the POST when the entry context cannot be read", async () => {
    const unavailable = new ApiError(503, "DEPENDENCY_UNAVAILABLE", "服务暂不可用");
    const calls = live(
      async () => ({ ok: false, error: unavailable }),
      async () => identity(),
    );

    await assert.rejects(
      () => loginWithEntry(CREDENTIALS, "key-4", calls.value),
      (error) => error === unavailable,
    );
    assert.equal(calls.posted.length, 0);
  });

  it("reports the refresh failure when the retry cannot obtain a ticket", async () => {
    const refreshFailure = new ApiError(503, "DEPENDENCY_UNAVAILABLE", "服务暂不可用");
    const calls = live(
      async (force): Promise<EntryOutcome> =>
        force ? { ok: false, error: refreshFailure } : { ok: true, token: "token-1" },
      async () => {
        throw new ApiError(403, "CSRF_INVALID", "entry token is stale");
      },
    );

    await assert.rejects(
      () => loginWithEntry(CREDENTIALS, "key-5", calls.value),
      (error) => error === refreshFailure,
    );
    assert.equal(calls.posted.length, 1);
  });
});
