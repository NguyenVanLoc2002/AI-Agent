"""A-86 (OUTPUT-ENGLISH-MONEY, PR #69) mutants, rebuilt for MUTATION-RERUN-A83-A86 (A-95).

Names are those of the 27 mutants reported for A-86 after its review fixes (2026-11-26 runner log); their replacement
texts were lost, so each is rebuilt from its name against the current OutputValidator. A-88 added "\\p{Sc}" next to the
listed symbols, so the symbol mutants also take the symbol out of "\\p{Sc}" (otherwise they change nothing).
"""

V = "backend/src/main/java/com/secureerp/agent/agent/internal/OutputValidator.java"
TESTS = "OutputValidator*Test,DefaultAgentTest"
# The whole validator suite was 1432 tests on 2026-12-01; fewer means the filter did not apply (review QA L6).
MIN_TESTS = 1400

MUTANTS = [
    ("no CURRENCY_WORD after digit", V, [(r'''"|" + CURRENCY_WORD + "|" + FOREIGN_CURRENCY''', r'''"|" + FOREIGN_CURRENCY''')]),
    ("no CURRENCY_WORD in words", V, [(r'''ENGLISH_UNIT + "|" + CURRENCY_WORD
''', r'''ENGLISH_UNIT
''')]),
    ("currency no plural", V, [(r'''(?:dollars?|bucks?|euros?(?!''', r'''(?:dollar|buck|euro(?!'''),
                               (r'''|eur|cents?|gbp|yen|jpy)''', r'''|eur|cent|gbp|yen|jpy)''')]),
    ("currency no boundary", V, [(r'''|eur|cents?|gbp|yen|jpy)(?!\\p{L})";''', r'''|eur|cents?|gbp|yen|jpy)";''')]),
    ("currency with pounds", V, [(r'''|eur|cents?|gbp|yen|jpy)(?!\\p{L})";''', r'''|eur|cents?|gbp|yen|jpy|pounds?)(?!\\p{L})";''')]),
    ("currency no yen/jpy", V, [(r'''|eur|cents?|gbp|yen|jpy)(?!\\p{L})";''', r'''|eur|cents?|gbp)(?!\\p{L})";''')]),
    ("euro before digit allowed", V, [(r'''euros?(?!\\s*(\\d|[ivx]++(?!\\p{L})))''', r'''euros?''')]),
    ("no country before dollars", V, [(r'''"(?:(?:us|u\\.s\\.?|american|australian|canadian|singapore|hk)\\s*)?"''', r'''""''')]),
    ("no symbols after", V, [(r'''MONEY_UNIT_CORE = "₫|đ(?!\\p{L})|vnd|vnđ|usd|\\$|€|£|¥|₹|₩|¢|\\p{Sc}|"''',
                              r'''MONEY_UNIT_CORE = "₫|đ(?!\\p{L})|vnd|vnđ|usd|\\$|€|[\\p{Sc}&&[^£¥₹₩¢]]|"''')]),
    ("no cent sign", V, [(r'''MONEY_UNIT_CORE = "₫|đ(?!\\p{L})|vnd|vnđ|usd|\\$|€|£|¥|₹|₩|¢|\\p{Sc}|"''',
                          r'''MONEY_UNIT_CORE = "₫|đ(?!\\p{L})|vnd|vnđ|usd|\\$|€|£|¥|₹|₩|[\\p{Sc}&&[^¢]]|"''')]),
    ("no symbols before", V, [(r'''CODE_BEFORE = "(₫|\\$|€|£|¥|₹|₩|\\p{Sc}|vnd|usd|''',
                               r'''CODE_BEFORE = "(₫|\\$|€|[\\p{Sc}&&[^£¥₹₩]]|vnd|usd|''')]),
    ("no codes before", V, [(r'''(?<!\\p{L})(eur|gbp|jpy|dollars?|bucks?|"''', r'''(?<!\\p{L})(dollars?|bucks?|"''')]),
    ("no dollars before", V, [(r'''(?<!\\p{L})(eur|gbp|jpy|dollars?|bucks?|"''', r'''(?<!\\p{L})(eur|gbp|jpy|"''')]),
    ("codes before no left boundary", V, [(r'''|vnd|usd|(?<!\\p{L})(eur|gbp''', r'''|vnd|usd|(eur|gbp''')]),
    # A-86 allowed an optional ":" after a code; A-89 moved it into MONEY_PUNCT_BEFORE.
    ("codes before no colon", V, [(r'''MONEY_PUNCT_BEFORE = "[\\-*_()\\[\\]\"'“”‘’–—~≈=:/|''',
                                   r'''MONEY_PUNCT_BEFORE = "[\\-*_()\\[\\]\"'“”‘’–—~≈=/|''')]),
    ("drop english price words", V, [(r'''(?<![\\p{L}\\-])(cost|''', r'''(?<![\\p{L}\\-])(?!)(cost|''')]),
    ("price words no hyphen lookbehind", V, [(r'''(?<![\\p{L}\\-])(cost|''', r'''(?<!\\p{L})(cost|''')]),
    ("price words no hyphen-letter lookahead", V, [(r'''+ "(?!-\\p{L})(?:[^\\d.!?\\n]''', r'''+ "(?:[^\\d.!?\\n]''')]),
    ("price words hyphen ends word", V, [(r'''+ "(?!-\\p{L})(?:[^\\d.!?\\n]''', r'''+ "(?!-)(?:[^\\d.!?\\n]''')]),
    ("price words add total", V, [(r'''|discount|priced|pricing|prices)(?!\\p{L})"''',
                                   r'''|discount|priced|pricing|prices|total)(?!\\p{L})"''')]),
    ("price words no discount", V, [(r'''subtotal|fee|fees|discount|priced''', r'''subtotal|fee|fees|priced''')]),
    ("price words no priced forms", V, [(r'''|discount|priced|pricing|prices)(?!\\p{L})"''', r'''|discount)(?!\\p{L})"''')]),
    ("price words window 20", V, [(r'''(?!-\\p{L})(?:[^\\d.!?\\n]|[.!?\\n](?!\\s*(?-i:\\p{Lu}))){0,40}\\d)"''',
                                   r'''(?!-\\p{L})(?:[^\\d.!?\\n]|[.!?\\n](?!\\s*(?-i:\\p{Lu}))){0,20}\\d)"''')]),
    ("price words cross sentences", V, [(r'''(?!-\\p{L})(?:[^\\d.!?\\n]|[.!?\\n](?!\\s*(?-i:\\p{Lu}))){0,40}\\d)"''',
                                         r'''(?!-\\p{L})(?:[^\\d]){0,40}\\d)"''')]),
    ("price words stop at any full stop", V, [(r'''(?!-\\p{L})(?:[^\\d.!?\\n]|[.!?\\n](?!\\s*(?-i:\\p{Lu}))){0,40}\\d)"''',
                                               r'''(?!-\\p{L})(?:[^\\d.!?\\n]){0,40}\\d)"''')]),
    ("money words no english price words", V, [(r'''|phí|price|cost|costs|costing|fee|fees|subtotal|discount|priced|pricing|prices)''',
                                                r'''|phí|price)''')]),
    ("no teens/tens", V, [(r'''+ "|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|thirty|forty|sixty|seventy"
            + "|eighty|ninety)(?!\\p{L})";''', r'''+ ")(?!\\p{L})";''')]),
]
