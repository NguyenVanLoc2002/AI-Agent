package com.secureerp.agent.agent.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.secureerp.agent.agent.internal.OutputValidator.Rejection;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * OUTPUT-CODE-LOOKALIKE (A-100, owner 2026-12-01 1A–4A, after the reviews 5A–7A). (2A, 6A) Letters that stand for digits
 * inside a number (0-like letters O, o, Ọ, Ô, Ơ… for 0; l, I for 1) are read as digits by the money, stock and
 * long-number rules, also across groups of three, glued to a word, or as a final "l" before a money unit; (7A) letters
 * only, right before a money unit or a count ("lOO nghìn"). (3A, 5A) A part code in any case and with Vietnamese letters
 * is checked like an upper-case one; times, ranges, threads, oil, tyre and battery sizes and dimensions are neither.
 * Each amount case below passed before A-100 (no case that a digit alone already blocked).
 */
class OutputValidatorLookalikeTest {

    private static final String OE = "04465-0K290";
    private static final Set<String> ALLOWED = Set.of(OE);

    private static Optional<Rejection> check(String text) {
        return OutputValidator.check(text, ALLOWED);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // O/o and l/I.
        "Bộ này l5O nghìn", "Khoảng 1O tr", "Chỉ 2OO k thôi", "1,5OO,OOO VND", "Tầm 5oo nghìn", "Còn I2O nghìn",
        "35O USD", "khoảng 3OOk", "2OO đồng",
        // l or I as the only link to the amount (review QA M1).
        "50l nghìn", "5OI k", "2I nghìn",
        // Vietnamese 0-like letters (review security M1).
        "Bộ này 5ỌỌ nghìn", "Chỉ 2ÔÔ k", "1,5ỌỌ,ỌỌỌ VND", "3ơơ USD", "5OỌ nghìn",
        // Groups of three, glued to a word (review security M2, L1).
        "1 OOO OOO đ", "5OO_OOO đ", "5OO'OOO đ", "Tầm5OO nghìn", "khoảng5OO k",
        // Letters only before a money unit (7A).
        "lOO nghìn", "IOO tr", "Tầm 5 OO nghìn",
        // A technical shape never hides an amount after it.
        "3 x 5OO nghìn", "Combo 2 x 500 nghìn",
    })
    void amountsWithLetterDigitsAreRejected(String text) {
        assertThat(check(text)).as(text).contains(Rejection.MONEY);
    }

    /** Review QA M2: the fold feeds the stock and long-number rules too, with their own labels. */
    @Test
    void stockAndLongNumbersWithLetterDigitsAreRejected() {
        for (String text : List.of("Còn l5 cái", "5O bộ trong kho", "Kho còn IO bộ")) {
            assertThat(check(text)).as(text).contains(Rejection.STOCK_NUMBER);
        }
        assertThat(check("Số 1 2OO 345")).contains(Rejection.LONG_NUMBER);
    }

    @Test
    void foldingReadsOnlyRunsWithARealDigit() {
        assertThat(OutputValidator.foldDigitLookalikes("l5O nghìn, 1,5OO,OOO, O2, lOO, Ol, 2O5"))
                .isEqualTo("150 nghìn, 1,500,000, 02, lOO, Ol, 205");
        // A letter right before keeps a run that starts with a letter ("xO5"); a real digit starts one ("Tầm5OO").
        assertThat(OutputValidator.foldDigitLookalikes("xO5 Euro5 L200 Tầm5OO")).isEqualTo("xO5 Euro5 L200 Tầm500");
        // A final "l" is a litre unless a money unit follows.
        assertThat(OutputValidator.foldDigitLookalikes("2.0l 1000l 50l nghìn")).isEqualTo("2.0l 1000l 501 nghìn");
        assertThat(OutputValidator.foldDigitLookalikes("1 OOO OOO đ, Xe 2 OO")).isEqualTo("1 000 000 đ, Xe 2 OO");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "Mã Ạ1234Ẹ phù hợp", "Mã a1234e phù hợp", "Mã abc12345 nhé", "Dùng mã ab12cd34", "Mã ĐX12345 phù hợp",
        "Mã b1234 cho xe này", "Mã O9OO123456", "Mã l234567", "Mã 1234abcd",
    })
    void unknownCodesInAnyCaseAreRejected(String text) {
        assertThat(check(text)).as(text).contains(Rejection.UNKNOWN_PART_CODE);
    }

    /** A verified code typed in lower case is accepted, and its "0k" is no amount (it was MONEY before A-100). */
    @Test
    void aVerifiedCodeInLowerCaseIsAccepted() {
        assertThat(check("Mã 04465-0k290 phù hợp với xe của anh")).isEmpty();
        // Not verified in this turn: its "0k" reads as an amount before the unknown code (review QA L2).
        assertThat(OutputValidator.check("Mã 04465-0k290", Set.of())).contains(Rejection.MONEY);
        assertThat(check("Mã 04465-0k291 nhé")).contains(Rejection.MONEY);
    }

    /** An amount shaped like a code keeps its MONEY rejection (the unknown code is rejected after the money rules). */
    @ParameterizedTest
    @ValueSource(strings = {"eur45", "Giá500", "price95", "Bộ này 1tr25 thôi"})
    void anAmountShapedLikeACodeStaysMoney(String text) {
        assertThat(check(text)).as(text).contains(Rejection.MONEY);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "Cảm biến O2 phía trước", "Cảm biến Ô2", "Xe ô tô 2 cầu", "Xe chạy 1OO km thì thay dầu",
        "Mitsubishi L200 dùng má phanh này", "Có l2 loại", "Lốp cỡ 2O5 rộng", "Phiên bản 1.5l", "Đèn H4 và H7",
        "Ok 2 bộ nhé", "Hyundai Grand i10", "Mazda cx5", "Đèn h4", "Xe 1.6mt", "Đường kính 12.5mm", "Ống 12.5mm.",
        "Dung tích 1500cc", "Ford Ranger xls", "Xe đời 2019", "Euro5", "Vios 2019 bản e", "Kia k3 và k5",
        "Lọc gió cho Toyota Innova 2.0", "Ống 10.5mm và 12mm", "Xe tải h100", "Anh đừng lo k sao",
        // Litres (review security L7, QA L5).
        "Ford Ranger 2.0l 4x4", "Bản 1.5l, 2.0l", "Bình 1000l", "Thùng 2000lít",
        // Technical shapes (5A).
        "Cửa hàng mở 7h30-17h30", "Giao trong 24h-48h", "Mở lúc 08h00", "Open 8am-5pm", "Má phanh mòn 2-3mm thì thay",
        "Thay sau 40-60km", "Ốc bánh M12x1.5", "Bugi M14x1.25", "Dầu 10w-40 hoặc 5w-30", "Dầu 10W-40", "Dầu 0w20",
        "Lốp 205/55r16", "Lốp 205/55R16", "Ắc quy 55d23l", "Ắc quy 80D26R", "Kích thước 100x50mm", "Xe 4x4",
    })
    void ordinaryTextPasses(String text) {
        assertThat(check(text)).as(text).isEmpty();
    }

    /**
     * A-100 documented gaps (not blocked): letters only without a unit after them, a number with up to three letters
     * after it, a group right after a verified code, other letters for digits (S, B, Z, q) when no real digit is next
     * to a unit ("1S0 nghìn" is blocked by its "0 nghìn").
     */
    @ParameterizedTest
    @ValueSource(strings = {"Kho còn lOO", "Mã 1234abc", "Mã 04465-0k290,OOO đ", "Khoảng 1SO nghìn", "Tầm BOO k"})
    void documentedGapsAreNotBlocked(String text) {
        assertThat(check(text)).as(text).isEmpty();
    }

    @Test
    void longAnswersStayFast() {
        for (String text : List.of("1O".repeat(1_000), "a1".repeat(1_000), "a.-".repeat(600) + "1", "ỌỌ5".repeat(666),
                "1 OOO ".repeat(333), "5w-".repeat(666), "O.".repeat(1_000), "7h30-".repeat(400))) {
            assertThat(text.length()).isLessThanOrEqualTo(OutputValidator.MAX_CHARS);
            assertTimeoutPreemptively(Duration.ofSeconds(1), () -> check(text));
        }
        assertThat(check("1O".repeat(1_000))).isPresent();
    }

    /** Review QA L3: no stack overflow on a thread with a small stack (the overflow found in A-100 was per repetition). */
    @Test
    void longAnswersDoNotOverflowASmallStack() throws InterruptedException {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread small = new Thread(null, () -> {
            try {
                check("1O".repeat(1_000));
                check("1 OOO ".repeat(333));
                check("ỌỌ5".repeat(666));
            } catch (Throwable t) {
                failure.set(t);
            }
        }, "small-stack", 256 * 1024);
        small.start();
        small.join();
        assertThat(failure.get()).isNull();
    }
}
