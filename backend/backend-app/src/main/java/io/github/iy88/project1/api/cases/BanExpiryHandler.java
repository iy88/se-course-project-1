package io.github.iy88.project1.api.cases;

import io.github.iy88.project1.account.application.AccountRestrictions;
import io.github.iy88.project1.casemanagement.application.CaseApplication;
import io.github.iy88.project1.casemanagement.application.CaseRecords;
import io.github.iy88.project1.casemanagement.persistence.CaseLifecycleStore;
import io.github.iy88.project1.core.BanReleaseAttribution;
import io.github.iy88.project1.core.BusinessError;
import io.github.iy88.project1.core.ExecutionContext;
import io.github.iy88.project1.core.LockPlan;
import io.github.iy88.project1.core.ResourceRef;
import io.github.iy88.project1.core.WriteTransaction;
import io.github.iy88.project1.messaging.TaskHandler;
import io.github.iy88.project1.messaging.TaskSchedules;
import java.time.Instant;
import java.time.OffsetDateTime;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Executes the original authorization. The task locates an execution, never an acting account. */
@Component
@Profile("infrastructure & !dependency-probe & !file-probe")
final class BanExpiryHandler implements TaskHandler {
    private static final String KIND = BanReleaseAttribution.EXPIRY_KIND;
    private final AccountRestrictions accounts;
    private final CaseLifecycleStore cases;
    private final CaseApplication application;
    private final JdbcClient jdbc;

    BanExpiryHandler(AccountRestrictions accounts, CaseLifecycleStore cases, CaseApplication application,
                     JdbcClient jdbc) {
        this.accounts = accounts;
        this.cases = cases;
        this.application = application;
        this.jdbc = jdbc;
    }

    static TaskSchedules.Spec schedule(long banId, String enforcementId, Instant due) {
        return new TaskSchedules.Spec(KIND, new ResourceRef("account_ban", banId), "account_ban:" + banId,
                enforcementId, due, "1");
    }

    @Override
    public String kind() {
        return KIND;
    }

    @Override
    public LockPlan prepare(ExecutionContext context, TaskSchedules.Task task) {
        var original = original(task, source(task));
        return application.releasePlan(context, original.caseId(), original.enforcementId());
    }

    @Override
    public void lockAndQualify(WriteTransaction transaction, TaskSchedules.Task task) {
        var ban = source(task);
        application.lockForExpiry(transaction, original(task, ban));
        var locked = accounts.lockForExpiry(transaction, ban.accountId(), ban.id());
        transaction.requireLocked(CaseLifecycleStore.lockKey(locked.caseId()));
        original(task, locked);
    }

    @Override
    public boolean isApplicable(TaskSchedules.Task task) {
        // A manual lift completes the delivery successfully instead of cancelling it.
        return true;
    }

    @Override
    public void execute(WriteTransaction transaction, TaskSchedules.Task task) {
        var key = TaskSchedules.key(task.id());
        transaction.requireLocked(key);
        var ban = source(task);
        var recorded = original(task, ban);
        if (!ban.active()) {
            if (!ban.releasedAt().equals(recorded.liftedAt())) {
                throw mismatch();
            }
            return;
        }
        if (recorded.liftedAt() != null || !task.spec().dueAt().equals(ban.expiresAt())) {
            throw mismatch();
        }
        var now = jdbc.sql("select clock_timestamp()").query(OffsetDateTime.class).single().toInstant();
        if (now.isBefore(ban.expiresAt())) {
            throw new BusinessError("BAN_NOT_DUE", 409, "封禁尚未到期");
        }
        var release = new BanReleaseAttribution(ban.caseId(), ban.accountId(), ban.id(),
                BanReleaseAttribution.Trigger.EXPIRY, ban.appliedBy());
        application.expire(transaction, recorded, release, key, ban.expiresAt(), now);
    }

    private AccountRestrictions.Ban source(TaskSchedules.Task task) {
        var spec = task.spec();
        long id = spec.source().id();
        if (!schedule(id, spec.sourceVersion(), spec.dueAt()).equals(spec)) {
            throw mismatch();
        }
        return accounts.find(id).orElseThrow(BanExpiryHandler::mismatch);
    }

    private CaseRecords.Enforcement original(TaskSchedules.Task task, AccountRestrictions.Ban ban) {
        return cases.enforcement(ban.caseId(), task.spec().sourceVersion())
                .filter(item -> "restrict_account".equals(item.action()) && "applied".equals(item.resultStatus())
                        && "account".equals(item.targetType()) && item.targetId() == ban.accountId()
                        && "account_restriction".equals(item.resultType()) && Long.valueOf(ban.id()).equals(item.resultId())
                        && item.requestedBy() == ban.appliedBy())
                .orElseThrow(BanExpiryHandler::mismatch);
    }

    private static BusinessError mismatch() {
        return new BusinessError("BAN_EXPIRY_MISMATCH", 409, "封禁到期任务与原处置不匹配");
    }
}
