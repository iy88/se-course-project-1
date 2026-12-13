package io.github.iy88.project1.api.seller;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.iy88.project1.account.application.AccountQueries;
import io.github.iy88.project1.account.application.AccountRestrictions;
import io.github.iy88.project1.api.PageSettings;
import io.github.iy88.project1.core.BusinessError;
import io.github.iy88.project1.product.application.ProductService;
import io.github.iy88.project1.trade.application.SellerTradeStats;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Public seller profile assembled from the modules that own each fact.
 *
 * <p>One short read-only snapshot supplies the seller identity, the completed-sale and rating
 * summary, the account restriction labels and the first product page. Only the aggregates leave
 * this projection: no review text, author, trade or amount details are returned.
 */
@Service
@Profile("infrastructure")
public class SellerQueries {
    private final AccountQueries accounts;
    private final AccountRestrictions restrictions;
    private final SellerTradeStats tradeStats;
    private final ObjectProvider<SellerProducts> products;
    private final PageSettings pages;
    private final Clock clock;

    public SellerQueries(AccountQueries accounts, AccountRestrictions restrictions, SellerTradeStats tradeStats,
                         ObjectProvider<SellerProducts> products, PageSettings pages, ObjectProvider<Clock> clocks) {
        this.accounts = accounts;
        this.restrictions = restrictions;
        this.tradeStats = tradeStats;
        this.products = products;
        this.pages = pages;
        this.clock = clocks.getIfAvailable(Clock::systemUTC);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SellerView view(long accountId, Integer page, Integer pageSize) {
        int currentPage = page == null ? 1 : page;
        int size = pageSize == null ? pages.pageSizeDefault() : pageSize;
        if (currentPage < 1 || size < 1 || size > pages.pageSizeMax()) {
            throw new BusinessError("INPUT_INVALID", 422, "分页参数无效");
        }
        Instant asOf = clock.instant();
        AccountQueries.Profile profile = accounts.profile(accountId)
                .orElseThrow(() -> new BusinessError("RESOURCE_NOT_VISIBLE", 404, "内容不存在，或你当前无权查看。"));
        SellerTradeStats.Stats stats = tradeStats.forSeller(accountId);
        AccountRestrictions.BanState ban = restrictions.banState(accountId, asOf);
        SellerProducts source = products.getIfAvailable();
        if (source == null) {
            // The product page arrives with #198; report the missing dependency instead of an empty page.
            throw new BusinessError("QUERY_DEPENDENCY_UNAVAILABLE", 503, "卖家商品查询暂时不可用");
        }
        ProductService.PageResult<ProductService.ProductSummary> listed = source.page(accountId, currentPage, size);
        return new SellerView(
                new ProductService.SellerRef(Long.toString(accountId), profile.displayName(), profile.avatarUrl()),
                new Stats(stats.completedSaleCount(), stats.effectiveRatingCount(), stats.averageRating(),
                        stats.latestRating()),
                new Ban(ban.active(), ban.history()), listed, asOf);
    }

    public record SellerView(ProductService.SellerRef seller, Stats stats, Ban ban,
                             ProductService.PageResult<ProductService.ProductSummary> products, Instant asOf) {
    }

    /** Aggregate trading summary; both rating numbers are null for a seller without a rating. */
    public record Stats(long completedSaleCount, long effectiveRatingCount, BigDecimal averageRating,
                        Integer latestRating) {
    }

    /** Public restriction labels; a trade freeze never becomes an account ban. */
    public record Ban(@JsonProperty("is_banned") boolean banned,
                      @JsonProperty("has_ban_history") boolean banHistory) {
    }
}
