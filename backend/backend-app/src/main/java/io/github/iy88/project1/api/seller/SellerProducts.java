package io.github.iy88.project1.api.seller;

import io.github.iy88.project1.product.application.ProductService;

/**
 * Seller-scoped page of products that the catalogue currently exposes.
 *
 * <p>The product module owns the query. #198 adds
 * {@code ProductService.publicProductsBySeller(long, int, int)} and this port is wired to it, so the
 * seller endpoint never reads the product repository, the seller management query or a page-level
 * filter. Pages are one-based and already validated by the caller.
 */
public interface SellerProducts {
    ProductService.PageResult<ProductService.ProductSummary> page(long sellerAccountId, int page, int pageSize);
}
