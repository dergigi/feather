package org.dergigi.feather

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vitorpamplona.quartz.lightning.LnInvoiceUtil
import kotlinx.coroutines.delay
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Date

// Require a token boundary so URL parameters and fragments stay part of their URL.
internal val invoiceTokens = Regex(
    """(?<![^\s(\[<"“‘])(?:(?:lightning|nostr):)?(lnbc(?:[1-9][0-9]{0,18}[munp]?)?1[02-9ac-hj-np-z]{117,4096})(?![\p{L}\p{N}_])""",
    RegexOption.IGNORE_CASE
)

internal data class NoteInvoice(val encoded: String, val sats: BigDecimal?, val expiresMillis: Long)

internal fun parseNoteInvoice(raw: String): NoteInvoice? = try {
    require(invoiceHash(raw, 'p') != null)
    val encoded = raw.lowercase()
    val sats = LnInvoiceUtil.getAmountInSats(encoded)
    require(sats <= BigDecimal.valueOf(MAX_ZAP_SATS))
    val details = requireNotNull(LnInvoiceUtil.parseDetails(encoded))
    val expires = details.expiresAt()
    require(expires >= details.timestamp && expires <= Long.MAX_VALUE / 1000)
    NoteInvoice(encoded, sats.takeIf { it.signum() > 0 }, expires * 1000)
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
    Surface(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.zap), null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(if (amount == null) stringResource(R.string.ui_invoice)
                    else stringResource(R.string.ui_invoice_sats, amount), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(if (expired) R.string.ui_invoice_expired else R.string.ui_invoice_expires, deadline),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!expired) IconButton(onClick = {
                if (System.currentTimeMillis() >= expiry) {
                    expired = true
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
    }
}
