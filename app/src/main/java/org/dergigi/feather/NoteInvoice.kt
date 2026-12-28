package org.dergigi.feather

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vitorpamplona.quartz.lightning.LnInvoiceUtil
import kotlinx.coroutines.delay
import java.math.BigDecimal
import java.text.NumberFormat

internal val LocalInvoicePayments = staticCompositionLocalOf<FeatherViewModel?> { null }

// Require a token boundary so URL parameters and fragments stay part of their URL.
internal val invoiceTokens = Regex(
    """(?<![^\s(\[<"“‘])(?:(?:lightning|nostr):)?(lnbc(?:[1-9][0-9]{0,18}[munp]?)?1[02-9ac-hj-np-z]{117,4096})(?![\p{L}\p{N}_])""",
    RegexOption.IGNORE_CASE
)

internal data class NoteInvoice(val encoded: String, val hash: String, val sats: BigDecimal?, val expiresMillis: Long)

internal fun parseNoteInvoice(raw: String): NoteInvoice? = try {
    val hash = requireNotNull(invoiceHash(raw, 'p'))
    val encoded = raw.lowercase()
    val sats = LnInvoiceUtil.getAmountInSats(encoded)
    require(sats <= BigDecimal.valueOf(MAX_ZAP_SATS))
    val details = requireNotNull(LnInvoiceUtil.parseDetails(encoded))
    val expires = details.expiresAt()
    require(expires >= details.timestamp && expires <= Long.MAX_VALUE / 1000)
    NoteInvoice(encoded, hash, sats.takeIf { it.signum() > 0 }, expires * 1000)
} catch (_: IllegalArgumentException) {
    null
}

@Composable
internal fun InvoiceCard(invoice: NoteInvoice) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val expiry = invoice.expiresMillis
    var expired by remember(expiry) { mutableStateOf(System.currentTimeMillis() >= expiry) }
    LaunchedEffect(expiry, lifecycle) {
        val remaining = expiry - System.currentTimeMillis()
        expired = remaining <= 0
        if (!expired) {
            delay(remaining)
            expired = true
        }
    }
    val amount = remember(invoice.sats, locale) {
        invoice.sats?.let { NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 3 }.format(it) }
    }
    val deadline = remember(expiry, locale, lifecycle) {
        DateUtils.formatDateTime(context, expiry,
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_SHOW_TIME)
    }
    val expiryLabel = stringResource(if (expired) R.string.ui_invoice_expired else R.string.ui_invoice_expires, deadline)
    val vm = LocalInvoicePayments.current
    val session = vm?.wallet?.store?.session?.collectAsStateWithLifecycle()?.value
    Surface(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        if (vm != null && session != null && amount != null) {
            key(invoice.encoded, session) {
                ConnectedInvoice(vm, session, invoice, amount, expiryLabel, expired, lifecycle)
            }
        } else {
            InvoiceLayout(amount, expiryLabel, expired) {
                if (!expired) ExternalInvoiceButton(invoice)
            }
        }
    }
}

@Composable
private fun InvoiceLayout(amount: String?, subtitle: String, expired: Boolean, paid: Boolean = false,
    actions: @Composable RowScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    val accent = if (expired && !paid) colors.onSurfaceVariant else colors.primary
    Layout(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), content = {
        Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(36.dp).background(accent.copy(alpha = .10f), CircleShape),
                contentAlignment = Alignment.Center) {
                if (paid) Icon(Icons.Default.Check, null, Modifier.size(20.dp), tint = accent)
                else Icon(painterResource(R.drawable.zap), null, Modifier.size(22.dp), tint = accent)
            }
            Column {
                Text(if (amount == null) stringResource(R.string.ui_invoice) else stringResource(R.string.ui_invoice_sats, amount),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall,
                    color = if (paid) accent else colors.onSurfaceVariant)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, content = actions)
    }) { measurables, constraints ->
        // Measure the full amount and the action group independently. Wrap the entire
        // group when needed so neither a large amount nor a translated label gets clipped.
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val details = measurables[0].measure(loose)
        val controls = measurables[1].measure(loose)
        val required = details.width + (if (controls.width > 0) 8.dp.roundToPx() else 0) + controls.width
        val width = constraints.constrainWidth(required)
        val wrap = required > width
        val height = if (wrap) details.height + 4.dp.roundToPx() + controls.height else maxOf(details.height, controls.height)
        layout(width, constraints.constrainHeight(height)) {
            details.placeRelative(0, if (wrap) 0 else (height - details.height) / 2)
            controls.placeRelative(width - controls.width, if (wrap) height - controls.height else (height - controls.height) / 2)
        }
    }
}

@Composable
private fun ExternalInvoiceButton(invoice: NoteInvoice) {
    val context = LocalContext.current
    IconButton(onClick = {
        if (System.currentTimeMillis() >= invoice.expiresMillis) {
            return@IconButton
        }
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("lightning:${invoice.encoded}")))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.ui_invoice_no_wallet, Toast.LENGTH_SHORT).show()
        } catch (_: SecurityException) {
            Toast.makeText(context, R.string.ui_invoice_no_wallet, Toast.LENGTH_SHORT).show()
        }
    }) {
        Icon(painterResource(R.drawable.open_external), stringResource(R.string.ui_invoice_open),
            Modifier.size(19.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ConnectedInvoice(vm: FeatherViewModel, session: WalletSession, invoice: NoteInvoice,
    amount: String, expiryLabel: String, expired: Boolean, lifecycle: Lifecycle.State) {
    val revision by vm.invoiceRevision.collectAsStateWithLifecycle()
    val sending by vm.invoiceInFlight.collectAsStateWithLifecycle()
    val busy by vm.walletBusy.collectAsStateWithLifecycle()
    val zaps by vm.zapping.collectAsStateWithLifecycle()
    val status by key(revision) {
        produceState<InvoiceStatus?>(null) { value = vm.wallet.invoiceStatus(session, invoice) }
    }
    val enabled = !busy && zaps.isEmpty() && lifecycle == Lifecycle.State.RESUMED
    val subtitle = when (status) {
        InvoiceStatus.PAID -> stringResource(R.string.ui_invoice_paid)
        InvoiceStatus.PENDING -> stringResource(R.string.ui_invoice_uncertain)
        InvoiceStatus.UNAVAILABLE -> stringResource(R.string.ui_invoice_unavailable)
        else -> expiryLabel
    }
    InvoiceLayout(amount, subtitle, expired, paid = status == InvoiceStatus.PAID) {
        when {
            sending == invoice.hash -> CircularProgressIndicator(Modifier.padding(14.dp).size(20.dp), strokeWidth = 2.dp)
            status == InvoiceStatus.PENDING -> {
                TextButton(enabled = enabled, onClick = { vm.submitInvoice(session, invoice, checkOnly = true) }) {
                    Text(stringResource(R.string.ui_invoice_check))
                }
            }
            status == InvoiceStatus.READY && !expired -> {
                // Deliberately transient. Leaving the card, changing wallets or pausing disarms it.
                var armedAt by remember(enabled, revision) { mutableStateOf<Long?>(null) }
                var waiting by remember(armedAt) { mutableStateOf(armedAt != null) }
                LaunchedEffect(armedAt) {
                    if (armedAt != null) {
                        // Ignore the second half of an accidental double tap.
                        delay(500)
                        waiting = false
                        delay(9_500)
                        armedAt = null
                    }
                }
                if (armedAt == null) ExternalInvoiceButton(invoice)
                else IconButton(onClick = { armedAt = null }) {
                    Icon(Icons.Default.Close, stringResource(R.string.ui_invoice_cancel))
                }
                val description = stringResource(
                    if (armedAt == null) R.string.ui_invoice_pay_amount else R.string.ui_invoice_confirm_amount, amount)
                val colors = MaterialTheme.colorScheme
                Button(
                    modifier = Modifier.widthIn(min = 84.dp).semantics { contentDescription = description },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    colors = if (armedAt != null) ButtonDefaults.buttonColors() else ButtonDefaults.buttonColors(
                        containerColor = colors.primary.copy(alpha = .14f), contentColor = colors.onPrimaryContainer),
                    enabled = enabled && !waiting, onClick = {
                        val now = SystemClock.elapsedRealtime()
                        val first = armedAt
                        if (first == null || now - first >= 10_000) {
                            armedAt = now
                        } else if (now - first >= 500) {
                            armedAt = null
                            vm.submitInvoice(session, invoice, checkOnly = false)
                        }
                }) {
                    Text(stringResource(if (armedAt == null) R.string.ui_invoice_pay else R.string.ui_invoice_confirm))
                }
            }
        }
    }
}
