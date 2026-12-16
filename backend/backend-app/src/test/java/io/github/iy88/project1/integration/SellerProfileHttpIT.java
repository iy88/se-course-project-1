package io.github.iy88.project1.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataAccessResourceFailureException;

/**
 * Public seller profile against the real PostgreSQL schema.
 *
 * <p>Only the product port is stubbed pending #198. The HTTP layer, sessions,
 * seller statistics and account restrictions use the normal infrastructure.
 */
class SellerProfileHttpIT {
    private static final long PRODUCT = 900001L;
    private static final long CASE = 900001L;

    private static HttpItSupport http;
    private static HttpItSupport.Session viewer;
    private static long activeBanSeller;
    private static long releasedBanSeller;
    private static long cleanSeller;
    private static long manager;

    @TestConfiguration(proxyBeanMethods = false)
    static class ProductPageStub {
        @Bean
        SellerProducts sellerProducts() {
            var products = mock(SellerProducts.class);
            when(products.page(anyLong(), anyInt(), anyInt())).thenAnswer(call ->
                    new ProductService.PageResult<>(List.of(), call.getArgument(1), call.getArgument(2), 0));
            return products;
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
        manager = http.accountId(http.account("manager", "manager"));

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
        assertThat(body.propertyNames()).containsExactlyInAnyOrder("seller", "stats", "ban", "products", "as_of");
        assertThat(body.path("stats").propertyNames()).containsExactlyInAnyOrder(
                "completed_sale_count", "effective_rating_count", "average_rating", "latest_rating");
        assertThat(body.toString()).doesNotContain("integration review", "reviewer_id", "trade_id", "amount_cents");
    }

    @Test
    void breaksTiesByTradeIdAndRecomputesAfterEachRemoval() throws Exception {
        long seller = http.accountId(http.account("rating-order", "user"));
        long buyer = http.accountId(viewer);
        long first = completedTrade(seller, buyer, "2026-03-01T10:00:00Z");
        long second = completedTrade(seller, buyer, "2026-03-01T10:00:00Z");
        completedTrade(seller, buyer, "2026-03-02T10:00:00Z");
        long purchase = completedTrade(buyer, seller, "2026-03-03T10:00:00Z");
        // Review order is deliberately the reverse of the tied sales' numeric IDs.
        review(second, buyer, seller, 2, null);
        review(first, buyer, seller, 5, null);
        review(purchase, seller, buyer, 1, null);

        String path = "/sellers/" + seller;
        var rated = http.get(viewer, path, 200).path("stats");
        assertThat(rated.path("completed_sale_count").asInt()).isEqualTo(3);
        assertThat(rated.path("effective_rating_count").asInt()).isEqualTo(2);
        assertThat(rated.path("average_rating").decimalValue()).isEqualByComparingTo("3.50");
        assertThat(rated.path("latest_rating").asInt()).isEqualTo(2);

        removeReview(second);
        var one = http.get(viewer, path, 200).path("stats");
        assertThat(one.path("completed_sale_count").asInt()).isEqualTo(3);
        assertThat(one.path("effective_rating_count").asInt()).isOne();
        assertThat(one.path("average_rating").decimalValue()).isEqualByComparingTo("5.00");
        assertThat(one.path("latest_rating").asInt()).isEqualTo(5);

        removeReview(first);
        var none = http.get(viewer, path, 200).path("stats");
        assertThat(none.path("completed_sale_count").asInt()).isEqualTo(3);
        assertThat(none.path("effective_rating_count").asInt()).isZero();
        assertThat(none.path("average_rating").isNull()).isTrue();
        assertThat(none.path("latest_rating").isNull()).isTrue();
    }

    private static void removeReview(long tradeId) {
        assertThat(http.db.sql("""
                update trade_review set visible = false, removed_at = now(), removed_by = ?,
                    removed_reason = 'moderation', removal_basis_ref = 'case:900001'
                where trade_id = ? and removed_at is null
                """).param(manager).param(tradeId).update()).isOne();
    }

    @Test
    void forwardsSellerPage01IncludingBlocksAndOutOfRangePages() throws Exception {
        long seller = http.accountId(http.account("seller-page-01", "user"));
        var products = http.app.getBean(SellerProducts.class);
        var ref = new ProductService.SellerRef(Long.toString(seller), "seller-page-01", null);
        Instant created = Instant.parse("2026-03-01T10:00:00Z");
        var first = new ProductService.PageResult<>(List.of(
                new ProductService.ProductSummary("12", "A", 100, null, List.of(), ref, created),
                new ProductService.ProductSummary("11", "B", 200, null, List.of(), ref, created)), 1, 2, 3);
        var second = new ProductService.PageResult<>(List.of(
                new ProductService.ProductSummary("10", "C", 300, null, List.of(), ref, created.minusSeconds(1))),
                2, 2, 3);
        when(products.page(seller, 1, 2)).thenReturn(first);
        when(products.page(seller, 2, 2)).thenReturn(second);
        when(products.page(seller, 3, 2)).thenReturn(new ProductService.PageResult<>(List.of(), 3, 2, 3));
        assertPage(seller, 1, 3, "12", "11");
        assertPage(seller, 2, 3, "10");
        assertPage(seller, 3, 3);

        // Simulate the port's response while this seller is frozen as a buyer in another trade.
        when(products.page(seller, 1, 2)).thenReturn(new ProductService.PageResult<>(List.of(), 1, 2, 0));
        assertPage(seller, 1, 0);
        when(products.page(seller, 1, 2)).thenReturn(first);
        assertPage(seller, 1, 3, "12", "11");
        assertPage(seller, 2, 3, "10");
        assertPage(seller, 3, 3);
    }

    private static void assertPage(long seller, int page, int total, String... ids) throws Exception {
        var body = http.get(viewer, "/sellers/" + seller + "?page=" + page + "&page_size=2", 200);
        var products = body.path("products");
        assertThat(products.path("items").valueStream().map(item -> item.path("id").asString()).toList())
                .containsExactly(ids);
        assertThat(products.path("page").asInt()).isEqualTo(page);
        assertThat(products.path("page_size").asInt()).isEqualTo(2);
        assertThat(products.path("total").asInt()).isEqualTo(total);
        assertThat(body.at("/ban/is_banned").asBoolean()).isFalse();
        assertThat(body.at("/ban/has_ban_history").asBoolean()).isFalse();
    }

    @Test
    void reportsProductDependencyFailureWithoutAnEmptyPage() throws Exception {
        long seller = http.accountId(http.account("unavailable", "user"));
        when(http.app.getBean(SellerProducts.class).page(seller, 1, 20))
                .thenThrow(new DataAccessResourceFailureException("catalogue offline"));
        var body = http.get(viewer, "/sellers/" + seller, 503);
        assertThat(body.at("/error/code").asString()).isEqualTo("QUERY_DEPENDENCY_UNAVAILABLE");
        assertThat(body.has("products")).isFalse();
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
        http.get(viewer, "/sellers/0" + cleanSeller, 422);
        http.get(viewer, "/sellers/" + Long.MAX_VALUE, 404);
        http.get(viewer, "/sellers/9223372036854775808", 422);
        for (String query : List.of("page=0", "page=abc", "page_size=-1", "page_size=101")) {
            var error = http.get(viewer, "/sellers/" + cleanSeller + "?" + query, 422);
            assertThat(error.at("/error/code").asString()).isEqualTo("INPUT_INVALID");
        }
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
                """).param(PRODUCT + seller).param(buyer).param(seller).query(Long.class).single();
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
