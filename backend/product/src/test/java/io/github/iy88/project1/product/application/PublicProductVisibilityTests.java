package io.github.iy88.project1.product.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.iy88.project1.product.persistence.PublicProductBlockRepository;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PublicProductVisibilityTests {
    private final PublicProductBlockRepository blocks = mock(PublicProductBlockRepository.class);
    private final PublicProductVisibility visibility = new PublicProductVisibility(blocks);

    @Test
    void emptyAndInvalidBatchInputsDoNotQueryTheView() {
        assertThat(visibility.blockedIds(null)).isEmpty();
        assertThat(visibility.blockedIds(List.of())).isEmpty();
        assertThat(visibility.blockedIds(Arrays.asList(null, 0L, -1L))).isEmpty();
        verify(blocks, never()).findProductIdsIn(anyCollection());
        assertThat(visibility.isBlocked(0)).isFalse();
        verify(blocks, never()).existsById(0);
    }

    @Test
    void batchLookupKeepsOnlyDistinctPositiveIdsAndReturnsOneSet() {
        when(blocks.findProductIdsIn(List.of(12L, 11L))).thenReturn(List.of(12L));

        Set<Long> blocked = visibility.blockedIds(Arrays.asList(12L, 11L, 12L, null, -1L));

        assertThat(blocked).containsExactly(12L);
        verify(blocks).findProductIdsIn(List.of(12L, 11L));
    }

    @Test
    void singleLookupDelegatesToTheSameView() {
        when(blocks.existsById(12L)).thenReturn(true);

        assertThat(visibility.isBlocked(12L)).isTrue();
        verify(blocks).existsById(12L);
    }
}
