package app.aprstext.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.aprstext.data.Contact
import com.michael.aprs.core.PublicChat
import com.michael.aprs.core.SmsGateway

/** Typing with the phone sideways leaves very little room, so the title makes way for the text. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun cramped() = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 480 && WindowInsets.isImeVisible

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(title: String, back: () -> Unit, subtitle: String? = null, actions: @Composable () -> Unit = {}, body: @Composable (PaddingValues) -> Unit) = Scaffold(
    topBar = {
        if (!cramped()) TopAppBar(
            title = {
                Column {
                    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            navigationIcon = { IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = { actions() },
        )
    },
    contentWindowInsets = WindowInsets.safeDrawing,
    content = body,
)

@Composable
fun Section(title: String, content: @Composable ColumnScope.() -> Unit) = Card(
    Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        content()
    }
}

@Composable
fun Hint(text: String, warn: Boolean = false) = Text(
    text, style = MaterialTheme.typography.bodyMedium, color = if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> Choices(options: List<Pair<T, String>>, selected: T, pick: (T) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    for ((v, label) in options) FilterChip(v == selected, { pick(v) }, { Text(label) })
}

fun copy(ctx: Context, text: String) = ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("APRS for Your Mother", text))

fun nameOf(peer: String, contacts: List<Contact>) = contacts.firstOrNull { it.key == peer }?.name ?: when {
    SmsGateway.isPhone(peer) -> SmsGateway.show(peer)
    peer == SmsGateway.CALL -> "SMS gateway"
    peer == PublicChat.KEY -> "Public"
    else -> peer
}

/** Every way to reach the person [peer] belongs to, radio first: contacts saved under one name are one person. */
fun waysTo(peer: String, contacts: List<Contact>): List<String> {
    val name = contacts.firstOrNull { it.key == peer }?.name ?: return listOf(peer)
    return contacts.filter { it.name.equals(name, true) }.map { it.key }.sortedBy { SmsGateway.isPhone(it) }
}

/** What kind of chat it is, in words: never left to a color. Null for Public and the gateway's own chat. */
fun kindOf(peer: String) = when { SmsGateway.isPhone(peer) -> "Cell phone"; peer == PublicChat.KEY || peer == SmsGateway.CALL -> null; else -> "Radio" }

/** Said wherever a phone number is about to be texted: the other person has to sign up first. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OptInCard(myCall: String) {
    val ctx = LocalContext.current
    val web = LocalUriHandler.current
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer, contentColor = MaterialTheme.colorScheme.onTertiaryContainer)) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)) {
            Text("They have to opt in first", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("The person you're texting must sign up their number at aprs.wiki and answer the text it sends them. Until then your messages won't reach their phone.",
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                OutlinedButton({ runCatching { web.openUri(SmsGateway.WEBSITE) } }) { Text("Open aprs.wiki") }
                OutlinedButton({ copy(ctx, SmsGateway.WEBSITE) }) { Text("Copy link") }
                TextButton({ copy(ctx, SmsGateway.invite(myCall)) }) { Text("Copy an invite to send them") }
            }
        }
    }
}
