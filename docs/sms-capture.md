# SMS capture

Reads Indian bank / UPI transaction alerts and turns them into Ivy transactions — with a
review step before anything touches an account balance.

Module: `:feature:capture` · tables: `sms_captures`, `capture_rules` (added in DB version 131; current schema 132).

## Why a staging table

Ivy derives every account balance from `transactions` alone (`AccountBalanceUseCase`), so a
wrong parse does not "show up as an error" — it silently shifts a balance with no audit trail.
Therefore:

```
SMS_RECEIVED → WorkManager → parse → dedupe → sms_captures (PENDING) → review → transactions
```

Nothing is written to `transactions` without either a user confirmation or a rule the user has
already confirmed `CaptureProcessor.AUTO_APPROVE_THRESHOLD` (3) times.

## Account resolution

`AccountResolver` — pure, tested, no configuration needed for a single-account user:

| # | Condition | Result |
|---|---|---|
| 1 | rule on `(senderKey, last4)` | that account |
| 2 | rule on `(senderKey, "")` (bank default, e.g. UPI alerts without digits) | that account |
| 3 | exactly one account in Ivy | that account, still reviewed |
| 4 | otherwise | user picks; the answer creates rule 1 |

Adding a second bank account therefore cannot silently mis-book: unresolved senders start asking
instead of reusing the first account. Rules pointing at a deleted account are ignored.
Only rules can auto-approve — the sole-account shortcut never writes without review.

## Parsing

`FinancialParser` is a port of [gamehackerever/app_expense_tracker](https://github.com/gamehackerever/app_expense_tracker)
(MIT), tuned for DLT sender headers, UPI/IMPS/NEFT wording, credit-card "Avl limit" lines and
promotional noise. Amounts are handled in **paise** (`Long`); only the final transaction converts
to rupees.

`SmsPatternLearner` learns message *skeletons* (amounts, account digits, ref ids and dates masked)
from review decisions:

- a discarded template never reaches review again;
- an approved template remembers the words around the merchant slot, so the next alert from the
  same sender yields the merchant without heuristics;
- VPA → payee is learned per handle (`swiggy@ybl`), because bank templates are shared by all
  merchants while a VPA identifies exactly one.

Patterns live in `filesDir/sms_patterns_v1.json` (not Room, not the backup): they are derived data
and re-learn in a few decisions.

Categories are **not** learned here. Ivy's categories are user-owned UUIDs; a rule may pin one,
otherwise the transaction lands uncategorized and Ivy's own suggestions apply when you edit it.

## Deduplication

1. `fingerprint` = SHA-256(sender key | minute bucket | body) — collapses carrier re-deliveries.
2. `referenceId` (RRN / UTR / UPI ref) — collapses the same payment delivered twice.
3. Match against existing Ivy transactions (±30 min debit / ±10 min credit, same account, same
   amount in paise, same direction) — catches the case where you already logged it by hand.

## Rules

Settings → SMS capture → **Rules** (or the *Rules* action on the review screen) lists every
`(sender, account tail) → account` mapping with its approval count and auto-approve switch.

- **Change account** moves the rule and resets its trust: approvals earned for the old account say
  nothing about the new one, so auto-approve turns off and must be earned again (3 confirmations).
- **Delete** removes the rule only; alerts from that sender return to manual review. Nothing already
  booked changes.
- A rule pointing at a deleted account still appears, labelled *a deleted account*, and captures fall
  back to the account ladder until you reassign it.

## Privacy

- Only `RECEIVE_SMS` is requested. `READ_SMS` is deliberately absent: there is no history import,
  so past messages are never read.
- Rejected messages (OTP, promos, failures) are **never persisted** — not even their body.
- Parsing is on-device; only a normalized sender key is ever logged, never the message text.

## Known limits

- Self-transfers and credit-card bill payments are flagged (`isTransfer` / `excludeFromSpend`),
  never auto-approved, and if approved are recorded as an expense on the chosen account.
- Multi-currency accounts: the parser only produces INR, so a non-INR account still books the
  parsed number. Check before approving.
- No 90-day backfill by design — it would double count against data already in Ivy.

## Installing this fork

Both build types are renamed and self-signed (see `docs/release-build.md`):

- `debug` → `com.davin.ivy.debug`, display name "Ivy Cards Debug"
- `release` → `com.davin.ivy`, display name "Ivy Cards"

Both install **alongside** the official app and keep their own private database, so migrations run
only inside this fork's sandbox and cannot touch the official installation's data.

To move data between the two, use Ivy's backup (`Settings → Backup`) — the SMS capture tables are
not part of the backup format, and unknown keys are ignored on import, so backups stay compatible
in both directions.
