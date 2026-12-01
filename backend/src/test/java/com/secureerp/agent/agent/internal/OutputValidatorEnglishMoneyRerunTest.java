package com.secureerp.agent.agent.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * MUTATION-RERUN-A83-A86 (A-95): the A-86 mutant "codes before no left boundary" survived the corrected mutation run.
 * A currency code before a number is a whole word only: a model name ending in one of the codes, followed by a number,
 * is no amount ("Grandeur" ends in "eur").
 */
class OutputValidatorEnglishMoneyRerunTest {

    private static final Set<String> NO_CODES = Set.of();

    @ParameterizedTest
    @ValueSource(strings = {
        "Hyundai Grandeur 2.4 dùng má phanh trước loại lớn.",
        "Xe Grandeur 2 cửa hay 4 cửa ạ?",
    })
    void aWordEndingInACurrencyCodeBeforeANumberPasses(String text) {
        assertThat(OutputValidator.check(text, NO_CODES)).as(text).isEmpty();
    }
}
