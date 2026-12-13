package io.github.iy88.project1.api.seller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.iy88.project1.account.application.AccountQueries;
import io.github.iy88.project1.account.application.AccountRestrictions;
import io.github.iy88.project1.api.PageSettings;
import io.github.iy88.project1.core.BusinessError;
import io.github.iy88.project1.product.application.ProductService;
import io.github.iy88.project1.trade.application.SellerTradeStats;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class SellerQueriesTests {
    private static final long SELLER = 7L;
    private static final Instant NOW = Instant.parse("2026-12-13T10:00:00Z");

    private AccountQueries accounts;
    private AccountRestrictions restrictions;
    private SellerTradeStats tradeStats;
    private SellerProducts products;
    private SellerQueries queries;

    @BeforeEach
    void setUp() {
        accounts = mock(AccountQueries.class);
        restrictions = mock(AccountRestrictions.class);
        tradeStats = mock(SellerTradeStats.class);
        products = mock(SellerProducts.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<SellerProducts> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(products);
        queries = new SellerQueries(accounts, restrictions, tradeStats, provider,
                new PageSettings(20, 100), clockProvider());
        when(accounts.profile(SELLER)).thenReturn(Optional.of(new AccountQueries.Profile(SELLER, "卖家", null)));
        when(tradeStats.forSeller(SELLER)).thenReturn(new SellerTradeStats.Stats(2, 1,
                new BigDecimal("4.50"), 5));
        when(restrictions.banState(SELLER, NOW)).thenReturn(new AccountRestrictions.BanState(false, true));
        when(products.page(SELLER, 1, 20)).thenReturn(new ProductService.PageResult<>(
                List.of(summary("12")), 1, 20, 1));
    }

    @Test
    void assemblesTheProfileFromEachOwningModuleInOneSnapshot() {
        SellerQueries.SellerView view = queries.view(SELLER, null, null);

        assertThat(view.seller().id()).isEqualTo("7");
        assertThat(view.seller().displayName()).isEqualTo("卖家");
        assertThat(view.stats().completedSaleCount()).isEqualTo(2);
        assertThat(view.stats().averageRating()).isEqualByComparingTo("4.50");
        assertThat(view.stats().latestRating()).isEqualTo(5);
        assertThat(view.ban().banned()).isFalse();
        assertThat(view.ban().banHistory()).isTrue();
        assertThat(view.products().items()).hasSize(1);
        assertThat(view.products().total()).isEqualTo(1);
        assertThat(view.asOf()).isEqualTo(NOW);
    }

    @Test
    void hidesAnUnknownAccountAsNotVisible() {
        when(accounts.profile(404L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> queries.view(404L, null, null))
                .isInstanceOf(BusinessError.class)
                .satisfies(error -> {
                    BusinessError failure = (BusinessError) error;
                    assertThat(failure.code()).isEqualTo("RESOURCE_NOT_VISIBLE");
                    assertThat(failure.status()).isEqualTo(404);
                });
        verify(products, never()).page(anyLong(), anyInt(), anyInt());
    }

    @Test
    void reportsAnUnavailableProductQueryInsteadOfAnEmptyPage() {
        @SuppressWarnings("unchecked")
        ObjectProvider<SellerProducts> missing = mock(ObjectProvider.class);
        when(missing.getIfAvailable()).thenReturn(null);
        SellerQueries withoutProducts = new SellerQueries(accounts, restrictions, tradeStats, missing,
                new PageSettings(20, 100), clockProvider());

        assertThatThrownBy(() -> withoutProducts.view(SELLER, 1, 20))
                .isInstanceOf(BusinessError.class)
                .satisfies(error -> {
                    BusinessError failure = (BusinessError) error;
                    assertThat(failure.code()).isEqualTo("QUERY_DEPENDENCY_UNAVAILABLE");
                    assertThat(failure.status()).isEqualTo(503);
                });
    }

    @Test
    void rejectsPaginationOutsideTheContractRange() {
        for (Integer[] page : List.of(new Integer[] {0, null}, new Integer[] {1, 0},
                new Integer[] {1, 101}, new Integer[] {-1, 20})) {
            assertThatThrownBy(() -> queries.view(SELLER, page[0], page[1]))
                    .isInstanceOf(BusinessError.class)
                    .satisfies(error -> assertThat(((BusinessError) error).code()).isEqualTo("INPUT_INVALID"));
        }
    }

    @Test
    void usesTheConfiguredDefaultsWhenPagingIsOmitted() {
        queries.view(SELLER, null, 40);

        verify(products).page(SELLER, 1, 40);
    }

    private static ProductService.ProductSummary summary(String id) {
        return new ProductService.ProductSummary(id, "商品", 100L, null, List.of(),
                new ProductService.SellerRef("7", "卖家", null), NOW);
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<Clock> clockProvider() {
        ObjectProvider<Clock> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable(org.mockito.ArgumentMatchers.any()))
                .thenReturn(Clock.fixed(NOW, ZoneOffset.UTC));
        return provider;
    }
}
