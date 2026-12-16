package io.github.iy88.project1.product.persistence;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Read-only access to the public product block projection. */
public interface PublicProductBlockRepository extends Repository<PublicProductBlock, Long> {
    boolean existsById(long productId);

    @Query("select b.productId from PublicProductBlock b where b.productId in :productIds")
    List<Long> findProductIdsIn(@Param("productIds") Collection<Long> productIds);
}
