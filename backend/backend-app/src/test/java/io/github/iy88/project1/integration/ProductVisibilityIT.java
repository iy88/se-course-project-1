package io.github.iy88.project1.integration;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.iy88.project1.integration.HttpItSupport.Session;
import io.github.iy88.project1.product.application.ProductService;
import io.github.iy88.project1.storage.FilePurpose;
import io.github.iy88.project1.storage.OssFileObjects.Location;
import io.github.iy88.project1.storage.content.FileContentVerifier.VerifiedContent;
import io.github.iy88.project1.storage.persistence.FileReferences;
import io.github.iy88.project1.storage.persistence.FileRegistry;
import io.github.iy88.project1.storage.persistence.UploadRegistration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * E1 public product visibility against real PostgreSQL/Spring wiring and the HTTP entry points.
 *
 * <p>The fixture follows seller-page-01: seller products 12/11/10 are eligible, 13 has an active
 * display restriction, 14 is deleted, 15 is not public and 16 belongs to another seller. A frozen
 * trade where the seller is first the buyer and then the seller blocks every product of that
 * seller; releasing sources one by one only restores the last blocker's eligible products.</p>
 */
class ProductVisibilityIT {
    private static final UUID RUN = UUID.randomUUID();
    private static final String KEYWORD = "visibility-" + RUN.toString().substring(0, 8);

    private static HttpItSupport http;
    private static ProductService products;
    private static Session seller;
    private static Session viewer;
    private static Session stranger;
    private static Session otherSeller;
    private static Session counterparty;

    private static long sellerId;
    private static long p10;
    private static long p11;
    private static long p12;
    private static long p13;
    private static long p14;
    private static long p15;
    private static long p16;
    private static long p17;
    private static long p18;
    private static long p19;
    private static long tradeA;
    private static long tradeB;
    private static long freezeA;
    private static long freezeB;
    private static long displayRestriction;
    private static long commentId;

    @BeforeAll
    static void start() throws Exception {
        // Local signing requires HTTPS even when the shared CI endpoint is an HTTP stub.
        http = HttpItSupport.start("product-visibility", Map.of("OSS_ENDPOINT", "https://oss-visibility.invalid"));
        seller = http.account("vis-seller", "user");
        viewer = http.account("vis-viewer", "user");
        stranger = http.account("vis-stranger", "user");
        otherSeller = http.account("vis-other-seller", "user");
        counterparty = http.account("vis-counterparty", "user");
        products = http.app.getBean(ProductService.class);
        seed();
    }

    @AfterAll
    static void stop() {
        if (http != null) {
            http.close();
        }
    }

    private static void seed() {
        sellerId = http.accountId(seller);
        long viewerId = http.accountId(viewer);
        long otherSellerId = http.accountId(otherSeller);
        long counterpartyId = http.accountId(counterparty);
        Instant base = Instant.now().minusSeconds(86_400);

        p10 = product(sellerId, KEYWORD + "-10", "public", base.minusSeconds(300), null);
        p11 = product(sellerId, KEYWORD + "-11", "public", base.minusSeconds(200), null);
        p12 = product(sellerId, KEYWORD + "-12", "public", base.minusSeconds(200), null);
        p13 = product(sellerId, KEYWORD + "-13", "public", base.minusSeconds(100), null);
        p14 = product(sellerId, KEYWORD + "-14", "public", base, base);
        p15 = product(sellerId, KEYWORD + "-15", "off_shelf", base, null);
        p16 = product(otherSellerId, KEYWORD + "-16", "public", base.minusSeconds(500), null);
        p17 = product(counterpartyId, KEYWORD + "-17", "in_trade", base, null);
        p18 = product(sellerId, KEYWORD + "-18", "in_trade", base, null);
        p19 = product(counterpartyId, KEYWORD + "-19", "in_trade", base, null);

        displayRestriction = http.db.sql("""
                insert into product_display_restriction
                    (product_id, source_type, source_ref_id, reason, basis_ref, created_by, created_at)
                values (?, 'admin_case', 900001, 'visibility fixture', 'case:900001', ?, now())
                returning restriction_id
                """).param(p13).param(sellerId).query(Long.class).single();

        tradeA = trade(p17, sellerId, counterpartyId);
        tradeB = trade(p18, viewerId, sellerId);
    }

    @Test
    void publicPagesBatchImagesAndAvatarsAcrossPageSizes() {
        var owner = http.account("batch-owner", "user");
        var second = http.account("batch-second", "user");
        long ownerId = http.accountId(owner);
        long secondId = http.accountId(second);
        long viewerId = http.accountId(viewer);
        String term = "batch-" + RUN;
        long category = http.db.sql("insert into category (created_by_admin_id) values (?) returning category_id")
                .param(ownerId).query(Long.class).single();
        http.db.sql("insert into category_name (category_id, name, name_kind) values (?, ?, 'main')")
                .param(category).param(term.substring(0, 14)).update();
        attachImage(ownerId, ownerId, true);
        attachImage(secondId, secondId, true);
        Instant base = Instant.now();
        long hidden = product(ownerId, term + "-restricted", "public", base.plusSeconds(1), null);
        http.db.sql("""
                insert into product_display_restriction
                    (product_id, source_type, source_ref_id, reason, basis_ref, created_by, created_at)
                values (?, 'admin_case', ?, 'batch fixture', 'batch', ?, now())
                """).param(hidden).param(hidden).param(ownerId).update();
        for (int i = 0; i < 22; i++) {
            long account = i == 1 ? secondId : ownerId;
            long id = product(account, term + i, "public", base.minusSeconds(i), null);
            http.db.sql("""
                    insert into product_category(product_id, category_id, source, created_by_kind, created_by_id)
                    values (?, ?, 'seller', 'seller', ?)
                    """).param(id).param(category).param(account).update();
            attachImage(account, id, false);
        }
        var stats = http.app.getBean(jakarta.persistence.EntityManagerFactory.class)
                .unwrap(org.hibernate.SessionFactory.class).getStatistics();
        boolean enabled = stats.isStatisticsEnabled();
        stats.setStatisticsEnabled(true);
        try {
            for (int size : List.of(1, 5, 20)) {
                long before = stats.getPrepareStatementCount();
                var directory = products.search(viewerId, term, List.of(), null, null, 1, size);
                long directoryCount = stats.getPrepareStatementCount() - before;
                before = stats.getPrepareStatementCount();
                var page = products.publicProductsBySeller(ownerId, 1, size);
                long sellerCount = stats.getPrepareStatementCount() - before;
                assertThat(directory.total()).isEqualTo(22);
                assertThat(page.total()).isEqualTo(21);
                for (var result : List.of(directory, page)) {
                    assertThat(result.items()).hasSize(size).allSatisfy(item -> {
                        assertThat(item.thumbnail()).isNotNull();
                        assertThat(item.thumbnail().url()).startsWith("https://");
                        assertThat(item.seller().avatarUrl()).startsWith("https://");
                        assertThat(item.categories()).hasSize(1);
                    });
                }
                assertThat(directoryCount).isLessThanOrEqualTo(8);
                assertThat(sellerCount).isLessThanOrEqualTo(8);
            }
        } finally {
            stats.setStatisticsEnabled(enabled);
        }
    }

    private static void attachImage(long account, long id, boolean avatar) {
        var purpose = avatar ? FilePurpose.ACCOUNT_AVATAR : FilePurpose.PRODUCT_IMAGE;
        var target = new UploadRegistration.Target(avatar ? "account" : "product", id);
        var env = http.app.getEnvironment();
        var location = new Location(env.getRequiredProperty("OSS_BUCKET"),
                env.getRequiredProperty("OSS_PREFIX") + "/" + purpose.value() + "/" + UUID.randomUUID());
        var registry = http.app.getBean(FileRegistry.class);
        Instant now = Instant.now();
        var file = registry.register(new UploadRegistration.Draft(account, purpose, avatar ? null : target,
                location, 8, "image/png", "integration", now, now.plusSeconds(300), now.plusSeconds(600)));
        registry.markVerified(file.fileId(), account, "etag-" + file.fileId(), new VerifiedContent(8, "image/png"));
        var references = http.app.getBean(FileReferences.class);
        new TransactionTemplate(http.app.getBean(PlatformTransactionManager.class)).executeWithoutResult(status ->
                references.attach(account, target, purpose, List.of(file.fileId()), avatar ? "avatar" : "image"));
    }

    @Test
    void frozenSellerProductsFollowDisplayAndTradeBlockersWithoutLeakingHistory() throws Exception {
        // Eligible products only, ordered by created_at DESC then numeric id DESC.
        assertThat(sellerPageIds(1, 2)).containsExactly(id(p12), id(p11));
        assertThat(sellerPageIds(2, 2)).containsExactly(id(p10));
        assertThat(sellerPageIds(3, 2)).isEmpty();
        assertThat(sellerPageTotal()).isEqualTo(3);
        assertThat(directoryIds()).containsExactly(id(p12), id(p11), id(p10), id(p16));

        assertThat(http.get(viewer, "/products/" + p12, 200).path("id").asString()).isEqualTo(id(p12));
        assertThat(http.get(seller, "/products/" + p12, 200).path("id").asString()).isEqualTo(id(p12));
        http.put(viewer, "/me/favorites/" + p12, null, 200);
        commentId = http.post(viewer, "/products/" + p12 + "/comments",
                "{\"body\":\"fixture visibility comment\"}", 201).path("id").asLong();
        assertThat(commentId).isPositive();

        // The seller is a buyer in tradeA: the whole seller catalogue leaves every public read.
        freezeA = freeze(tradeA, 900101);
        assertBlocked();

        // A second source where the seller is the seller role; the view still has one row per product.
        freezeB = freeze(tradeB, 900102);
        assertThat(http.db.sql("""
                select count(*) from public_product_block where product_id = ?
                """).param(p12).query(Long.class).single()).isEqualTo(1);
        assertBlocked();

        // Releasing one of two sources keeps the product hidden.
        endFreeze(freezeA);
        assertBlocked();

        // Releasing the last trade source restores only originally eligible products; 13 stays restricted.
        endFreeze(freezeB);
        assertThat(sellerPageIds(1, 2)).containsExactly(id(p12), id(p11));
        assertThat(sellerPageIds(2, 2)).containsExactly(id(p10));
        assertThat(sellerPageIds(3, 2)).isEmpty();
        assertThat(sellerPageTotal()).isEqualTo(3);
        assertThat(directoryIds()).containsExactly(id(p12), id(p11), id(p10), id(p16));
        assertThat(http.get(viewer, "/products/" + p12, 200).path("id").asString()).isEqualTo(id(p12));
        assertThat(http.get(viewer, "/me/favorites/" + p12, 200).path("valid").asBoolean()).isTrue();
        assertThat(http.get(stranger, "/products/" + p12 + "/comments", 200)
                .path("total").asLong()).isEqualTo(1);

        // Freezing only the viewer/buyer in another trade does not hide this seller's products.
        long viewerId = http.accountId(viewer);
        long buyerOnlyTrade = trade(p19, viewerId, http.accountId(counterparty));
        long buyerOnlyFreeze = freeze(buyerOnlyTrade, 900103);
        assertThat(sellerPageIds(1, 2)).containsExactly(id(p12), id(p11));
        assertThat(http.get(viewer, "/products/" + p12, 200).path("id").asString()).isEqualTo(id(p12));
        assertThat(http.get(viewer, "/me/favorites/" + p12, 200).path("valid").asBoolean()).isTrue();
        assertThat(directoryIds()).containsExactly(id(p12), id(p11), id(p10), id(p16));
        endFreeze(buyerOnlyFreeze);

        // Releasing the display restriction restores 13 as well; deleted 14 and off-shelf 15 stay out.
        http.db.sql("""
                update product_display_restriction
                   set released_at = now(), released_by = ?, release_reason = 'fixture release',
                       release_basis_ref = 'case:900001'
                 where restriction_id = ? and released_at is null
                """).param(sellerId).param(displayRestriction).update();
        assertThat(sellerPageTotal()).isEqualTo(4);
        assertThat(sellerPageIds(1, 4)).contains(id(p13), id(p12), id(p11), id(p10));
        assertThat(directoryIds()).containsExactly(id(p13), id(p12), id(p11), id(p10), id(p16));
        assertThat(directoryIds()).doesNotContain(id(p14), id(p15));
    }

    private static void assertBlocked() throws Exception {
        assertThat(sellerPageIds(1, 20)).isEmpty();
        assertThat(sellerPageTotal()).isZero();
        assertThat(directoryIds()).containsExactly(id(p16));
        JsonNode detail = http.get(viewer, "/products/" + p12, 404);
        assertThat(detail.path("error").path("code").asString()).isEqualTo("RESOURCE_NOT_VISIBLE");
        assertThat(http.get(seller, "/products/" + p12, 200).path("id").asString()).isEqualTo(id(p12));

        JsonNode favorite = http.get(viewer, "/me/favorites/" + p12, 200);
        assertThat(favorite.path("favorited").asBoolean()).isTrue();
        assertThat(favorite.path("valid").asBoolean()).isFalse();
        JsonNode favorites = http.get(viewer, "/me/favorites", 200);
        assertThat(favorites.path("items").size()).isEqualTo(1);
        assertThat(favorites.path("items").get(0).path("status").asString()).isEqualTo("invalid");
        assertThat(favorites.path("items").get(0).path("product").isNull()).isTrue();
        JsonNode addFavorite = http.put(stranger, "/me/favorites/" + p12, null, 404);
        assertThat(addFavorite.path("error").path("code").asString()).isEqualTo("RESOURCE_NOT_VISIBLE");

        JsonNode hiddenComments = http.get(stranger, "/products/" + p12 + "/comments", 404);
        assertThat(hiddenComments.path("error").path("code").asString()).isEqualTo("RESOURCE_NOT_VISIBLE");
        assertThat(http.get(viewer, "/products/" + p12 + "/comments", 200)
                .path("total").asLong()).isEqualTo(1);

        for (int attempt = 0; attempt < 2; attempt++) {
            JsonNode stalePurchase = http.post(viewer, "/products/" + p12 + "/purchase-requests",
                    "{\"expected_product_version\":1}", 409);
            assertThat(stalePurchase.path("error").path("code").asString()).isEqualTo("TRADE_FROZEN");
        }
    }

    private static List<String> sellerPageIds(int page, int pageSize) throws Exception {
        var expected = products.publicProductsBySeller(sellerId, page, pageSize);
        var body = http.get(viewer, "/sellers/" + sellerId + "?page=" + page + "&page_size=" + pageSize, 200);
        assertThat(body.at("/ban/is_banned").asBoolean()).isFalse();
        assertThat(body.at("/ban/has_ban_history").asBoolean()).isFalse();
        var result = body.path("products");
        assertThat(result.path("page").asInt()).isEqualTo(page);
        assertThat(result.path("page_size").asInt()).isEqualTo(pageSize);
        assertThat(result.path("total").asLong()).isEqualTo(expected.total());
        var ids = result.path("items").valueStream().map(item -> item.path("id").asString()).toList();
        assertThat(ids).containsExactlyElementsOf(expected.items().stream().map(ProductService.ProductSummary::id).toList());
        return ids;
    }

    private static long sellerPageTotal() throws Exception {
        return http.get(viewer, "/sellers/" + sellerId + "?page_size=2", 200).at("/products/total").asLong();
    }

    private static List<String> directoryIds() throws Exception {
        JsonNode body = http.get(viewer, "/products?keyword=" + KEYWORD + "&page=1&page_size=50", 200);
        List<String> ids = new ArrayList<>();
        for (JsonNode item : body.path("items")) {
            ids.add(item.path("id").asString());
        }
        assertThat(body.required("total").asLong()).isEqualTo(ids.size());
        return ids;
    }

    private static long product(long sellerAccountId, String title, String state, Instant createdAt,
                                Instant deletedAt) {
        long productId = http.db.sql("""
                insert into product (seller_account_id, title, description, price_cents, lifecycle_state,
                    content_version, created_at, updated_at)
                values (?, ?, 'visibility fixture', 1200, ?, 1, ?, ?)
                returning product_id
                """).param(sellerAccountId).param(title).param(state).param(at(createdAt)).param(at(createdAt))
                .query(Long.class).single();
        if (deletedAt != null) {
            http.db.sql("update product set deleted_at = ? where product_id = ?")
                    .param(at(deletedAt)).param(productId).update();
        }
        return productId;
    }

    private static OffsetDateTime at(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static long trade(long productId, long buyerId, long sellerAccountId) {
        return http.db.sql("""
                insert into trade (product_id, buyer_id, seller_id, status, requested_at, responded_at,
                    created_at, updated_at)
                values (?, ?, ?, 'in_progress', now(), now(), now(), now()) returning id
                """).param(productId).param(buyerId).param(sellerAccountId).query(Long.class).single();
    }

    private static long freeze(long tradeId, long caseId) {
        return http.db.sql("""
                insert into trade_freeze (trade_id, source, source_ref, reason, started_at)
                values (?, 'admin_case', ?, 'visibility fixture freeze', now()) returning id
                """).param(tradeId).param(caseId).query(Long.class).single();
    }

    private static void endFreeze(long freezeId) {
        http.db.sql("update trade_freeze set ended_at = now() where id = ? and ended_at is null")
                .param(freezeId).update();
    }

    private static String id(long value) {
        return Long.toString(value);
    }
}
