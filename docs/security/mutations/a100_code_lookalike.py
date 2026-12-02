"""A-100 (OUTPUT-CODE-LOOKALIKE) mutants: letters for digits in amounts, part codes in any case or with Vietnamese
letters, technical shapes that are neither (owner 1A–4A, then 5A–7A after the reviews).

The tests added by A-100 cannot run against the code before it (they call `foldDigitLookalikes`), so these mutants,
each switching off one part of the change, are the red evidence. Not listed: the 30-character cap of ANY_CASE_CODE and
its lookbehind on digits (no test tells them apart today).
"""

V = "backend/src/main/java/com/secureerp/agent/agent/internal/OutputValidator.java"
TESTS = "OutputValidator*Test,DefaultAgentTest"
# The validator suite on 2026-12-02: the exact count (A-95 review QA L8).
MIN_TESTS = 1535

RUN1 = r'''            "(?:(?<!\\p{L})|(?=[0-9]))(?=[0-9Il" + ZERO_LIKE + ".,]*[0-9])[0-9Il" + ZERO_LIKE + "]"'''
RUN2 = r'''                    + "(?:[0-9Il" + ZERO_LIKE + ".,]*(?:[0-9I" + ZERO_LIKE + "]|l(?=\\s*+" + UNIT_AFTER_RUN + ")))?"'''
RUN3 = r'''                    + "(?:[ _'·][0-9I" + ZERO_LIKE + "]{3}(?![\\p{L}\\p{N}])){0,6}");'''
TECH_END = r'''            + ")(?![\\p{L}\\p{N}])(?!\\s*+" + UNIT_AFTER_RUN + ")(?!\\s*+(?iu:đồng|dong)(?!\\p{L}))");'''


def drop_line(line):
    return [(line + "\n", "")]


MUTANTS = [
    # Folding (2A, 6A, 7A).
    ("no folding", V, [(r'''String rest = foldDigitLookalikes(withoutAnyCaseCodes.toString());''',
                        r'''String rest = withoutAnyCaseCodes.toString();''')]),
    ("run without I", V, [(RUN1, RUN1.replace("[0-9Il", "[0-9l")), (RUN2, RUN2.replace("Il", "l").replace("[0-9I", "[0-9")),
                          (RUN3, RUN3.replace("[0-9I", "[0-9"))]),
    ("run without l", V, [(RUN1, RUN1.replace("[0-9Il", "[0-9I")), (RUN2, RUN2.replace("[0-9Il", "[0-9I"))]),
    ("no Vietnamese 0-like letters", V, [(r'''ZERO_LIKE = "Oo\\u00D2-\\u00D5\\u00F2-\\u00F5\\u01A0\\u01A1\\u1ECC-\\u1EE3";''',
                                          r'''ZERO_LIKE = "Oo";''')]),
    ("run without a real digit", V, [(RUN1, RUN1.replace(r'''(?=[0-9Il" + ZERO_LIKE + ".,]*[0-9])''', ""))]),
    ("run never right after a letter", V, [(RUN1, RUN1.replace(r'''(?:(?<!\\p{L})|(?=[0-9]))''', r'''(?<!\\p{L})'''))]),
    ("run anywhere after a letter", V, [(RUN1, RUN1.replace(r'''(?:(?<!\\p{L})|(?=[0-9]))''', ""))]),
    ("final l always folded", V, [(RUN2, RUN2.replace(r'''l(?=\\s*+" + UNIT_AFTER_RUN + ")''', "l"))]),
    ("final l never folded", V, [(RUN2, RUN2.replace(r'''|l(?=\\s*+" + UNIT_AFTER_RUN + ")''', ""))]),
    ("no groups of three", V, [(RUN3, RUN3.replace("{0,6}", "{0}"))]),
    ("no clusters without a digit", V, [(r'''        return DIGITLESS_CLUSTER.matcher(runs).replaceAll(cluster -> Matcher.quoteReplacement(fold(cluster.group())));''',
                                         r'''        return runs;''')]),
    ("cluster before k", V, [(r'''            + "|cái|chiếc|bộ)(?!\\p{L})";''', r'''            + "|cái|chiếc|bộ|k)(?!\\p{L})";''')]),
    ("l and I fold to 0", V, [(r'''            if (c == 'l' || c == 'I') {''', r'''            if (false) {''')]),
    # Technical shapes (5A).
    ("no technical shapes", V, [(r'''Matcher codes = PART_CODE.matcher(TECHNICAL.matcher(normalized).replaceAll(" "));''',
                                 r'''Matcher codes = PART_CODE.matcher(normalized);''')]),
    ("technical shape swallows an amount", V, [(TECH_END, r'''            + ")(?![\\p{L}\\p{N}])");''')]),
    ("no times", V, drop_line(r'''            + "\\d{1,2}h(?:\\d{2})?(?:\\s*+[-–]\\s*+\\d{1,2}h(?:\\d{2})?)?"''')
     + [(r'''            + "|\\d{1,2}(?::\\d{2})?\\s*+(?:am|pm)''', r'''            + "\\d{1,2}(?::\\d{2})?\\s*+(?:am|pm)''')]),
    ("no am/pm", V, drop_line(r'''            + "|\\d{1,2}(?::\\d{2})?\\s*+(?:am|pm)(?:\\s*+[-–]\\s*+\\d{1,2}(?::\\d{2})?\\s*+(?:am|pm))?"''')),
    ("no ranges", V, drop_line(r'''            + "|\\d+(?:[.,]\\d+)?\\s*+[-–]\\s*+\\d+(?:[.,]\\d+)?\\s*+(?:mm|cm|km|kg|ml|lít|lit|l|cc|nm|kw|hp|ah|v|w|a|inch)"''')),
    ("no threads", V, drop_line(r'''            + "|m\\d{1,2}x\\d+(?:[.,]\\d+)?"''')),
    ("no oil grades", V, drop_line(r'''            + "|\\d{1,2}w-?\\d{2}"''')),
    ("no tyre sizes", V, drop_line(r'''            + "|\\d{3}/\\d{2}\\s*+z?r\\s*+\\d{2}"''')),
    ("no battery sizes", V, drop_line(r'''            + "|\\d{2,3}[a-h]\\d{2}[lr]?"''')),
    ("no dimensions", V, drop_line(r'''            + "|\\d+(?:[.,]\\d+)?\\s*+x\\s*+\\d+(?:[.,]\\d+)?(?:\\s*+x\\s*+\\d+(?:[.,]\\d+)?)?(?:\\s*+(?:mm|cm|m|inch))?"''')),
    # Any-case codes (3A).
    ("no unknown any-case code", V, [(r'''        if (unknownAnyCaseCode) {''', r'''        if (false) {''')]),
    ("any-case code rejected before the money rules", V, [(r'''                unknownAnyCaseCode = true;''',
                                                           r'''                return Optional.of(Rejection.UNKNOWN_PART_CODE);''')]),
    ("allowed any-case code kept in the text", V, [(r'''anyCase.appendReplacement(withoutAnyCaseCodes, " ");''',
                                                    r'''anyCase.appendReplacement(withoutAnyCaseCodes, "$0");''')]),
    ("allowed lookup without upper case", V, [(r'''allowedCodes.contains(anyCase.group().toUpperCase(Locale.ROOT))''',
                                               r'''allowedCodes.contains(anyCase.group())''')]),
    ("any-case code with one digit", V, [(r'''"(?<![\\p{L}\\p{N}])(?=[\\p{L}\\p{N}.-]*?\\p{N}[\\p{L}\\p{N}.-]*?\\p{N})''',
                                          r'''"(?<![\\p{L}\\p{N}])(?=[\\p{L}\\p{N}.-]*?\\p{N})''')]),
    ("any-case code from four characters", V, [(r'''+ "[\\p{L}\\p{N}][\\p{L}\\p{N}.-]{3,30}[\\p{L}\\p{N}](?![\\p{L}\\p{N}])");''',
                                                r'''+ "[\\p{L}\\p{N}][\\p{L}\\p{N}.-]{2,30}[\\p{L}\\p{N}](?![\\p{L}\\p{N}])");''')]),
    ("no measure exemption", V, [(r'''+ "(?!\\p{N}+(?:[.,]\\p{N}+)?\\p{L}{1,3}(?![\\p{L}\\p{N}]|[.-][\\p{L}\\p{N}]))"''', r'''+ ""''')]),
    ("measure exemption with four letters", V, [(r'''\\p{L}{1,3}(?![\\p{L}\\p{N}]|[.-][\\p{L}\\p{N}]))"''',
                                                 r'''\\p{L}{1,4}(?![\\p{L}\\p{N}]|[.-][\\p{L}\\p{N}]))"''')]),
    ("measure not before a full stop", V, [(r'''\\p{L}{1,3}(?![\\p{L}\\p{N}]|[.-][\\p{L}\\p{N}]))"''',
                                            r'''\\p{L}{1,3}(?![\\p{L}\\p{N}.-]))"''')]),
    ("any-case code with ASCII letters only", V,
     [(r'''+ "[\\p{L}\\p{N}][\\p{L}\\p{N}.-]{3,30}[\\p{L}\\p{N}](?![\\p{L}\\p{N}])");''',
       r'''+ "[A-Za-z0-9][A-Za-z0-9.-]{3,30}[A-Za-z0-9](?![\\p{L}\\p{N}])");''')]),
    ("any-case code without a letter", V, [(r'''(?=[\\p{L}\\p{N}.-]*?\\p{L})"''', r'''"''')]),
]
