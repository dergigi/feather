package org.dergigi.feather

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vitorpamplona.quartz.lightning.LnInvoiceUtil
import kotlinx.coroutines.delay
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Date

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
        val date = Date(expiry)
        DateFormat.getDateFormat(context).format(date) + " " + DateFormat.getTimeFormat(context).format(date)
    }
    val vm = LocalInvoicePayments.current
    val session = vm?.wallet?.store?.session?.collectAsStateWithLifecycle()?.value
    val direct = vm != null && session != null && amount != null
    Surface(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(Modifier.padding(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.zap), null, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                    Text(if (amount == null) stringResource(R.string.ui_invoice)
                        else stringResource(R.string.ui_invoice_sats, amount), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(if (expired) R.string.ui_invoice_expired else R.string.ui_invoice_expires, deadline),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!direct && !expired) ExternalInvoiceButton(invoice)
            }
            if (vm != null && session != null && amount != null) {
                key(invoice.encoded, session) {
                    InvoicePaymentControls(vm, session, invoice, amount, expired, lifecycle)
                }
            }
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
            tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun InvoicePaymentControls(vm: FeatherViewModel, session: WalletSession, invoice: NoteInvoice,
    amount: String, expired: Boolean, lifecycle: Lifecycle.State) {
    val revision by vm.invoiceRevision.collectAsStateWithLifecycle()
    val sending by vm.invoiceInFlight.collectAsStateWithLifecycle()
    val busy by vm.walletBusy.collectAsStateWithLifecycle()
    val zaps by vm.zapping.collectAsStateWithLifecycle()
    val status by key(revision) {
        produceState<InvoiceStatus?>(null) { value = vm.wallet.invoiceStatus(session, invoice) }
    }
    val enabled = !busy && zaps.isEmpty() && lifecycle == Lifecycle.State.RESUMED
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.End) {
        when {
            sending == invoice.hash -> CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
            status == InvoiceStatus.PAID -> Text(stringResource(R.string.ui_invoice_paid),
                Modifier.padding(12.dp), color = MaterialTheme.colorScheme.primary)
            status == InvoiceStatus.PENDING -> {
                Text(stringResource(R.string.ui_invoice_uncertain), Modifier.weight(1f).padding(start = 8.dp),
                    style = MaterialTheme.typography.bodySmall)
                TextButton(enabled = enabled, onClick = { vm.submitInvoice(session, invoice, checkOnly = true) }) {
                    Text(stringResource(R.string.ui_invoice_check))
                }
            }
            status == InvoiceStatus.UNAVAILABLE -> Text(stringResource(R.string.ui_invoice_unavailable),
                Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall)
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
                Button(modifier = Modifier.widthIn(min = 112.dp).semantics { contentDescription = description },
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
