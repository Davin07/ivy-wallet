package com.ivy.capture.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.ivy.capture.engine.CaptureDiagnostics
import com.ivy.capture.engine.SmsTemplate
import com.ivy.data.db.entity.SmsCaptureEntity
import com.ivy.data.model.Account
import com.ivy.data.model.capture.CaptureDirection
import com.ivy.design.system.colors.IvyColors
import com.ivy.navigation.screenScopedViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

@Composable
fun CaptureReviewScreen() {
    val viewModel: CaptureViewModel = screenScopedViewModel()
    val state by viewModel.state.collectAsState()
    // A message can arrive while the screen is in the back stack; re-read on every return so
    // "last seen" is never stale.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshDiagnostics()
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    CaptureReviewUi(
        state = state,
        onApprove = viewModel::approve,
        onDiscard = viewModel::discard,
        onDeleteNotCaptured = viewModel::deleteNotCaptured,
        onReparseNotCaptured = viewModel::reparseNotCaptured,
        onOpenRules = viewModel::openRules,
        onBack = viewModel::back,
        onRefreshDiagnostics = viewModel::refreshDiagnostics,
    )
}

@Composable
private fun CaptureReviewUi(
    state: CaptureUiState,
    onApprove: (captureId: UUID, accountId: UUID, autoApprove: Boolean) -> Unit,
    onDiscard: (UUID) -> Unit,
    onDeleteNotCaptured: (Set<UUID>) -> Unit,
    onReparseNotCaptured: (Set<UUID>) -> Unit,
    onOpenRules: () -> Unit,
    onBack: () -> Unit,
    onRefreshDiagnostics: () -> Unit,
) {
    val context = LocalContext.current
    var selectedNotCaptured by remember { mutableStateOf<Set<UUID>>(emptySet()) }
    var confirmDeleteNotCaptured by remember { mutableStateOf(false) }
    val rejectedIds = state.notCaptured.map { it.id }.toSet()

    // Drop selections that were deleted, shared away or pruned.
    LaunchedEffect(rejectedIds) {
        selectedNotCaptured = selectedNotCaptured intersect rejectedIds
    }
    val selectedCaptures = state.notCaptured.filter { it.id in selectedNotCaptured }

    Scaffold(
        modifier =
            Modifier
                .fillMaxSize()
                .systemBarsPadding(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            CaptureTopAppBar(
                title = "SMS capture",
                onBack = onBack,
            ) {
                TextButton(
                    onClick = onOpenRules,
                    enabled = !state.busy,
                ) {
                    Text("Rules")
                }
            }
        },
    ) { padding ->
        LazyColumn(
            modifier =
                Modifier
                    .padding(padding)
                    .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { SmsPermissionCard() }

            if (state.accounts.isEmpty()) {
                item {
                    EmptyNote("Create an account in Ivy first — alerts need somewhere to go.")
                }
            } else if (state.captures.isEmpty()) {
                item {
                    EmptyNote("No bank alerts waiting for review.")
                }
            }

            items(state.captures, key = { it.id }) { capture ->
                CaptureCard(
                    capture = capture,
                    accounts = state.accounts,
                    busy = state.busy,
                    onApprove = onApprove,
                    onDiscard = onDiscard,
                )
            }

            if (state.notCaptured.isNotEmpty()) {
                item {
                    NotCapturedHeader(
                        total = state.notCaptured.size,
                        selectedCount = selectedNotCaptured.size,
                        allSelected = selectedNotCaptured.size == state.notCaptured.size,
                        enabled = !state.busy,
                        onToggleSelectAll = {
                            selectedNotCaptured =
                                if (selectedNotCaptured.size == state.notCaptured.size) {
                                    emptySet()
                                } else {
                                    rejectedIds
                                }
                        },
                        onShareSelected = {
                            shareNotCaptured(context, selectedCaptures)
                        },
                        onReparseSelected = {
                            onReparseNotCaptured(selectedNotCaptured)
                            selectedNotCaptured = emptySet()
                        },
                        onDeleteSelected = { confirmDeleteNotCaptured = true },
                    )
                }
                items(state.notCaptured, key = { "rejected-${it.id}" }) { capture ->
                    NotCapturedRow(
                        capture = capture,
                        selected = capture.id in selectedNotCaptured,
                        onSelectedChange = { selected ->
                            selectedNotCaptured =
                                if (selected) {
                                    selectedNotCaptured + capture.id
                                } else {
                                    selectedNotCaptured - capture.id
                                }
                        },
                    )
                }
            }

            item { CaptureHealthCard(state.diagnostics, onRefreshDiagnostics) }
        }
    }

    if (confirmDeleteNotCaptured && selectedNotCaptured.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { confirmDeleteNotCaptured = false },
            title = { Text("Delete messages?") },
            text = {
                Text(
                    "Remove ${selectedNotCaptured.size} message(s) from Not captured? " +
                        "No transaction is changed.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteNotCaptured(selectedNotCaptured)
                        selectedNotCaptured = emptySet()
                        confirmDeleteNotCaptured = false
                    },
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteNotCaptured = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun NotCapturedHeader(
    total: Int,
    selectedCount: Int,
    allSelected: Boolean,
    enabled: Boolean,
    onToggleSelectAll: () -> Unit,
    onShareSelected: () -> Unit,
    onReparseSelected: () -> Unit,
    onDeleteSelected: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Not captured",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = total.toString(),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.outline,
            )
            Spacer(Modifier.width(4.dp))
            TextButton(onClick = onToggleSelectAll, enabled = enabled) {
                Text(if (allSelected) "Clear" else "Select all")
            }
        }

        if (selectedCount > 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onShareSelected, enabled = enabled) {
                    Text("Share ($selectedCount)")
                }
                TextButton(onClick = onReparseSelected, enabled = enabled) {
                    Text("Reparse ($selectedCount)")
                }
                TextButton(onClick = onDeleteSelected, enabled = enabled) {
                    Text(
                        text = "Delete ($selectedCount)",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        } else {
            Text(
                text = "Select messages to share their sanitised template, reparse them or remove them from the list.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
            )
        }
    }
}

/**
 * Sends the shape of the selected missed messages, never their contents: amounts, account
 * numbers, counterparties and merchant names are replaced on the device first.
 */
private fun shareNotCaptured(
    context: Context,
    captures: List<SmsCaptureEntity>,
) {
    if (captures.isEmpty()) return
    val text =
        captures
            .take(60)
            .joinToString(separator = "\n\n") { capture ->
                "${capture.senderKey} (${plainReason(capture.rejectReason)}):\n" +
                    SmsTemplate.sanitize(capture.body)
            }.take(40_000)
    val intent =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Ivy Plus — messages not captured")
            putExtra(Intent.EXTRA_TEXT, text)
        }
    context.startActivity(Intent.createChooser(intent, "Share message templates"))
}

/** A message the app received but did not turn into a capture. Shown so rejection is never silent. */
@Composable
private fun NotCapturedRow(
    capture: SmsCaptureEntity,
    selected: Boolean,
    onSelectedChange: (Boolean) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = CaptureCardShape,
        colors = captureCardColors(),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = selected,
                        role = Role.Checkbox,
                        onValueChange = onSelectedChange,
                    ).padding(start = 8.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Checkbox(
                checked = selected,
                onCheckedChange = null,
            )
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = capture.senderKey,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = formatTime(capture),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = plainReason(capture.rejectReason),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = capture.body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Answers "did the message reach the app, and if not, where did it stop?" in one place:
 * access, delivery, queueing, processing. Every row is a fact the app recorded itself, so a
 * silent capture pipeline becomes a visible one.
 */
@Composable
private fun CaptureHealthCard(
    diagnostics: CaptureDiagnostics.Snapshot,
    onRefresh: () -> Unit,
) {
    val context = LocalContext.current
    val granted by rememberSmsPermissionGranted()
    val seen = diagnostics.lastSeenAt
    val processed = diagnostics.lastProcessedAt

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = CaptureCardShape,
        colors = captureCardColors(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Capture health",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onRefresh) {
                    Text("Check now")
                }
            }

            HealthRow(
                label = "SMS access",
                value = if (granted) "Granted" else "Not granted",
                highlight = !granted,
            )
            if (!granted) {
                TextButton(onClick = { context.openAppSettings() }) {
                    Text("Open app settings")
                }
            }
            HealthRow(
                label = "Last SMS seen",
                value =
                    seen?.let {
                        val sender =
                            diagnostics.lastSeenRawSender
                                ?: diagnostics.lastSeenSender
                                ?: "unknown sender"
                        "${formatMillis(it)} · $sender"
                    } ?: "Never",
            )
            HealthRow(
                label = "Last processed",
                value = processed?.let(::formatMillis) ?: "Never",
            )

            val warnings =
                buildList {
                    if (!granted) {
                        add("Android is not delivering messages to this app. Allow SMS access above.")
                    }
                    if (diagnostics.unreadableDeliveries > 0) {
                        add(
                            "${diagnostics.unreadableDeliveries} message(s) arrived without a readable " +
                                "body. Grant SMS access again.",
                        )
                    }
                    diagnostics.enqueueError?.let { add("Could not queue a message: $it") }
                    diagnostics.processingError?.let { add("Processing failed: $it") }
                    if (granted && seen != null && (processed == null || processed < seen)) {
                        add(
                            "A message was received but never processed. If this survives a restart, " +
                                "the background job is being blocked.",
                        )
                    }
                }
            warnings.forEach { warning ->
                Spacer(Modifier.height(8.dp))
                Text(
                    text = warning,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Spacer(Modifier.height(8.dp))
            Text(
                text = "Parsing happens on this device. Nothing is uploaded.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
            )
        }
    }
}

@Composable
private fun HealthRow(
    label: String,
    value: String,
    highlight: Boolean = false,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color =
                if (highlight) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            modifier = Modifier.weight(1f),
        )
    }
}

/** Permission state that survives returning from the system settings screen. */
@Composable
private fun rememberSmsPermissionGranted() =
    LocalContext.current.let { context ->
        val granted = remember { mutableStateOf(context.hasSmsPermission()) }
        val owner = LocalLifecycleOwner.current
        DisposableEffect(owner) {
            val observer =
                LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        granted.value = context.hasSmsPermission()
                    }
                }
            owner.lifecycle.addObserver(observer)
            onDispose { owner.lifecycle.removeObserver(observer) }
        }
        granted
    }

private fun plainReason(reason: String?): String =
    when {
        reason == null -> "Not recognised as a payment"
        reason.startsWith("Matched reject pattern") -> "Looks like an OTP, a failed payment or a reminder"
        reason.startsWith("No financial keywords") -> "Not a payment alert"
        reason.startsWith("No monetary amount") -> "No amount found in the message"
        reason.startsWith("Matched SMS promo") -> "Looks like a promotion"
        reason.startsWith("Sender filtered") -> "Reads like a payment, but the sender is not a bank id"
        reason.startsWith("Blocked by learned") -> "Similar to a message you discarded earlier"
        reason.startsWith("Parser error") -> "Could not read this message"
        else -> reason
    }

private fun formatMillis(millis: Long): String = TIME_FORMATTER.format(Instant.ofEpochMilli(millis))

@Composable
private fun EmptyNote(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(vertical = 24.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.outline,
    )
}

@Composable
private fun SmsPermissionCard() {
    val context = LocalContext.current
    val grantedState = rememberSmsPermissionGranted()
    val launcher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestPermission(),
        ) { grantedState.value = it }

    if (grantedState.value) return

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = CaptureCardShape,
        colors = captureCardColors(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                text = "SMS access is off",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text =
                    "Ivy can only spot bank alerts after you allow it. Nothing is sent " +
                        "anywhere — parsing happens on this device.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.outline,
            )
            Spacer(Modifier.height(16.dp))
            Button(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp),
                shape = CaptureButtonShape,
                onClick = { launcher.launch(Manifest.permission.RECEIVE_SMS) },
            ) {
                Text("Allow SMS access")
            }
            TextButton(
                modifier = Modifier.fillMaxWidth(),
                onClick = { context.openAppSettings() },
            ) {
                Text("Blocked it before? Open app settings")
            }
        }
    }
}

@Composable
private fun CaptureCard(
    capture: SmsCaptureEntity,
    accounts: List<Account>,
    busy: Boolean,
    onApprove: (captureId: UUID, accountId: UUID, autoApprove: Boolean) -> Unit,
    onDiscard: (UUID) -> Unit,
) {
    val knownAccountIds = remember(accounts) { accounts.map { it.id.value }.toSet() }
    var selectedAccountId by remember(capture.id, knownAccountIds) {
        mutableStateOf(
            capture.accountId?.takeIf { it in knownAccountIds }
                ?: accounts.singleOrNull()?.id?.value,
        )
    }
    var autoApprove by remember(capture.id) { mutableStateOf(false) }

    val currency =
        accounts.firstOrNull { it.id.value == capture.accountId }?.asset?.code
            ?: "INR"

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = CaptureCardShape,
        colors = captureCardColors(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = capture.payee ?: "Unknown payee",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = formatAmount(capture, currency),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color =
                        if (capture.direction == CaptureDirection.CREDIT) {
                            IvyColors.Green.primary
                        } else {
                            IvyColors.Red.primary
                        },
                )
            }

            Spacer(Modifier.height(4.dp))

            Text(
                text =
                    listOfNotNull(
                        capture.bankName,
                        capture.accountTail?.let { "A/c ••$it" },
                        formatTime(capture),
                    ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
            )

            val note = capture.note?.takeIf { it.isNotBlank() }
            if (note != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }

            if (capture.possibleDuplicateOf != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text =
                        "A manual transaction with this amount and time already exists in Ivy — " +
                            "check it before adding.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (capture.isTransfer || capture.excludeFromSpend) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text =
                        "Self transfer or bill payment — approving records it as an expense, " +
                            "so it will count as spend.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (accounts.size > 1) {
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "Account",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                accounts.forEach { account ->
                    AccountOption(
                        account = account,
                        selected = selectedAccountId == account.id.value,
                        onSelect = { selectedAccountId = account.id.value },
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            AutoApproveRow(
                checked = autoApprove,
                onCheckedChange = { autoApprove = it },
            )

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    enabled = !busy,
                    onClick = { onDiscard(capture.id) },
                ) {
                    Text("Discard")
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    shape = CaptureButtonShape,
                    enabled = !busy && selectedAccountId != null,
                    onClick = {
                        selectedAccountId?.let { onApprove(capture.id, it, autoApprove) }
                    },
                ) {
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Text("Add to Ivy")
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountOption(
    account: Account,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .toggleable(
                    value = selected,
                    role = Role.RadioButton,
                    onValueChange = { onSelect() },
                ).defaultMinSize(minHeight = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = account.name.value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun AutoApproveRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .toggleable(
                    value = checked,
                    role = Role.Checkbox,
                    onValueChange = onCheckedChange,
                ).defaultMinSize(minHeight = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = null,
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = "Auto-approve this sender from now on",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

private fun Context.hasSmsPermission(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.RECEIVE_SMS) ==
        PackageManager.PERMISSION_GRANTED

/**
 * The system dialog stops appearing once the user denies twice, and "Allow restricted settings"
 * is also a screen deeper in here. Sending them to the app's own page is the only way out.
 */
private fun Context.openAppSettings() {
    startActivity(
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}

private fun formatAmount(
    capture: SmsCaptureEntity,
    currency: String,
): String {
    val paise = capture.amountPaise ?: return "?"
    val sign = if (capture.direction == CaptureDirection.CREDIT) "+" else "−"
    return "$sign$currency " + String.format(Locale.US, "%.2f", paise / 100.0)
}

private fun formatTime(capture: SmsCaptureEntity): String = TIME_FORMATTER.format(capture.receivedAt)

private val TIME_FORMATTER: DateTimeFormatter =
    DateTimeFormatter
        .ofPattern("d MMM, HH:mm", Locale.US)
        .withZone(ZoneId.systemDefault())
