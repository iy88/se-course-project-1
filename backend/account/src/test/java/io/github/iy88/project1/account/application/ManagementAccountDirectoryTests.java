package io.github.iy88.project1.account.application;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.iy88.project1.account.application.ManagementAccountDirectory.KeywordFilter;
import org.junit.jupiter.api.Test;

/**
 * The management directory search classifies its input once: a trimmed all-decimal value is an
 * exact account identifier, while every other value is a literal display-name substring. Neither
 * branch may treat % or _ as a wildcard.
 */
class ManagementAccountDirectoryTests {
    @Test
    void blankKeywordDoesNotFilter() {
        assertThat(KeywordFilter.parse(null).active()).isFalse();
        assertThat(KeywordFilter.parse("   ").active()).isFalse();
        assertThat(KeywordFilter.parse("").kind()).isEqualTo(KeywordFilter.Kind.NONE);
    }

    @Test
    void decimalKeywordIsAnExactAccountIdentifier() {
        var found = KeywordFilter.parse("  42 ");
        assertThat(found.kind()).isEqualTo(KeywordFilter.Kind.ACCOUNT_ID);
        assertThat(found.accountId()).isEqualTo(42L);
        assertThat(found.predicate()).isEqualTo("a.account_id = :account_id");
        assertThat(KeywordFilter.parse("0042").accountId()).isEqualTo(42L);
    }

    @Test
    void identifierOutsideTheBackendRangeMatchesNothing() {
        var overflowed = KeywordFilter.parse("99999999999999999999");
        assertThat(overflowed.kind()).isEqualTo(KeywordFilter.Kind.ACCOUNT_ID);
        assertThat(overflowed.accountId()).isZero();
    }

    @Test
    void otherKeywordsCompareTheDisplayNameAsALiteralSubstring() {
        var found = KeywordFilter.parse("  Old Book ");
        assertThat(found.kind()).isEqualTo(KeywordFilter.Kind.DISPLAY_NAME);
        assertThat(found.text()).isEqualTo("old book");
        assertThat(found.predicate()).isEqualTo("strpos(lower(a.display_name), :display_name) > 0");
    }

    @Test
    void wildcardCharactersStayData() {
        assertThat(KeywordFilter.parse("50%").text()).isEqualTo("50%");
        assertThat(KeywordFilter.parse("a_b").text()).isEqualTo("a_b");
    }

    @Test
    void nonAsciiDigitsAreNotAnAccountIdentifier() {
        assertThat(KeywordFilter.parse("４２").kind()).isEqualTo(KeywordFilter.Kind.DISPLAY_NAME);
    }
}
