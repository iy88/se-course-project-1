package io.github.iy88.project1.account.application;

import io.github.iy88.project1.account.persistence.AccountRepository;
import io.github.iy88.project1.core.BusinessError;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Management account directory for CHG-028.
 *
 * <p>The account module owns the account and ban facts, so the projection lives here and the
 * aggregation layer only composes it. The keyword is classified once and the same predicate drives
 * both the count and the page, so authorization-independent filtering never happens after paging.
 * Every value is a bound parameter and the display-name comparison is a literal substring, which
 * keeps {@code %} and {@code _} as data instead of LIKE wildcards.
 */
@Service
@Profile("infrastructure")
public class ManagementAccountDirectory {
    private static final String MANAGER_ROLE = "manager";

    /** Current effectiveness of one account restriction at the read snapshot. */
    private static final String BANNED = """
            exists (select 1 from account_ban b
                     where b.account_id = a.account_id
                       and b.applied_at <= :as_of
                       and (b.released_at is null or b.released_at > :as_of))
            """;

    private static final String ROWS = "select a.account_id, a.display_name, " + BANNED
            + " as is_banned from account a";

    private final JdbcClient jdbc;
    private final AccountRepository accounts;
    private final AccountAvatarService avatars;

    public ManagementAccountDirectory(JdbcClient jdbc, AccountRepository accounts, AccountAvatarService avatars) {
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.avatars = avatars;
    }

    /** Rejects every caller without the platform manager role before any directory read. */
    public void requireManager(long managerId) {
        if (!accounts.existsByIdAndRole(managerId, MANAGER_ROLE)) {
            throw new BusinessError("ACTION_NOT_ALLOWED", 403, "当前账户无管理资格");
        }
    }

    public boolean exists(long accountId) {
        return accounts.findById(accountId).isPresent();
    }

    public UserPage users(long managerId, String keyword, int page, int pageSize, OffsetDateTime asOf) {
        Objects.requireNonNull(asOf);
        requireManager(managerId);
        var filter = KeywordFilter.parse(keyword);
        String where = filter.active() ? " where " + filter.predicate() : "";

        long total = bindFilter(jdbc.sql("select count(*) from account a" + where), filter)
                .query(Long.class).single();

        var rows = bindFilter(jdbc.sql(ROWS + where + " order by a.account_id limit :limit offset :offset"),
                filter)
                .param("as_of", asOf)
                .param("limit", pageSize)
                .param("offset", (long) (page - 1) * pageSize);
        List<RawRow> found = rows.query((row, index) -> new RawRow(row.getLong("account_id"),
                row.getString("display_name"), row.getBoolean("is_banned"))).list();
        var urls = avatars.currentUrls(found.stream().map(RawRow::accountId).toList());
        List<UserRow> items = found.stream()
                .map(row -> new UserRow(Long.toString(row.accountId()), row.displayName(),
                        urls.get(row.accountId()), row.banned()))
                .toList();
        return new UserPage(items, total);
    }

    /** Binds only the parameters that appear in the keyword predicate. */
    private static JdbcClient.StatementSpec bindFilter(JdbcClient.StatementSpec statement,
                                                       KeywordFilter filter) {
        return switch (filter.kind()) {
            case NONE -> statement;
            case ACCOUNT_ID -> statement.param("account_id", filter.accountId());
            case DISPLAY_NAME -> statement.param("display_name", filter.text());
        };
    }

    /**
     * One account row of the management directory: the identifier and display name only, plus the
     * current restriction state. Contact details are never part of this projection.
     */
    public record UserRow(String accountId, String displayName, String avatarUrl, boolean isBanned) {
    }

    public record UserPage(List<UserRow> items, long total) {
        public UserPage {
            items = List.copyOf(items);
        }
    }

    private record RawRow(long accountId, String displayName, boolean banned) {
    }

    /**
     * Classified search input. A trimmed all-decimal keyword matches the account identifier exactly;
     * an identifier above the backend range cannot match any row; every other keyword is a literal
     * case-insensitive substring of the display name.
     */
    record KeywordFilter(Kind kind, long accountId, String text) {
        enum Kind { NONE, ACCOUNT_ID, DISPLAY_NAME }

        static KeywordFilter parse(String raw) {
            String trimmed = raw == null ? "" : raw.trim();
            if (trimmed.isEmpty()) {
                return new KeywordFilter(Kind.NONE, 0L, null);
            }
            if (decimal(trimmed)) {
                return new KeywordFilter(Kind.ACCOUNT_ID, accountId(trimmed), null);
            }
            return new KeywordFilter(Kind.DISPLAY_NAME, 0L, trimmed.toLowerCase(Locale.ROOT));
        }

        boolean active() {
            return kind != Kind.NONE;
        }

        String predicate() {
            return switch (kind) {
                case NONE -> "true";
                case ACCOUNT_ID -> "a.account_id = :account_id";
                // strpos keeps % and _ literal; lower() makes the comparison case-insensitive.
                case DISPLAY_NAME -> "strpos(lower(a.display_name), :display_name) > 0";
            };
        }

        private static boolean decimal(String value) {
            for (int index = 0; index < value.length(); index++) {
                char character = value.charAt(index);
                if (character < '0' || character > '9') {
                    return false;
                }
            }
            return true;
        }

        /** An out-of-range identifier maps to zero, which no generated account identifier uses. */
        private static long accountId(String value) {
            try {
                return Long.parseLong(value);
            } catch (NumberFormatException overflow) {
                return 0L;
            }
        }
    }
}
