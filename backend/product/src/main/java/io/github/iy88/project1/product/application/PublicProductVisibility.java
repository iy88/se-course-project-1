package io.github.iy88.project1.product.application;

import io.github.iy88.project1.product.persistence.PublicProductBlockRepository;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * Product-owned read boundary for public product visibility.
 *
 * <p>A blocked product stays out of public detail, search, seller listings, comments, favourites
 * and summaries. Owner management, authorized case reads and historical trade snapshots do not use
 * this boundary.</p>
 */
@Service
@Profile("infrastructure")
public class PublicProductVisibility {
    private final PublicProductBlockRepository blocks;

    public PublicProductVisibility(PublicProductBlockRepository blocks) {
        this.blocks = blocks;
    }

    public boolean isBlocked(long productId) {
        return productId > 0 && blocks.existsById(productId);
    }

    public Set<Long> blockedIds(Collection<Long> productIds) {
        if (productIds == null || productIds.isEmpty()) {
            return Set.of();
        }
        List<Long> ids = productIds.stream()
                .filter(id -> id != null && id > 0)
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(new LinkedHashSet<>(blocks.findProductIdsIn(ids)));
    }
}
