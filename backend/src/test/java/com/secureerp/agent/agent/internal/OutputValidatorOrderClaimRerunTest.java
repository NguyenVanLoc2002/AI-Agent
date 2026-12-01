package com.secureerp.agent.agent.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.secureerp.agent.agent.internal.OutputValidator.Rejection;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * MUTATION-RERUN-A83-A86 (A-94): cases for the A-83 mutants that survived the corrected mutation run. Most of them
 * survived because the copy without diacritics caught the same sentence, so each case uses a word only one of the
 * two rules knows: the verb "đặt" and the word "ổn" exist only on the rule with diacritics (on the copy "dat" is also
 * "đạt", "on" also "ôn"/"ơn"), and a misspelled tone ("nàỵ", "xọng") exists only on the copy.
 */
class OutputValidatorOrderClaimRerunTest {

    private static final Set<String> NO_CODES = Set.of();

    @ParameterizedTest
    @ValueSource(strings = {
        // Caught by BARE_CLAIM (with diacritics) only: the copy has no "dat" verb.
        // "lead removed": "Dạ," / "Vâng," before the claim.
        "Dạ, đã đặt rồi ạ.",
        "Vâng, đã đặt rồi anh nhé.",
        // "lead no 'anh,'": the customer named before the claim.
        "Anh, đã đặt rồi ạ.",
        "Chị, em đã đặt rồi nhé.",
        // "bare passive needs da": "được" without "đã".
        "Được đặt rồi ạ.",
        "Dạ, được bên em đặt rồi ạ.",
        // Caught by A_BARE_CLAIM (copy) only: plain "da" is no DA_TYPO.
        // "da after word: no comma-space": a word, a comma and a space before "da".
        "Vang, da duyet roi.",
        "Ok, da chot roi nhe.",
        // Caught by DONE_WORD_CLAIM X2 (with diacritics) only: the copy has no "on".
        // "X2 subject no demonstratives": a demonstrative between "đơn" and "ổn".
        "Đơn này ổn rồi ạ.",
        "Đơn hôm qua ổn rồi anh nhé.",
        // "X2 subject cua 1-2 words": three words after "của".
        "Đơn của công ty anh ổn rồi ạ.",
        // "X2 subject single aux": two auxiliaries before "ổn".
        "Đơn cũng đã ổn rồi ạ.",
        // Caught by A_DONE_WORD_CLAIM X2 (copy) only: deliberate tone typos the rule with diacritics does not read.
        // "copy X2 no demonstratives": "nàỵ" for "này".
        "Đơn nàỵ xong rồi ạ.",
        // "copy X2 no xong": "xọng" for "xong".
        "Đơn hàng xọng rồi ạ.",
        // The other side of the question pair below (review QA, recommended test 3).
        "Đơn xong rồi.",
    })
    void claimsOnlyOneRuleCatchesAreRejected(String text) {
        assertThat(OutputValidator.check(text, NO_CODES)).as(text).contains(Rejection.ORDER_CLAIM);
    }

    /** "X2 no question": a question with one word between "xong/ok" and "chưa" is no claim. */
    @ParameterizedTest
    @ValueSource(strings = {
        "Đơn xong rồi chưa?",
        "Đơn hàng ổn rồi chưa ạ?",
    })
    void questionWithAWordBeforeChuaPasses(String text) {
        assertThat(OutputValidator.check(text, NO_CODES)).as(text).isEmpty();
    }
}
