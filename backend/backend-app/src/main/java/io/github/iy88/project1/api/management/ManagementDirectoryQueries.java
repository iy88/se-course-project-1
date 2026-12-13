package io.github.iy88.project1.api.management;

import io.github.iy88.project1.account.application.ManagementAccountDirectory;
import io.github.iy88.project1.core.BusinessError;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Composes the two CHG-028 management reads inside one short repeatable-read snapshot.
 *
 * <p>Account facts stay owned by the account module. The ban-case list additionally needs the case
 * claim, which the case module owns, so this aggregation layer joins the persisted restriction rows
 * with the case rows in a single statement. The authorization scope (a manager-role caller and a
 * case claimed by that manager) is part of the query predicate, so the count and the page always
 * describe the same authorized set and no claimed-by-another-manager row can reach the projection.
 */
@Service
@Profile("infrastructure & !dependency-probe & !file-probe")
public class ManagementDirectoryQueries {
    private final JdbcClient jdbc;
    private final ManagementAccountDirectory accounts;

    public ManagementDirectoryQueries(JdbcClient jdbc, ManagementAccountDirectory accounts) {
        this.jdbc = jdbc;
        this.accounts = accounts;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public UserPage users(long managerId, String keyword, int page, int pageSize) {
        var asOf = asOf();
        var found = accounts.users(managerId, keyword, page, pageSize, asOf);
        return new UserPage(found.items(), page, pageSize, found.total(), asOf.toInstant());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BanCasePage banCases(long managerId, long accountId, String status, int page, int pageSize) {
        var filter = Status.parse(status);
        // The role check precedes every read so a non-manager cannot probe accounts or cases.
        accounts.requireManager(managerId);
        var asOf = asOf();
        if (!accounts.exists(accountId)) {
            throw new BusinessError("RESOURCE_NOT_VISIBLE", 404, "账户不存在或不可见");
        }
        String from = """
                 from account_ban b
                 join moderation_case c on c.id = b.case_id
                where b.account_id = :account_id
                  and b.applied_at <= :as_of
                  and c.case_type <> 'product_review'
                  and c.claimed_manager_id = :manager_id
                """ + filter.predicate();
        long total = jdbc.sql("select count(*)" + from)
                .param("account_id", accountId).param("as_of", asOf).param("manager_id", managerId)
                .query(Long.class).single();
        List<BanCaseRow> items = jdbc.sql("""
                        select b.ban_id, b.case_id, b.applied_at, b.released_at
                        """ + from + " order by b.applied_at desc, b.ban_id desc limit :limit offset :offset")
                .param("account_id", accountId).param("as_of", asOf).param("manager_id", managerId)
                .param("limit", pageSize).param("offset", (long) (page - 1) * pageSize)
                .query((row, index) -> {
                    OffsetDateTime releasedAt = row.getObject("released_at", OffsetDateTime.class);
                    return new BanCaseRow(Long.toString(row.getLong("ban_id")),
                            Long.toString(row.getLong("case_id")),
                            releasedAt == null ? Status.ACTIVE.value : Status.RELEASED.value,
                            row.getObject("applied_at", OffsetDateTime.class).toInstant(),
                            releasedAt == null ? null : releasedAt.toInstant());
                }).list();
        return new BanCasePage(items, page, pageSize, total, asOf.toInstant());
    }

    private OffsetDateTime asOf() {
        return jdbc.sql("select transaction_timestamp()").query(OffsetDateTime.class).single();
    }

    public record UserPage(List<ManagementAccountDirectory.UserRow> items, int page, int pageSize, long total,
                           Instant asOf) {
        public UserPage {
            items = List.copyOf(items);
        }
    }

    /** One restriction source of the target account, restricted to the claimant's own cases. */
    public record BanCaseRow(String banId, String caseId, String status, Instant appliedAt, Instant releasedAt) {
    }

    public record BanCasePage(List<BanCaseRow> items, int page, int pageSize, long total, Instant asOf) {
        public BanCasePage {
            items = List.copyOf(items);
        }
    }

    /** Restriction state selection; any other value is an input error. */
    enum Status {
        ALL("all", ""),
        ACTIVE("active", " and b.released_at is null"),
        RELEASED("released", " and b.released_at is not null");

        private final String value;
        private final String predicate;

        Status(String value, String predicate) {
            this.value = value;
            this.predicate = predicate;
        }

        String predicate() {
            return predicate;
        }

        static Status parse(String raw) {
            if (raw == null || raw.isBlank() || ALL.value.equals(raw)) {
                return ALL;
            }
            for (Status status : values()) {
                if (status.value.equals(raw)) {
                    return status;
                }
            }
            throw new BusinessError("INPUT_INVALID", 422, "status 取值无效");
        }
    }
}
