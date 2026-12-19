package com.campus.contest.common.log;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EmailMaskerTest {

    @Test
    void masksEmailLocalPartAndNormalizesCase() {
        assertThat(EmailMasker.mask(" Student@Example.COM ")).isEqualTo("s***@example.com");
        assertThat(EmailMasker.mask("a@b.example")).isEqualTo("a***@b.example");
    }

    @Test
    void handlesNullBlankAndNonEmailValuesWithoutLeakingLocalPart() {
        assertThat(EmailMasker.mask(null)).isNull();
        assertThat(EmailMasker.mask("   ")).isEmpty();
        assertThat(EmailMasker.mask("student")).isEqualTo("s***");
    }
}
