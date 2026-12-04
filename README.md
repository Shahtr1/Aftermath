# Aftermath

Aftermath is a native Android budget ledger. It processes supported ICICI SMS locally, derives monthly balances and daily spending allowance in paise, and preserves the underlying records for review, correction and recovery.

Published builds include a signed `Aftermath.apk` under Assets on [GitHub Releases](https://github.com/Shahtr1/Aftermath/releases). Aftermath is available under the [MIT License](LICENSE).

## Build

Install Android SDK Platform 37.1 and the current platform tools. The checked-in Gradle wrapper uses Gradle 9.6.0 and selects a JDK 25 daemon. The app compiles and targets Android 37 (compile SDK 37.1) and runs on API 31 or newer.

```powershell
.\gradlew.bat testDebugUnitTest
.\gradlew.bat connectedDebugAndroidTest "-Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true"
.\gradlew.bat lintDebug
.\gradlew.bat assembleDebug
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" install -r app\build\outputs\apk\debug\app-debug.apk
```

The [version catalog](gradle/libs.versions.toml) pins Kotlin 2.4.20, KSP 2.3.14, AGP 9.5.3, Compose BOM 2026.12.00, Room 2.8.5, Hilt 2.60.1, Navigation 2.10.2, WorkManager 2.12.0, DataStore 1.3.0, Glance 1.2.0, AndroidX Biometric 1.4.0, Coroutines 1.11.0, SQLCipher 4.21.0, and test libraries. Build dependency downloads are separate from the offline runtime.

The connected test command keeps the APKs installed after verification. Removing that option can uninstall Aftermath and erase its local data.

## Releases

Add these repository secrets under **Settings → Secrets and variables → Actions**.

| Secret | Value |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | The release JKS file encoded as Base64 |
| `ANDROID_KEYSTORE_PASSWORD` | The keystore password |
| `ANDROID_KEY_ALIAS` | The signing key alias |
| `ANDROID_KEY_PASSWORD` | The signing key password |

On PowerShell, copy the encoded keystore with `[Convert]::ToBase64String([IO.File]::ReadAllBytes((Resolve-Path 'release.jks').Path)) | Set-Clipboard`. Paste it directly into GitHub Actions secrets.

In **Actions → Android release**, choose **Run workflow** on the branch containing the version to release. The workflow builds, signs, and verifies the APK, then publishes it under **Releases**. Keep the same signing key for subsequent releases so Android can install them as updates.

## Architecture and data

The app keeps a single Android module. `domain` owns paise parsing and formatting, financial dates, allowance and analytics. `core` owns Room, dependency injection, preferences and the Keystore. `data` owns transactional ledger operations, SMS parsing and scheduling, notifications and export. `feature` and `ui` provide lifecycle-aware ViewModel state and Compose screens. The widget reads the same repository and engines.

Room stores accounts, immutable original SMS, editable entries, entry revisions, review state, deletion fingerprints, monthly periods, budget revisions, planned bills, payment links, recurring configuration and synchronization state. An SMS can link to one entry and one review record. Entries link to an account. A budget period holds its own spending account so changing the current account preserves completed periods. [Room schema](app/schemas/com.example.aftermath.core.database.LedgerDatabase/2.json)

## SMS ingestion and permissions

On first launch, grant SMS access through the Android runtime prompt. The app starts historical synchronization automatically and commits records incrementally. A supported SMS broadcast records a pending alert and checks for its inbox row. The inbox supplies the provider-assembled message and received timestamp. If the row is late or the app is interrupted, a background retry checks again. A lightweight periodic scan catches recent inbox changes, and a less frequent full scan checks older messages. Opening Aftermath also requests reconciliation, and the sync icon in Settings starts a full rescan. Android can delay background work.

**Settings → Synchronization details** shows pending alerts, their recent outcomes, and the last widget refresh request. These diagnostics keep SMS text and amounts private. **Already handled** counts recognized SMS previously imported, reviewed, matched, or deleted.

ICICI sender matching precedes parsing. The parser distinguishes payment amounts from reported balances, rejects common non-payment notices, and sends uncertain amounts, dates, account masks and repeated references to Review Centre. Settings → Synchronization details → ICICI format diagnostics displays redacted structures and counts on the phone. Development fixtures use invented values and reproduce structures found through device-local diagnostics. Parser version 2 recognizes the version of ICICI transfer alerts whose first clause debits the account and whose second clause confirms the recipient credit. A UPI or IMPS reference and the source account clause distinguish these alerts from other mixed-direction messages. Parser version 3 also reads rupee-first successful debit alerts. It takes the amount from the opening Rs field, records the payee after towards, and prefers an explicit payment method after via. Future notices saying will be debited are ignored for budgeting. Parser version 4 reads salary credits in the credited with salary of Rs format, using the date after on and the payer after Info. It also ignores messages saying will not be debited or is not debited. Parser version 5 recognizes Acc as an account label, keeps The Avl Bal outside salary Info, and ignores advance notices saying to be debited. Parser version 6 recovers missing references from archived UPI alerts and distinguishes credits and debits that share a reference. It recognizes ICICI NEFT beneficiary confirmations and matches them to a unique existing same-amount NEFT debit by UTR or by the same transaction day and an earlier debit alert within eight hours. Each matched debit gains the UTR and a history entry. Unmatched confirmations stay in review and are checked again after new imports. On synchronization, older unresolved reviews are retried using the newer parser. Confirmed, ignored, corrected and deleted transactions retain their existing state. SMS coverage depends on the messages still available to Android.

The ingestion transaction uses a stable message fingerprint and a uniqueness constraint to prevent repeated financial effects. Nearby bank references remain available for duplicate review after a correction. Same-day amounts without distinct references go to review. Permanent deletion also retains a payment fingerprint when the original message provided a bank reference. Editing the ledger leaves its original SMS intact. Soft deletion removes an entry from active calculations while retaining it in Recently Deleted. Permanent deletion records a fingerprint so an unchanged inbox record stays deleted.

`READ_SMS` and `RECEIVE_SMS` are hard-restricted permissions. Installer allowlisting and normal user authorization both apply. Google Play’s SMS-based money management exception requires a permissions declaration and review. A denied grant can leave the inbox unavailable. The synthetic tests exercise the same parser and Room ingestion without access to private SMS. [Android permissions](https://developer.android.com/reference/android/Manifest.permission#READ_SMS) · [Google Play SMS policy](https://support.google.com/googleplay/android-developer/answer/10208820?hl=en)

## Financial rules

Financial dates use Asia/Kolkata. Stored amounts are signed-64-bit paise where applicable. Budget aggregation uses arbitrary-precision integers. Only active included entries from the period’s account affect the result. Every included successful credit contributes regardless of purpose.

```text
remaining = monthly budget + included credits − included debits
everyday remaining = remaining − unpaid planned bills
allocated today = floor((everyday remaining + today's everyday debits) / days left including today)
available today = max(0, min(everyday remaining, allocated today − today's everyday debits))
tomorrow = max(0, floor(everyday remaining / days after today))
```

On the last day, tomorrow’s estimate uses the next month’s recurring budget less its full planned bills, divided by that month’s length. A missing next-month budget leaves the estimate unavailable. Each monthly period starts at its configured amount without carry-forward. Current-only edits affect one period. Recurring edits apply to that month and later months. Months before the first configured period need an explicit historical budget.

Open **Budget → Planned monthly bills** to see what you’ve paid and what’s still to pay. Tap **Add a monthly bill**, then **Use a payment** if you’ve already paid it this month, or **Enter bill details** to set aside money for later. Tap an existing bill to find a payment for it or review past payments for that bill from the current month. **Payments this month** lists included debits for the spending account. **Bill payments only** filters that list to payments assigned to a bill. Automatic matching looks for one debit with the same normalized description and monthly amount. Payments cover the reservation up to the planned amount. Any excess counts as everyday spending, and unpaid amounts remain reserved during the month.

Insights reports observed monthly cash movement, daily and weekday statistics, and large debit days relative to the median. The current month’s unusual-spending calculation excludes the matched portions of planned bills. Longer-term forecasts use only a contiguous series of months with observations near both calendar edges and activity on at least seven dates each. Three qualifying months enable a median-debit budget recommendation. Possible recurring debits require the same normalized description and amount once per month across at least three consecutive months. The month-end projection requires at least seven elapsed calendar days, three observed dates and a record within the first three days. It adds unpaid planned bills and extrapolates everyday spending while retaining actual credits. The financial calendar starts its weeks on Sunday. The backgrounds of its date tiles show debit totals relative to the busiest day in the month. Selecting a date shows the underlying amounts and transactions. Missing inbox data can leave historical gaps and reduce forecast confidence. Budget remaining is a budgeting figure.

## Privacy and recovery

The manifest has no Internet permission and disables Android automatic backup. The encrypted Room ledger uses a random key wrapped under Android Keystore in an atomic app-private file. The optional app gate supports strong biometrics or device credentials. Notification amounts and widget values are hidden by default. Screenshot blocking can be enabled in Settings.

Use Settings → Backup and recovery to set one password for manual and automatic encrypted backups. The Android Keystore protects the saved password on this device. The archive uses AES-256-GCM and PBKDF2-HMAC-SHA256 with 600,000 iterations, a fresh salt and nonce, and an authenticated version marker. You need the archive’s password on a fresh installation or if you changed it after creating that archive. Restoration replaces the ledger in a single database transaction and applies validated DataStore preferences afterward. It then queues full reconciliation. CSV exports contain unencrypted financial records and protect text cells from common spreadsheet formula injection.

Automatic backups default to None. Choose Weekly, Monthly, or Yearly, then select a local folder. Automatic backups use the same saved password as manual backups. Changing the folder or stopping the schedule keeps that password saved on the device. Each run creates a new portable archive. Android controls execution timing after the due date. A fresh installation requires setting up the local folder grant and schedule again.

The finance widget opens on the daily allowance gauge, with Budget Health as its second page. The daily allowance gauge on Home and the widget turns red at 10% or less of the day’s allocation. Widget instances remember their selected page and offer an eye control when global privacy permits. Hiding amounts replaces the daily allowance and spending values with placeholders and keeps the gauge and its warning visible. Budget Health compares everyday spending pace with the elapsed calendar days, flags unpaid bill shortfalls and uses the full monthly budget to determine overspending. Percentages display independently of amount privacy.

The spending heat-map widget shows the current calendar month. The app calendar also shows total observed debits for the selected month. Both use a red scale based on the month’s highest recorded debit total for a day. Launcher widget placement and per-instance options are managed on the current device.

## Device verification

1. Install and launch the debug APK. From Home, choose **Allow SMS access** and grant permission in Android’s prompt.
2. Wait for the automatic scan. In Settings, inspect synchronization status, then open **ICICI format diagnostics**. Use redacted structural templates only when expanding fixtures.
3. Choose a discovered account, set a recurring budget, and confirm that a genuine incoming debit or credit changes all applicable balances. Repeat with the activity open and in the background. Check a multipart alert if available.
4. Force-stop, receive an alert, reopen, and confirm reconciliation creates one entry. Restart the phone and repeat once unlocked.
5. Place the widget, change its page and privacy preference, and confirm launcher refresh. Enable a notification type and check delivery and lock-screen privacy.
6. Test the app lock with biometrics and device credentials. Export an encrypted backup and restore after confirming replacement. Verify revisions, deleted records and the balance against the pre-restore ledger.

The [coverage matrix](TEST_COVERAGE.md) records automated coverage and requirements still awaiting verification.
