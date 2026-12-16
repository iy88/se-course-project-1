package io.github.iy88.project1.trade.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Seller-facing aggregate over completed trades and buyer-to-seller reviews.
 *
 * <p>Only aggregates leave this read model: no review body, author, trade or amount details.
 * Reviews that governance removed are excluded from the rating numbers, while a completed sale
 * without a review still counts towards {@code completedSaleCount}.
 */
@Service
@Profile("infrastructure")
public class SellerTradeStats {
    private static final String EFFECTIVE_REVIEW = """
            from trade_review r
            join trade t on t.id = r.trade_id
            where t.seller_id = :seller
              and t.status = 'completed'
              and r.reviewer_id = t.buyer_id
              and r.reviewee_id = t.seller_id
              and r.visible = true
              and r.removed_at is null
            """;

    private final JdbcClient jdbc;

    public SellerTradeStats(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Stats forSeller(long sellerAccountId) {
        long completed = jdbc.sql("""
                select count(*)
                from trade
                where seller_id = :seller and status = 'completed'
                """).param("seller", sellerAccountId).query(Long.class).single();
        Totals totals = jdbc.sql("select count(*) as counted, coalesce(sum(r.rating), 0) as total "
                + EFFECTIVE_REVIEW)
                .param("seller", sellerAccountId)
                .query((row, index) -> new Totals(row.getLong("counted"), row.getLong("total")))
                .single();
        Optional<Integer> latest = jdbc.sql("select r.rating " + EFFECTIVE_REVIEW
                        + " order by t.ended_at desc, t.id desc limit 1")
                .param("seller", sellerAccountId)
                .query(Integer.class)
                .optional();
        return new Stats(completed, totals.counted(), average(totals.total(), totals.counted()),
                latest.orElse(null));
    }

    /** Two-decimal half-up mean; null when the seller has no effective rating. */
    static BigDecimal average(long total, long counted) {
        if (counted == 0) {
            return null;
        }
        return BigDecimal.valueOf(total).divide(BigDecimal.valueOf(counted), 2, RoundingMode.HALF_UP);
    }

    private record Totals(long counted, long total) {
    }

    /**
     * One seller's public trading summary. {@code averageRating} is null exactly when
     * {@code effectiveRatingCount} is zero.
     */
    public record Stats(long completedSaleCount, long effectiveRatingCount, BigDecimal averageRating,
                        Integer latestRating) {
    }
}
