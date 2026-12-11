# Credit cards

A card is modelled as a normal Ivy **account**: spending on it makes its balance negative, so the
account's balance is the outstanding amount. No notes, no monthly tallying.

Screen: **Settings → Credit cards** (module `:feature:cards`).

## Setting a card up

1. Create the card as an account (currency, colour) — its opening balance should be 0.
2. Settings → Credit cards → toggle **Credit card** on it.
3. Set **statement closes on day N** (1–28, so every month has the day).
4. Optionally untick *Include in account balance* in the account editor if you want the card's debt
   kept out of the home total.

## What the screen shows

For each card, all derived from transactions — nothing extra is stored, so correcting a transaction
fixes the numbers:

| Line | Meaning |
|---|---|
| Next statement closes in N days | days until the next cut-off (0 = today) |
| Expected bill | the open cycle so far, net of cashback — an estimate, not the bank's number |
| Last statement · start → end | the period that closed at the most recent cut-off |
| Spend | expenses on the card inside that period |
| Cashback & credits | income on the card inside that period |
| Bill | spend − credits: what the bank's bill should say |
| Paid since statement | transfers into the card after the cut-off |
| Bill due | bill − paid since statement, never below zero |
| Current cycle · since | the open period: spend and credits so far |
| Outstanding | all-time owed: spends − cashback − bill payments |

## Reminder

A WorkManager job checks every card whose statement closes that day and posts one notification:
*"HDFC Card statement closed — Bill INR 820.00"*. Tapping it opens this screen. Nothing is booked by
the reminder; it only tells you what to pay.

Two runs are scheduled from `IvyAndroidApp.onCreate`:

- **daily** (`card_statement_reminders`, ~9:00), re-enqueued with `CANCEL_AND_REENQUEUE`. WorkManager
  treats `FAILED` periodic work as terminal, so `KEEP`/`UPDATE` would silently kill the reminder
  forever; cancelling and re-enqueuing heals it.
- **catch-up** (`card_statement_catch_up`), one immediate run per app launch. Daily jobs are only
  approximately daily — Doze can delay them — and opening the app is exactly when a reminder is
  useful.

Reminders require `POST_NOTIFICATIONS` on Android 13+; the SMS capture screen asks for it the first
time it is opened.

## Paying

- **Pay bill** creates a transfer from a chosen bank account to the card for *Bill due*.
- **Pay full outstanding** pays everything owed, including the current cycle.
- When the bill is settled the button becomes **Statement settled** and is disabled, so a bill can
  never be paid twice from this screen.

Payments are ordinary Ivy transfers: they appear in the transaction list and both account balances
move. The screen only allows same-currency payments; with different currencies it shows a note
instead of guessing a rate.

## Storage

DB version 132 adds two columns to `accounts`:

- `isCreditCard INTEGER NOT NULL DEFAULT 0`
- `statementDay INTEGER NOT NULL DEFAULT 1`

Both have defaults, so older backups restore unchanged, and backups made with cards keep working in
older builds (unknown keys are ignored).

## Limits

- No scheduled bill payment: Ivy's planned payments have no destination account, so paying stays a
  one-off action.
- The statement cut-off is a day of the month, not a bank-specific rule (weekends/holidays are not
  shifted).
- Multi-currency cards are shown but cannot be paid from a different-currency account.
