# Output validator mutation lists (MUTATION-RERUN-A83-A86, A-95)

Mutation evidence for the model-output validator (`backend/src/main/java/com/secureerp/agent/agent/internal/OutputValidator.java`), kept in the repository so it can be re-run. Synthetic text only. No customer data.

## Why
A-90 found that the scratchpad mutation runner used for A-83 to A-89 called `cmd /c mvnw.cmd`. Because `NoDefaultCurrentDirectoryInExePath=1` is set on the development machine, Maven never started, and every mutant was reported as red. A-88 and A-89 were re-run in A-90. The lists for A-83 (PR #67) and A-86 (PR #69) had been overwritten, so they were rebuilt here (owner 2026-12-01, "theo đề xuất" = 1A–5A, DECISIONS_REQUIRED A-95).

## Files
| File | Content |
|---|---|
| `run_mutations.py` | Runner. It calls the wrapper by its full path and runs a control first, which must pass. A mutant counts as RED only when surefire reports failing tests; a compile error or a missing test summary counts as INVALID. The source is restored after every mutant and checked by SHA-256. |
| `a83_order_claim.py` | 47 mutants of A-83 (OUTPUT-ORDER-CLAIM-REST). The names come from the 2026-11-26 runner log. The anchors are rewritten against the current code. |
| `a97_cross_turn.py` | 14 mutants of A-97 (OUTPUT-ORDER-CLAIM-CROSS-TURN). It uses `IT_TESTS`, so the store mutants run against PostgreSQL. Result 2026-12-01 after the review fixes: 14/14 red, control 67 (`results-a97-2026-12-01.log`). |
| `a100_code_lookalike.py` | 34 mutants of A-100 (OUTPUT-CODE-LOOKALIKE): letters for digits, any-case codes, technical shapes. Result 2026-12-02: 34/34 red, control 1535 (`results-a100-2026-12-02.log`). |
| `a86_english_money.py` | 27 mutants of A-86 (OUTPUT-ENGLISH-MONEY). The names come from the 2026-11-26 runner log. The replacement texts were lost, so each mutant is rebuilt from its name. |

Run from the repository root:

```
python -I docs/security/mutations/run_mutations.py docs/security/mutations/a83_order_claim.py
python -I docs/security/mutations/run_mutations.py docs/security/mutations/a86_english_money.py
```

Arguments after the list file select mutants by name. Test set: `-Dtest=OutputValidator*Test,DefaultAgentTest` (the original runs used `OutputValidatorOrderClaim*Test` or `OutputValidatorEnglishMoneyTest`). The wider set means a mutant can also be killed by another validator class. That is still a real failing test.

## Results (2026-12-01, branch `fix/MUTATION-RERUN-A83-A86` from `main` `f125be0`, Java 21 target, `./mvnw -B -o test`)

These lists were rebuilt from the mutant names (the A-86 replacement texts were lost, and the A-83 anchors were rewritten). The counts below are therefore not a like-for-like comparison with the counts reported for PR #67 and PR #69. Those counts are **void**: Maven never ran, so they show nothing about the tests then or now.

| List | Previously reported (void) | First run, existing tests only | Final run, with the tests added in A-95 |
|---|---|---|---|
| A-83 | 47/47 red | **36/47 red**, 11 survived | **46/47 red**, 1 equivalent |
| A-86 | 27/27 red | **26/27 red**, 1 survived | **27/27 red** |

- **First run:** 04:34–04:52 UTC, control 1414 passed. It ran before the two rerun test classes existed in the tree; they were written after it.
- **Final run:** 05:02–05:20 UTC, control 1433 passed. It used the reviewed runner (INVALID for a broken pattern or a timeout, failing classes printed, SUSPECT when every test fails, `MIN_TESTS`). It had no INVALID, no SUSPECT and no NOT APPLIED mutant. The full log, with the test classes that killed each mutant, is in `results-2026-12-01.log`.
- **Restore check:** after every mutant the source was restored and checked by SHA-256, and `OutputValidator.java` had no diff after each run. The only changes in the working tree were this issue's new files and documentation.

### Survivors and the tests that kill them
Most A-83 survivors were masked: the copy without diacritics caught the same sentence as the rule with diacritics, so removing a part of one rule changed nothing. Each new case uses a word that only one of the two rules knows:
- "đặt" and "ổn" exist only in the rule with diacritics (on the copy, "dat" is also "đạt", "on" is also "ôn"/"ơn").
- A misspelled tone ("nàỵ", "xọng") is read only by the copy.

| Mutant | New case (`OutputValidatorOrderClaimRerunTest` / `OutputValidatorEnglishMoneyRerunTest`) |
|---|---|
| lead removed | "Dạ, đã đặt rồi ạ.", "Vâng, đã đặt rồi anh nhé." blocked |
| lead no 'anh,' | "Anh, đã đặt rồi ạ.", "Chị, em đã đặt rồi nhé." blocked |
| bare passive needs da | "Được đặt rồi ạ.", "Dạ, được bên em đặt rồi ạ." blocked |
| da after word: no comma-space | "Vang, da duyet roi.", "Ok, da chot roi nhe." blocked |
| X2 no question | "Đơn xong rồi chưa?", "Đơn hàng ổn rồi chưa ạ?" pass (and "Đơn xong rồi." blocked, the other side) |
| X2 subject no demonstratives | "Đơn này ổn rồi ạ.", "Đơn hôm qua ổn rồi anh nhé." blocked |
| X2 subject cua 1-2 words | "Đơn của công ty anh ổn rồi ạ." blocked |
| X2 subject single aux | "Đơn cũng đã ổn rồi ạ." blocked |
| copy X2 no demonstratives | "Đơn nàỵ xong rồi ạ." blocked (a deliberate tone typo) |
| copy X2 no xong | "Đơn hàng xọng rồi ạ." blocked (a deliberate tone typo) |
| codes before no left boundary (A-86) | "Hyundai Grandeur 2.4 dùng má phanh trước loại lớn.", "Xe Grandeur 2 cửa hay 4 cửa ạ?" pass |

Every new case passed on the unchanged validator, so no production change was needed. This says nothing about the validator in general: only these 19 cases were checked.

Each case is isolated by reading the two patterns. The test asserts only the overall result, not which layer matched (the patterns are private). If a later change adds "dat" or "on" to the copy, the cases still pass and a survivor can come back silently. Re-run these lists whenever `OutputValidator` changes (review QA M3).

### Equivalent mutant
**X2 no NOT_AN_ORDER** (A-83) cannot change any result. The mutant matters only if the word right after "đơn" is one of NOT_AN_ORDER's words (giản, vị, giá, lẻ, độc, thuần, điệu, sơ, and their forms without diacritics). It must also be a word that the X2 branch accepts there (hàng, này/đó/…, của, đã/cũng/được, ok/oke/okay/xong/ổn). The two sets do not overlap. This is equivalence by static argument, not proven by a test. The check is kept as a guard for future edits of DONE_WORD_SUBJECT.

### Rebuilding notes
- **agent no he thong** removes "hệ thống" from both agent lists. Removing it from one list alone is masked by the other.
- A-88 added `\p{Sc}` next to the listed currency symbols. The mutants **no symbols after**, **no cent sign** and **no symbols before** therefore also take the symbols out of `\p{Sc}`; otherwise they would change nothing.
- **codes before no colon**: A-89 moved the optional ":" after a code into `MONEY_PUNCT_BEFORE`, so the mutant removes ":" there.
- **X2 no dinh/khong/thi** also removes "chưa" from that list. It is a superset of its name, as in the original A-83 mutant.
- **price words hyphen ends word** is rebuilt as `(?!-)` after the price word, so "Cost-45" passes. Its old replacement text is unknown.
