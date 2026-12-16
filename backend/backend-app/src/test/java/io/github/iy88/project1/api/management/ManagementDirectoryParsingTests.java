package io.github.iy88.project1.api.management;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.iy88.project1.api.management.ManagementDirectoryQueries.Status;
import io.github.iy88.project1.core.BusinessError;
import org.junit.jupiter.api.Test;

/** Path and query parsing of the management account entry (CHG-028). */
class ManagementDirectoryParsingTests {
    @Test
    void pathIdentifierMustBeAPositiveDecimalInRange() {
        assertThat(ManagementDirectoryController.accountId("1")).isEqualTo(1L);
        assertThat(ManagementDirectoryController.accountId("9223372036854775807"))
                .isEqualTo(Long.MAX_VALUE);
        for (String invalid : new String[]{"", "0", "01", " 42", "42 ", "-1", "abc", "1.0", "+1",
                "99999999999999999999", "0x10"}) {
            assertThatThrownBy(() -> ManagementDirectoryController.accountId(invalid))
                    .as("account id %s", invalid)
                    .isInstanceOfSatisfying(BusinessError.class, failure -> {
                        assertThat(failure.code()).isEqualTo("INPUT_INVALID");
                        assertThat(failure.status()).isEqualTo(422);
                    });
        }
    }

    @Test
    void statusDefaultsToAllAndSelectsTheActualReleaseFact() {
        assertThat(Status.parse(null)).isEqualTo(Status.ALL);
        assertThat(Status.parse("")).isEqualTo(Status.ALL);
        assertThat(Status.parse("all").predicate()).isEmpty();
        assertThat(Status.parse("active").predicate()).isEqualTo(" and b.released_at is null");
        assertThat(Status.parse("released").predicate()).isEqualTo(" and b.released_at is not null");
    }

    @Test
    void unknownStatusIsAnInputError() {
        for (String invalid : new String[]{"Active", "expired", "ban"}) {
            assertThatThrownBy(() -> Status.parse(invalid))
                    .as("status %s", invalid)
                    .isInstanceOfSatisfying(BusinessError.class, failure -> {
                        assertThat(failure.code()).isEqualTo("INPUT_INVALID");
                        assertThat(failure.status()).isEqualTo(422);
                    });
        }
    }
}
