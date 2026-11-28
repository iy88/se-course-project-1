package io.github.iy88.project1.maintenance;

import java.sql.SQLException;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** Historical inbox rows for the demo fixtures, using the application's notification contracts. */
final class SeedNotifications {
    private SeedNotifications() {
    }

    static void insert(SeedDatabase database, SeedOutcome outcome, long recipient, String key,
                       String event, UUID businessEventId, String source, long sourceId, String template,
                       Map<String, String> params, Instant at, boolean read) throws SQLException {
        String displayParams = params.entrySet().stream()
                .map(entry -> SeedSupport.jsonString(entry.getKey()) + ":" + SeedSupport.jsonString(entry.getValue()))
                .collect(Collectors.joining(",", "{", "}"));
        Instant readAt = read ? at.plusSeconds(60) : null;
        // Seed writes historical records without starting application services or publishing live events.
        long id = database.insert("""
                insert into notification (recipient_account_id, intent_key, event_type, business_event_id,
                    source_type, source_id, template_key, template_version, display_params,
                    occurred_at, created_at, read_at)
                values (?, ?, ?, ?, ?, ?, ?, '1', ?::jsonb, ?, ?, ?)
                returning notification_id
                """, recipient, key, event, businessEventId, source, sourceId, template, displayParams, at, at, readAt);
        outcome.notifications.add(new SeedOutcome.NotificationRef(id, recipient, key, event, businessEventId,
                source, sourceId, template, displayParams, read));
    }

    static void management(SeedDatabase database, SeedOutcome outcome, long caseId, String kind, String occurrence,
                           Map<String, String> params, Instant at, boolean read) throws SQLException {
        String event = "management.case_" + kind;
        insert(database, outcome, outcome.managerId, "management:case:" + caseId + ":" + occurrence,
                event, null, "case", caseId, event, params, at, read);
    }

    static void caseNotice(SeedDatabase database, SeedOutcome outcome, long recipient, long caseId, String suffix,
                           String event, String template, String reason, Instant at, boolean read) throws SQLException {
        String id = Long.toString(caseId);
        var params = reason == null ? Map.of("case_id", id) : Map.of("case_id", id, "reason", reason);
        insert(database, outcome, recipient, "case:" + id + ":" + suffix,
                event, null, "case", caseId, template, params, at, read);
    }

    static void trade(SeedDatabase database, SeedOutcome outcome, long recipient, long tradeId, String event,
                      UUID eventId, Instant at, boolean read) throws SQLException {
        insert(database, outcome, recipient, event + ":" + eventId, event, eventId,
                "trade", tradeId, event, Map.of("trade_id", Long.toString(tradeId)), at, read);
    }
}
