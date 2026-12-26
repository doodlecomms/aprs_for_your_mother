package app.aprstext.ui

import android.text.format.DateUtils
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.LightMode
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
import androidx.compose.ui.draw.clip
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
                val dark = config.dark ?: isSystemInDarkTheme()
                IconButton({ engine.settings.update { it.copy(dark = !dark) } }) {
                    Icon(if (dark) Icons.Filled.LightMode else Icons.Filled.DarkMode, if (dark) "Switch to light mode" else "Switch to dark mode")
                }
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
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(name + if (Calls.blockKey(m.peer) in config.blocked) " · blocked" else if (m.peer in config.muted) " · muted" else "", modifier = Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium, fontWeight = if (n > 0) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Kind(m.peer)
                            }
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

/** "Radio" or "Cell phone", beside a name. */
@Composable
private fun Kind(peer: String) {
    val kind = kindOf(peer) ?: return
    val phone = SmsGateway.isPhone(peer)
    Surface(Modifier.padding(start = 8.dp), shape = RoundedCornerShape(6.dp), color = if (phone) smsGreen else MaterialTheme.colorScheme.primary, contentColor = if (phone) Color.White else MaterialTheme.colorScheme.onPrimary) {
        Text(kind, Modifier.padding(horizontal = 7.dp, vertical = 2.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

private val smsGreen = Color(0xFF1E7B3C)
private val deliveredGreen = Color(0xFF2E9E4F)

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
            Text(s.text + (if (c.current.mhz in s.text) "" else " · ${c.current.mhz}") + if (c.digipeater != "off" && s.link == Link.READY) " · digipeater on" else "", Modifier.weight(1f).padding(start = 10.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(if (s.link == Link.OFF) "Connect" else "Radio", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun ChatScreen(engine: Engine, peer: String, back: () -> Unit, chat: (String) -> Unit, swap: (String) -> Unit, route: (List<Long>) -> Unit) {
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
    var adding by remember { mutableStateOf(false) }
    val ways = waysTo(peer, contacts)
    var asking by rememberSaveable(peer) { mutableStateOf(false) }
    fun send() { val t = text; scope.launch { if (engine.send(peer, t)) text = "" } }
    var deleting by remember { mutableStateOf(false) }
    var blocking by remember { mutableStateOf<String?>(null) }

    LifecycleResumeEffect(peer) {
        engine.openPeer = peer
        RadioService.clear(ctx, peer)
        onPauseOrDispose { engine.openPeer = null }
    }
    LaunchedEffect(rows?.size) { if (rows?.any { !it.read } == true) engine.markRead(peer) }
    LaunchedEffect(bubbles.size) { if (bubbles.isNotEmpty()) scroll.animateScrollToItem(0) }

    Page(nameOf(peer, contacts), back, if (public) "Everyone in range · ${config.current.title}" else if (phone) "Cell phone · ${SmsGateway.show(peer)} · uses the internet" else if (gateway) "Messages from the gateway itself" else if (contacts.any { it.key == peer }) "Radio · $peer" else "Radio", actions = {
        IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
        DropdownMenu(menu, { menu = false }) {
            if (!gateway) DropdownMenuItem({ Text(if (peer in config.muted) "Unmute" else "Mute") }, { menu = false; engine.mute(peer, peer !in config.muted) })
            if (!gateway && !public) DropdownMenuItem({ Text(if (blocked) "Unblock" else "Block") }, { menu = false; if (blocked) engine.block(peer, false) else blocking = peer })
            if (!gateway && !public) DropdownMenuItem({ Text(if (contacts.any { it.key == peer }) "Rename contact" else "Add to contacts") }, { menu = false; naming = true })
            if (contacts.any { it.key == peer } && ways.none { SmsGateway.isPhone(it) != phone }) DropdownMenuItem({ Text(if (phone) "Add call sign" else "Add cell phone") }, { menu = false; adding = true })
            if (phone || gateway) DropdownMenuItem({ Text("Check for replies") }, { menu = false; engine.checkReplies() })
            DropdownMenuItem({ Text("Delete conversation") }, { menu = false; deleting = true })
        }
    }) { pad ->
        Column(Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize()) {
            if (ways.size > 1) Ways(engine, ways, peer, Modifier.padding(horizontal = 12.dp, vertical = 6.dp), pick = swap)
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), scroll, reverseLayout = true, contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom)) {
                val refused = phone && bubbles.lastOrNull()?.state == MsgState.NOT_OPTED_IN
                if (refused) item("refused") { OptInCard(config.call) }
                items(bubbles.reversed(), key = { it.first.id }) { b ->
                    Column {
                        b.first.from?.let { f -> Sender(nameOf(f, contacts), { chat(f) }) { blocking = f } }
                        b.first.sentTo?.let { Hint("Sent to $it. This app is ${config.call}") }
                        BubbleView(engine, b, phone) { route(b.messages.map { it.id }) }
                        if (b === bubbles.last()) Calls.missingNumber(peer, bubbles.flatMap { it.messages })?.let {
                            Hint("They may have it. If they use another app, start a new chat with their exact number, such as $it.")
                        }
                    }
                }
                if (public) item("about") {
                    Hint("Anyone on this frequency can read and answer. Posts go out once and nobody confirms them." +
                        if (config.current.aprs) " On ${config.current.mhz} digipeaters repeat each one over a wide area, so use it sparingly." else "")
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
                if (phone && !config.current.aprs) Hint("Texts to phones wait until the radio is on 144.390, the APRS network.", warn = true)
                Composer(text, { text = it }, peer) {
                    if (public || peer in config.confirmed) send() else asking = true
                }
            }
        }
    }
    if (asking) SendDialog(peer, nameOf(peer, contacts), { asking = false }) { always ->
        asking = false
        if (always) engine.settings.update { it.copy(confirmed = it.confirmed + peer) }
        send()
    }
    blocking?.let { who ->
        val sms = SmsGateway.isPhone(who)
        AlertDialog({ blocking = null }, { TextButton({ engine.block(who, true); blocking = null }) { Text("Block") } }, dismissButton = { TextButton({ blocking = null }) { Text("Cancel") } },
            title = { Text("Block ${nameOf(Calls.blockKey(who), contacts)}?") },
            text = { Text((if (sms) "You won't see their texts here." else "You won't see messages from ${Calls.blockKey(who)} under any number, in private or in Public, and the app won't confirm them.") + " They aren't told. You can unblock them in Settings.") })
    }
    if (naming) NameDialog(contacts.firstOrNull { it.key == peer }?.name ?: "", { naming = false }) { engine.saveContact(ways, it); naming = false }
    if (adding) AddWayDialog(engine, nameOf(peer, contacts), !phone) { adding = false }
    if (deleting) AlertDialog({ deleting = false }, { TextButton({ deleting = false; engine.deleteConversation(peer); back() }) { Text("Delete") } },
        dismissButton = { TextButton({ deleting = false }) { Text("Cancel") } }, title = { Text("Delete this conversation?") }, text = { Text("Messages still waiting to go out won't be sent. This can't be undone.") })
}

/** Says where a text is about to go before it goes. */
@Composable
private fun SendDialog(peer: String, name: String, close: () -> Unit, send: (Boolean) -> Unit) {
    val phone = SmsGateway.isPhone(peer)
    var always by rememberSaveable { mutableStateOf(true) }
    val at = if (phone) SmsGateway.show(peer) else peer
    AlertDialog(close, { Button({ send(always) }, colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = if (phone) smsGreen else MaterialTheme.colorScheme.primary, contentColor = if (phone) Color.White else MaterialTheme.colorScheme.onPrimary)) { Text(if (phone) "Send to cell phone" else "Send by radio") } },
        dismissButton = { TextButton(close) { Text("Cancel") } }, title = { Text(if (phone) "Send to a cell phone?" else "Send by radio?") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (name == at) at else "$name · $at", fontWeight = FontWeight.SemiBold)
                Text(if (phone) "This arrives as a text message on their phone. It goes out by radio, then a volunteer gateway passes it on over the internet."
                    else "This goes to their radio, not their cell phone. Their radio and app have to be on to get it.")
                Row(Modifier.fillMaxWidth().clickable { always = !always }, verticalAlignment = Alignment.CenterVertically) { androidx.compose.material3.Checkbox(always, { always = it }); Text("Don't ask again in this chat") }
            }
        })
}

/**
 * One tab for each way to reach a person, each its own conversation. The open one, [peer], is filled in; with none
 * open they are all buttons. [add] offers the way that's missing.
 */
@Composable
private fun Ways(engine: Engine, ways: List<String>, peer: String?, modifier: Modifier = Modifier, add: ((Boolean) -> Unit)? = null, pick: (String) -> Unit) {
    val unread by engine.dao.unread().collectAsStateWithLifecycle(emptyList())
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (w in ways) {
            val phone = SmsGateway.isPhone(w)
            val on = peer == null || w == peer
            val n = unread.firstOrNull { it.peer == w }?.n ?: 0
            WayButton(kindOf(w).orEmpty() + if (n > 0) " · $n new" else "", if (phone) SmsGateway.show(w) else w,
                if (!on) MaterialTheme.colorScheme.surfaceContainerHigh else if (phone) smsGreen else MaterialTheme.colorScheme.primary,
                if (!on) MaterialTheme.colorScheme.onSurface else if (phone) Color.White else MaterialTheme.colorScheme.onPrimary, Modifier.weight(1f)) { if (w != peer) pick(w) }
        }
        if (add != null && ways.map(SmsGateway::isPhone).distinct().size == 1) {
            val phone = !SmsGateway.isPhone(ways.first())
            WayButton(if (phone) "Add cell phone" else "Add call sign", if (phone) "To text their phone" else "To reach their radio",
                MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurface, Modifier.weight(1f)) { add(phone) }
        }
    }
}

@Composable
private fun WayButton(title: String, detail: String, fill: Color, ink: Color, modifier: Modifier, click: () -> Unit) =
    Surface(click, modifier, shape = RoundedCornerShape(12.dp), color = fill, contentColor = ink) {
        Column(Modifier.padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(detail, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }

private const val OPT_IN = "Before texts can reach that phone, its owner has to opt in at aprs.wiki. The chat has the link and an invite to copy."

/** Gives a contact their other way to be reached. */
@Composable
private fun AddWayDialog(engine: Engine, name: String, phone: Boolean, close: () -> Unit) {
    val config by engine.settings.config.collectAsStateWithLifecycle()
    var to by rememberSaveable { mutableStateOf("") }
    var other by rememberSaveable { mutableStateOf(false) }
    val key = keyOf(to, other)?.takeIf { SmsGateway.isPhone(it) == phone }
    AlertDialog(close, { TextButton({ engine.saveContact(listOf(key!!), name); close() }, enabled = key != null) { Text("Save") } }, dismissButton = { TextButton(close) { Text("Cancel") } }, modifier = Modifier.imePadding(), properties = androidx.compose.ui.window.DialogProperties(decorFitsSystemWindows = false), 
        title = { Text(if (phone) "Cell phone for $name" else "Call sign for $name") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ToField(to, phone) { to = it }
                if (phone) Hint(OPT_IN) else WhichApp(to, other) { other = it }
            }
        })
}

@Composable
private fun ToField(to: String, phone: Boolean, set: (String) -> Unit) = OutlinedTextField(to, { set(it.take(20)) }, Modifier.fillMaxWidth(), label = { Text(if (phone) "Cell phone number" else "Call sign") }, singleLine = true,
    isError = to.isNotBlank() && !phone && SmsGateway.peer(to) != null,
    keyboardOptions = KeyboardOptions(if (phone) KeyboardCapitalization.None else KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = if (phone) androidx.compose.ui.text.input.KeyboardType.Phone else androidx.compose.ui.text.input.KeyboardType.Text))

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
        OutlinedTextField(text, change, Modifier.weight(1f), placeholder = { Text(if (peer == PublicChat.KEY) "Message everyone" else if (SmsGateway.isPhone(peer)) "Text to their cell phone" else "Message by radio") }, maxLines = 5, shape = RoundedCornerShape(24.dp),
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

/** Tap for how it travelled ([open]), press and hold to copy the words. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun BubbleView(engine: Engine, b: Bubble, phone: Boolean, open: () -> Unit) {
    val mine = b.outgoing
    val bad = b.state == MsgState.FAILED || b.state == MsgState.REJECTED || b.state == MsgState.NOT_OPTED_IN
    val fill = if (!mine) MaterialTheme.colorScheme.surfaceContainerHigh else if (phone) smsGreen else MaterialTheme.colorScheme.primary
    val ink = if (!mine) MaterialTheme.colorScheme.onSurface else if (phone) Color.White else MaterialTheme.colorScheme.onPrimary
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
        val ctx = LocalContext.current
        val shape = RoundedCornerShape(20.dp)
        var menu by remember { mutableStateOf(false) }
        Box(Modifier.padding(start = if (mine) 48.dp else 0.dp, end = if (mine) 0.dp else 48.dp)) {
            Surface(shape = shape, color = fill, contentColor = ink, modifier = Modifier.widthIn(max = 420.dp).clip(shape)
                .combinedClickable(onLongClickLabel = "Copy", onLongClick = { menu = true }, onClick = open)) {
                Text(b.text, Modifier.padding(horizontal = 14.dp, vertical = 9.dp))
            }
            DropdownMenu(menu, { menu = false }) { DropdownMenuItem({ Text("Copy") }, { menu = false; copy(ctx, b.text) }) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Only when their radio confirmed it by RF: a gateway accepting a text says nothing about the phone.
            if (mine && !phone && b.state == MsgState.DELIVERED && b.route == Route.RF) Icon(Icons.Filled.CheckCircle, null, Modifier.padding(top = 2.dp).size(28.dp), tint = deliveredGreen)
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
        Choices(listOf(false to "This app", true to "Another app"), other, set)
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
            items(people(contacts).filter { p -> to.isBlank() || p.any { it.name.contains(to.trim(), true) || it.key.contains(to.trim(), true) } }, key = { it.first().key }) { p -> PersonRow(engine, p, open = open) }
        }
    }
}

/** One entry per person: contacts saved under one name, radio first. */
private fun people(contacts: List<app.aprstext.data.Contact>) = contacts.groupBy { it.name.lowercase() }.values.map { p -> p.sortedBy { SmsGateway.isPhone(it.key) } }

@Composable
private fun PersonRow(engine: Engine, person: List<app.aprstext.data.Contact>, add: ((Boolean) -> Unit)? = null, menu: @Composable () -> Unit = {}, open: (String) -> Unit) {
    val name = person.first().name
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape), Alignment.Center) {
                Text((name.firstOrNull { it.isLetterOrDigit() } ?: '#').uppercase(), color = MaterialTheme.colorScheme.onSecondaryContainer, fontWeight = FontWeight.Bold)
            }
            Text(name, Modifier.weight(1f).padding(start = 14.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            menu()
        }
        Ways(engine, person.map { it.key }, null, add = add, pick = open)
    }
}

@Composable
fun ContactsScreen(engine: Engine, back: () -> Unit, open: (String) -> Unit) {
    val contacts by engine.dao.contacts().collectAsStateWithLifecycle(null)
    val config by engine.settings.config.collectAsStateWithLifecycle()
    var adding by rememberSaveable { mutableStateOf(false) }
    /** Whose other way is being added, and whether it's a phone. */
    var extra by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var renaming by remember { mutableStateOf<List<app.aprstext.data.Contact>?>(null) }
    Page("Contacts", back, actions = { TextButton({ adding = true }) { Text("Add") } }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize().padding(horizontal = 16.dp)) {
            if (contacts?.isEmpty() == true) item { Hint("Add a ham by call sign, or anyone else by phone number.") }
            items(people(contacts.orEmpty()), key = { it.first().key }) { p ->
                PersonRow(engine, p, add = { extra = p.first().name to it }, menu = {
                    Box {
                        var menu by remember { mutableStateOf(false) }
                        IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "More for ${p.first().name}") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Rename") }, { menu = false; renaming = p })
                            if (p.size > 1) for (c in p) DropdownMenuItem({ Text("Remove " + if (SmsGateway.isPhone(c.key)) SmsGateway.show(c.key) else c.key) }, { menu = false; engine.deleteContact(c.key) })
                            DropdownMenuItem({ Text("Remove contact") }, { menu = false; p.forEach { engine.deleteContact(it.key) } })
                        }
                    }
                }, open = open)
                HorizontalDivider()
            }
        }
    }
    renaming?.let { p -> NameDialog(p.first().name, { renaming = null }) { engine.saveContact(p.map { c -> c.key }, it); renaming = null } }
    extra?.let { (name, phone) -> AddWayDialog(engine, name, phone) { extra = null } }
    if (adding) {
        var name by rememberSaveable { mutableStateOf("") }
        var call by rememberSaveable { mutableStateOf("") }
        var number by rememberSaveable { mutableStateOf("") }
        var other by rememberSaveable { mutableStateOf(false) }
        val radio = keyOf(call, other)?.takeIf { !SmsGateway.isPhone(it) }
        val phone = SmsGateway.peer(number)
        val ok = name.isNotBlank() && (radio != null || phone != null) && (call.isBlank() || radio != null) && (number.isBlank() || phone != null)
        AlertDialog({ adding = false }, { TextButton({ engine.saveContact(listOfNotNull(radio, phone), name.trim()); adding = false }, enabled = ok) { Text("Save") } },
            dismissButton = { TextButton({ adding = false }) { Text("Cancel") } }, modifier = Modifier.imePadding(), properties = androidx.compose.ui.window.DialogProperties(decorFitsSystemWindows = false), title = { Text("New contact") }, text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words))
                    ToField(call, false) { call = it }
                    WhichApp(call, other) { other = it }
                    ToField(number, true) { number = it }
                    Hint("Fill in either one, or both.")
                    if (phone != null) Hint(OPT_IN)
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
                !b.outgoing && b.messages.none { it.gateway != null } -> "This text mentions the internet in a way that doesn't show whether it was used."
                !b.outgoing -> "A gateway passed this text on without saying where it came from."
                route == Route.RF -> "The other station's confirmation came back with no sign of the internet."
                route == Route.INTERNET -> "The other station's confirmation came back through an internet gateway" + (b.messages.firstNotNullOfOrNull { it.gateway }?.let { " ($it)" } ?: "") + "."
                b.state == MsgState.DELIVERED && b.messages.none { it.gateway != null } -> "The confirmation mentions the internet in a way that doesn't show whether it was used."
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
    val calls = heard.flatMap(Trace::stations).distinct()
    val spots = calls.mapNotNull { c -> engine.stations.at(c)?.let { c to Spot(it.first, it.second, engine.stations.approximate(c)) } }.toMap()
    val (mine, theirs) = heard.partition { b.outgoing && (it.data as? AprsData.Message)?.addressee.equals(b.first.addressee, true) }
    if (b.outgoing) {
        Text("Your text", fontWeight = FontWeight.SemiBold)
        val routes = mine.map(Trace::ours).distinct()
        routes.forEach { Chain(it, spots) }
        Hint(if (routes.isEmpty()) "Your radio didn't hear a repeater send it on. One may still have."
            else "These are the repeaters your radio heard. Others farther away may have passed it on too.")
    }
    if (!b.outgoing || !b.first.public) {
        if (b.outgoing) Text(if (SmsGateway.isPhone(b.first.peer)) "The SMS gateway's answer" else "Their confirmation", fontWeight = FontWeight.SemiBold)
        val routes = theirs.map(Trace::toUs).distinct()
        routes.forEach { Chain(it, spots) }
        if (routes.isEmpty()) Hint("None yet")
    }
    val places by androidx.compose.runtime.produceState(emptyList<String>(), calls) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { calls.map { "$it · ${engine.stations.place(it)}" + if (engine.stations.approximate(it)) " · approximate" else "" } }
    }
    if (places.isNotEmpty()) {
        Text("Where they are", fontWeight = FontWeight.SemiBold)
        places.forEach { Chain(it, spots) }
        Hint("From what each station last announced by radio. The app doesn't look anything up." + if (spots.isNotEmpty()) " Tap an underlined one to open its spot in your phone's map app." else "")
        if (calls.any(engine.stations::approximate)) Hint("Approximate: the station left the last digits off its position, so the spot on the map can be off by a mile or so.")
    }
}

/** [text] with every call sign in [spots] made a link that hands its position to the phone's map app. */
@Composable
private fun Chain(text: String, spots: Map<String, Spot>) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val style = androidx.compose.ui.text.TextLinkStyles(androidx.compose.ui.text.SpanStyle(MaterialTheme.colorScheme.primary, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline))
    Text(androidx.compose.ui.text.buildAnnotatedString {
        var from = 0
        for (m in CALL.findAll(text)) spots[m.value]?.let { at ->
            append(text.substring(from, m.range.first)); from = m.range.last + 1
            pushLink(androidx.compose.ui.text.LinkAnnotation.Clickable(m.value, style) { openMap(ctx, m.value, at) })
            append(m.value); pop()
        }
        append(text.substring(from))
    }, Modifier.padding(vertical = 4.dp))
}

private class Spot(val lat: Double, val lon: Double, val approximate: Boolean)

private val CALL = Regex("[A-Z0-9]+(-[A-Z0-9]+)?")

private fun openMap(ctx: android.content.Context, call: String, at: Spot) {
    val spot = String.format(java.util.Locale.US, "%.5f,%.5f", at.lat, at.lon)
    val uri = android.net.Uri.parse("geo:$spot?q=" + android.net.Uri.encode("$spot($call${if (at.approximate) ", approximate" else ""})"))
    try { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri)) }
    catch (_: android.content.ActivityNotFoundException) { android.widget.Toast.makeText(ctx, "No map app on this phone. It's at $spot", android.widget.Toast.LENGTH_LONG).show() }
}
