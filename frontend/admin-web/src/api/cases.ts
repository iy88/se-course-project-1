/* Shared case workbench query (API-COM-QUERY-004). */
import type { components } from "../../../shared/api-types";
import { request } from "./http";
import type { ManagementTodoPage, TodoKind, WorkbenchOwnership } from "./contracts";

export interface CaseQueueQuery {
  ownership: WorkbenchOwnership;
  kind: TodoKind;
  keyword?: string;
  page: number;
  page_size: number;
}

/** Four ownership scopes, type filter, keyword and paging are all applied before paging. */
export function listCaseQueue(
  query: CaseQueueQuery,
  signal?: AbortSignal,
): Promise<ManagementTodoPage> {
  return request<ManagementTodoPage>("GET", "/management/todos", {
    query: {
      ownership: query.ownership,
      kind: query.kind,
      keyword: query.keyword?.trim() || undefined,
      page: query.page,
      page_size: query.page_size,
    },
    signal,
  });
}

export interface ManagementCaseThread {
  conversation_kind: "case";
  conversation_id: string;
  related_account_id: string;
}

/** One active original execution that the assigned manager may revoke or adjust. */
export interface AppealableEnforcement {
  enforcement_id: string;
  action: string;
  target_type: string;
  target_id: string;
}

export interface PendingCaseAppeal {
  appeal_action_id: string;
  related_account_id: string;
  submitted_at: string;
  original_enforcements?: AppealableEnforcement[];
  thread: Pick<ManagementCaseThread, "conversation_kind" | "conversation_id">;
}

export interface ReportedMessageReference {
  conversation_kind: "chat" | "trade" | "case";
  conversation_id: string;
  message_id: string;
}

export interface CaseMessageEvidence {
  evidence_id: string;
  message: {
    message_id: string;
    sender_account_id?: string | null;
    created_at: string;
    body: string;
  };
}

export interface CaseRelatedAccount {
  account_id: string;
  display_name: string | null;
  reporter: boolean;
  eligible: boolean;
}

export interface ManagementCaseDetail {
  case_id: string;
  case_type: "report" | "dispute" | "exception";
  case_status: "pending" | "claimed" | "decided";
  decision_kind: CaseDecision | null;
  reported_reason?: string | null;
  reason_text?: string | null;
  archived_at: string | null;
  public_result_at: string | null;
  available_actions?: string[];
  related_accounts?: CaseRelatedAccount[];
  disposition_targets?: {
    target_type: string;
    target_id: string;
    products: { id: string; title: string }[];
  };
  reported_object?: {
    target_type: "account" | "product" | "comment" | "evaluation" | "message" | "trade";
    target_id: string;
    product?: { id: string; title: string; description: string };
  };
  /** Manager-only projection of the exact comment/evaluation target of this case. */
  target?: {
    target_type: "comment" | "evaluation";
    target_id: string;
    author_account_id: string;
    parent_id?: string | null;
    context_id?: string;
    body: string | null;
    state: string;
    created_at: string | null;
    removed: boolean;
  } | null;
  threads?: ManagementCaseThread[];
  pending_appeals?: PendingCaseAppeal[];
  reported_message?: ReportedMessageReference;
  decision_basis_actions?: {
    action_id: string;
    action_kind: string;
    occurred_at: string;
    note: string | null;
  }[];
  evidence?: {
    evidence_id: string;
    evidence_kind?: "submitter_attachment" | "platform_record";
    file_id: string | null;
    decision_basis?: boolean;
    submitted_at?: string;
    content_type?: string;
  }[];
  actions: {
    action_id?: string;
    message_id?: string;
    related_account_id?: string;
    action_kind: string;
    occurred_at: string;
    actor_kind: string;
  }[];
  enforcements: components["schemas"]["CaseEnforcementView"][];
}

export interface LiftEnforcementResult {
  enforcement_id: string;
  lifted_at: string;
  lifted_by: string;
  restored_scope: string[];
  remaining_restrictions: string[];
}

export type CaseDecision = "no_action" | "not_actionable" | "violation";
export interface CaseEnforcementInput {
  action: string;
  target_type: string;
  target_id: string;
  expected_result?: string;
  duration_days?: number | null;
}

export interface CaseThreadPage {
  items: {
    case_message_id: string;
    seq: number;
    message_kind: string;
    body: string;
    sender: {
      account_id: string | null;
      display_name: string;
      sender_kind: string | null;
    };
    created_at: string;
  }[];
  next_before_seq: number | null;
}

export function readCase(caseId: string, signal?: AbortSignal): Promise<ManagementCaseDetail> {
  return request("GET", `/cases/${encodeURIComponent(caseId)}`, { signal });
}

export interface CaseTradeHistory {
  trade_id: string;
  agreement_history: components["schemas"]["Agreement"][];
  confirmation_history: (components["schemas"]["Confirmation"] & {
    invalidated_at: string | null;
    invalidation_reason: string | null;
  })[];
}

export function readCaseTradeHistory(
  caseId: string,
  signal: AbortSignal,
): Promise<CaseTradeHistory> {
  return request("GET", `/admin/cases/${encodeURIComponent(caseId)}/trade-history`, { signal });
}

/** Same-origin read route for one verified case evidence attachment. */
export function caseEvidenceFileHref(caseId: string, evidenceId: string): string {
  return `/api/v1/admin/cases/${encodeURIComponent(caseId)}/evidence/${encodeURIComponent(evidenceId)}/file`;
}

export function citeReportedMessage(
  caseId: string,
  reference: ReportedMessageReference,
  idempotencyKey: string,
): Promise<{ evidence_id: string }> {
  return request("POST", `/admin/cases/${encodeURIComponent(caseId)}/evidence`, {
    body: reference,
    idempotencyKey,
  });
}

export function readCaseMessageEvidence(
  caseId: string,
  evidenceId: string,
): Promise<CaseMessageEvidence> {
  return request(
    "GET",
    `/admin/cases/${encodeURIComponent(caseId)}/evidence/${encodeURIComponent(evidenceId)}`,
  );
}

export function readCaseThread(
  conversationId: string,
  beforeSeq?: number,
  signal?: AbortSignal,
): Promise<CaseThreadPage> {
  return request("GET", `/conversations/case/${encodeURIComponent(conversationId)}/messages`, {
    query: { before_seq: beforeSeq, limit: 20 },
    signal,
  });
}

export interface CaseManagementWrites {
  inquiries: { peer_account_id: string; scope_text: string };
  decisions: {
    decision_kind: CaseDecision;
    reason: string;
    basis_refs: string[];
    enforcements: CaseEnforcementInput[];
  };
  close: undefined;
  "publish-result": { public_summary: string; public_reason: string };
}

export type AppealResolution = "uphold" | "revoke" | "adjust";

/** Replacement item uses the same fields as an API-CASE-007 decision enforcement. */
export type CaseReplacementEnforcement = CaseEnforcementInput;

/**
 * Resolves one pending appeal. A revoke or adjust names the manager-selected original execution;
 * only an adjust carries a concrete replacement list.
 */
export function resolveCaseAppeal(
  caseId: string,
  appeal: PendingCaseAppeal,
  resolution: AppealResolution,
  originalEnforcementId: string | null,
  replacementEnforcements: CaseReplacementEnforcement[],
  body: string,
  basisRefs: string[] | string,
  idempotencyKey: string,
): Promise<unknown> {
  const payload: Record<string, unknown> = {
    thread: appeal.thread,
    message_kind: "manager_reply",
    appeal_action_id: appeal.appeal_action_id,
    resolution,
    body,
    ...(typeof basisRefs === "string" ? { basis_ref: basisRefs } : { basis_refs: basisRefs }),
  };
  if (resolution !== "uphold") {
    payload.original_enforcement_id = originalEnforcementId;
  }
  if (resolution === "adjust") {
    payload.replacement_enforcements = replacementEnforcements;
  }
  return request("POST", `/cases/${encodeURIComponent(caseId)}/messages`, {
    body: payload,
    idempotencyKey,
  });
}

/** Compatibility wrapper for the existing uphold-only appeal action. */
export function upholdCaseAppeal(
  caseId: string,
  appeal: PendingCaseAppeal,
  body: string,
  basisRef: string,
  idempotencyKey: string,
): Promise<unknown> {
  return resolveCaseAppeal(caseId, appeal, "uphold", null, [], body, basisRef, idempotencyKey);
}

export function writeCase<T extends keyof CaseManagementWrites>(
  caseId: string,
  operation: T,
  body: CaseManagementWrites[T],
  idempotencyKey: string,
): Promise<unknown> {
  return request("POST", `/admin/cases/${encodeURIComponent(caseId)}/${operation}`, {
    body,
    idempotencyKey,
  });
}

/** API-CASE-008: explicitly lifts one applied enforcement of the current manager's case. */
export function liftCaseEnforcement(
  caseId: string,
  enforcementId: string,
  reason: string,
  idempotencyKey: string,
): Promise<LiftEnforcementResult> {
  return request(
    "POST",
    `/admin/cases/${encodeURIComponent(caseId)}/enforcements/${encodeURIComponent(enforcementId)}/lift`,
    { body: { reason }, idempotencyKey },
  );
}

export interface CaseProductSnapshot {
  title: string;
  description: string;
  price_cents: number;
  updated_at: string;
}

export function readCaseProductSnapshot(caseId: string, productId: string, signal: AbortSignal) {
  return request<CaseProductSnapshot>("GET", `/products/${encodeURIComponent(productId)}`, {
    query: { case_id: caseId },
    signal,
  });
}
