/*
 * Confirmation-timer state for the trade detail.
 *
 * The server reports a suspended timer as `paused: true` with `active: false`, so the
 * flags are mutually exclusive. Reading `active` first would show a suspended timer as
 * "no timer" and lose the remaining time.
 */
import type { TradeWait } from "../api/trade-contracts";

export type TradeTimerState = "running" | "paused" | "none";

export function tradeTimerState(wait: TradeWait | null | undefined): TradeTimerState {
  if (!wait) return "none";
  if (wait.paused) return "paused";
  if (wait.active) return "running";
  return "none";
}
