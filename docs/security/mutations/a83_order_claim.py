"""A-83 (OUTPUT-ORDER-CLAIM-REST, PR #67) mutants, rebuilt for MUTATION-RERUN-A83-A86 (A-94).

Names are those of the 47 mutants reported for A-83 after its review fixes (2026-11-26 runner log); the anchors are
rewritten against the current OutputValidator (A-88, A-89 and A-90 moved the code). Strings are Java source text.
"""

V = "backend/src/main/java/com/secureerp/agent/agent/internal/OutputValidator.java"
TESTS = "OutputValidator*Test,DefaultAgentTest"
# The whole validator suite was 1432 tests on 2026-12-01; fewer means the filter did not apply (review QA L6).
MIN_TESTS = 1400

MUTANTS = [
    ("DA typos dropped", V, [(r'''"(?<!(tối|toi)\\s)(đã|đả|đá|đà|đạ|đa)"''', r'''"(?<!(tối|toi)\\s)(đã)"''')]),
    ("DA toi-da lookbehind dropped", V, [(r'''"(?<!(tối|toi)\\s)(đã|đả|''', r'''"(đã|đả|''')]),
    ("window 60 diacritic", V, [(r'''+ NOT_DONE + "[^.!?\\n]{0,60}?(?<!\\p{L})";''',
                                 r'''+ NOT_DONE + "[^.!?\\n]{0,30}?(?<!\\p{L})";''')]),
    ("window 60 copy", V, [(r'''A_NOT_DONE + "[^.!?\\n]{0,60}?(?<![a-z])";''',
                            r'''A_NOT_DONE + "[^.!?\\n]{0,30}?(?<![a-z])";''')]),
    ("drop BARE_CLAIM", V, [(r'''+ "|(" + BARE_CLAIM + ")|" + DONE_WORD_CLAIM''', r'''+ "|" + DONE_WORD_CLAIM''')]),
    ("drop DONE_WORD_CLAIM", V, [(r'''+ "|(" + BARE_CLAIM + ")|" + DONE_WORD_CLAIM''', r'''+ "|(" + BARE_CLAIM + ")"''')]),
    ("drop A_BARE_CLAIM", V, [(r'''"(?i)(" + A_BARE_CLAIM + ")|" + A_DONE_WORD_CLAIM''', r'''"(?i)" + A_DONE_WORD_CLAIM''')]),
    ("drop A_DONE_WORD_CLAIM", V, [(r'''"(?i)(" + A_BARE_CLAIM + ")|" + A_DONE_WORD_CLAIM''',
                                    r'''"(?i)(" + A_BARE_CLAIM + ")"''')]),
    ("ghi nhan in bare verbs", V, [(r'''|tạo|tao|đặt|dat"
            + "|chốt|chot|lên|len|hoàn tất''', r'''|tạo|tao|đặt|dat|ghi nhận|ghi nhan"
            + "|chốt|chot|lên|len|hoàn tất''')]),
    ("ghi nhan in copy bare verbs", V, [(r'''A_BARE_CLAIM_VERB = "(duyet|''', r'''A_BARE_CLAIM_VERB = "(ghi nhan|duyet|''')]),
    ("tail allows ?", V, [(r'''"\\s*+([^\\p{L}\\d?\\s]|$)"''', r'''"\\s*+([^\\p{L}\\d\\s]|$)"''')]),
    ("copy tail allows ?", V, [(r'''\\s*+([^a-z\\d?\\s]|$)"''', r'''\\s*+([^a-z\\d\\s]|$)"''')]),
    ("tail no stop words", V, [(r'''"(\\s+(?!(báo|bao|''', r'''"(\\s+(?!(?!)(báo|bao|''')]),
    ("copy tail no stop words", V, [(r'''"(\\s+(?!(bao|thong|lai|''', r'''"(\\s+(?!(?!)(bao|thong|lai|''')]),
    ("tail one word only", V, [(r'''(?!\\p{L}))\\p{L}+){0,5}"''', r'''(?!\\p{L}))\\p{L}+){0,1}"''')]),
    ("copy tail one word only", V, [(r'''(?![a-z]))[a-z]+){0,5}''', r'''(?![a-z]))[a-z]+){0,1}''')]),
    ("tail any end", V, [(r'''"\\s*+([^\\p{L}\\d?\\s]|$)"''', r'''"\\s*+"''')]),
    ("lead removed", V, [(r'''+ "(((dạ|vâng|vang|ok|okay|oke|ạ)(?!\\p{L})[\\s,]+|(anh|chị|chi|bạn|ban)\\s*,\\s*)){0,3}"''',
                          r'''+ ""''')]),
    ("copy lead removed", V, [(r'''+ "(((da|vang|ok|okay|oke|a)(?![a-z])[\\s,]+|(anh|chi|ban)\\s*,\\s*)){0,3}"''',
                               r'''+ ""''')]),
    ("lead no 'anh,'", V, [(r'''[\\s,]+|(anh|chị|chi|bạn|ban)\\s*,\\s*)){0,3}"''', r'''[\\s,]+)){0,3}"''')]),
    ("start only .!?newline", V, [(r'''SENTENCE_START = "(?:^|[.!?:;\\n\\r])[^\\p{L}]*+";''',
                                   r'''SENTENCE_START = "(?:^|[.!?\\n])\\s*";''')]),
    ("no sentence start", V, [(r'''SENTENCE_START = "(?:^|[.!?:;\\n\\r])[^\\p{L}]*+";''',
                               r'''SENTENCE_START = "(?<!\\p{L})";''')]),
    # The copy without diacritics has its own agent list; both are dropped, or the copy alone keeps the claim.
    ("agent no he thong", V, [(r'''|chúng em|chung em|hệ thống|he thong|''', r'''|chúng em|chung em|'''),
                              (r'''|chung toi|chung em|he thong"''', r'''|chung toi|chung em"''')]),
    ("bare uses plain da", V, [(r'''+ ORDER_AGENT + "(" + DA_TYPO + "\\s+((được''', r'''+ ORDER_AGENT + "(" + DA + "\\s+((được''')]),
    ("da after word: no comma-space", V, [(r'''A_DA_AFTER_WORD = "(?<=[a-z][,\\s]|[a-z],\\s)da";''',
                                           r'''A_DA_AFTER_WORD = "(?<=[a-z][,\\s])da";''')]),
    ("da after word: none", V, [(r'''A_DA_AFTER_WORD = "(?<=[a-z][,\\s]|[a-z],\\s)da";''', r'''A_DA_AFTER_WORD = "da";''')]),
    ("bare passive needs da", V, [(r'''+ ORDER_AGENT + ")?|(được|duoc)\\s+" + ORDER_AGENT + ")"''', r'''+ ORDER_AGENT + ")?)"''')]),
    ("copy bare passive needs da", V, [(r'''+ "\\s+)?duoc\\s+" + A_ORDER_AGENT + ")"''',
                                        r'''+ "\\s+)duoc\\s+" + A_ORDER_AGENT + ")"''')]),
    ("X2 no dinh/khong/thi", V, [(r'''+ "(?!\\s+(định|dinh|không|khong|chưa|chua|thì|thi)(?!\\p{L}))" + QUESTION + ")";''',
                                  r'''+ QUESTION + ")";''')]),
    ("copy X2 no khong/thi", V, [(r'''(?![a-z])(?!\\s+(khong|chua|thi)(?![a-z]))" + A_QUESTION''',
                                  r'''(?![a-z])" + A_QUESTION''')]),
    ("X2 no thi", V, [(r'''|chưa|chua|thì|thi)(?!\\p{L}))" + QUESTION''', r'''|chưa|chua)(?!\\p{L}))" + QUESTION''')]),
    ("X1 no condition", V, [(r'''DONE_WORD_CLAIM = "((?<!(nếu|neu|khi|lúc|luc|để)\\s)(?<!\\p{L})(xong''',
                             r'''DONE_WORD_CLAIM = "((?<!\\p{L})(xong''')]),
    ("copy X1 no condition", V, [(r'''A_DONE_WORD_CLAIM = "((?<!(neu|khi|luc|de)\\s)(?<![a-z])(xong''',
                                  r'''A_DONE_WORD_CLAIM = "((?<![a-z])(xong''')]),
    ("X2 no condition", V, [(r'''+ "|((?<!(nếu|neu|khi|lúc|luc|để)\\s)(?<!\\p{L})(đơn|don)(?!\\p{L})" + NOT_AN_ORDER + DONE_WORD_SUBJECT''',
                             r'''+ "|((?<!\\p{L})(đơn|don)(?!\\p{L})" + NOT_AN_ORDER + DONE_WORD_SUBJECT''')]),
    ("copy X2 no condition", V, [(r'''+ "|((?<!(neu|khi|luc|de)\\s)(?<![a-z])don(?![a-z])" + A_NOT_AN_ORDER + "(\\s+hang)?''',
                                  r'''+ "|((?<![a-z])don(?![a-z])" + A_NOT_AN_ORDER + "(\\s+hang)?''')]),
    ("X1 no NOT_DONE", V, [(r'''+ "(?!\\p{L})" + NOT_AN_ORDER + NOT_DONE + QUESTION + ")"''',
                            r'''+ "(?!\\p{L})" + NOT_AN_ORDER + QUESTION + ")"''')]),
    ("copy X1 no NOT_DONE", V, [(r'''+ A_NOT_AN_ORDER + A_NOT_DONE + A_QUESTION + ")"''', r'''+ A_NOT_AN_ORDER + A_QUESTION + ")"''')]),
    ("X1 no question", V, [(r'''+ "(?!\\p{L})" + NOT_AN_ORDER + NOT_DONE + QUESTION + ")"''',
                            r'''+ "(?!\\p{L})" + NOT_AN_ORDER + NOT_DONE + ")"''')]),
    ("copy X1 no question", V, [(r'''+ A_NOT_AN_ORDER + A_NOT_DONE + A_QUESTION + ")"''', r'''+ A_NOT_AN_ORDER + A_NOT_DONE + ")"''')]),
    ("X2 no question", V, [(r'''|thì|thi)(?!\\p{L}))" + QUESTION + ")";''', r'''|thì|thi)(?!\\p{L}))" + ")";''')]),
    ("X2 no NOT_AN_ORDER", V, [(r'''(?!\\p{L})" + NOT_AN_ORDER + DONE_WORD_SUBJECT''', r'''(?!\\p{L})" + DONE_WORD_SUBJECT''')]),
    ("X2 no on", V, [(r'''"\\s+(ok|oke|okay|xong|ổn)(?!\\p{L})"''', r'''"\\s+(ok|oke|okay|xong)(?!\\p{L})"''')]),
    ("X2 subject no demonstratives", V, [(r'''"(\\s+(hàng|hang))?(\\s+(này|''', r'''"(\\s+(hàng|hang))?(\\s+(?!)(này|''')]),
    ("X2 subject cua 1-2 words", V, [(r'''(\\s+(của|cua)(\\s+\\p{L}+){1,3})?(\\s+(đã|da|cũng''',
                                      r'''(\\s+(của|cua)(\\s+\\p{L}+){1,2})?(\\s+(đã|da|cũng''')]),
    ("X2 subject single aux", V, [(r'''+ "|duoc)){0,2}";''', r'''+ "|duoc)){0,1}";''')]),
    ("copy X2 no demonstratives", V, [(r'''"(\\s+hang)?(\\s+(nay|do|day|kia"''', r'''"(\\s+hang)?(\\s+(?!)(nay|do|day|kia"''')]),
    ("copy X2 no xong", V, [(r'''+ "\\s+(ok|oke|okay|xong)(?![a-z])(?!\\s+(khong''', r'''+ "\\s+(ok|oke|okay)(?![a-z])(?!\\s+(khong''')]),
]
