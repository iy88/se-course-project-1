package io.github.iy88.project1.integration;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.iy88.project1.api.seller.SellerProducts;
import io.github.iy88.project1.product.application.ProductService;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Public seller profile against the real PostgreSQL schema.
 *
 * <p>Covers the two native queries that the unit tests mock: the completed-sale and
 * effective-rating aggregate and the account-ban facts, plus the HTTP contract
 * ({@code no-store}, 401/404/422). The product page is stubbed because #198 owns
 * {@code ProductService.publicProductsBySeller}; its real wiring is verified there.
 */
class SellerProfileHttpIT {
    private static final long PRODUCT = 900001L;
    private static final long CASE = 900001L;

    private static HttpItSupport http;
    private static HttpItSupport.Session viewer;
    private static long activeBanSeller;
    private static long releasedBanSeller;
    private static long cleanSeller;

    @Configuration(proxyBeanMethods = false)
    static class ProductPageStub {
        @Bean
        SellerProducts sellerProducts() {
            return (sellerAccountId, page, pageSize) ->
                    new ProductService.PageResult<>(List.of(), page, pageSize, 0);
        }
    }

    @BeforeAll
    static void start() throws Exception {
        http = HttpItSupport.start("seller-profile", ProductPageStub.class);
        viewer = http.account("viewer", "user");
        activeBanSeller = http.accountId(http.account("active-ban", "user"));
        releasedBanSeller = http.accountId(http.account("released-ban", "user"));
        cleanSeller = http.accountId(http.account("clean", "user"));
        long buyer = http.accountId(http.account("buyer", "user"));
        long secondBuyer = http.accountId(http.account("buyer2", "user"));
        long manager = http.accountId(http.account("manager", "manager"));

        // Five completed sales for the active-ban seller: three count towards the rating,
        // one is removed by governance, one only carries the reverse (seller to buyer)
        // review. The in-progress trade and the other seller's sale never count.
        long oldest = completedTrade(activeBanSeller, buyer, "2026-01-01T10:00:00Z");
        long removed = completedTrade(activeBanSeller, buyer, "2026-01-02T10:00:00Z");
        long reverseOnly = completedTrade(activeBanSeller, secondBuyer, "2026-01-03T10:00:00Z");
        long middle = completedTrade(activeBanSeller, buyer, "2026-01-04T10:00:00Z");
        long latest = completedTrade(activeBanSeller, secondBuyer, "2026-01-05T10:00:00Z");
        openTrade(activeBanSeller, buyer);
        long otherSellerTrade = completedTrade(cleanSeller, buyer, "2026-01-06T10:00:00Z");

        review(oldest, buyer, activeBanSeller, 5, null);
        review(removed, buyer, activeBanSeller, 1, manager);
        review(reverseOnly, activeBanSeller, secondBuyer, 1, null);
        review(middle, buyer, activeBanSeller, 4, null);
        review(latest, secondBuyer, activeBanSeller, 5, null);

        ban(activeBanSeller, manager, 91L, null);
        ban(releasedBanSeller, manager, 92L, "2026-01-01T10:00:00Z");
        // A trade freeze is not an account restriction; it must leave the labels alone.
        http.db.sql("""
                insert into trade_freeze (trade_id, source, source_ref, reason, started_at)
                values (?, 'admin_case', ?, 'integration freeze', now() - interval '1 day')
                """).param(otherSellerTrade).param(CASE).update();
    }

    @AfterAll
    static void stop() {
        if (http != null) {
            http.close();
        }
    }

    @Test
    void aggregatesCompletedSalesAndEffectiveRatingsFromTheRealSchema() throws Exception {
        var body = http.get(viewer, "/sellers/" + activeBanSeller, 200);

        assertThat(body.path("seller").path("id").stringValue()).isEqualTo(Long.toString(activeBanSeller));
        assertThat(body.path("seller").path("display_name").stringValue()).isEqualTo("active-ban");
        assertThat(body.path("stats").path("completed_sale_count").asInt()).isEqualTo(5);
        assertThat(body.path("stats").path("effective_rating_count").asInt()).isEqualTo(3);
        assertThat(body.path("stats").path("average_rating").decimalValue()).isEqualByComparingTo("4.67");
        assertThat(body.path("stats").path("latest_rating").asInt()).isEqualTo(5);
        assertThat(body.path("ban").path("is_banned").asBoolean()).isTrue();
        assertThat(body.path("ban").path("has_ban_history").asBoolean()).isTrue();
        assertThat(body.path("products").path("total").asInt()).isZero();
        assertThat(Instant.parse(body.path("as_of").stringValue())).isNotNull();
        // Only aggregates leave the endpoint: no review body or trade details.
        assertThat(body.toString()).doesNotContain("integration review").doesNotContain("reviewer_id");
    }

    @Test
    void separatesReleasedAndNeverBannedAccounts() throws Exception {
        var released = http.get(viewer, "/sellers/" + releasedBanSeller, 200);
        assertThat(released.path("ban").path("is_banned").asBoolean()).isFalse();
        assertThat(released.path("ban").path("has_ban_history").asBoolean()).isTrue();

        var clean = http.get(viewer, "/sellers/" + cleanSeller, 200);
        assertThat(clean.path("ban").path("is_banned").asBoolean()).isFalse();
        assertThat(clean.path("ban").path("has_ban_history").asBoolean()).isFalse();
        assertThat(clean.path("stats").path("completed_sale_count").asInt()).isEqualTo(1);
        assertThat(clean.path("stats").path("average_rating").isNull()).isTrue();
        assertThat(clean.path("stats").path("latest_rating").isNull()).isTrue();
    }

    @Test
    void sendsTheSnapshotAsNoStore() throws Exception {
        HttpResponse<String> response = http.http.send(
                viewer.request("/sellers/" + activeBanSeller).GET().build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
    }

    @Test
    void rejectsAnonymousUnknownAndMalformedRequests() throws Exception {
        http.get("/sellers/" + cleanSeller, 401);
        http.get(viewer, "/sellers/999999999", 404);
        http.get(viewer, "/sellers/abc", 422);
        http.get(viewer, "/sellers/0", 422);
        http.get(viewer, "/sellers/-1", 422);
    }

    private static long completedTrade(long seller, long buyer, String endedAt) {
        OffsetDateTime at = OffsetDateTime.ofInstant(Instant.parse(endedAt), ZoneOffset.UTC);
        return http.db.sql("""
                insert into trade (product_id, buyer_id, seller_id, status, terminal_reason,
                                   requested_at, responded_at, ended_at, created_at, updated_at)
                values (?, ?, ?, 'completed', 'completed', ?, ?, ?, ?, ?) returning id
                """).param(PRODUCT).param(buyer).param(seller)
                .param(at.minusHours(2)).param(at.minusHours(1)).param(at).param(at.minusHours(2)).param(at)
                .query(Long.class).single();
    }

    private static long openTrade(long seller, long buyer) {
        return http.db.sql("""
                insert into trade (product_id, buyer_id, seller_id, status, requested_at, created_at, updated_at)
                values (?, ?, ?, 'in_progress', now(), now(), now()) returning id
                """).param(PRODUCT).param(buyer).param(seller).query(Long.class).single();
    }

    private static void review(long tradeId, long reviewer, long reviewee, int rating, Long removedBy) {
        if (removedBy == null) {
            http.db.sql("""
                    insert into trade_review (trade_id, reviewer_id, reviewee_id, rating, content, visible, created_at)
                    values (?, ?, ?, ?, 'integration review', true, now())
                    """).param(tradeId).param(reviewer).param(reviewee).param(rating).update();
            return;
        }
        http.db.sql("""
                insert into trade_review (trade_id, reviewer_id, reviewee_id, rating, content, visible,
                                          created_at, removed_at, removed_by, removed_reason, removal_basis_ref)
                values (?, ?, ?, ?, 'integration review', false, now(), now(), ?, 'moderation', 'case:900001')
                """).param(tradeId).param(reviewer).param(reviewee).param(rating).param(removedBy).update();
    }

    private static void ban(long account, long appliedBy, long caseId, String releasedAt) {
        if (releasedAt == null) {
            http.db.sql("""
                    insert into account_ban (account_id, case_id, applied_by, applied_at, reason, basis_ref)
                    values (?, ?, ?, now() - interval '1 day', 'integration ban', 'case:900001')
                    """).param(account).param(caseId).param(appliedBy).update();
            return;
        }
        OffsetDateTime released = OffsetDateTime.ofInstant(Instant.parse(releasedAt), ZoneOffset.UTC);
        http.db.sql("""
                insert into account_ban (account_id, case_id, applied_by, applied_at, reason, basis_ref,
                                         released_at, released_by, release_reason, release_basis_ref)
                values (?, ?, ?, ?, 'integration ban', 'case:900001', ?, ?, 'released', 'case:900001:release')
                """).param(account).param(caseId).param(appliedBy).param(released.minusDays(2))
                .param(released).param(appliedBy).update();
    }
}
