package io.github.iy88.project1.integration;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.iy88.project1.api.account.AccountCookies;
import io.github.iy88.project1.integration.HttpItSupport.Session;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Management account entry of CHG-028: the user directory and one user's own restriction sources.
 *
 * <p>The suite runs on the production HTTP stack against the isolated PostgreSQL/Redis fixture. It
 * checks the authorized scope of the restriction list (only cases claimed by the calling manager),
 * the literal keyword matching, the paging and ordering contract, and the never-cacheable reads.
 */
class ManagementDirectoryHttpIT {
    private static final String RUN = UUID.randomUUID().toString().substring(0, 8);
    private static HttpItSupport http;
    private static Session manager;
    private static Session otherManager;
    private static Session reporter;
    private static Session otherReporter;
    private static Session seller;
    private static Session secondSeller;
    private static Session thirdReporter;

    @BeforeAll
    static void start() throws Exception {
        http = HttpItSupport.start("management-directory");
        manager = http.account("dir-manager", "manager");
        otherManager = http.account("dir-manager2", "manager");
        reporter = http.account("dir-reporter", "user");
        otherReporter = http.account("dir-other-reporter", "user");
        thirdReporter = http.account("dir-third-reporter", "user");
        seller = http.account("dir-seller-" + RUN, "user");
        // The restriction-source cases use their own target so both tests stay independent.
        secondSeller = http.account("dir-seller-two-" + RUN, "user");
    }

    @AfterAll
    static void stop() {
        if (http != null) {
            http.close();
        }
    }

    @Test
    void directoryMatchesIdentifiersAndLiteralDisplayNameSubstringsWithoutLeakingAccounts() throws Exception {
        long sellerId = http.accountId(seller);
        restrict(manager, bannedAccountTarget(reporter, sellerId), sellerId);
        String underscored = "dash_user-" + RUN;
        Session underscoredAccount = http.account(underscored, "user");

        var byId = http.get(manager, "/management/users?keyword=" + sellerId + "&page=1&page_size=5", 200);
        assertThat(byId.path("total").asLong()).isEqualTo(1);
        var row = byId.at("/items/0");
        assertThat(row.path("account_id").asString()).isEqualTo(Long.toString(sellerId));
        assertThat(row.path("display_name").asString()).isEqualTo("dir-seller-" + RUN);
        assertThat(row.path("is_banned").asBoolean()).isTrue();
        assertThat(row.has("avatar_url")).isTrue();
        // Contact details and every other account field stay out of the management projection.
        assertThat(row.has("email")).isFalse();
        assertThat(byId.path("page_size").asInt()).isEqualTo(5);
        assertThat(byId.has("as_of")).isTrue();

        var byName = http.get(manager, "/management/users?keyword=DIR-SELLER-" + RUN, 200);
        assertThat(byName.path("total").asLong()).isEqualTo(1);
        assertThat(byName.at("/items/0").path("account_id").asString())
                .isEqualTo(Long.toString(sellerId));

        // % and _ are data, not LIKE wildcards. An unrelated % pattern cannot match a name, and a
        // single _ matches only names that contain one instead of every name with any character.
        long all = http.get(manager, "/management/users?page=1&page_size=1", 200).path("total").asLong();
        var percent = http.get(manager, "/management/users?keyword=" + encode("pct%item"), 200);
        assertThat(percent.path("total").asLong()).isZero();
        var underscore = http.get(manager, "/management/users?keyword=" + encode("_"), 200);
        assertThat(underscore.path("total").asLong()).isLessThan(all);
        List<String> underscoredNames = new ArrayList<>();
        for (JsonNode item : underscore.path("items")) {
            underscoredNames.add(item.path("display_name").asString());
        }
        assertThat(underscoredNames).allMatch(name -> name.contains("_"));
        assertThat(http.get(manager, "/management/users?keyword=" + encode(underscored), 200)
                .at("/items/0").path("account_id").asString())
                .isEqualTo(Long.toString(http.accountId(underscoredAccount)));

        // A trimmed keyword search paging keeps the numeric order and a combined total.
        var firstPage = http.get(manager, "/management/users?keyword=dir-&page=1&page_size=2", 200);
        assertThat(firstPage.path("page").asInt()).isEqualTo(1);
        assertThat(firstPage.path("page_size").asInt()).isEqualTo(2);
        assertThat(firstPage.path("items").size()).isEqualTo(2);
        long total = firstPage.path("total").asLong();
        assertThat(total).isGreaterThanOrEqualTo(6);
        List<Long> seen = new ArrayList<>();
        for (int page = 1; page <= (total + 1) / 2 + 1; page++) {
            var chunk = http.get(manager, "/management/users?keyword=dir-&page=" + page + "&page_size=2", 200);
            for (JsonNode item : chunk.path("items")) {
                seen.add(Long.parseLong(item.path("account_id").asString()));
            }
        }
        assertThat(seen).hasSize((int) total).isSorted();

        // The identifier search accepts an out-of-range value as a value that matches nothing.
        var overflow = http.get(manager, "/management/users?keyword=99999999999999999999", 200);
        assertThat(overflow.path("total").asLong()).isZero();
        assertThat(overflow.path("items").size()).isZero();

        http.get(manager, "/management/users?keyword=dir-&page=0", 422);
        http.get(manager, "/management/users?keyword=dir-&page_size=0", 422);
        http.get(manager, "/management/users?keyword=dir-&page_size=101", 422);
        http.get("/management/users", 401);
        http.get(reporter, "/management/users", 403);
        http.get(reporter, "/management/users?keyword=" + sellerId, 403);
    }

    @Test
    void restrictionSourcesAreLimitedToCasesTheCallerClaimsAndFollowTheActualReleaseFact() throws Exception {
        long target = http.accountId(secondSeller);
        var firstBan = restrict(manager, bannedAccountTarget(reporter, target), target);
        var secondBan = restrict(manager, bannedAccountTarget(otherReporter, target), target);
        var foreignBan = restrict(otherManager, bannedAccountTarget(thirdReporter, target), target);

        var all = http.get(manager, "/management/users/" + target + "/ban-cases", 200);
        assertThat(all.path("total").asLong()).isEqualTo(2);
        assertThat(caseIds(all)).containsExactly(Long.toString(secondBan.caseId()),
                Long.toString(firstBan.caseId()));
        var newest = all.at("/items/0");
        assertThat(newest.path("ban_id").asString()).matches("[1-9][0-9]*");
        assertThat(newest.path("case_id").asString()).isEqualTo(Long.toString(secondBan.caseId()));
        assertThat(newest.path("status").asString()).isEqualTo("active");
        assertThat(newest.path("released_at").isNull()).isTrue();
        assertThat(newest.has("applied_at")).isTrue();

        // A case claimed by another manager is not part of this caller's view.
        var foreign = http.get(otherManager, "/management/users/" + target + "/ban-cases", 200);
        assertThat(foreign.path("total").asLong()).isEqualTo(1);
        assertThat(foreign.at("/items/0").path("case_id").asString())
                .isEqualTo(Long.toString(foreignBan.caseId()));

        assertThat(http.get(manager, "/management/users/" + target + "/ban-cases?status=active", 200)
                .path("total").asLong()).isEqualTo(2);
        assertThat(http.get(manager, "/management/users/" + target + "/ban-cases?status=released", 200)
                .path("total").asLong()).isZero();

        http.post(manager, "/admin/cases/" + secondBan.caseId() + "/enforcements/"
                + secondBan.enforcementId() + "/lift", "{\"reason\":\"appeal accepted\"}", 200);
        var released = http.get(manager, "/management/users/" + target + "/ban-cases?status=released", 200);
        assertThat(released.path("total").asLong()).isEqualTo(1);
        assertThat(released.at("/items/0").path("case_id").asString())
                .isEqualTo(Long.toString(secondBan.caseId()));
        assertThat(released.at("/items/0").path("status").asString()).isEqualTo("released");
        assertThat(released.at("/items/0").path("released_at").isNull()).isFalse();
        assertThat(http.get(manager, "/management/users/" + target + "/ban-cases?status=active", 200)
                .path("total").asLong()).isEqualTo(1);
        // Lifting did not release the other source.
        assertThat(http.get(otherManager, "/management/users/" + target + "/ban-cases", 200)
                .path("total").asLong()).isEqualTo(1);

        // A valid account without readable sources answers an empty page instead of a 404.
        long clean = http.accountId(reporter);
        var empty = http.get(manager, "/management/users/" + clean + "/ban-cases", 200);
        assertThat(empty.path("total").asLong()).isZero();
        assertThat(empty.path("items").size()).isZero();

        http.get(manager, "/management/users/999999999/ban-cases", 404);
        http.get(manager, "/management/users/abc/ban-cases", 422);
        http.get(manager, "/management/users/0/ban-cases", 422);
        http.get(manager, "/management/users/99999999999999999999/ban-cases", 422);
        http.get(manager, "/management/users/" + target + "/ban-cases?status=Active", 422);
        http.get(manager, "/management/users/" + target + "/ban-cases?page=0", 422);
        http.get(manager, "/management/users/" + target + "/ban-cases?page_size=101", 422);
        http.get("/management/users/" + target + "/ban-cases", 401);
        http.get(reporter, "/management/users/" + target + "/ban-cases", 403);

        // The reads are never cacheable.
        assertThat(cacheControl(manager, "/management/users/" + target + "/ban-cases")).isEqualTo("no-store");
        assertThat(cacheControl(manager, "/management/users?keyword=dir-")).isEqualTo("no-store");
    }

    private record Ban(long caseId, String enforcementId) {
    }

    private static Ban restrict(Session claimant, JsonNode report, long target) throws Exception {
        long caseId = report.path("case_id").asLong();
        http.post(claimant, "/admin/cases/" + caseId + "/claim", null, 200);
        var decision = http.post(claimant, "/admin/cases/" + caseId + "/decisions", """
                {"decision_kind":"violation","reason":"confirmed restriction","basis_refs":[],
                 "enforcements":[{"action":"restrict_account","target_type":"account","target_id":"%d"}]}
                """.formatted(target), 201);
        String enforcement = decision.at("/enforcements/0/enforcement_id").asString();
        assertThat(enforcement).isNotBlank();
        return new Ban(caseId, enforcement);
    }

    private static JsonNode bannedAccountTarget(Session reporter, long accountId) throws Exception {
        return http.post(reporter, "/cases", """
                {"target":{"target_type":"account","target_id":"%d"},"reason":"directory fixture %s"}
                """.formatted(accountId, RUN), 201);
    }

    private static List<String> caseIds(JsonNode page) {
        List<String> cases = new ArrayList<>();
        for (JsonNode item : page.path("items")) {
            cases.add(item.path("case_id").asString());
        }
        return cases;
    }

    private static String encode(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static String cacheControl(Session session, String path) throws Exception {
        var response = http.http.send(HttpRequest.newBuilder(URI.create(http.baseUrl + path))
                        .timeout(Duration.ofSeconds(10))
                        .header("Cookie", AccountCookies.SESSION + "=" + session.token())
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return response.headers().firstValue("Cache-Control").orElse("");
    }
}
