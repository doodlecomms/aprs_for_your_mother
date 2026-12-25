package app.aprstext.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aprstext.radio.Engine
import app.aprstext.radio.Link
import app.aprstext.radio.RadioService
import com.michael.aprs.core.Aprs
import com.michael.aprs.core.Ax25Frame
import com.michael.aprs.core.Heard
import com.michael.aprs.core.AprsData
import com.michael.aprs.core.Trace
import com.michael.aprs.core.Provenance
import com.michael.aprs.core.Bubble
import com.michael.aprs.core.Calls
import com.michael.aprs.core.MsgState
import com.michael.aprs.core.PublicChat
import com.michael.aprs.core.Route
import com.michael.aprs.core.SmsGateway
import com.michael.aprs.core.TextParts
import kotlinx.coroutines.launch

private fun time(at: Long) = if (System.currentTimeMillis() - at < DateUtils.MINUTE_IN_MILLIS) "now" else DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(engine: Engine, go: (String) -> Unit) {
    val list by engine.dao.latest().collectAsStateWithLifecycle(null)
    val unread by engine.dao.unread().collectAsStateWithLifecycle(emptyList())
    val contacts by engine.dao.contacts().collectAsStateWithLifecycle(emptyList())
    val config by engine.settings.config.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar({ Text("Messages", fontWeight = FontWeight.Bold) }, actions = {
                IconButton({ go("contacts") }) { Icon(Icons.Filled.Contacts, "Contacts") }
                IconButton({ go("settings") }) { Icon(Icons.Filled.Settings, "Settings") }
            })
        },
        floatingActionButton = { if (config.call.isNotEmpty()) ExtendedFloatingActionButton(text = { Text("New message") }, icon = { Icon(Icons.Filled.Edit, "New message") }, onClick = { go("new") },
            // Sideways, the phone's own buttons are on this edge.
            modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End))) },
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            RadioBar(engine) { go("radio") }
            ClashNote(engine) { go("settings") }
            if (config.call.isEmpty()) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Set your call sign to start", style = MaterialTheme.typography.titleLarge)
                    Hint("Messages go out by radio under your call sign, so sending needs an amateur radio licence.")
                    Button({ go("settings") }) { Text("Set call sign") }
                }
            } else if (list?.isEmpty() == true) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PublicRow(null, 0, config.muted, contacts) { go("chat:${PublicChat.KEY}") }
                    Text("No messages yet", style = MaterialTheme.typography.titleLarge)
                    Hint("Text another ham by call sign, or an ordinary phone by number.")
                }
            }
            LazyColumn(Modifier.fillMaxSize()) {
                if (config.call.isNotEmpty() && !list.isNullOrEmpty()) item(PublicChat.KEY) {
                    PublicRow(list?.firstOrNull { it.peer == PublicChat.KEY }?.takeIf { m -> m.sender?.let { Calls.blockKey(it) } !in config.blocked },
                        unread.firstOrNull { it.peer == PublicChat.KEY }?.n ?: 0, config.muted, contacts) { go("chat:${PublicChat.KEY}") }
                }
                items(list.orEmpty().filter { it.peer != PublicChat.KEY }, key = { it.peer }) { m ->
                    val n = unread.firstOrNull { it.peer == m.peer }?.n ?: 0
                    val name = nameOf(m.peer, contacts)
                    Row(Modifier.fillMaxWidth().clickable { go("chat:${m.peer}") }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(m.peer, name)
                        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                            Text(name + if (Calls.blockKey(m.peer) in config.blocked) " · blocked" else if (m.peer in config.muted) " · muted" else "", style = MaterialTheme.typography.titleMedium, fontWeight = if (n > 0) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text((if (m.outgoing) "You: " else "") + m.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                fontWeight = if (n > 0) FontWeight.SemiBold else null, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(time(m.at), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (n > 0) Badge { Text("$n") }
                            else if (m.outgoing && m.state == MsgState.FAILED) Text("Failed", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            else if (m.outgoing && m.state == MsgState.NOT_OPTED_IN) Text("Not opted in", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}

/** Always at the top: everyone in range on this frequency. */
@Composable
private fun PublicRow(m: app.aprstext.data.MessageRow?, n: Int, muted: Set<String>, contacts: List<app.aprstext.data.Contact>, open: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(onClick = open).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape), Alignment.Center) { Icon(Icons.Filled.Groups, null, tint = MaterialTheme.colorScheme.onSecondaryContainer) }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Public", style = MaterialTheme.typography.titleMedium, fontWeight = if (n > 0) FontWeight.Bold else FontWeight.Medium)
                if (PublicChat.KEY in muted) Icon(Icons.Filled.NotificationsOff, "Muted", Modifier.padding(start = 6.dp).size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(if (m == null) "Everyone in range on this frequency" else (if (m.outgoing) "You: " else m.sender?.let { nameOf(it, contacts) + ": " } ?: "") + m.text,
                maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (m != null) Text(time(m.at), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (n > 0) Badge { Text("$n") }
        }
    }

@Composable
fun ClashNote(engine: Engine, open: () -> Unit) {
    val clash by engine.clash.collectAsStateWithLifecycle()
    val c by engine.settings.config.collectAsStateWithLifecycle()
    if (clash) Surface(onClick = open, color = MaterialTheme.colorScheme.tertiaryContainer, contentColor = MaterialTheme.colorScheme.onTertiaryContainer) {
        Text("Another station is using ${c.call}, so messages could go to the wrong one. If it's yours, give this app a different number.", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Avatar(peer: String, name: String) = Box(
    Modifier.size(44.dp).background(if (SmsGateway.isPhone(peer)) smsGreen else MaterialTheme.colorScheme.primary, CircleShape), Alignment.Center,
) { Text((name.firstOrNull { it.isLetterOrDigit() } ?: '#').uppercase(), color = if (SmsGateway.isPhone(peer)) Color.White else MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold) }

private val smsGreen = Color(0xFF1E7B3C)

/** One line that always says whether the radio is on and where. */
@Composable
private fun RadioBar(engine: Engine, open: () -> Unit) {
    val s by engine.status.collectAsStateWithLifecycle()
    val c by engine.settings.config.collectAsStateWithLifecycle()
    Surface(onClick = open, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(when (s.link) {
                Link.READY -> Color(0xFF2E9E4F); Link.CONNECTING -> Color(0xFFD99A1C); Link.PROBLEM -> MaterialTheme.colorScheme.error; Link.OFF -> MaterialTheme.colorScheme.outline
            }, CircleShape))
            Text(s.text + if (c.digipeater != "off" && s.link == Link.READY) " · digipeater on" else "", Modifier.weight(1f).padding(start = 10.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(if (s.link == Link.OFF) "Connect" else "Radio", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun ChatScreen(engine: Engine, peer: String, back: () -> Unit, chat: (String) -> Unit, route: (List<Long>) -> Unit) {
    val rows by remember(peer) { engine.dao.conversation(peer) }.collectAsStateWithLifecycle(null)
    val contacts by engine.dao.contacts().collectAsStateWithLifecycle(emptyList())
    val config by engine.settings.config.collectAsStateWithLifecycle()
    val public = peer == PublicChat.KEY
    val blocked = Calls.blockKey(peer) in config.blocked
    val bubbles = remember(rows, config.blocked) { Bubble.list(rows.orEmpty().filter { r -> r.sender?.let { Calls.blockKey(it) } !in config.blocked }.map { it.msg() }) }
    val phone = SmsGateway.isPhone(peer)
    val gateway = peer == SmsGateway.CALL
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val scroll = rememberLazyListState()
    var text by rememberSaveable(peer) { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var blocking by remember { mutableStateOf<String?>(null) }

    LifecycleResumeEffect(peer) {
        engine.openPeer = peer
        RadioService.clear(ctx, peer)
        onPauseOrDispose { engine.openPeer = null }
    }
    LaunchedEffect(rows?.size) { if (rows?.any { !it.read } == true) engine.markRead(peer) }
    LaunchedEffect(bubbles.size) { if (bubbles.isNotEmpty()) scroll.animateScrollToItem(0) }

    Page(nameOf(peer, contacts), back, if (public) "Everyone in range · ${config.current.title}" else if (phone) "SMS · uses the internet" else if (gateway) "Messages from the gateway itself" else if (contacts.any { it.key == peer }) "$peer · radio" else "Radio", actions = {
        IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
        DropdownMenu(menu, { menu = false }) {
            if (!gateway) DropdownMenuItem({ Text(if (peer in config.muted) "Unmute" else "Mute") }, { menu = false; engine.mute(peer, peer !in config.muted) })
            if (!gateway && !public) DropdownMenuItem({ Text(if (blocked) "Unblock" else "Block") }, { menu = false; if (blocked) engine.block(peer, false) else blocking = peer })
            if (!gateway && !public) DropdownMenuItem({ Text(if (contacts.any { it.key == peer }) "Rename contact" else "Add to contacts") }, { menu = false; naming = true })
            if (phone || gateway) DropdownMenuItem({ Text("Check for replies") }, { menu = false; engine.checkReplies() })
            DropdownMenuItem({ Text("Delete conversation") }, { menu = false; deleting = true })
        }
    }) { pad ->
        Column(Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize()) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), scroll, reverseLayout = true, contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom)) {
                val refused = phone && bubbles.lastOrNull()?.state == MsgState.NOT_OPTED_IN
                if (refused) item("refused") { OptInCard(config.call) }
                items(bubbles.reversed(), key = { it.first.id }) { b ->
                    Column {
                        b.first.from?.let { f -> Sender(nameOf(f, contacts), { chat(f) }) { blocking = f } }
                        b.first.sentTo?.let { Hint("Sent to $it. This app is ${config.call}") }
                        BubbleView(engine, b, phone) { route(b.messages.map { it.id }) }
                    }
                }
                if (public) item("about") {
                    Hint("Anyone on this frequency can read and answer. Posts go out once and nobody confirms them." +
                        if (config.current.network) " On ${config.current.mhz} digipeaters repeat each one over a wide area, so use it sparingly." else "")
                }
                // Until they've answered once, they may not have signed up.
                if (phone && rows != null && rows!!.none { !it.outgoing }) item("optin") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!refused) OptInCard(config.call)
                        Hint("A volunteer gateway passes these texts on over the internet, so delivery isn't guaranteed. Don't rely on it in an emergency. The number and the text go over the air unencrypted.")
                    }
                }
            }
            if (blocked) Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Blocked. New messages from them are ignored.", Modifier.weight(1f))
                TextButton({ engine.block(peer, false) }) { Text("Unblock") }
            } else if (!gateway) {
                if (phone && !config.current.network) Hint("Texts to phones wait until the radio is on an APRS network frequency.", warn = true)
                Composer(text, { text = it }, peer) {
                    val t = text
                    scope.launch { if (engine.send(peer, t)) text = "" }
                }
            }
        }
    }
    blocking?.let { who ->
        val sms = SmsGateway.isPhone(who)
        AlertDialog({ blocking = null }, { TextButton({ engine.block(who, true); blocking = null }) { Text("Block") } }, dismissButton = { TextButton({ blocking = null }) { Text("Cancel") } },
            title = { Text("Block ${nameOf(Calls.blockKey(who), contacts)}?") },
            text = { Text((if (sms) "You won't see their texts here." else "You won't see messages from ${Calls.blockKey(who)} under any number, in private or in Public, and the app won't confirm them.") + " They aren't told. You can unblock them in Settings.") })
    }
    if (naming) NameDialog(contacts.firstOrNull { it.key == peer }?.name ?: "", { naming = false }) { engine.saveContact(peer, it); naming = false }
    if (deleting) AlertDialog({ deleting = false }, { TextButton({ deleting = false; engine.deleteConversation(peer); back() }) { Text("Delete") } },
        dismissButton = { TextButton({ deleting = false }) { Text("Cancel") } }, title = { Text("Delete this conversation?") }, text = { Text("Messages still waiting to go out won't be sent. This can't be undone.") })
}

/** Who wrote a public post. Tapping the name offers a private chat or a block. */
@Composable
private fun Sender(name: String, chat: () -> Unit, block: () -> Unit) = Box {
    var menu by remember { mutableStateOf(false) }
    Text(name, Modifier.clickable { menu = true }.padding(horizontal = 6.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
    DropdownMenu(menu, { menu = false }) {
        DropdownMenuItem({ Text("Message $name") }, { menu = false; chat() })
        DropdownMenuItem({ Text("Block") }, { menu = false; block() })
    }
}

@Composable
private fun Composer(text: String, change: (String) -> Unit, peer: String, send: () -> Unit) {
    val max = if (peer == PublicChat.KEY) PublicChat.MAX_PARTS else TextParts.MAX_PARTS
    val parts = remember(text) { TextParts.split(text, SmsGateway.prefix(peer), max)?.size }
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, bottom = 8.dp, top = 4.dp), verticalAlignment = Alignment.Bottom) {
        OutlinedTextField(text, change, Modifier.weight(1f), placeholder = { Text(if (peer == PublicChat.KEY) "Message everyone" else "Message") }, maxLines = 5, shape = RoundedCornerShape(24.dp),
            isError = parts == null,
            supportingText = if (parts == null) ({ Text("Too long. Shorten it to fit $max parts") }) else if (parts > 1) ({ Text("Sends as $parts parts") }) else null,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
        FilledIconButton(send, Modifier.padding(start = 8.dp, bottom = 4.dp).size(48.dp), enabled = parts != null && TextParts.clean(text).isNotEmpty()) {
            Icon(Icons.AutoMirrored.Filled.Send, "Send")
        }
    }
}

private fun stateText(b: Bubble, phone: Boolean): String {
    val done = b.messages.count { it.state == MsgState.DELIVERED }
    val some = if (b.messages.size > 1 && done > 0) " · $done of ${b.messages.size} parts delivered" else ""
    return when (b.state) {
        MsgState.PENDING -> "Waiting to send$some"
        MsgState.SENT -> "Sent to radio$some"
        MsgState.REPEATED -> "Repeated by a digipeater$some"
        MsgState.DELIVERED -> if (phone) "Accepted by the SMS gateway" else "Delivered · " + when (b.route) { Route.RF -> "RF"; Route.INTERNET -> "Internet"; else -> "route not known" }
        MsgState.REJECTED -> "Refused by the other station"
        MsgState.NOT_OPTED_IN -> "Not texted: they haven't opted in"
        MsgState.FAILED -> "Not delivered$some"
        MsgState.STOPPED -> "Stopped$some"
        MsgState.POSTED -> if (b.messages.any { it.route == Route.RF }) "Posted · repeated by a digipeater" else "Posted"
        MsgState.RECEIVED -> when (b.route) { Route.RF -> "RF"; Route.INTERNET -> "Internet"; else -> "Route not known" }
    }
}

@Composable
private fun BubbleView(engine: Engine, b: Bubble, phone: Boolean, open: () -> Unit) {
    val mine = b.outgoing
    val bad = b.state == MsgState.FAILED || b.state == MsgState.REJECTED || b.state == MsgState.NOT_OPTED_IN
    val fill = if (!mine) MaterialTheme.colorScheme.surfaceContainerHigh else if (phone) smsGreen else MaterialTheme.colorScheme.primary
    val ink = if (!mine) MaterialTheme.colorScheme.onSurface else if (phone) Color.White else MaterialTheme.colorScheme.onPrimary
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
        Surface(onClick = open, shape = RoundedCornerShape(20.dp), color = fill, contentColor = ink, modifier = Modifier.widthIn(max = 420.dp).padding(start = if (mine) 48.dp else 0.dp, end = if (mine) 0.dp else 48.dp)) {
            Text(b.text, Modifier.padding(horizontal = 14.dp, vertical = 9.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stateText(b, phone) + " · " + time(b.first.at), Modifier.padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.bodySmall,
                color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            if (bad || b.state == MsgState.STOPPED) TextButton({ engine.retry(b.messages) }) { Text("Try again") }
            else if (mine && b.messages.any { it.waiting }) TextButton({ engine.cancel(b.messages) }) { Text("Stop") }
        }
    }
}

@Composable
fun NameDialog(start: String, close: () -> Unit, save: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(start) }
    AlertDialog(close, { TextButton({ save(name.trim()) }, enabled = name.isNotBlank()) { Text("Save") } }, dismissButton = { TextButton(close) { Text("Cancel") } },
        title = { Text("Contact name") }, text = { OutlinedTextField(name, { name = it.take(40) }, singleLine = true, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words)) })
}

/**
 * A call sign or phone number typed by hand becomes a conversation key; null if it's neither. A call sign alone means
 * their copy of this app, unless [other]: then it's used exactly as typed.
 */
private fun keyOf(typed: String, other: Boolean): String? = SmsGateway.peer(typed)
    ?: typed.trim().uppercase().takeIf { Aprs.isValidCall(it) }?.let { if ('-' in it || other) it else Calls.withNumber(it, Calls.AUTO) }

/** Asked only for a call sign without a number, where the answer changes who gets the message. */
@Composable
private fun WhichApp(typed: String, other: Boolean, set: (Boolean) -> Unit) {
    if ('-' !in typed && SmsGateway.peer(typed) == null && Aprs.isValidCall(typed.trim())) Column {
        Text("What do they use?")
        Choices(listOf(false to "This app", true to "Another app or radio"), other, set)
    }
}

@Composable
fun NewChatScreen(engine: Engine, back: () -> Unit, open: (String) -> Unit) {
    val contacts by engine.dao.contacts().collectAsStateWithLifecycle(emptyList())
    val config by engine.settings.config.collectAsStateWithLifecycle()
    var to by rememberSaveable { mutableStateOf("") }
    var other by rememberSaveable { mutableStateOf(false) }
    val key = keyOf(to, other)
    val self = key.equals(config.call, true)
    Page("New message", back) { pad ->
        LazyColumn(Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                OutlinedTextField(to, { to = it.take(20) }, Modifier.fillMaxWidth(), label = { Text("Call sign or phone number") }, singleLine = true,
                    supportingText = { Text(when { self -> "That's your own call sign"; key != null && SmsGateway.isPhone(key) -> "Text message to ${SmsGateway.show(key)}"; key != null -> "Radio message to $key"
                        else -> "Just the call sign if they use this app. Otherwise add their -number, like N0AAA-7. Phones: US, Canada, Puerto Rico, UK or Australia" }) },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false))
            }
            item { WhichApp(to, other) { other = it } }
            if (key != null && SmsGateway.isPhone(key)) item { OptInCard(config.call) }
            item { Button({ open(key!!) }, enabled = key != null && !self) { Text("Start chat") } }
            items(contacts.filter { to.isBlank() || it.name.contains(to.trim(), true) || it.key.contains(to.trim(), true) }, key = { it.key }) { c -> ContactRow(c.key, c.name) { open(c.key) } }
        }
    }
}

@Composable
private fun ContactRow(key: String, name: String, click: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = click).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Avatar(key, name)
    Column(Modifier.padding(start = 14.dp)) {
        Text(name, style = MaterialTheme.typography.titleMedium)
        Hint(if (SmsGateway.isPhone(key)) SmsGateway.show(key) + " · phone" else "$key · radio")
    }
}

@Composable
fun ContactsScreen(engine: Engine, back: () -> Unit, open: (String) -> Unit) {
    val contacts by engine.dao.contacts().collectAsStateWithLifecycle(null)
    val config by engine.settings.config.collectAsStateWithLifecycle()
    var adding by rememberSaveable { mutableStateOf(false) }
    Page("Contacts", back, actions = { TextButton({ adding = true }) { Text("Add") } }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize().padding(horizontal = 16.dp)) {
            if (contacts?.isEmpty() == true) item { Hint("Add a ham by call sign, or anyone else by phone number.") }
            items(contacts.orEmpty(), key = { it.key }) { c ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { ContactRow(c.key, c.name) { open(c.key) } }
                    TextButton({ engine.deleteContact(c.key) }) { Text("Remove") }
                }
            }
        }
    }
    if (adding) {
        var name by rememberSaveable { mutableStateOf("") }
        var to by rememberSaveable { mutableStateOf("") }
        var other by rememberSaveable { mutableStateOf(false) }
        val key = keyOf(to, other)
        AlertDialog({ adding = false }, { TextButton({ engine.saveContact(key!!, name.trim()); adding = false }, enabled = key != null && name.isNotBlank()) { Text("Save") } },
            dismissButton = { TextButton({ adding = false }) { Text("Cancel") } }, title = { Text("New contact") }, text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(name, { name = it.take(40) }, label = { Text("Name") }, singleLine = true, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words))
                    OutlinedTextField(to, { to = it.take(20) }, label = { Text("Call sign or phone number") }, singleLine = true, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false))
                    WhichApp(to, other) { other = it }
                    if (key != null && SmsGateway.isPhone(key)) OptInCard(config.call)
                }
            })
    }
}

/** RF or internet for one text, and the packets that say so. The repeaters too, if the user turned that on. */
@Composable
fun RouteScreen(engine: Engine, ids: List<Long>, back: () -> Unit) {
    val packets by remember(ids) { engine.dao.packets(ids) }.collectAsStateWithLifecycle(emptyList())
    var bubble by remember { mutableStateOf<Bubble?>(null) }
    LaunchedEffect(ids, packets) {
        bubble = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Bubble.list(ids.mapNotNull { engine.dao.byId(it)?.msg() }).firstOrNull() }
    }
    val b = bubble ?: return
    val config by engine.settings.config.collectAsStateWithLifecycle()
    val phone = SmsGateway.isPhone(b.first.peer)
    val route = if (phone) Route.INTERNET else b.route
    val post = b.outgoing && b.first.public
    Page(if (b.outgoing) "Sent text" else "Received text", back) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(if (post) "RF" else when (route) { Route.RF -> "RF"; Route.INTERNET -> "Internet"; else -> "Not known" }, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            Text(when {
                post && b.state != MsgState.POSTED -> "This post hasn't gone out."
                post -> "This post went out once by radio, marked to stay off the internet. Nobody confirms public posts, so there's no way to tell who got it."
                b.state == MsgState.NOT_OPTED_IN -> "The SMS gateway got this text but didn't pass it on, because the phone's owner hasn't opted in at aprs.wiki."
                phone -> "Texts with phones always go through an internet gateway."
                !b.outgoing && route == Route.RF -> "This text arrived with no sign of the internet."
                !b.outgoing && route == Route.INTERNET -> "This text came through an internet gateway" + (b.messages.firstNotNullOfOrNull { it.gateway }?.let { " ($it)" } ?: "") + "."
                !b.outgoing -> "A gateway passed this text on without saying where it came from."
                route == Route.RF -> "The other station's confirmation came back with no sign of the internet."
                route == Route.INTERNET -> "The other station's confirmation came back through an internet gateway" + (b.messages.firstNotNullOfOrNull { it.gateway }?.let { " ($it)" } ?: "") + "."
                b.state == MsgState.DELIVERED -> "The confirmation came through a gateway that didn't say where it came from."
                else -> "No confirmation has come back yet."
            })
            if (!phone && !post) Hint("RF means no sign of the internet was found. It isn't proof." + if (b.outgoing) " For someone using a different app, this describes their confirmation, not your text." else "")
            if (config.showRepeaters) { HorizontalDivider(); Repeaters(engine, b, packets.filter { !it.sent }.mapNotNull { p -> Ax25Frame.decode(p.bytes)?.let(Provenance::read) }) }
            HorizontalDivider()
            Text("Packets", style = MaterialTheme.typography.titleMedium)
            if (packets.isEmpty()) Hint("None yet")
            for (p in packets) Column {
                Hint((if (p.sent) "Sent" else "Heard") + " " + android.text.format.DateFormat.format("MMM d, HH:mm:ss", p.at) + (p.route?.let { " · " + when (it) { Route.RF -> "RF"; Route.INTERNET -> "Internet"; Route.UNKNOWN -> "Not known" } } ?: ""))
                Text(Ax25Frame.decode(p.bytes)?.toTnc2() ?: "(unreadable)", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** The way each copy came, as a chain of stations. [heard]: what the radio picked up for this text. */
@Composable
private fun Repeaters(engine: Engine, b: Bubble, heard: List<Heard>) {
    Text("Repeaters", style = MaterialTheme.typography.titleMedium)
    val (mine, theirs) = heard.partition { b.outgoing && (it.data as? AprsData.Message)?.addressee.equals(b.first.addressee, true) }
    if (b.outgoing) {
        Text("Your text", fontWeight = FontWeight.SemiBold)
        val routes = mine.map(Trace::ours).distinct()
        routes.forEach { Text(it) }
        Hint(if (routes.isEmpty()) "Your radio didn't hear a repeater send it on. One may still have."
            else "These are the repeaters your radio heard. Others farther away may have passed it on too.")
    }
    if (!b.outgoing || !b.first.public) {
        if (b.outgoing) Text(if (SmsGateway.isPhone(b.first.peer)) "The SMS gateway's answer" else "Their confirmation", fontWeight = FontWeight.SemiBold)
        val routes = theirs.map(Trace::toUs).distinct()
        routes.forEach { Text(it) }
        if (routes.isEmpty()) Hint("None yet")
    }
    val calls = heard.flatMap(Trace::stations).distinct()
    val places by androidx.compose.runtime.produceState(emptyList<String>(), calls) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { calls.map { "$it · ${engine.stations.place(it)}" } }
    }
    if (places.isNotEmpty()) {
        Text("Where they are", fontWeight = FontWeight.SemiBold)
        places.forEach { Text(it) }
        Hint("From what each station announces by radio. The app doesn't look anything up.")
    }
}
