package io.github.iy88.project1.casemanagement.application;

import io.github.iy88.project1.core.BanReleaseAttribution;
import io.github.iy88.project1.core.ExecutionContext;
import io.github.iy88.project1.core.BusinessError;
import io.github.iy88.project1.core.LockPlan;
import io.github.iy88.project1.core.ResourceRef;
import io.github.iy88.project1.core.WriteTransaction;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

/**
 * Cross-module ports owned by the case lifecycle. Implementations participate in the caller's
 * transaction and never commit; account, product, trade, conversation, file and notification
 * facts stay with their own modules.
 */
public final class CasePorts {
    private CasePorts() {
    }

    /** Validates report targets and projects their related accounts. */
    public interface Targets {
        /** Rejects unknown, missing, self or unauthorized targets with the named case errors. */
        void requireReportable(CaseCommands.Target target, long reporterAccountId);

        default void captureReportSnapshot(long caseId, CaseCommands.Target target) {}

        /** Accounts that may be inquired and disposed for this case. */
        Set<Long> relatedAccountIds(CaseRecords.Facts facts);

        default Map<Long, String> accountNames(Set<Long> ids) {
            return Map.of();
        }

        default Optional<ReportProduct> reportProduct(long caseId) {
            return Optional.empty();
        }

        default List<DispositionProduct> dispositionProducts(CaseRecords.Facts facts) {
            return List.of();
        }

        record DispositionProduct(long id, String title) {}

        record ReportProduct(long id, String title, String description) {}

        /** Buyer and seller of one trade, or an empty set when it does not exist. */
        Set<Long> tradeParties(long tradeId);

        /**
         * Read-only snapshot of the case's exact comment or evaluation target. The caller must have
         * checked that the reader is the case's current manager; this method never resolves another
         * case's content. A missing snapshot means the target is not a readable content target.
         */
        default Optional<TargetSnapshot> contentTarget(CaseRecords.Facts facts) {
            return Optional.empty();
        }

        record TargetSnapshot(String targetType, long targetId, long authorAccountId, Long parentId, Long contextId,
                              String body, String state, Instant createdAt, boolean removed) {
        }

        /**
         * Re-reads exactly the message that this case reports as its target. A message that is not
         * the reported target, or a branch/message identity that does not match the real row, is
         * {@code EVIDENCE_OUT_OF_SCOPE}; no arbitrary message id is ever read.
         */
        CaseRecords.ReferencedMessage requireReportedMessage(CaseRecords.Facts facts, String conversationKind,
                                                             long conversationId, long messageId);
    }

    /** Account-owned management qualification. */
    public interface Managers {
        /** Session and role check for reads and for the first claim candidate. */
        void requireManager(ExecutionContext context);

        /** Rechecks the current session and role under the account and Session locks. */
        void requireManagerForWrite(ExecutionContext context);
    }

    public interface Accounts {
        boolean exists(long accountId);

        boolean writeRestricted(long accountId);
    }

    @FunctionalInterface
    public interface Notifications {
        void create(WriteTransaction transaction, String eventType, String intentKey, ResourceRef source,
                    Set<Long> recipients, Map<String, String> params, Instant occurredAt);
    }

    /** Case thread capability implemented on top of the conversation module. */
    public interface Threads {
        long ensure(WriteTransaction transaction, long caseId, long relatedAccountId);

        CaseRecords.ThreadMessage append(WriteTransaction transaction, long caseId, long relatedAccountId,
                                         String messageKind, String senderKind, long senderAccountId, String body);

        void lock(WriteTransaction transaction, long conversationId);

        boolean archive(WriteTransaction transaction, long caseId, long relatedAccountId);

        OptionalLong findConversation(long caseId, long relatedAccountId);
    }

    /** Case evidence files, registered through the shared file service. */
    public interface EvidenceFiles {
        default Optional<String> contentType(long caseId, long fileId) {
            return Optional.empty();
        }

        void lockFile(long fileId);

        /** Registers each verified file against the case and returns the file reference ids. */
        List<Long> attach(WriteTransaction transaction, long caseId, long submitterId, List<Long> fileIds);
    }

    /**
     * Subject execution for decided enforcement items. The adapter owns the subject locks and
     * returns the named outcome; the case store persists the links in the same transaction.
     */
    public interface Enforcement {
        LockPlan plan(ExecutionContext context, long caseId, List<CaseRecords.EnforcementInstruction> instructions);

        /**
         * Composable row-lock callbacks for the actual candidate subjects of one decision batch,
         * unique by {@link LockPlan.Key} and free of account locks (the executor owns those). The
         * case use case merges the declared CASE callback, rejects keys beyond the prepared plan
         * through {@link LockPlan.Changed}, and acquires every key once in the public order. The
         * callbacks only lock rows and never mutate subject state.
         */
        default SubjectPlan lockCallbacks(ExecutionContext context, long caseId,
                                          List<CaseRecords.EnforcementInstruction> instructions) {
            return SubjectPlan.empty();
        }

        List<CaseRecords.EnforcementOutcome> execute(WriteTransaction transaction, ExecutionContext context,
                                                     long caseId, String reason, String basisRef,
                                                     List<CaseRecords.EnforcementInstruction> instructions,
                                                     Instant occurredAt);

        /** Reverses the original ban under a verified, server-side authorization. */
        default List<CaseRecords.EnforcementOutcome> reverseBan(WriteTransaction transaction,
                                                                CaseRecords.Enforcement recorded,
                                                                BanReleaseAttribution release, String basisRef,
                                                                String reason, Instant occurredAt) {
            throw new BusinessError("DEPENDENCY_UNAVAILABLE", 503, "账户封禁解除尚未启用");
        }

        /** Reverses one recorded enforcement for an appeal or an explicit lift. */
        default List<CaseRecords.EnforcementOutcome> reverse(WriteTransaction transaction,
                                                             ExecutionContext context, long caseId,
                                                             CaseRecords.Enforcement recorded, String resolution,
                                                             String basisRef, String reason, Instant occurredAt) {
            throw new BusinessError("DEPENDENCY_UNAVAILABLE", 503, "撤销或调整须由处置执行提供");
        }

        /**
         * Locks required by {@link #reverse}. The case lock is added by the caller; adapters add
         * subject locks in the public order so a reversal composes with the write transaction.
         */
        default LockPlan reversePlan(ExecutionContext context, long caseId, CaseRecords.Enforcement recorded,
                                     String resolution) {
            return new LockPlan(Map.of(), Set.of());
        }

        /**
         * Row-lock callbacks for {@link #reverse}, using the same rule as
         * {@link #lockCallbacks}. A reversal without a callback cannot compose with the ordered
         * write transaction and must fail closed before any state changes.
         */
        default SubjectPlan reverseLockCallbacks(ExecutionContext context, long caseId,
                                                 CaseRecords.Enforcement recorded, String resolution) {
            return SubjectPlan.empty();
        }
    }
}
