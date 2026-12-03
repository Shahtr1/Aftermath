# Aftermath verification matrix

The December 3, 2026 local verification run passed 41 JVM tests and 9 instrumented tests on the A063 running Android 15, including the starter smoke tests. The debug APK assembled and lint reported 0 errors and 9 warnings.

## Physical-device observations

- The shared-password build passed 67 JVM tests and 34 Android tests on the A063. The installed app recognized the existing monthly backup password and opened the manual backup file picker directly.
- The guided bill setup build passed 67 JVM tests and 31 Android tests on the A063. The overview, manual form, and payment picker opened on-device, and the bank support footer disappeared from recurring suggestions.
- The monthly payment list build passed 66 JVM tests and 30 Android tests on the A063. Lint reported 0 errors and 11 warnings.
- The planned bills build passed 66 JVM tests and 27 Android tests on the A063. Lint reported 0 errors and 11 warnings. The Budget tab opened the planned bill editor on the installed build.
- An earlier build passed 62 JVM tests and 17 Android tests on the A063. The in-app calendar rendered red date tiles, total spending, and its existing month arrows. Settings showed the three navigation rows, and Automatic backups opened at None with weekly, monthly, and yearly choices.
- The launcher rendered the standalone heat-map widget. Masking the finance widget kept the dotted gauge visible and swapped the amount for a placeholder. Budget Health remained accessible without an amount mask or eye control.
- Automatic backup date boundaries and Keystore protection have automated coverage. Android delivery after a scheduled due date and unattended writes through the selected folder are pending physical verification.
- The dashboard gauge, Insights summary, and Sunday-first heat map were checked on the A063. November showed 30 accessible day tiles and four occupied background shades, and selecting another tile updated the details. Synchronization details and transaction filters were left collapsed. The existing launcher widget showed the new Budget Health page, scale, and percentages.
- The UI update passed 59 JVM tests and 15 instrumented tests. New tests cover budget pace, the Insights spending comparisons and projection, and persistence of both collapsed accordions.

- Parser version 6 passed 56 JVM tests and 15 instrumented tests. Its regression tests cover UPI credits with legacy missing references, reversal credits that reuse the original debit reference, and unambiguous, ambiguous, and out-of-order NEFT receipt matching. On the A063, the update posted four UPI credits and matched 12 NEFT confirmations to existing debits. A subsequent full rescan checked 3,291 messages and left 1,303 active SMS transactions and zero reviews.
- The Review Centre displayed visible Retry, Ignore, and Delete labels beside the icons on the A063. Tapping Delete opened its confirmation dialog.

- Parser version 5 added the ICICI Acc account label and a salary fixture that separates the Info and available-balance fields. The A063 full rescan checked 3,291 records and verified the reported salary format as one NEFT credit with no matching open review. The ledger rose from 1,269 to 1,299 active SMS transactions and the review queue fell from 54 to 16 after 30 imports and eight ignored advance notices.

- Parser version 4 passed 53 JVM tests and 12 instrumented tests. The new fixtures verify exact salary credit, transaction date, payer after Info, and that both negated debit phrases are ignored. The A063 rescan checked 3,291 messages, removed six non-debit notices from review, and left 54 review items. The ledger still contained 1,269 active SMS transactions.

- Parser version 3 passed 48 JVM tests and 11 instrumented tests on the A063. The successful-debit fixture checks that Rs 149.00 is stored as 14,900 paise, displays as 149.00 rupees, and preserves the payee after towards and rail after via. The subscription fixture verifies that a future notice leaves review and a completed debit imports once.
- The version 3 device rescan checked 3,291 inbox records. The active ledger rose from 1,259 to 1,269 transactions, 19 advance notices were ignored, and the open review count fell from 89 to 60. Full reconciliation produced zero duplicate entries.

- Both SMS permissions were granted in Android's runtime dialog. Aftermath scanned 3,291 messages automatically. The device-local diagnostic exposed redacted templates only. Parser version 2 recognizes the observed ICICI debit-to-recipient UPI and IMPS formats and retries earlier open reviews.
- The ledger contained 1,259 active SMS transactions and 89 open reviews after the parser update. The same counts were observed after a force-stop, reopening, and a full reconciliation. The completed rescan reported 3,291 scanned messages, 1,348 previously processed messages, and zero new imports.
- One manual full reconciliation was observed complete within 7.8 seconds of the request, including accessibility UI probe time. This is a single observation on the available inbox, not a large-dataset benchmark.
- The Aftermath widget was pinned through the Nothing launcher. All five tap-navigation pages rendered with amounts masked, and the instance was left on the daily allowance page.


| Requirement | Automated evidence |
|---|---|
| Exact paise, monthly and daily arithmetic, time zone and ordering invariants | `FinanceTest` covers rounding, leap and year transitions, huge balances, credit allocation, deficits, examples and fixed-seed random inputs |
| ICICI parsing | `ParserTest.syntheticIciciMessagesHaveExactAmountsOrAreQuarantined` runs parameterized synthetic fixtures. `ParserMetadataTest.distinctBalanceReferenceAndExplicitTimeArePreserved` checks exact metadata |
| Historical and live conflicts, original preservation and deletion | `LedgerIntegrationTest.concurrentHistoricalAndLiveIngestionAndDeletionAreIdempotent` uses an in-memory Room ledger |
| Duplicate notices after corrections and permanent deletion | `LedgerIntegrationTest.alternateNotificationCannotBypassCorrectionOrPermanentDeletion` covers changed sender and timestamps |
| Spending account and monthly recurrence | `LedgerIntegrationTest.correctionsAndMonthRolloverPreserveHistoricalAccountAndOriginalMessage` covers multi-month catch-up, account history, and corrections |
| Planned monthly bills | `PlannedBillsTest` covers paise arithmetic, pace, next-month estimates, and forecasts. `LedgerIntegrationTest` covers synthetic SMS matching, ambiguous payments, manual assignment, edits, deletions, and account isolation. `PlannedBillEditorTest` covers entry and confirmation. `PlannedBillsWidgetTest` renders both finance widget views with synthetic bills. |
| Monthly payment list | `PlannedBillEditorTest` covers searching by amount, filtering linked bills, opening the recorded payment, and filling the editor. `LedgerIntegrationTest` verifies that creating a bill links the selected current-month debit in the same transaction and rejects duplicate links. |
| Guided bill setup | `PlannedBillEditorTest` covers setup from a recorded payment, the optional automatic matching control, and payment actions for paid and unpaid bills. `InsightsTest` covers bank support footers in recurring suggestions. |
| Parser upgrade and archived financial alerts | `LedgerIntegrationTest.parserUpgradeRecoversOnlyPreviouslyOpenReviewsAndIsIdempotent` verifies that old open reviews can resolve once and ignored reviews stay ignored. `ParserMetadataTest` covers the sanitized ICICI transfer formats observed on-device and mixed-direction lookalikes. |
| Review confirmation | `LedgerIntegrationTest.ambiguousAmountsMakeExactlyOneFinancialEffectAfterResolution` exercises the shared ledger |
| Analytics | `InsightsTest.forecastingRequiresEvidenceAndPreservesActualCredits` checks forecast, exhaustion date and insufficient data. `InsightsTest.recurringDebitsRequireThreeConsecutiveMonthlyOccurrences` checks monthly recurrence and rejects a frequently visited merchant. |
| Calendar and heat map | `CalendarAndBackupScheduleTest.februaryAlignsToSundayAndUsesDebitsInTheSelectedMonth` checks leap-year alignment, intensity, and the monthly debit total. |
| Backup encryption and CSV | `BackupTest` checks authenticated round-trip, corruption, wrong password, randomized ciphertext and formula escaping |
| Automatic backups | `CalendarAndBackupScheduleTest.backupCadenceUsesCalendarMonthsAndYears` checks cadence dates. `AutomaticBackupSecretTest` exercises the Keystore wrapper and portable archive encryption. |
| Saved backup password | `BackupPasswordReuseTest` covers repeated exports, reuse of an existing automatic backup password, disabling the schedule, and restoring archives after a password change. |
| Backup ledger round trip | `BackupIntegrationTest.archiveRestoresCorrectionsAndDeletionAndInvalidPasswordPreservesLedger` verifies that archives preserve planned bills and manual links, version 1 archives still restore, and a wrong password leaves the ledger intact |
| At-rest ledger | `EncryptedDatabaseTest` exercises SQLCipher, Keystore, persistence, the encrypted file header, and a version 1 to 2 migration with existing transactions |
| Compose | `NavigationTest.homeShowsAllowanceAndTheTwoSectionsBeginCollapsed` checks the Home allowance and filter expansion. `AllowanceGaugeTest` checks low and exhausted allowance warnings. |

## Outstanding verification

Remaining system checks include recovery from process death and permission revocation mid-import, live carrier delivery, missed-message recovery, Android background scheduling and notifications, launcher resizing and multi-instance behavior, backup replacement through an interactive document provider, screen-lock behavior, exhaustive transaction/filter/calendar operations, and physical-device benchmarks.

## Known implementation gaps

- Historical inbox observations cannot establish complete monthly coverage. The engine offers conditional 3-, 6- and 12-month forecasts and a median-debit budget recommendation. Possible monthly recurring debits use exact amounts, matching descriptions and a consecutive cadence. Broader historical diagnostics remain pending.
- The widget uses tap navigation between the daily allowance and Budget Health. Each instance has a selected page and can hide daily rupee amounts when global privacy permits. Budget Health shows the pace scale and percentages. Portable per-widget configuration and cross-launcher verification are pending.
- Review supports correction, ignore, retry, and deletion. A parser upgrade workflow that presents field-by-field differences for previously accepted entries is pending.
- The live broadcast depends on an inbox row becoming available. A receiving SMS app that does not persist the broadcast can leave Aftermath without a recoverable inbox record.
- DataStore and Room commit independently during backup restore. A failed preference write can leave the restored ledger with the previous preferences.
