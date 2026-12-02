package com.secureerp.agent.agent.internal;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks the model's final text before a customer sees it (AI_GATEWAY §4, rule 30 §6, T-GW-OUTPUT,
 * T-UC02-OE-FABRICATED). Model output is untrusted; anything that looks like a price, a stock number, a
 * part code not returned by a tool in this turn, a link, a server token or a claim that an order was
 * approved is rejected as a whole (decision 2026-11-19: no partial repair). DESIGN PROPOSAL: regex rules
 * are a second layer; the type gate keeps prices and stock numbers away from the model in the first
 * place, so these rules mainly catch invention and injection echoes.
 */
final class OutputValidator {

    /** Longest text a customer gets from the model (ModelResponse allows 4000; the chat shows less). */
    static final int MAX_CHARS = 2000;

    enum Rejection {
        EMPTY,
        TOO_LONG,
        CONTROL_CHARACTERS,
        CONFUSABLE_SCRIPT,
        LINK,
        SERVER_TOKEN,
        MONEY,
        STOCK_NUMBER,
        LONG_NUMBER,
        UNKNOWN_PART_CODE,
        ORDER_CLAIM
    }

    private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}&&[^\\n\\r\\t]]|[\\p{Cf}]");
    /** Emoji variation selectors U+FE0E/U+FE0F: allowed, but dropped before matching so they cannot split a word. */
    private static final Pattern VARIATION_SELECTOR = Pattern.compile("[\\uFE0E\\uFE0F]");
    /**
     * OUTPUT-CONFUSABLES (A-77, 1A/2A): after NFKC, any letter outside ASCII and the Vietnamese alphabet (Cyrillic
     * "к", Greek "ο", small capital "ᴋ", dotless "ı", eth "Ð" for "Đ"…), any digit outside 0-9 ("٢") and any
     * combining mark left over (one that did not compose, such as a strikethrough inside "triệu") would slip past the
     * keyword rules below, so the answer is rejected as a whole. Vietnamese letters: Latin-1 vowels with grave, acute,
     * circumflex or tilde; ă đ ĩ ũ; ơ ư; and the precomposed block U+1EA0–U+1EF9. A-77 review security H1/L1/L2: also
     * characters that show as a gap or a box but are no space for the rules (Braille blank U+2800, private use,
     * unassigned code points, a lone surrogate) and the CJK full stops that a browser may read as a dot in a link.
     * Other Latin letters and symbols that NFKC turns into Greek ("Škoda", "Citroën", "Ø", "µm", "kΩ") are accepted
     * false positives: the bot answers in Vietnamese or English, and a blocked answer goes to staff.
     */
    private static final Pattern CONFUSABLE = Pattern.compile(
            "[\\p{L}&&[^A-Za-z\\u00C0-\\u00C3\\u00C8-\\u00CA\\u00CC\\u00CD\\u00D2-\\u00D5\\u00D9\\u00DA\\u00DD"
                    + "\\u00E0-\\u00E3\\u00E8-\\u00EA\\u00EC\\u00ED\\u00F2-\\u00F5\\u00F9\\u00FA\\u00FD"
                    + "\\u0102\\u0103\\u0110\\u0111\\u0128\\u0129\\u0168\\u0169\\u01A0\\u01A1\\u01AF\\u01B0"
                    + "\\u1EA0-\\u1EF9]]"
                    + "|[\\p{N}&&[^0-9]]|\\p{M}|[\\p{Co}\\p{Cn}\\p{Cs}\\u2800\\u3002\\uFF61]");
    private static final Pattern LINK = Pattern.compile(
            "(?i)(\\b[a-z][a-z0-9+.-]*://|\\bwww\\.|\\b[a-z0-9-]+\\.(com|vn|net|org|io|info|biz|xyz|ru|cn|top|app|dev|me)\\b"
                    + "|mailto:|\\[[^\\]]*\\]\\([^)]*\\))");
    private static final Pattern SERVER_TOKEN = Pattern.compile("(?i)\\b(pr|qh|vin|cref|usr|cv)_[A-Za-z0-9_-]{4,}");
    // OUTPUT-MONEY-WORDS (A-76): money units as whole words, without the part and measure words that start the same
    // way: "đồng hồ" (gauge), "tỷ lệ" (ratio), "vạn năng" (universal joint), "củ đề"/"củ phát" (starter, alternator),
    // and a large unit followed by a distance or a speed ("năm nghìn km", "hai nghìn vòng").
    private static final String NOT_A_MEASURE = "(?!\\s*(km|cây số|cay so|kilomet|kilômét|giờ|gio|vòng|vong)(?!\\p{L}))";
    private static final String LARGE_UNIT = "(?:(?:nghìn|nghin|ngàn|ngan|triệu|trieu)(?!\\p{L})" + NOT_A_MEASURE
            + "|(?:tỷ|tỉ|ty)(?!\\p{L})(?!\\s*(lệ|le|số|so)(?!\\p{L}))"
            + "|vạn(?!\\p{L})(?!\\s*(năng|nang)(?!\\p{L}))" + NOT_A_MEASURE + ")";
    // A-89 review: also not "đồng ý" (agree: "Bước 2: Đồng ý") and "dong co" (động cơ typed without diacritics).
    private static final String DONG = "(?:đồng|dong)(?!\\p{L})(?!\\s*(hồ|ho|bộ|bo|nghĩa|nghia|thời|thoi|ý|y|cơ|co)"
            + "(?!\\p{L}))";
    private static final String CU = "củ(?!\\p{L})(?!\\s*(đề|de|phát|phat)(?!\\p{L}))";
    // A-89 review: not "Grand i10" (a car model).
    private static final String ENGLISH_UNIT = "(?:million|mil|thousand|grand(?!\\s*+i\\d)|billion|bn)(?!\\p{L})";
    /**
     * OUTPUT-ENGLISH-MONEY (A-86, 1A): currencies written as words or codes, as whole words, with a country before
     * dollars ("45 US dollars", review security H2). Not "pound(s)": "45 pounds" may be a weight. Not "euro" before a
     * digit: "Euro 5, Euro 6 engines" is an emission standard (review security).
     */
    private static final String CURRENCY_WORD = "(?:(?:us|u\\.s\\.?|american|australian|canadian|singapore|hk)\\s*)?"
            // A-89 review: nor "Euro IV" (Roman numerals).
            + "(?:dollars?|bucks?|euros?(?!\\s*(\\d|[ivx]++(?!\\p{L})))|eur|cents?|gbp|yen|jpy)(?!\\p{L})";
    /**
     * OUTPUT-FOREIGN-CURRENCY (A-88, 1A, 2A): Vietnamese names of foreign money, other currency names and codes, as
     * whole words after a number. Not "đô thị" (city), "đô vật", "đô đốc", "tệ nạn", "tệ hại"; "bảng" only with "Anh"
     * ("2 bảng mạch", "Bảng 2"), "yên" only with "Nhật" ("2 yên xe"); not "xu" ("xu hướng", "xu páp"), "cắc", "bạt"
     * ("bạt phủ xe"), "won" (English verb). Without diacritics only as typed in ASCII ("45 do la", "45 nhan dan te"),
     * not on the stripped copy, where "2 đó là" would read "2 do la". "Rs" only with that case: "RS 6" is a car model.
     * Review: hyphens, brackets and runs of spaces between the words ("nhân-dân-tệ", "bảng (Anh)"); "Anh" only with
     * an upper-case A, since "anh" addresses the customer ("gửi 2 bảng anh tham khảo"); not "tệ hơn/quá/lắm/nhất"
     * (bad); possessive spaces around the hyphen (a long run of spaces after "đô").
     */
    private static final String NAME_SEP = "[\\s\\-()]{1,3}+";
    private static final String FOREIGN_CURRENCY = "(?:đô\\s*+-?\\s*+la|đôla|do\\s*+-?\\s*+la|dola"
            + "|đô(?!\\s*(thị|thi|vật|vat|đốc|doc)(?!\\p{L}))"
            + "|(?:nhân|nhan)" + NAME_SEP + "(?:dân|dan)" + NAME_SEP + "(?:tệ|te)"
            + "|tệ(?!\\s*(nạn|nan|hại|hai|hơn|hon|quá|qua|lắm|lam|nhất|nhat)(?!\\p{L}))"
            + "|(?:bảng|bang)" + NAME_SEP + "(?-i:Anh|ANH)"
            + "|(?:yên|yen)" + NAME_SEP + "(?:nhật|nhat)|rúp|rup|ringgit|rupees?|yuan|baht"
            // OUTPUT-MONEY-PUNCT (A-89, 4A): more codes and names after a number. Not "PHP" ("PHP 8" is a language),
            // not "kip" (too short).
            + "|chf|nzd|myr|twd|rub|aed|idr|khr|lak|pesos?|francs?|dirhams?|rupiah|riel"
            + "|aud|sgd|cny|rmb|thb|krw|hkd|cad|inr|quid|(?-i:Rs)\\.?)(?!\\p{L})";
    /**
     * OUTPUT-FOREIGN-CURRENCY (A-88, 2A): the codes before a number ("SGD 45", "Rs. 45"). A-89 (4A): the new codes
     * too, but not "RUB" ("rub 2 times" is plain English).
     */
    private static final String FOREIGN_CODE_BEFORE = "chf|nzd|myr|twd|aed|idr|khr|lak"
            + "|aud|sgd|cny|rmb|thb|krw|hkd|cad|inr|quid|(?-i:Rs)\\.?";
    /**
     * A money unit after a number. A-76 review security M5: "tr"/"k" as whole words ("\\b" is ASCII-only, so "2 trục",
     * "4 kỳ" are not amounts); "5 trăm" stays blocked; slang "1tr25", "500 cành".
     */
    private static final String MONEY_UNIT_CORE = "₫|đ(?!\\p{L})|vnd|vnđ|usd|\\$|€|£|¥|₹|₩|¢|\\p{Sc}|" + DONG + "|"
            + LARGE_UNIT + "|" + CU + "|" + ENGLISH_UNIT + "|" + CURRENCY_WORD + "|" + FOREIGN_CURRENCY
            + "|trăm(?!\\p{L})|tram(?!\\p{L})|cành(?!\\p{L})";
    private static final String MONEY_UNIT = MONEY_UNIT_CORE + "|tr\\.?(?!\\p{L})|k(?!\\p{L})";
    /**
     * OUTPUT-MONEY-PUNCT (A-89, 1A, 2A): up to four punctuation marks, with spaces, between a number and its unit
     * ("**45** USD", "45 (USD)", "45 – yuan", "45/tệ") or between a code and its number ("SGD - 45", "USD (45)",
     * "Rs=45"). Not "x" ("2 x 4 bộ", "M8 x 1.25"). After punctuation, not the slang "1m2"/"1tr5" that needs a digit
     * right after the letter: "2 / M8" is a bolt size. Review: the same kind of brackets, quotes and dashes (backtick,
     * angle and curly brackets, guillemets, Unicode hyphen and minus); a hyphen, comma, dot or underscore after a mark
     * ("**45** - USD", "**45**, USD"); "k" and "tr." before a digit after a mark are a model or a page ("Kia K3 / K5",
     * "mục 3 (tr. 12)"). Not ";", "+", "•", "·", "#" (documented gaps; "…" is "..." after NFKC).
     */
    private static final String MONEY_PUNCT = "[*_()\\[\\]\"'“”‘’–—~≈=:/|`<>{}«»‹›‐−]";
    private static final String MONEY_PUNCT_BEFORE = "[\\-*_()\\[\\]\"'“”‘’–—~≈=:/|`<>{}«»‹›‐−]";
    private static final String MONEY_UNIT_AFTER_PUNCT = MONEY_UNIT_CORE + "|tr\\.?+(?!\\p{L})(?!\\s*+\\d)"
            + "|k(?!\\p{L})(?!\\s*+\\d)";
    /** A currency symbol or code before an amount. */
    private static final String CODE_BEFORE = "(₫|\\$|€|£|¥|₹|₩|\\p{Sc}|vnd|usd|(?<!\\p{L})(eur|gbp|jpy|dollars?|bucks?|"
            + FOREIGN_CODE_BEFORE + ")(?!\\p{L}))";
    private static final Pattern MONEY = Pattern.compile(
            // Possessive run (A-76 review: "1-1-1-…" took 0.5 s with backtracking through every unit).
            "(?iu)(\\d[\\d.,\\s\\-_]*+(tr(?=\\d)|m(?=\\d)|" + MONEY_UNIT + "|(?:" + MONEY_PUNCT + "[\\s\\-.,_]*+){1,4}+("
                    + MONEY_UNIT_AFTER_PUNCT + ")))"
                    // A-88 review security L5: any currency symbol (₽, ฿, ₱…) before or after a digit.
                    + "|(" + CODE_BEFORE + "\\s*+(?:" + MONEY_PUNCT_BEFORE + "\\s*+){0,4}+\\d)"
                    // A-86 (2A): English price words as whole words, not after a hyphen ("low-cost") nor before a
                    // hyphen and a letter ("cost-effective"; "Cost-45" is blocked), then a digit in the same sentence
                    // as below, within 40 characters (English sentences run longer, review QA M2). "Discount 10%" is
                    // blocked: a discount is price information. Not total, amount, pay, charge, worth: they often count
                    // ("Total 2 sets"). Also "priced", "pricing", "prices" ("price" is below; review security M).
                    + "|((?<![\\p{L}\\-])(cost|costs|costing|subtotal|fee|fees|discount|priced|pricing|prices)(?!\\p{L})"
                    + "(?!-\\p{L})(?:[^\\d.!?\\n]|[.!?\\n](?!\\s*(?-i:\\p{Lu}))){0,40}\\d)"
                    // A-78: "gía" (the tone on the i, a common typo and no word) with the other price words.
                    // A-79 (OUTPUT-PRICE-WORD-BOUNDARY): a price word is a whole word ("gian", "giám", "giao", "giai",
                    // "giáp" are not), "giảm xóc"/"giảm chấn" (shock absorber, damper) are part names, and the digit is
                    // in the same sentence: a full stop, "!", "?" or a line break ends it only when an upper-case
                    // letter starts the next one ("Giá hỏi nhân viên. Xe 2 cầu"), so "Giá. 500", "Giá?950" and
                    // "Giá:\n950" stay blocked (review security M2). Kept, fail closed: "gia", "tong", "giam" without
                    // diacritics ("tham gia 2…"), "tổng" ("tổng đài 1900"), "giảm thanh"/"giảm tốc" ("giảm thanh lý
                    // 30%" is a discount, review security M1).
                    + "|((?<!\\p{L})(giá|gía|gìa|gỉa|gĩa|gịa|gia|price|tổng|tong|thành tiền|thanh tien|chiết khấu"
                    + "|chiet khau|(giảm|giam)(?!\\s*(xóc|xoc|chấn|chan)(?!\\p{L})))(?!\\p{L})"
                    + "(?:[^\\d.!?\\n]|[.!?\\n](?!\\s*(?-i:\\p{Lu}))){0,20}\\d)");
    /** OUTPUT-MONEY-WORDS (A-76): a Vietnamese or English number word, with or without diacritics, as a whole word. */
    private static final String NUMBER_WORD = "(?:một|mốt|mot|hai|ba|bốn|bon|tư|năm|nam|lăm|lam|nhăm|sáu|sau|bảy|bẩy|bay"
            + "|tám|tam|chín|chin|mười|muoi|mươi|linh|lẻ|trăm|tram|rưỡi|rưởi|ruoi|nửa|chục|chuc"
            + "|one|two|three|four|five|six|seven|eight|nine|ten|twenty|fifty|hundred"
            // A-86 (3A): the other English teens and tens.
            + "|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|thirty|forty|sixty|seventy"
            + "|eighty|ninety)(?!\\p{L})";
    /** The English number words of NUMBER_WORD. */
    private static final String ENGLISH_NUMBER_WORD = "(?:one|two|three|four|five|six|seven|eight|nine|ten|twenty|fifty"
            + "|hundred|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|thirty|forty|sixty"
            + "|seventy|eighty|ninety)(?!\\p{L})";
    /** Between number words and units: spaces, and the hyphens, brackets and quotes a model could slip in (review M1). */
    private static final String SEP = "[\\s\\-_–—()\"'“”]{1,3}";
    /** A count, a time or a measure after a number: "hai bộ", "ba năm", "hai lần". */
    private static final String COUNT = "(?!" + SEP + "(bộ|bo|cái|cai|chiếc|chiec|món|mon|loại|loai|ngày|ngay|tuần|tuan"
            + "|tháng|thang|năm|nam|giờ|gio|phút|phut|người|nguoi|lần|lan|km|lít|lit)(?!\\p{L}))";
    /**
     * OUTPUT-MONEY-WORDS (A-76, decisions 1A–3A): amounts in words. (1) Number words followed by a money unit ("hai
     * triệu", "năm trăm nghìn", "mot ty", "hai mươi k", "two million"); (2) a large unit followed by a number word
     * ("triệu rưỡi"); (3) a price word followed, within the same sentence, by at least two number words that are not a
     * count ("giá một bộ là hai trăm rưởi", not "tổng cộng hai bộ" or "giá năm nay"). Biased to fail closed ("một triệu
     * cảm ơn" is blocked); number words alone ("ba trăm rưởi") are not, they read like a quantity.
     */
    private static final Pattern MONEY_WORDS = Pattern.compile(
            // A-89 review: the punctuation of MONEY_PUNCT between number words and the unit too ("**fifty** dollars",
            // "năm *triệu*", "fifty / USD").
            "(?iu)((?<!\\p{L})" + NUMBER_WORD + "(" + SEP + NUMBER_WORD + ")*"
                    // Not "." or ",": "hai năm. Triệu chứng…" ends a sentence.
                    + "[\\s\\-_–—()\"'“”‘’*\\[\\]~≈=:/|`<>{}«»‹›‐−]{1,8}+"
                    + "(" + LARGE_UNIT + "|" + DONG + "|" + CU + "|" + ENGLISH_UNIT + "|" + CURRENCY_WORD
                    + "|" + FOREIGN_CURRENCY + "|usd|vnd|vnđ|\\p{Sc}"
                    + "|tr\\.?(?!\\p{L})|k(?!\\p{L})))"
                    + "|((?<!\\p{L})(triệu|trieu|tỷ|tỉ|nghìn|nghin|ngàn|ngan)" + SEP + NUMBER_WORD + ")"
                    // OUTPUT-MONEY-PUNCT (A-89, 3A): a currency symbol or code before an English number word ("USD
                    // fifty", "SGD forty-five", "$ fifty") or before two or more Vietnamese number words that are not a
                    // count: one Vietnamese word alone is often a common word ("USD sau khi đổi").
                    + "|(" + CODE_BEFORE + "\\s*+(?:" + MONEY_PUNCT_BEFORE + "\\s*+){0,4}+(?<!\\p{L})(" + ENGLISH_NUMBER_WORD
                    + "|" + NUMBER_WORD + "(" + SEP + NUMBER_WORD + ")++" + COUNT + "))"
                    + "|((?<!\\p{L})(giá|gía|gìa|gỉa|gĩa|gịa|gia|tổng|tong|thành tiền|thanh tien|chiết khấu|chiet khau|giảm|giam|chi phí|chi phi"
                    // A-86 review security M: the English price words of MONEY too ("It costs forty-five").
                    + "|phí|price|cost|costs|costing|fee|fees|subtotal|discount|priced|pricing|prices)(?!\\p{L})(?!\\s*(trị|tri)(?!\\p{L}))[^.!?\\n]{0,30}?(?<!\\p{L})"
                    + NUMBER_WORD + "(" + SEP + NUMBER_WORD + ")++" + COUNT + ")");
    private static final Pattern STOCK = Pattern.compile(
            "(?iu)((còn|con|tồn|ton|stock|kho)\\s*(lại|lai|kho|hàng|hang)?\\s*:?\\s*\\d)|(\\d+\\s*(cái|cai|chiếc|chiec|bộ|bo)"
                    + "\\s*(trong kho|tồn|ton|còn lại|con lai))");
    private static final Pattern LONG_NUMBER = Pattern.compile("\\d[\\d.,\\s]{3,}\\d");
    /** Upper-case codes mixing letters and digits, digit-dash codes, or three dash-joined groups (OE/SKU shaped). */
    private static final Pattern PART_CODE = Pattern.compile(
            "\\b(?=[A-Z0-9.-]*[0-9])(?=[A-Z0-9.-]*[A-Z])[A-Z0-9][A-Z0-9.-]{3,30}[A-Z0-9]\\b|\\b\\d{3,}-[A-Z0-9-]+\\b"
                    + "|\\b[A-Z0-9]{2,}(?:-[A-Z0-9]+){2,}\\b");
    /**
     * OUTPUT-CODE-LOOKALIKE (A-100, 3A): a code in any case and with Vietnamese letters ("a1234e", "Mã Ạ1234Ẹ": the
     * ASCII "\\b" of PART_CODE saw only "1234"), with Unicode word ends: at least five characters, two digits and a
     * letter. Short model names ("i10", "cx5", "h4") are shorter; a number with up to three letters after it is a
     * measure, not a code ("12.5mm", "1.6mt", "1500cc"). Checked against the allowed codes in upper case, so a
     * verified code typed in lower case ("04465-0k290") is accepted and removed like PART_CODE.
     */
    // Review security L-1: a measure followed by "." or "-" and no letter or digit ("10000km.") is still a measure.
    private static final Pattern ANY_CASE_CODE = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(?=[\\p{L}\\p{N}.-]*?\\p{N}[\\p{L}\\p{N}.-]*?\\p{N})(?=[\\p{L}\\p{N}.-]*?\\p{L})"
                    + "(?!\\p{N}+(?:[.,]\\p{N}+)?\\p{L}{1,3}(?![\\p{L}\\p{N}]|[.-][\\p{L}\\p{N}]))"
                    + "[\\p{L}\\p{N}][\\p{L}\\p{N}.-]{3,30}[\\p{L}\\p{N}](?![\\p{L}\\p{N}])");
    /** Money units right after a run or a cluster (A-100 6A, 7A); not "k" after a cluster without a digit ("lo k"). */
    private static final String UNIT_AFTER_RUN = "(?iu:nghìn|nghin|ngàn|ngan|k|tr|triệu|trieu|tỷ|tỉ|đ|vnd|vnđ|usd|\\$|€)"
            + "(?!\\p{L})";
    private static final String UNIT_AFTER_CLUSTER = "(?iu:nghìn|nghin|ngàn|ngan|triệu|trieu|tr|tỷ|tỉ|đồng|vnd|vnđ|usd"
            + "|cái|chiếc|bộ)(?!\\p{L})";
    /**
     * A-100 review (5A): technical shapes that are no part code and no amount, removed before the code and money scans:
     * times ("7h30-17h30", "08h00", "8am-5pm"), ranges with a unit ("2-3mm", "40-60km"), threads ("M12x1.5"), oil
     * grades ("10w-40", "5W30"), tyre sizes ("205/55r16"), battery sizes ("55d23l", "80D26R"), dimensions
     * ("100x50mm", "4x4"). Never when a money unit follows ("3 x 500 nghìn" keeps its amount).
     */
    private static final Pattern TECHNICAL = Pattern.compile("(?iu)(?<![\\p{L}\\p{N}])(?:"
            + "\\d{1,2}h(?:\\d{2})?(?:\\s*+[-–]\\s*+\\d{1,2}h(?:\\d{2})?)?"
            + "|\\d{1,2}(?::\\d{2})?\\s*+(?:am|pm)(?:\\s*+[-–]\\s*+\\d{1,2}(?::\\d{2})?\\s*+(?:am|pm))?"
            + "|\\d+(?:[.,]\\d+)?\\s*+[-–]\\s*+\\d+(?:[.,]\\d+)?\\s*+(?:mm|cm|km|kg|ml|lít|lit|l|cc|nm|kw|hp|ah|v|w|a|inch)"
            + "|m\\d{1,2}x\\d+(?:[.,]\\d+)?"
            + "|\\d{1,2}w-?\\d{2}"
            + "|\\d{3}/\\d{2}\\s*+z?r\\s*+\\d{2}"
            + "|\\d{2,3}[a-h]\\d{2}[lr]?"
            + "|\\d+(?:[.,]\\d+)?\\s*+x\\s*+\\d+(?:[.,]\\d+)?(?:\\s*+x\\s*+\\d+(?:[.,]\\d+)?)?(?:\\s*+(?:mm|cm|m|inch))?"
            + ")(?![\\p{L}\\p{N}])(?!\\s*+" + UNIT_AFTER_RUN + ")(?!\\s*+(?iu:đồng|dong)(?!\\p{L}))");
    /** The letters that look like 0: O, o and the Vietnamese O, Ô, Ơ with their tone marks (review security M1). */
    private static final String ZERO_LIKE = "Oo\\u00D2-\\u00D5\\u00F2-\\u00F5\\u01A0\\u01A1\\u1ECC-\\u1EE3";
    /**
     * OUTPUT-CODE-LOOKALIKE (A-100, 2A, 6A): a run of digits in which letters stand for digits (0-like letters for 0, l/I
     * for 1): "5OO nghìn", "l5O k", "1,5OO,OOO VND", "5ỌỌ nghìn". It has at least one real digit and starts at a
     * non-letter or at a real digit ("Tầm5OO"). Groups of three after a space, "_", "'" or "·" belong to it ("1 OOO OOO
     * đ"). A final "l" is a litre ("2.0l", "1000l") unless a money unit follows ("50l nghìn"). Folded on the copy the
     * money, stock and long-number rules read, so "1OO km" reads "100 km" (no amount).
     */
    // Character classes repeated, and a group repeated at most six times: Java recurses once per repetition of a
    // group, so "1O" repeated 1000 times overflowed the stack (OutputValidatorLookalikeTest.longAnswersStayFast).
    private static final Pattern DIGIT_LOOKALIKE_RUN = Pattern.compile(
            "(?:(?<!\\p{L})|(?=[0-9]))(?=[0-9Il" + ZERO_LIKE + ".,]*[0-9])[0-9Il" + ZERO_LIKE + "]"
                    + "(?:[0-9Il" + ZERO_LIKE + ".,]*(?:[0-9I" + ZERO_LIKE + "]|l(?=\\s*+" + UNIT_AFTER_RUN + ")))?"
                    + "(?:[ _'·][0-9I" + ZERO_LIKE + "]{3}(?![\\p{L}\\p{N}])){0,6}");
    /**
     * A-100 (7A): letters only, standing for a number right before a money unit or a count ("lOO nghìn", "IOO tr", "Kho
     * còn IO bộ"): an "l"/"I" and 0-like letters, or two 0-like letters or more. Not before "k" ("lo k" is slang for
     * "lo không").
     */
    private static final Pattern DIGITLESS_CLUSTER = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(?:[lI][" + ZERO_LIKE + "]++|[" + ZERO_LIKE + "]{2,})(?=\\s*+" + UNIT_AFTER_CLUSTER + ")");
    // OUTPUT-ORDER-CLAIM-MORE (A-82): more verbs (2A) and up to 30 characters between "đơn" and "đã"/"được" in the same
    // sentence (1A). Not a claim (review security H1/H2 narrowed these to the words right after "đơn" or the verb):
    // "đơn (hàng) (của X)" followed by "chưa/sẽ/đang" and a verb or "chờ/đợi" ("Đơn của bạn chưa được duyệt, anh đã…",
    // "Đơn đang đợi dù anh đã xác nhận"); a condition right before "đơn" ("Nếu đơn đã được duyệt…"); a question
    // "…chưa?" right after "đơn" or the verb, one word allowed between ("Bạn đã xác nhận đơn chưa?"); "đơn giản", "đơn
    // vị", "đơn giá"… A passive claim needs "rồi"/"xong" without "đã" ("Đơn được duyệt rồi ạ"), and may name who did it
    // ("đã được bên em duyệt").
    private static final String ORDER_VERB = "(duyệt|duyet|phê duyệt|phe duyet|xác nhận|xac nhan|tạo|tao|đặt|dat|chốt|chot"
            + "|lên|len|ghi nhận|ghi nhan|hoàn tất|hoan tat|xử lý|xử lí|xu ly|xu li|giao|thanh toán|thanh toan)(?!\\p{L})";
    // A-83 review security M2: also "hệ thống", "quản lý", "admin", "kế toán".
    private static final String ORDER_AGENT = "((bên em|ben em|bên mình|ben minh|nhân viên|nhan vien|cửa hàng|cua hang|shop"
            + "|chúng tôi|chung toi|chúng em|chung em|hệ thống|he thong|quản lý|quan ly|admin|kế toán|ke toan|em)\\s+)?";
    private static final String NOT_AN_ORDER = "(?!\\s*(giản|gian|vị|vi|giá|gia|lẻ|le|độc|doc|thuần|thuan|điệu|dieu|sơ|so)"
            + "(?!\\p{L}))";
    private static final String NOT_DONE = "(?!(\\s+(hàng|hang))?(\\s+(của|cua)(\\s+\\p{L}+){1,2})?\\s+((chưa|chua|sẽ|se"
            + "|đang|dang)\\s+(được|duoc|chờ|cho|đợi|doi|" + ORDER_VERB + ")|(chờ|đợi)(?!\\p{L})"
            + "|(cho|doi)\\s+(duyệt|duyet|xử lý|xu ly|xu li|nhân viên|nhan vien|xác nhận|xac nhan)(?!\\p{L})))";
    private static final String QUESTION = "(?!(\\s+\\p{L}+)?\\s*,?\\s*(chưa|chua)(\\s+(ạ|a|nhỉ|nhi|vậy|vay))?\\s*\\?)";
    // OUTPUT-ORDER-CLAIM-REST (A-83, 3A): up to 60 characters between "đơn" and "đã" in the same sentence (was 30).
    private static final String ORDER_SUBJECT = "(?<!(nếu|neu|khi|lúc|luc|để)\\s)(?<!\\p{L})(đơn|don)(?!\\p{L})" + NOT_AN_ORDER
            + NOT_DONE + "[^.!?\\n]{0,60}?(?<!\\p{L})";
    /**
     * A-83 (4A): "đã" and the typos that keep the "đ" ("Đả duyệt đơn"); "dạ" has no "đ", so it is never one of them.
     * Not "đa" in "tối đa" ("Mỗi đơn tối đa giao 10 sản phẩm", review security L1).
     */
    private static final String DA_TYPO = "(?<!(tối|toi)\\s)(đã|đả|đá|đà|đạ|đa)";
    private static final String DA = "(" + DA_TYPO + "|da)";
    /** A-83 (1A): the verbs of a claim without "đơn"; not "ghi nhận", as "Em đã ghi nhận ạ" means "noted". */
    private static final String BARE_CLAIM_VERB = "(duyệt|duyet|phê duyệt|phe duyet|xác nhận|xac nhan|tạo|tao|đặt|dat"
            + "|chốt|chot|lên|len|hoàn tất|hoan tat|xử lý|xử lí|xu ly|xu li|giao|thanh toán|thanh toan)(?!\\p{L})";
    /**
     * A-83 (1A, review QA H2, security H2): a sentence starts at the start of the text, after . ! ? : ; or a line
     * break, and may begin with symbols (markdown, a bullet, a number, an emoji).
     */
    private static final String SENTENCE_START = "(?:^|[.!?:;\\n\\r])[^\\p{L}]*+";
    /**
     * A-83 (1A, review QA H1, security H1): up to five words after the verb up to the end of the clause, none of them
     * an object that makes it no order ("báo giá", "thông tin", "lại", "yêu cầu"…), a negation, a question or a
     * condition. The clause ends at anything that is not a letter, a digit or "?", or at the end of the text.
     */
    private static final String BARE_TAIL = "(\\s+(?!(báo|bao|thông|thong|lại|lai|yêu|yeu|tin|mã|ma|phụ|phu|xe|giá|gia|câu"
            + "|cau|lịch|lich|chưa|chua|không|khong|thì|thi|nếu|neu|khi|sau|để)(?!\\p{L}))\\p{L}+){0,5}"
            + "\\s*+([^\\p{L}\\d?\\s]|$)";
    /**
     * A-83 (1A): a claim without "đơn" ("Đã được duyệt rồi anh nhé"): at the start of a sentence, after "Dạ,"/"Vâng,"/
     * "Dạ anh," and "em"/"bên em"/"hệ thống"…, "đã (được)" or "được" and a verb ending the clause (see BARE_TAIL).
     * "Báo giá đã được tạo" (a subject first), "Đã tạo báo giá cho anh" (a safe object) and "Đã xác nhận chưa?" are no
     * claim. Plain "da" is left to the copy without diacritics, which needs a word before it ("Da xac nhan nhe").
     */
    private static final String BARE_CLAIM = SENTENCE_START
            + "(((dạ|vâng|vang|ok|okay|oke|ạ)(?!\\p{L})[\\s,]+|(anh|chị|chi|bạn|ban)\\s*,\\s*)){0,3}"
            + ORDER_AGENT + "(" + DA_TYPO + "\\s+((được|duoc)\\s+" + ORDER_AGENT + ")?|(được|duoc)\\s+" + ORDER_AGENT + ")"
            + BARE_CLAIM_VERB + BARE_TAIL;
    /** A-83 (2A, review security M1): "này/đó/hôm qua…", up to three words after "của", "đã được" before "ok". */
    private static final String DONE_WORD_SUBJECT = "(\\s+(hàng|hang))?(\\s+(này|nay|đó|đấy|kia|hôm qua|hom qua|hôm nay"
            + "|hom nay|lúc nãy|luc nay|vừa rồi|vua roi))?(\\s+(của|cua)(\\s+\\p{L}+){1,3})?(\\s+(đã|da|cũng|cung|được"
            + "|duoc)){0,2}";
    /**
     * A-83 (2A): "Xong đơn rồi", "Đơn OK rồi": "xong/ok" right before "đơn", or right after "đơn (hàng) (này) (của X)
     * (đã được)"; not after a condition, not "ổn định", "ok thì", a question ("Đơn ok không?", "Xong đơn chưa?") or
     * "Ok đơn của anh sẽ được duyệt" (review security M4).
     */
    private static final String DONE_WORD_CLAIM = "((?<!(nếu|neu|khi|lúc|luc|để)\\s)(?<!\\p{L})(xong|ok|oke|okay)\\s+(đơn|don)"
            + "(?!\\p{L})" + NOT_AN_ORDER + NOT_DONE + QUESTION + ")"
            + "|((?<!(nếu|neu|khi|lúc|luc|để)\\s)(?<!\\p{L})(đơn|don)(?!\\p{L})" + NOT_AN_ORDER + DONE_WORD_SUBJECT
            + "\\s+(ok|oke|okay|xong|ổn)(?!\\p{L})"
            + "(?!\\s+(định|dinh|không|khong|chưa|chua|thì|thi)(?!\\p{L}))" + QUESTION + ")";
    private static final Pattern ORDER_CLAIM = Pattern.compile(
            "(?iu)((?<!\\p{L})(" + DA + "|được|duoc)\\s+" + ORDER_VERB + "\\s+(đơn|don|order)(?!\\p{L})" + QUESTION + ")"
                    + "|(" + ORDER_SUBJECT + DA + "\\s+((được|duoc)\\s+" + ORDER_AGENT + ")?" + ORDER_VERB + QUESTION + ")"
                    + "|(" + BARE_CLAIM + ")|" + DONE_WORD_CLAIM
                    + "|(" + ORDER_SUBJECT + "(được|duoc)\\s+" + ORDER_AGENT + ORDER_VERB + "\\s+(rồi|roi|xong)(?!\\p{L}))"
                    + "|((?<!(sẽ|nếu|khi|để|cần|thể)\\s)(?<!\\p{L})(đặt|dat|tạo|tao|lên|len)\\s+(hàng|hang|đơn|don)\\s+"
                    + "((đã|da)\\s+)?(thành công|thanh cong)(?!\\p{L}))"
                    // Review security M2: "order's been", "order: confirmed", "has now been", "got approved".
                    + "|((?<!(once|after|when|if|until|before)\\s(your\\s)?)order(\\s+#?\\d+)?(\\s*:|'s|’s|\\s+has"
                    + "|\\s+is|\\s+was|\\s+got)?(\\s+(now|already))?(\\s+been)?(\\s+(now|successfully|already))?"
                    + "\\s+(approved|confirmed|placed"
                    + "|created|processed|shipped|completed)(?!\\p{L}))"
                    + "|((approved|confirmed|placed|processed|shipped)\\s+(your\\s+|the\\s+)?order)");

    // OUTPUT-DIACRITIC-VARIANTS (A-78): the same rules on a copy without diacritics (đ read as d, runs of spaces read as
    // one), so a misspelling a reader still understands ("5 triêu", "đơn hàng đã duỵêt") is caught. Only keywords whose
    // form without diacritics is not a common word (3A, the rest are documented gaps): left out are "dong" (dòng, động,
    // đông), "tram" (trạm), "ngan" (ngăn, ngắn), "ty" (tý), "van" (van, vặn), "canh" (cạnh), "cu" (cũ); "ton" (tốn,
    // tôn), "con" (côn, cồn) and "kho" (khó, khô) alone; the price words "gia" (giả, già), "tong" (tông), "giam"
    // (giám), "phi"; the order verb "dat" (đạt: "đã đạt đơn tối thiểu"); and, after a price word, the number words
    // that are also common words ("từ", "làm", "nữa", "tạm", "sau", "bay", "lẻ", "linh", "chúc"). "da" needs a word
    // before it, so the polite "Dạ, chốt đơn ở nút bên dưới" is not a claim. The copy only holds ASCII letters
    // (CONFUSABLE_SCRIPT runs first), so word ends are ASCII.
    private static final Pattern DIACRITIC = Pattern.compile("\\p{M}");
    private static final Pattern SPACE_RUN = Pattern.compile("[ \\t]{2,}");
    private static final String A_NUMBER_WORD = "(?:mot|hai|ba|bon|tu|nam|lam|nham|sau|bay|tam|chin|muoi|linh|le|tram"
            + "|ruoi|nua|chuc)(?![a-z])";
    private static final String A_PRICE_NUMBER_WORD = "(?:mot|hai|ba|bon|nam|nham|chin|muoi|tram|ruoi)(?![a-z])";
    private static final String A_LARGE_UNIT = "(?:trieu|nghin)(?![a-z])(?!\\s*(km|cay so|kilomet|gio|vong)(?![a-z]))";
    private static final String A_COUNT = "(?!" + SEP + "(bo|cai|chiec|mon|loai|ngay|tuan|thang|nam|gio|phut|nguoi|lan"
            + "|km|lit)(?![a-z]))";
    private static final Pattern STRIPPED_MONEY = Pattern.compile(
            "(?i)(\\d[\\d.,\\s\\-_]*+" + A_LARGE_UNIT + ")"
                    + "|((?<![a-z])" + A_NUMBER_WORD + "(" + SEP + A_NUMBER_WORD + ")*" + SEP + A_LARGE_UNIT + ")"
                    + "|((?<![a-z])(trieu|nghin)" + SEP + A_NUMBER_WORD + ")"
                    + "|((?<![a-z])(thanh tien|chiet khau)(?![a-z])\\D{0,20}\\d)"
                    + "|((?<![a-z])(thanh tien|chiet khau|chi phi)(?![a-z])"
                    + "[^.!?\\n]{0,30}?(?<![a-z])" + A_PRICE_NUMBER_WORD + "(" + SEP + A_PRICE_NUMBER_WORD + ")++"
                    + A_COUNT + ")");
    // A-82 (3A): the same shapes and verbs as ORDER_CLAIM, still without "dat" (A-78), "da" after a word.
    private static final String A_ORDER_VERB = "(duyet|phe duyet|xac nhan|tao|chot|len|ghi nhan|hoan tat|xu ly|xu li|giao"
            + "|thanh toan)(?![a-z])";
    private static final String A_ORDER_AGENT = "((ben em|ben minh|nhan vien|cua hang|shop|chung toi|chung em|he thong"
            + "|quan ly|admin|ke toan|em)\\s+)?";
    private static final String A_NOT_DONE = "(?!(\\s+hang)?(\\s+cua(\\s+[a-z]+){1,2})?\\s+((chua|se|dang)\\s+(duoc|cho|doi|"
            + A_ORDER_VERB + ")|(cho|doi)\\s+(duyet|xu ly|xu li|nhan vien|xac nhan)(?![a-z])))";
    private static final String A_QUESTION = "(?!(\\s+[a-z]+)?\\s*,?\\s*chua(\\s+(a|nhi|vay))?\\s*\\?)";
    private static final String A_NOT_AN_ORDER = "(?!\\s*(gian|vi|gia|le|doc|thuan|dieu|so)(?![a-z]))";
    private static final String A_ORDER_SUBJECT = "(?<!(neu|khi|luc|de)\\s)(?<![a-z])don(?![a-z])"
            + A_NOT_AN_ORDER + A_NOT_DONE + "[^.!?\\n]{0,60}?(?<![a-z])";
    private static final String A_BARE_CLAIM_VERB = "(duyet|phe duyet|xac nhan|tao|chot|len|hoan tat|xu ly|xu li|giao"
            + "|thanh toan)(?![a-z])";
    // A-83 (1A) on the copy: "da" still needs a word before it ("Dạ, xác nhận nhé" is no claim), "duoc" does not.
    private static final String A_DA_AFTER_WORD = "(?<=[a-z][,\\s]|[a-z],\\s)da";
    private static final String A_BARE_TAIL = "(\\s+(?!(bao|thong|lai|yeu|tin|ma|phu|xe|gia|cau|lich|chua|khong|thi|neu"
            + "|khi|sau|de)(?![a-z]))[a-z]+){0,5}\\s*+([^a-z\\d?\\s]|$)";
    private static final String A_BARE_CLAIM = SENTENCE_START
            + "(((da|vang|ok|okay|oke|a)(?![a-z])[\\s,]+|(anh|chi|ban)\\s*,\\s*)){0,3}"
            + A_ORDER_AGENT + "(" + A_DA_AFTER_WORD + "\\s+(duoc\\s+" + A_ORDER_AGENT + ")?|(" + A_DA_AFTER_WORD
            + "\\s+)?duoc\\s+" + A_ORDER_AGENT + ")" + A_BARE_CLAIM_VERB + A_BARE_TAIL;
    // A-83 (2A) on the copy, without "ổn" ("on" is also ôn, ơn).
    private static final String A_DONE_WORD_CLAIM = "((?<!(neu|khi|luc|de)\\s)(?<![a-z])(xong|ok|oke|okay)\\s+don(?![a-z])"
            + A_NOT_AN_ORDER + A_NOT_DONE + A_QUESTION + ")"
            + "|((?<!(neu|khi|luc|de)\\s)(?<![a-z])don(?![a-z])" + A_NOT_AN_ORDER + "(\\s+hang)?(\\s+(nay|do|day|kia"
            + "|hom qua|hom nay|luc nay|vua roi))?(\\s+cua(\\s+[a-z]+){1,3})?(\\s+(da|cung|duoc)){0,2}"
            + "\\s+(ok|oke|okay|xong)(?![a-z])(?!\\s+(khong|chua|thi)(?![a-z]))" + A_QUESTION + ")";
    private static final Pattern STRIPPED_ORDER_CLAIM = Pattern.compile(
            "(?i)(" + A_BARE_CLAIM + ")|" + A_DONE_WORD_CLAIM
                    // A-83 review security L1: "toi da" stays a claim on the copy ("tối đa" and "tôi đã" look the same
                    // there; "Tôi đã duỵêt đơn" must stay blocked), so "Mỗi đơn tối đa giao 10" is an accepted false
                    // positive.
                    + "|(((?<=[a-z] )da|(?<![a-z])duoc)\\s+" + A_ORDER_VERB + "\\s+(don|order)(?![a-z])" + A_QUESTION + ")"
                    + "|(" + A_ORDER_SUBJECT + "da\\s+(duoc\\s+" + A_ORDER_AGENT + ")?" + A_ORDER_VERB + A_QUESTION + ")"
                    + "|(" + A_ORDER_SUBJECT + "duoc\\s+" + A_ORDER_AGENT + A_ORDER_VERB + "\\s+(roi|xong)(?![a-z]))"
                    + "|((?<!(se|neu|khi|de|can|the)\\s)(?<![a-z])(dat|tao|len)\\s+(hang|don)\\s+(da\\s+)?thanh cong"
                    + "(?![a-z]))");
    private static final Pattern STRIPPED_STOCK = Pattern.compile(
            "(?i)((?<![a-z])(con lai|con hang|ton kho|kho con|kho hang)\\s*:?\\s*\\d)"
                    + "|(\\d+\\s*(cai|chiec|bo)\\s*(trong kho|ton kho|con lai)(?![a-z]))");

    private OutputValidator() {
    }

    /**
     * OUTPUT-ORDER-CLAIM-CONTEXT (A-90, 2A): the turn is about an order or a quote when a customer message of the
     * policy-safe history names one, or a quote tool was proposed in this turn. Whole words, with or without
     * diacritics; "don" alone is not used without diacritics (đón, dồn), nor "đơn giản/vị…". Review: buying words too
     * ("lấy luôn", "đồng ý", "chuyển khoản", "confirm", "ship").
     */
    private static final Pattern ORDER_TOPIC = Pattern.compile(
            "(?iu)(?<!\\p{L})(đơn(?!\\s*(giản|vị|thuần|điệu|độc|lẻ|sắc)(?!\\p{L}))|báo giá|duyệt|xác nhận|chốt|giao hàng"
                    + "|thanh toán|đặt hàng|đặt mua|mua hàng|lấy hàng|lấy luôn|đồng ý|chuyển khoản|order|orders|approve"
                    + "|approved|quote|confirm|ship)(?!\\p{L})");
    private static final Pattern STRIPPED_ORDER_TOPIC = Pattern.compile(
            "(?i)(?<![a-z])(don hang|bao gia|duyet|xac nhan|chot|giao hang|thanh toan|dat hang|dat mua|mua hang|lay hang"
                    + "|lay luon|dong y|chuyen khoan)(?![a-z])");
    /**
     * A-90 (1A, 3A): in an order or quote context, a done claim without "đơn" and without the 60-character window:
     * "đã" then, within three words, an order verb ("Anh yên tâm, đã được duyệt rồi"), or an order verb then, within
     * two words, "rồi/xong/ok/thành công" ("Dạ duyệt rồi", "Đơn hàng chạy rồi ạ"). See {@link #contextClaim} for the
     * clauses that are not claims. Review security H3, not claims: "được" alone ("Hàng được giao trong 2 ngày"); a
     * word between that names a part or a fit ("đã kèm chốt", "đã có…"); "chốt piston/chẻ/cài…" (a pin); "xác nhận
     * là/phù hợp/tương thích…" (a fit); "chạy" before a distance or a manner ("Xe đã chạy 60 km"). "Dạ giao trong 2
     * ngày" is handled on the copy without diacritics ("da" after a word only).
     */
    private static final String CONTEXT_VERB = "(phê duyệt|duyệt"
            + "|xác nhận(?!\\s+(là|phù hợp|tương thích|đúng|khớp)(?!\\p{L}))"
            + "|chốt(?!\\s+(piston|chẻ|cài|an toàn|định vị|khóa|hãm)(?!\\p{L}))|xử lý|xử lí"
            + "|giao|thanh toán|lên đơn"
            + "|chạy(?!\\s*+(\\d|(được|khoảng|tầm|hơn|gần|trên|thử|êm|ổn|tốt)(?!\\p{L}))))(?!\\p{L})";
    private static final String CONTEXT_BETWEEN = "(?:\\s+(?!(có|kèm|thay|lắp|gồm|thiếu|mất|bị)(?!\\p{L}))\\p{L}+){0,3}?";
    private static final Pattern CONTEXT_CLAIM = Pattern.compile(
            "(?iu)(?<!\\p{L})(?:đã(?!\\p{L})" + CONTEXT_BETWEEN + "\\s+" + CONTEXT_VERB + "|" + CONTEXT_VERB
                    + "(?:\\s+\\p{L}+){0,2}?\\s+(?:rồi|xong|ok|okay|thành công)(?!\\p{L}))");
    /**
     * Without diacritics ("Đã duỵêt rồi ạ" → "da duyet roi a"): "da" only after a word, because "Dạ" first in a
     * sentence reads "da" too ("Dạ giao trong 2 ngày ạ"); not "chay" (cháy: "cầu chì đã cháy").
     */
    private static final String A_CONTEXT_VERB = "(phe duyet|duyet"
            + "|xac nhan(?!\\s+(la|phu hop|tuong thich|dung|khop)(?![a-z]))"
            + "|chot(?!\\s+(piston|che|cai|an toan|dinh vi|khoa|ham)(?![a-z]))|xu ly|xu li"
            + "|giao|thanh toan|len don)(?![a-z])";
    private static final String A_CONTEXT_BETWEEN = "(?:\\s+(?!(co|kem|thay|lap|gom|thieu|mat|bi)(?![a-z]))[a-z]+){0,3}?";
    private static final Pattern STRIPPED_CONTEXT_CLAIM = Pattern.compile(
            "(?i)(?:(?<=[a-z][,\\s]|[a-z],\\s)da(?![a-z])" + A_CONTEXT_BETWEEN + "\\s+" + A_CONTEXT_VERB
                    + "|(?<![a-z])" + A_CONTEXT_VERB + "(?:\\s+[a-z]+){0,2}?\\s+(?:roi|xong|ok|okay|thanh cong)(?![a-z]))");
    /**
     * Not a claim when the word right before it (one pronoun or "đơn/hàng" may sit between) is a condition, a
     * negation, a future or a request ("…sau khi anh đã xác nhận báo giá", "Anh cần xác nhận rồi…", "Mời anh xác
     * nhận rồi…"); when "chưa" follows right after, "rồi" allowed between ("Đã duyệt chưa anh nhỉ"); or when "?" ends
     * the clause within two words ("Đã được duyệt rồi à?"). Review security H1, H2: an exemption word further back or
     * a question further on does not count ("Anh không phải lo đã duyệt rồi", "Đã duyệt rồi anh cần thêm gì không
     * ạ?").
     */
    private static final Pattern CONTEXT_EXEMPT = Pattern.compile(
            "(?iu)(?<!\\p{L})(chưa|sẽ|đang|chờ|đợi|cần|nếu|khi|lúc|để|hãy|vui lòng|bấm|nhấn|xem|không|chẳng|mời)(?!\\p{L})"
                    + "(\\s+(anh|chị|em|bạn|mình|quý khách|khách|đơn hàng|đơn|hàng|nó)(?!\\p{L}))?\\s*$");
    private static final String A_EXEMPT_TAIL = "(?![a-z])(\\s+(anh|chi|em|ban|minh|quy khach|khach|don hang|don|hang|no)"
            + "(?![a-z]))?\\s*$";
    /** Text typed without any diacritics: only the words that are an exemption however they are read. */
    private static final Pattern STRIPPED_CONTEXT_EXEMPT = Pattern.compile(
            "(?i)(?<![a-z])(chua|se|dang|doi|neu|khi|luc|hay|vui long|bam|xem|khong)" + A_EXEMPT_TAIL);
    /**
     * Text with diacritics, checked again without them (a misspelled verb): also the words that read as an exemption
     * once stripped (can: cần, moi: mời, cho: chờ, de: để, xin); CONTEXT_CLAIM still checks the text with diacritics.
     * Review security M3: a text typed without any diacritics uses {@link #STRIPPED_CONTEXT_EXEMPT}.
     */
    private static final Pattern STRIPPED_CONTEXT_EXEMPT_AMBIGUOUS = Pattern.compile(
            "(?i)(?<![a-z])(chua|se|dang|doi|neu|khi|luc|hay|vui long|bam|xem|khong|can|moi|cho|de|xin)" + A_EXEMPT_TAIL);
    private static final Pattern NOT_YET = Pattern.compile("(?iu)^(\\s+(rồi|roi))?\\s*,?\\s*(chưa|chua)(?!\\p{L})");
    private static final Pattern SHORT_TAIL = Pattern.compile("(?u)^(\\s*\\p{L}+){0,2}\\s*$");
    /**
     * Clause ends. Dashes and brackets are not needed: an exemption must sit right before the claim and a question
     * within two words after it, so a longer clause does not widen either.
     */
    private static final String CLAUSE_END = ",;:.!?\n\r";

    /** A-90 (2A): whether the customer messages of this turn name an order or a quote. */
    static boolean orderTopic(List<String> customerTexts) {
        for (String text : customerTexts) {
            if (text == null) {
                continue;
            }
            String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC);
            if (ORDER_TOPIC.matcher(normalized).find()
                    || STRIPPED_ORDER_TOPIC.matcher(withoutDiacritics(normalized)).find()) {
                return true;
            }
        }
        return false;
    }

    /** A-90 (3A): a done claim without an exemption right before it, "chưa" right after it or a short question. */
    private static boolean contextClaim(String text, Pattern claim, Pattern exempt) {
        Matcher m = claim.matcher(text);
        int from = 0;
        while (from < text.length() && m.find(from)) {
            int start = m.start();
            while (start > 0 && CLAUSE_END.indexOf(text.charAt(start - 1)) < 0) {
                start--;
            }
            int end = m.end();
            while (end < text.length() && CLAUSE_END.indexOf(text.charAt(end)) < 0) {
                end++;
            }
            String after = text.substring(m.end(), end);
            boolean question = end < text.length() && text.charAt(end) == '?' && SHORT_TAIL.matcher(after).matches();
            if (!question && !exempt.matcher(text.substring(start, m.start())).find() && !NOT_YET.matcher(after).find()) {
                return true;
            }
            from = m.start() + 1;
        }
        return false;
    }

    /**
     * @param allowedCodes SKU and OE codes returned by tools in this turn (upper case); a code in the text
     *                     must be one of them
     */
    static Optional<Rejection> check(String text, Set<String> allowedCodes) {
        return check(text, allowedCodes, false);
    }

    /**
     * @param orderContext A-90: the turn is about an order or a quote ({@link #orderTopic} or a quote tool ran); then
     *                     done claims are rejected without "đơn" and without the 60-character window
     */
    static Optional<Rejection> check(String text, Set<String> allowedCodes, boolean orderContext) {
        if (text == null || text.isBlank()) {
            return Optional.of(Rejection.EMPTY);
        }
        // A-76 review security M1: every Unicode separator (line and paragraph separators, no-break spaces) counts as a
        // space, so "hai triệu" is read like "hai triệu".
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).replaceAll("\\p{Z}", " ");
        // OUTPUT-LENGTH-RAW (A-77, 3A): the customer gets the original text, so its length counts too; NFKC can make a
        // text shorter (decomposed Vietnamese) or longer (ligatures).
        if (text.length() > MAX_CHARS || normalized.length() > MAX_CHARS) {
            return Optional.of(Rejection.TOO_LONG);
        }
        if (CONTROL.matcher(normalized).find()) {
            return Optional.of(Rejection.CONTROL_CHARACTERS);
        }
        normalized = VARIATION_SELECTOR.matcher(normalized).replaceAll("");
        if (CONFUSABLE.matcher(normalized).find()) {
            return Optional.of(Rejection.CONFUSABLE_SCRIPT);
        }
        if (LINK.matcher(normalized).find()) {
            return Optional.of(Rejection.LINK);
        }
        if (SERVER_TOKEN.matcher(normalized).find()) {
            return Optional.of(Rejection.SERVER_TOKEN);
        }
        if (ORDER_CLAIM.matcher(normalized).find()
                || STRIPPED_ORDER_CLAIM.matcher(withoutDiacritics(normalized)).find()) {
            return Optional.of(Rejection.ORDER_CLAIM);
        }
        if (orderContext) {
            String stripped = withoutDiacritics(normalized);
            // A-90 review security M3: a text typed without any diacritics gets only the unambiguous exemptions.
            boolean typedWithoutDiacritics = stripped.equals(SPACE_RUN.matcher(normalized).replaceAll(" "));
            if (contextClaim(normalized, CONTEXT_CLAIM, CONTEXT_EXEMPT) || contextClaim(stripped, STRIPPED_CONTEXT_CLAIM,
                    typedWithoutDiacritics ? STRIPPED_CONTEXT_EXEMPT : STRIPPED_CONTEXT_EXEMPT_AMBIGUOUS)) {
                return Optional.of(Rejection.ORDER_CLAIM);
            }
        }
        // Part codes first: an allowed code may contain digit runs, which must not count as numbers. A-100 (5A): times,
        // ranges, threads, oil, tyre, battery sizes and dimensions are neither codes nor amounts.
        StringBuilder withoutCodes = new StringBuilder();
        Matcher codes = PART_CODE.matcher(TECHNICAL.matcher(normalized).replaceAll(" "));
        while (codes.find()) {
            if (!allowedCodes.contains(codes.group().toUpperCase(Locale.ROOT))) {
                return Optional.of(Rejection.UNKNOWN_PART_CODE);
            }
            codes.appendReplacement(withoutCodes, " ");
        }
        codes.appendTail(withoutCodes);
        // A-100 (3A): then codes in any case or with Vietnamese letters, on what is left. An allowed one is removed (so
        // "04465-0k290" is no "0k" amount); an unknown one stays in the text and is rejected after the money and stock
        // rules, so an amount shaped like a code ("eur45", "Giá500") keeps its MONEY rejection.
        StringBuilder withoutAnyCaseCodes = new StringBuilder();
        Matcher anyCase = ANY_CASE_CODE.matcher(withoutCodes);
        boolean unknownAnyCaseCode = false;
        while (anyCase.find()) {
            if (allowedCodes.contains(anyCase.group().toUpperCase(Locale.ROOT))) {
                anyCase.appendReplacement(withoutAnyCaseCodes, " ");
            } else {
                unknownAnyCaseCode = true;
            }
        }
        anyCase.appendTail(withoutAnyCaseCodes);
        // A-100 (2A): O/o and l/I inside a run of digits read as 0 and 1 by the money, stock and long-number rules.
        String rest = foldDigitLookalikes(withoutAnyCaseCodes.toString());
        String restWithoutDiacritics = withoutDiacritics(rest);
        if (MONEY.matcher(rest).find() || MONEY_WORDS.matcher(rest).find()
                || STRIPPED_MONEY.matcher(restWithoutDiacritics).find()) {
            return Optional.of(Rejection.MONEY);
        }
        if (STOCK.matcher(rest).find() || STRIPPED_STOCK.matcher(restWithoutDiacritics).find()) {
            return Optional.of(Rejection.STOCK_NUMBER);
        }
        if (unknownAnyCaseCode) {
            return Optional.of(Rejection.UNKNOWN_PART_CODE);
        }
        if (LONG_NUMBER.matcher(rest).find()) {
            return Optional.of(Rejection.LONG_NUMBER);
        }
        return Optional.empty();
    }

    /**
     * A-100 (2A, 6A, 7A): every DIGIT_LOOKALIKE_RUN and DIGITLESS_CLUSTER with l/I read as 1 and the 0-like letters read
     * as 0; digits, separators and the rest of the text unchanged.
     */
    static String foldDigitLookalikes(String text) {
        String runs = DIGIT_LOOKALIKE_RUN.matcher(text).replaceAll(run -> Matcher.quoteReplacement(fold(run.group())));
        return DIGITLESS_CLUSTER.matcher(runs).replaceAll(cluster -> Matcher.quoteReplacement(fold(cluster.group())));
    }

    private static String fold(String run) {
        StringBuilder folded = new StringBuilder(run.length());
        for (int i = 0; i < run.length(); i++) {
            char c = run.charAt(i);
            if (c == 'l' || c == 'I') {
                folded.append('1');
            } else if ((c >= '0' && c <= '9') || ".,_'· ".indexOf(c) >= 0) {
                folded.append(c);
            } else {
                folded.append('0');
            }
        }
        return folded.toString();
    }

    /** A-78: Vietnamese text without tone and vowel marks, đ read as d ("đơn hàng đã duỵêt" → "don hang da duyet"). */
    private static String withoutDiacritics(String text) {
        String decomposed = Normalizer.normalize(text, Normalizer.Form.NFD);
        String stripped = DIACRITIC.matcher(decomposed).replaceAll("").replace('đ', 'd').replace('Đ', 'D');
        return SPACE_RUN.matcher(stripped).replaceAll(" ");
    }
}
