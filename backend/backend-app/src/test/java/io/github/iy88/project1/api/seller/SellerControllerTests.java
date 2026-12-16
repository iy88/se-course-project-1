package io.github.iy88.project1.api.seller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.iy88.project1.account.application.SessionService;
import io.github.iy88.project1.api.account.CurrentAccount;
import io.github.iy88.project1.core.BusinessError;
import io.github.iy88.project1.product.application.ProductService;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

class SellerControllerTests {
    private static final Instant NOW = Instant.parse("2026-12-13T10:00:00Z");

    private SellerQueries queries;
    private SellerController controller;

    @BeforeEach
    void setUp() {
        queries = mock(SellerQueries.class);
        CurrentAccount current = new CurrentAccount(null) {
            @Override
            public SessionService.Identity require(HttpServletRequest request) {
                if (request.getHeader("X-Test-Anonymous") != null) {
                    throw new BusinessError("AUTHENTICATION_REQUIRED", 401, "请先登录");
                }
                return null;
            }
        };
        controller = new SellerController(queries, current);
    }

    @Test
    void reportsUnavailableCatalogue() {
        when(queries.view(7L, null, null))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("catalogue offline"));
        assertThatThrownBy(() -> controller.seller("7", null, null, new MockHttpServletRequest()))
                .isInstanceOfSatisfying(BusinessError.class, failure -> {
                    assertThat(failure.status()).isEqualTo(503);
                    assertThat(failure.code()).isEqualTo("QUERY_DEPENDENCY_UNAVAILABLE");
                });
    }

    @Test
    void returnsTheSnapshotAsNoStore() {
        SellerQueries.SellerView view = new SellerQueries.SellerView(
                new ProductService.SellerRef("7", "卖家", null),
                new SellerQueries.Stats(2, 1, new BigDecimal("4.50"), 5),
                new SellerQueries.Ban(false, true),
                new ProductService.PageResult<>(List.of(), 1, 20, 0),
                NOW);
        when(queries.view(7L, null, null)).thenReturn(view);

        var response = controller.seller("7", null, null, new MockHttpServletRequest());

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(response.getBody()).isSameAs(view);
    }

    @Test
    void requiresAnAuthenticatedViewer() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Test-Anonymous", "1");

        assertThatThrownBy(() -> controller.seller("7", null, null, request))
                .isInstanceOf(BusinessError.class)
                .satisfies(error -> {
                    assertThat(((BusinessError) error).code()).isEqualTo("AUTHENTICATION_REQUIRED");
                    assertThat(((BusinessError) error).status()).isEqualTo(401);
                });
        verifyNoInteractions(queries);
    }

    @Test
    void rejectsIdentifiersThatAreNotPositiveDecimals() {
        for (String value : new String[] {null, "", "abc", "0", "07", "-1", "1.5", "+7", " 7", "9223372036854775808"}) {
            assertThatThrownBy(() -> controller.seller(value, null, null, new MockHttpServletRequest()))
                    .isInstanceOf(BusinessError.class)
                    .satisfies(error -> {
                        BusinessError failure = (BusinessError) error;
                        assertThat(failure.code()).isEqualTo("INPUT_INVALID");
                        assertThat(failure.status()).isEqualTo(422);
                    });
        }
        verifyNoInteractions(queries);
    }

    @Test
    void serialisesTheRestrictionFlagsWithTheContractNames() {
        JsonMapper mapper = JsonMapper.builder()
                .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                .build();

        String ban = mapper.writeValueAsString(new SellerQueries.Ban(true, true));
        String stats = mapper.writeValueAsString(new SellerQueries.Stats(3, 2, new BigDecimal("4.50"), 5));

        assertThat(ban).contains("\"is_banned\":true").contains("\"has_ban_history\":true");
        assertThat(stats).contains("\"completed_sale_count\":3")
                .contains("\"effective_rating_count\":2")
                .contains("\"average_rating\":4.50")
                .contains("\"latest_rating\":5");
    }
}
