package io.github.iy88.project1.product.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/**
 * Read-only mapping of the {@code public_product_block} view.
 *
 * <p>The view is the single source for public product visibility; product writes and lifecycle
 * state remain in their owning tables.</p>
 */
@Entity
@Immutable
@Table(name = "public_product_block")
public class PublicProductBlock {
    @Id
    @Column(name = "product_id", nullable = false)
    private Long productId;

    protected PublicProductBlock() {
    }

    public long productId() {
        return productId;
    }
}
