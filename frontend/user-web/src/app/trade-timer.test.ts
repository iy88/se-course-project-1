/*
 * The suspended timer is reported with `paused: true` and `active: false`; it must not
 * collapse into the "no timer" state.
 */
import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { tradeTimerState } from "./trade-timer";

function wait(active: boolean, paused: boolean) {
  return { active, paused, remaining_seconds: 604800 };
}

describe("trade confirmation timer", () => {
  it("keeps a suspended timer distinct from a missing one", () => {
    assert.equal(tradeTimerState(wait(false, true)), "paused");
  });

  it("reports a running wait as running", () => {
    assert.equal(tradeTimerState(wait(true, false)), "running");
  });

  it("reports an ended or absent wait as no timer", () => {
    assert.equal(tradeTimerState(wait(false, false)), "none");
    assert.equal(tradeTimerState(null), "none");
    assert.equal(tradeTimerState(undefined), "none");
  });
});
