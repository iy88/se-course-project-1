package io.github.iy88.project1.api.seller;

import io.github.iy88.project1.product.application.ProductService;

/** One-based catalogue page scoped to a seller, with visibility enforced before pagination. */
public interface SellerProducts {
    ProductService.PageResult<ProductService.ProductSummary> page(long sellerAccountId, int page, int pageSize);
}
