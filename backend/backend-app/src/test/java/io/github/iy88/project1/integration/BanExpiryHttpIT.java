package io.github.iy88.project1.integration;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.iy88.project1.core.BanReleaseAttribution;
import io.github.iy88.project1.core.BusinessError;
import io.github.iy88.project1.core.WriteTransaction;
import io.github.iy88.project1.integration.HttpItSupport.Session;
import io.github.iy88.project1.messaging.DeliverySettings;
import io.github.iy88.project1.messaging.TaskSchedules;
import io.github.iy88.project1.messaging.TaskStream;
import io.github.iy88.project1.messaging.TaskWorker;
import io.github.iy88.project1.product.application.ProductDisplayRestrictions;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

class BanExpiryHttpIT {
    private static final String KIND = "account.ban_expiry";
    private static HttpItSupport http;
    private static JdbcClient db;
    private static TaskWorker worker;
    private static Session manager;
    private static Session buyer;
    private static long category;
    private Session seller;
    private long account;
    private long caseId;
    private String decisionPath;
    private String detailPath;

    @BeforeAll
    static void start() throws Exception {
        http = HttpItSupport.start("expiry", Failures.class);
        db = http.db;
        worker = http.app.getBean(TaskWorker.class);
        manager = http.account("manager", "manager");
        buyer = http.account("buyer", "user");
        category = http.post(manager, "/admin/categories", """
                {"name":"Expiry %s"}
                """.formatted(http.key().substring(0, 8)), 201).path("id").asLong();
    }

    @AfterAll
    static void stop() {
        if (http != null) http.close();
    }

    @BeforeEach
    void setup() throws Exception {
        seller = http.account("seller-" + http.key().substring(0, 8), "user");
        account = http.accountId(seller);
        claim(buyer);
    }

    private void claim(Session reporter) throws Exception {
        caseId = http.post(reporter, "/cases", """
                {"target":{"target_type":"account","target_id":"%d"},"reason":"fixture"}
                """.formatted(account), 201).path("case_id").asLong();
        detailPath = "/cases/" + caseId;
        http.post(manager, "/admin" + detailPath + "/claim", null, 200);
        decisionPath = "/admin" + detailPath + "/decisions";
    }

    private String item(String fields) {
        return """
                {"action":"restrict_account","target_type":"account","target_id":"%d"%s}
                """.formatted(account, fields);
    }

    private String decision(String items) {
        return """
                {"decision_kind":"violation","reason":"fixture","basis_refs":[],"enforcements":[%s]}
                """.formatted(items);
    }

    private TaskSchedules.Ready task() {
        return new TaskSchedules.Ready(db.sql("""
                select t.task_id from task_schedule t join account_ban b on b.ban_id = t.source_id
                 where b.case_id = ? and b.released_at is null and t.task_kind = 'account.ban_expiry'
                   and t.source_type = 'account_ban' and t.trigger_key = 'account_ban:' || b.ban_id
                   and b.expires_at = t.due_at
                """).param(caseId).query(UUID.class).single(), KIND);
    }

    private TaskSchedules.Ready timed() throws Exception {
        http.post(manager, decisionPath, decision(item(",\"duration_days\":1")), 201);
        return task();
    }

    private void due(TaskSchedules.Ready task) {
        db.sql("""
                update account_ban set applied_at = now() - interval '2 days', expires_at = now() - interval '1 day'
                where ban_id = (select source_id from task_schedule where task_id = ?)
                """).param(task.id()).update();
        db.sql("""
                update task_schedule t set due_at = b.expires_at, next_attempt_at = b.expires_at
                from account_ban b where b.ban_id = t.source_id and t.task_id = ?
                """).param(task.id()).update();
    }

    private JsonNode ban() throws Exception {
        return http.get(manager, detailPath, 200).at("/enforcements/0");
    }

    private String liftPath() throws Exception {
        return "/admin" + detailPath + "/enforcements/" + ban().path("enforcement_id").asString() + "/lift";
    }

    private void invalid(String path, String template) throws Exception {
        for (String value : List.of("0", "-1", "1.0", "1.5", "\"1\"", "true", "2147483648", "3000000")) {
            var error = http.post(manager, path, template.replace("ITEM", item(",\"duration_days\":" + value)), 422);
            assertThat(error.at("/error/code").asString()).isEqualTo("INPUT_INVALID");
        }
        for (String field : List.of("expires_at", "authorizer_account_id", "applied_by", "released_by")) {
            http.post(manager, path, template.replace("ITEM", item(",\"" + field + "\":\"1\"")), 422);
        }
        http.post(manager, path, template.replace("ITEM", item(",\"duration_days\":1")
                .replace("restrict_account", "restore_display")), 422);
    }

    @Test
    void compatibleDigestsAndAnAdjustmentWithANewDeadline() throws Exception {
        invalid(decisionPath, decision("ITEM"));
        var key = http.key();
        var permanent = http.write(manager, "POST", decisionPath, decision(item("")), 201, key);
        assertThat(http.write(manager, "POST", decisionPath, decision(item(",\"duration_days\":null")), 201, key))
                .isEqualTo(permanent);
        assertThat(http.write(manager, "POST", decisionPath, decision(item(",\"duration_days\":1")), 409, key)
                .at("/error/code").asString()).isEqualTo("IDEMPOTENCY_PAYLOAD_CONFLICT");
        assertThat(ban().path("expires_at").isNull()).isTrue();
        String adjust = adjustment();
        var path = detailPath + "/messages";
        invalid(path, adjust);
        var days = ChronoUnit.DAYS.between(LocalDate.now(ZoneOffset.UTC), LocalDate.of(9999, 12, 31));
        String timed = adjust.replace("ITEM", item(",\"duration_days\":" + days));
        key = http.key();
        var result = http.write(manager, "POST", path, timed, 201, key);
        assertThat(http.write(manager, "POST", path, timed, 201, key)).isEqualTo(result);
        http.write(manager, "POST", path, adjust.replace("ITEM", item(",\"duration_days\":1")), 409, key);
        assertThat(ban().path("release_trigger").asString()).isEqualTo("manual");
        assertThat(http.get(manager, detailPath, 200).at("/enforcements/2/expires_at").asString())
                .startsWith("9999-12-31");
        var task = task();
        due(task);
        worker.run(task);
        completed(task, "expiry");
    }

    private String adjustment() throws Exception {
        var detail = http.get(seller, detailPath, 200);
        assertThat(detail.toString()).doesNotContain("authorizer_account_id", "release_trigger", "applied_at");
        var thread = detail.path("thread");
        var appeal = http.post(seller, detailPath + "/messages", """
                {"thread":%s,"message_kind":"appeal","body":"appeal"}
                """.formatted(thread), 201);
        return """
                {"thread":%s,"message_kind":"manager_reply","body":"adjust","resolution":"adjust",
                 "appeal_action_id":"%s","basis_ref":"case:%d","original_enforcement_id":"%s",
                 "replacement_enforcements":[ITEM]}
                """.formatted(thread, appeal.path("case_action_id").asString(), caseId,
                ban().path("enforcement_id").asString());
    }

    @Test
    void lastLegalDayAndPermanentReplacementReplay() throws Exception {
        var days = ChronoUnit.DAYS.between(LocalDate.now(ZoneOffset.UTC), LocalDate.of(9999, 12, 31));
        http.post(manager, decisionPath, decision(item(",\"duration_days\":" + (days + 1))), 422);
        http.post(manager, decisionPath, decision(item(",\"duration_days\":" + days)), 201);
        assertThat(ban().path("expires_at").asString()).startsWith("9999-12-31");
        var previous = task();
        var adjust = adjustment();
        var path = detailPath + "/messages";
        var key = http.key();
        var response = http.write(manager, "POST", path, adjust.replace("ITEM", item("")), 201, key);
        assertThat(http.write(manager, "POST", path, adjust.replace("ITEM", item(",\"duration_days\":null")), 201, key))
                .isEqualTo(response);
        due(previous);
        worker.run(previous);
        var replacement = http.get(manager, detailPath, 200).at("/enforcements/2");
        assertThat(replacement.path("expires_at").isNull()).isTrue();
        assertThat(replacement.path("can_lift").asBoolean()).isTrue();
        assertThat(db.sql("select completed_at is not null from task_schedule where task_id = ?")
                .param(previous.id()).query(Boolean.class).single()).isTrue();
    }

    @Test
    void wrongSourceCannotReleaseEvenAfterExpiry() throws Exception {
        var task = timed();
        due(task);
        db.sql("update task_schedule set source_type = 'trade' where task_id = ?").param(task.id()).update();
        worker.run(task);
        assertThat(db.sql("select last_error from task_schedule where task_id = ?")
                .param(task.id()).query(String.class).single()).isEqualTo("BAN_EXPIRY_MISMATCH");
        assertThat(ban().path("can_lift").asBoolean()).isTrue();
        db.sql("update task_schedule set source_type = 'account_ban', next_attempt_at = now() where task_id = ?")
                .param(task.id()).update();
        worker.run(task);
        completed(task, "expiry");
    }

    @Test
    void manualFirstAndSameSourceReplayKeepTheFirstDeadline() throws Exception {
        http.post(manager, decisionPath, decision(item(",\"duration_days\":1") + ","
                + item(",\"duration_days\":2")), 201);
        var task = task();
        var view = ban();
        assertThat(Instant.parse(view.path("expires_at").asString()))
                .isEqualTo(Instant.parse(view.path("applied_at").asString()).plusSeconds(86400));
        assertThat(view.path("authorizer_account_id").asLong()).isEqualTo(http.accountId(manager));
        assertThat(http.get(buyer, detailPath, 200).toString()).doesNotContain("authorizer_account_id");
        worker.run(task);
        assertThat(ban().path("can_lift").asBoolean()).isTrue();
        http.post(buyer, liftPath(), "{\"reason\":\"manual\"}", 403);
        var key = http.key();
        String path = liftPath();
        String body = "{\"reason\":\"manual\"}";
        var lift = http.write(manager, "POST", path, body, 200, key);
        assertThat(http.write(manager, "POST", path, body, 200, key)).isEqualTo(lift);
        assertThat(ban().path("expires_at")).isEqualTo(view.path("expires_at"));
        due(task);
        worker.run(task);
        completed(task, "manual");
    }

    private void completed(TaskSchedules.Ready task, String trigger) {
        assertThat(db.sql("""
                select count(*) from task_schedule t join account_ban b on b.ban_id = t.source_id
                  join case_enforcement e on e.enforcement_id = t.source_version and e.case_id = b.case_id
                 where t.task_id = ? and t.completed_at is not null and t.last_error is null
                   and e.lifted_at = b.released_at and e.lifted_by = b.released_by and e.release_trigger = ?
                """).param(task.id()).param(trigger).query(Long.class).single()).isOne();
        assertThat(db.sql("""
                select count(*) from notification where source_type = 'case' and source_id = ?
                  and intent_key = (select 'case:' || ?::bigint || ':' || source_version || '-lift:reversed'
                                      from task_schedule where task_id = ?)
                """).param(caseId).param(caseId).param(task.id()).query(Long.class).single()).isOne();
        assertThat(db.sql("""
                select count(*) from audit_record where target_type = 'case' and target_id = ?
                  and action in ('case.enforcement.expire', 'case.enforcement.lift')
                """).param(caseId).query(Long.class).single()).isOne();
    }

    @Test
    void workerRetriesAfterProductFailureAndPreservesAttribution() throws Exception {
        long visibleProduct = product();
        long trade = activeTrade();
        var task = timed();
        var path = liftPath();
        due(task);
        assertThat(http.get(buyer, "/products/" + visibleProduct, 404)
                .path("error").path("code").asString()).isEqualTo("RESOURCE_NOT_VISIBLE");
        Failures.product = true;
        worker.run(task);
        assertThat(db.sql("select last_error from task_schedule where task_id = ?")
                .param(task.id()).query(String.class).single()).isEqualTo("PRODUCT_FIXTURE");
        assertThat(ban().path("can_lift").asBoolean()).isTrue();
        assertThat(http.get(buyer, "/products/" + visibleProduct, 404)
                .path("error").path("code").asString()).isEqualTo("RESOURCE_NOT_VISIBLE");
        db.sql("update task_schedule set next_attempt_at = now() where task_id = ?").param(task.id()).update();
        var stream = http.app.getBean(TaskStream.class);
        stream.enqueueDue();
        stream.consume();
        worker.run(task);
        completed(task, "expiry");
        http.post(manager, path, "{\"reason\":\"manual\"}", 409);
        assertThat(ban().path("release_trigger").asString()).isEqualTo("expiry");
        assertThat(db.sql("""
                select count(*) from account_ban b join product_display_restriction r
                  on r.source_type = 'account_ban' and r.source_ref_id = b.ban_id
                  join audit_record a on a.basis_id = b.ban_id and a.action = 'case.enforcement.expire'
                 where b.case_id = ? and b.applied_by = b.released_by and b.applied_by = r.released_by
                   and b.released_at = r.released_at and b.released_at >= b.expires_at
                   and a.actor_kind = 'system' and (a.facts->>'authorizer_account_id')::bigint = b.applied_by
                """).param(caseId).query(Long.class).single()).isEqualTo(2);
        assertThat(http.get(buyer, "/trades/" + trade, 200).at("/freeze/active").asBoolean(true)).isFalse();
        assertThat(http.get(buyer, "/products/" + visibleProduct, 200).path("id").asString())
                .isEqualTo(Long.toString(visibleProduct));
    }

    @Test
    void mismatchedDeliveryAndTwoWorkers() throws Exception {
        var task = timed();
        db.sql("update task_schedule set due_at = now(), next_attempt_at = now() where task_id = ?")
                .param(task.id()).update();
        worker.run(task);
        assertThat(db.sql("select last_error from task_schedule where task_id = ?")
                .param(task.id()).query(String.class).single()).isEqualTo("BAN_EXPIRY_MISMATCH");
        assertThat(ban().path("can_lift").asBoolean()).isTrue();
        due(task);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> worker.run(task));
            var second = pool.submit(() -> worker.run(task));
            first.get();
            second.get();
        }
        completed(task, "expiry");
    }

    @Test
    void failedScheduleRollsBackTheDecisionAndBan() throws Exception {
        Failures.schedule = true;
        http.post(manager, decisionPath, decision(item(",\"duration_days\":1")), 409);
        assertThat(db.sql("select count(*) from account_ban where case_id = ?")
                .param(caseId).query(Long.class).single()).isZero();
        assertThat(http.get(manager, detailPath, 200).path("case_status").asString()).isEqualTo("claimed");
    }


    @Test
    void aOneDayReplacementGetsItsOwnTask() throws Exception {
        var first = timed();
        var adjust = adjustment();
        http.post(manager, detailPath + "/messages", adjust.replace("ITEM", item(",\"duration_days\":1")), 201);
        var next = task();
        assertThat(next).isNotEqualTo(first);
        var item = http.get(manager, detailPath, 200).at("/enforcements/2");
        assertThat(Instant.parse(item.path("expires_at").asString()))
                .isEqualTo(Instant.parse(item.path("applied_at").asString()).plusSeconds(86400));
        due(first);
        worker.run(first);
        assertThat(http.get(manager, detailPath, 200).at("/enforcements/2/can_lift").asBoolean()).isTrue();
        due(next);
        worker.run(next);
        completed(next, "expiry");
    }

    @Test
    void leaseLostWhileWaitingForCaseLockCannotCommit() throws Exception {
        var task = timed();
        due(task);
        var transactions = new org.springframework.transaction.support.TransactionTemplate(
                http.app.getBean(org.springframework.transaction.PlatformTransactionManager.class));
        try (var pool = Executors.newSingleThreadExecutor()) {
            var delivery = transactions.execute(status -> {
                db.sql("select id from moderation_case where id = ? for update").param(caseId)
                        .query(Long.class).single();
                var running = pool.submit(() -> worker.run(task));
                org.awaitility.Awaitility.await().until(() -> db.sql(
                        "select lease_token is not null from task_schedule where task_id = ?")
                        .param(task.id()).query(Boolean.class).single());
                db.sql("update task_schedule set lease_until = now() - interval '1 second' where task_id = ?")
                        .param(task.id()).update();
                return running;
            });
            delivery.get();
        }
        assertThat(ban().path("can_lift").asBoolean()).isTrue();
        worker.run(task);
        completed(task, "expiry");
    }

    @Test
    void concurrentManualAndSystemReleaseWriteOnlyOneReversal() throws Exception {
        var task = timed();
        String path = liftPath();
        due(task);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var barrier = new java.util.concurrent.CyclicBarrier(2);
            var manual = pool.submit(() -> {
                barrier.await();
                var request = manager.request(path).header("Origin", HttpItSupport.ORIGIN)
                        .header("X-CSRF-Token", manager.csrf()).header("Idempotency-Key", http.key())
                        .header("Content-Type", "application/json")
                        .POST(java.net.http.HttpRequest.BodyPublishers.ofString("{\"reason\":\"manual\"}")).build();
                return http.http.send(request, java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode();
            });
            var automatic = pool.submit(() -> {
                barrier.await();
                return worker.run(task);
            });
            int status = manual.get();
            automatic.get();
            assertThat(status).isIn(200, 409);
            completed(task, status == 200 ? "manual" : "expiry");
        }
    }

    @Test
    void revokingTheOriginalManagerRoleDoesNotCancelPriorAuthorization() throws Exception {
        var task = timed();
        String path = liftPath();
        db.sql("update account set role = 'user' where account_id = ?").param(http.accountId(manager)).update();
        try {
            http.post(manager, path, "{\"reason\":\"manual\"}", 403);
            due(task);
            worker.run(task);
            completed(task, "expiry");
        } finally {
            db.sql("update account set role = 'manager' where account_id = ?").param(http.accountId(manager)).update();
        }
    }

    @Test
    void pausedWaitSurvivesOverdueDeliveryAndOtherSources() throws Exception {
        long pendingProduct = product();
        long pending = http.post(buyer, "/products/" + pendingProduct + "/purchase-requests",
                "{\"expected_product_version\":1}", 201).path("id").asLong();
        long trade = tradeWithWait();
        var first = timed();
        String firstPath = detailPath;
        long firstCase = caseId;
        var thread = http.get(seller, detailPath, 200).path("thread");
        http.post(seller, detailPath + "/messages", """
                {"thread":%s,"message_kind":"appeal","body":"appeal"}
                """.formatted(thread), 201);
        claim(http.account("other-reporter", "user"));
        var second = timed();
        assertThat(http.get(buyer, "/products/" + pendingProduct, 404)
                .path("error").path("code").asString()).isEqualTo("RESOURCE_NOT_VISIBLE");
        var before = http.get(buyer, "/trades/" + trade, 200);
        assertThat(before.at("/wait/paused").asBoolean()).isTrue();
        var remaining = before.at("/wait/remaining_seconds").asLong();
        assertThat(remaining).isPositive();
        // Compress the time to expiry, leave the worker stopped until after the deadline.
        db.sql("""
                update account_ban set applied_at = now() - interval '1 day' + interval '1 second',
                     expires_at = now() + interval '1 second' where case_id = ?
                """).param(firstCase).update();
        db.sql("""
                update task_schedule t set due_at = b.expires_at, next_attempt_at = b.expires_at
                from account_ban b where b.ban_id = t.source_id and t.task_id = ?
                """).param(first.id()).update();
        worker.run(first);
        assertThat(db.sql("select attempts from task_schedule where task_id = ?")
                .param(first.id()).query(Integer.class).single()).isZero();
        var stream = http.app.getBean(TaskStream.class);
        org.awaitility.Awaitility.await().until(() -> db.sql("select now() >= due_at from task_schedule where task_id = ?")
                .param(first.id()).query(Boolean.class).single());
        assertBanCases("active", firstCase, caseId);
        assertBanCases("released");
        assertThat(http.get(manager, firstPath, 200).at("/enforcements/0/can_lift").asBoolean()).isTrue();
        assertThat(http.get(buyer, "/trades/" + trade, 200).at("/wait/remaining_seconds").asLong()).isEqualTo(remaining);
        stream.enqueueDue();
        stream.consume();
        assertBanCases("active", caseId);
        assertBanCases("released", firstCase);
        var partial = http.get(manager, firstPath, 200);
        assertThat(partial.at("/enforcements/0/release_trigger").asString()).isEqualTo("expiry");
        assertThat(partial.path("pending_appeals").size()).isOne();
        assertThat(partial.path("archived_at").isNull()).isTrue();
        assertThat(ban().path("can_lift").asBoolean()).isTrue();
        var paused = http.get(buyer, "/trades/" + trade, 200);
        assertThat(paused.at("/freeze/active").asBoolean()).isTrue();
        assertThat(paused.at("/wait/remaining_seconds").asLong()).isEqualTo(remaining);
        assertThat(http.get(buyer, "/products/" + pendingProduct, 404)
                .path("error").path("code").asString()).isEqualTo("RESOURCE_NOT_VISIBLE");
        due(second);
        stream.enqueueDue();
        stream.consume();
        completed(second, "expiry");
        assertThat(http.get(buyer, "/products/" + pendingProduct, 200).path("id").asString())
                .isEqualTo(Long.toString(pendingProduct));
        assertBanCases("active");
        assertBanCases("released", firstCase, caseId);
        var resumed = http.get(buyer, "/trades/" + trade, 200);
        assertThat(resumed.at("/freeze/active").asBoolean(true)).isFalse();
        assertThat(resumed.at("/wait/paused").asBoolean(true)).isFalse();
        assertThat(resumed.at("/wait/remaining_seconds").asLong()).isBetween(remaining - 3, remaining);
        assertThat(db.sql("select status from trade where id = ?").param(pending).query(String.class).single())
                .isEqualTo("closed");
    }

    private long product() throws Exception {
        var created = http.post(seller, "/products", """
                {"title":"Expiry %s","description":"Ban expiry test","price_cents":100,"category_ids":["%d"]}
                """.formatted(http.key().substring(0, 8), category), 201);
        long id = created.path("id").asLong();
        var pending = http.get(seller, "/products/" + id, 200).path("pending_review");
        http.post(manager, "/admin/cases/" + pending.path("case_id").asLong() + "/claim", null, 200);
        http.post(manager, "/admin/product-reviews/" + pending.path("audit_id").asLong() + "/decision", """
                {"decision":"approved","reason":"Reviewed","banned_item_ids":[]}
                """, 200);
        assertThat(http.get(buyer, "/products/" + id, 200).path("lifecycle_state").asString()).isEqualTo("public");
        return id;
    }

    private long activeTrade() throws Exception {
        var request = http.post(buyer, "/products/" + product() + "/purchase-requests",
                "{\"expected_product_version\":1}", 201);
        long trade = request.path("id").asLong();
        http.post(seller, "/trades/" + trade + "/accept",
                "{\"expected_version\":" + request.path("version").asInt() + "}", 200);
        return trade;
    }

    private long tradeWithWait() throws Exception {
        long trade = activeTrade();
        String path = "/trades/" + trade;
        int version = http.get(seller, path, 200).path("version").asInt();
        var proposal = http.post(seller, path + "/agreements", """
                {"delivery_at":"%s","delivery_place_text":"place","delivery_method":"face_to_face",
                 "amount_cents":100,"payment_method":"offline","payment_timing":"on_delivery","expected_version":%d}
                """.formatted(Instant.now().truncatedTo(ChronoUnit.SECONDS), version), 201);
        version = http.get(buyer, path, 200).path("version").asInt();
        http.post(buyer, path + "/agreements/" + proposal.at("/agreement/id").asLong() + "/decisions",
                "{\"decision\":\"accept\",\"expected_version\":" + version + "}", 200);
        version = http.get(buyer, path, 200).path("version").asInt();
        http.post(buyer, path + "/completion-confirmations", "{\"expected_version\":" + version + "}", 201);
        return trade;
    }

    private void assertBanCases(String status, Long... expected) throws Exception {
        var page = http.get(manager, "/management/users/" + account + "/ban-cases?status=" + status, 200);
        assertThat(page.path("total").asLong()).isEqualTo(expected.length);
        assertThat(page.path("items").values()).extracting(row -> row.path("case_id").asLong())
                .containsExactlyInAnyOrder(expected);
    }

    static class Failures {
        static volatile boolean schedule;
        static volatile boolean product;

        @Bean
        @Primary
        TaskSchedules testSchedules(JdbcClient jdbc, DeliverySettings settings) {
            return new TaskSchedules(jdbc, settings) {
                @Override
                public Task schedule(Spec spec) {
                    var saved = super.schedule(spec);
                    if (schedule && KIND.equals(spec.kind())) {
                        schedule = false;
                        throw new BusinessError("SCHEDULE_FIXTURE", 409, "fixture");
                    }
                    return saved;
                }
            };
        }

        @Bean
        @Primary
        ProductDisplayRestrictions testDisplays(JdbcClient jdbc) {
            return new ProductDisplayRestrictions(jdbc) {
                @Override
                public ReleaseResult releaseLocked(WriteTransaction transaction, long productId,
                                                    BanReleaseAttribution release, String reason,
                                                    String basis, Instant at) {
                    var result = super.releaseLocked(transaction, productId, release, reason, basis, at);
                    if (product) {
                        product = false;
                        throw new BusinessError("PRODUCT_FIXTURE", 409, "fixture");
                    }
                    return result;
                }
            };
        }
    }
}
