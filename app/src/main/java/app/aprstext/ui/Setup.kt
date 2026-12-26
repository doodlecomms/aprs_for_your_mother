package app.aprstext.ui

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aprstext.BuildConfig
import app.aprstext.data.Config
import app.aprstext.data.Preset
import app.aprstext.data.RadioKind
import app.aprstext.radio.Engine
import app.aprstext.radio.Link
import app.aprstext.radio.RadioService
import com.michael.aprs.core.Aprs
import com.michael.aprs.core.Calls
import com.michael.aprs.core.RadioChannel
import io.github.x0rro.xara.HamlibModels
import io.github.x0rro.xara.RadioModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private fun has(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

@Composable
private fun Toggle(label: String, on: Boolean, set: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().clickable { set(!on) }, verticalAlignment = Alignment.CenterVertically) {
    Text(label, Modifier.weight(1f)); Switch(on, set)
}

@Composable
fun RadioScreen(engine: Engine, back: () -> Unit) {
    val ctx = LocalContext.current
    val c by engine.settings.config.collectAsStateWithLifecycle()
    val s by engine.status.collectAsStateWithLifecycle()
    val on = s.link != Link.OFF
    var picking by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf<String?>(null) }

    val needed = when (c.kind) {
        RadioKind.UVPRO -> listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        RadioKind.DIGIRIG -> listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT)
        RadioKind.DEMO -> listOf(Manifest.permission.BLUETOOTH_CONNECT)
    }
    val must = if (c.kind == RadioKind.DIGIRIG) Manifest.permission.RECORD_AUDIO else Manifest.permission.BLUETOOTH_CONNECT
    var then by remember { mutableStateOf<(() -> Unit)?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (has(ctx, must)) { denied = null; then?.invoke() }
        else denied = if (c.kind == RadioKind.DIGIRIG) "The radio comes in through a USB sound card, so Android needs the microphone permission to hear the radio." else "Android needs the nearby devices permission to reach the radio."
        then = null
    }
    fun allowed(f: () -> Unit) {
        val missing = (needed + Manifest.permission.POST_NOTIFICATIONS).filter { !has(ctx, it) }
        if (missing.isEmpty()) f() else { then = f; ask.launch(missing.toTypedArray()) }
    }

    Page("Radio", back, s.text) { pad ->
        Column(Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Section("Connection") {
                if (!on) Choices(buildList {
                    add(RadioKind.UVPRO to "UV-Pro (Bluetooth)"); add(RadioKind.DIGIRIG to "USB: DigiRig or radio")
                    if (BuildConfig.DEBUG) add(RadioKind.DEMO to "Pretend radio")
                }, c.kind) { k -> engine.settings.update { it.copy(kind = k) } }
                when (c.kind) {
                    RadioKind.UVPRO -> UvProSettings(engine, on) { allowed { picking = true } }
                    RadioKind.DIGIRIG -> DigirigSettings(engine, on)
                    RadioKind.DEMO -> Hint("Nothing is transmitted. Text N0AAA for a radio reply, N0BBB for one through a gateway, N0CCC for no answer, or any phone number.")
                }
                denied?.let { Hint(it, warn = true) }
                val able = Aprs.isValidCall(c.call) && (c.kind != RadioKind.UVPRO || c.btAddress.isNotEmpty())
                if (on) OutlinedButton({ RadioService.stop(ctx) }) { Text("Disconnect") }
                else Button({ allowed { RadioService.start(ctx) } }, enabled = able) { Text("Connect") }
                if (!Aprs.isValidCall(c.call)) Hint("Set your call sign in Settings first.", warn = true)
            }
            Section("Frequency") { FrequencySettings(engine) }
            Section("Advanced") {
                var open by rememberSaveable { mutableStateOf(false) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Digipeater: " + when (c.digipeater) { "fillin" -> "Fill-in"; "wide" -> "Wide-area"; else -> "Off" }, Modifier.weight(1f))
                    TextButton({ open = !open }) { Text(if (open) "Done" else "Change") }
                }
                Hint("Turn your station into a fill-in or wide-area digipeater to extend coverage when it's needed.")
                if (open) {
                    Choices(listOf("off" to "Off", "fillin" to "Fill-in", "wide" to "Wide-area"), c.digipeater) { v -> engine.settings.update { it.copy(digipeater = v) } }
                    when (c.digipeater) {
                        "fillin" -> Hint("Repeats packets that ask for a nearby helper (WIDE1-1). Good for a home or field station.")
                        "wide" -> Hint("Also repeats wide-area requests (WIDE2). Only for a well-placed station covering a gap: elsewhere it adds traffic for everyone.")
                    }
                }
                if (c.digipeater != "off") {
                    val n by engine.relayed.collectAsStateWithLifecycle()
                    Hint("While connected, your radio transmits by itself under your call sign, on ${c.current.mhz} MHz. Stay in control of it.", warn = true)
                    Text("Repeated since connecting: $n")
                }
            }
        }
    }
    if (picking) DevicePicker({ picking = false }) { name, address -> engine.settings.update { it.copy(btName = name, btAddress = address) }; picking = false }
}

@Composable
private fun UvProSettings(engine: Engine, on: Boolean, pick: () -> Unit) {
    val c by engine.settings.config.collectAsStateWithLifecycle()
    val u by engine.uvpro.collectAsStateWithLifecycle()
    var more by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(c.btName.ifEmpty { "No radio chosen" }, Modifier.weight(1f)); if (!on) TextButton(pick) { Text(if (c.btAddress.isEmpty()) "Choose" else "Change") }
    }
    u?.let { x ->
        x.battery?.let { Hint("Battery $it%") }
        if (x.beacon?.shareLocation == true) Hint("The radio is set to send its own position beacons. They carry no internet block. Turn them off in the radio's menu if you don't want them.", warn = true)
    }
    val groups = u?.dev?.regionCount?.coerceAtLeast(1) ?: 6
    val channels = u?.dev?.channelCount?.coerceAtLeast(1) ?: 30
    val place = "group ${minOf(c.group, groups - 1) + 1}, channel ${minOf(c.channel, channels - 1) + 1}"
    u?.taken?.let { t ->
        Hint("On the radio, $place already holds ${t.label}. The app needs one channel for ${c.current.mhz}.", warn = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ engine.useChannel(replace = true) }) { Text("Replace it") }
            OutlinedButton({ choosing = true }) { Text("Choose another") }
        }
    }
    if (!c.kiss && c.autoTune && u?.current != null && u?.taken == null && u?.hz != c.current.hz)
        OutlinedButton({ engine.useChannel() }) { Text("Set the radio to ${c.current.mhz}") }
    TextButton({ more = !more }) { Text(if (more) "Hide advanced settings" else "Advanced settings") }
    if (more) {
        if (!c.kiss) {
            Toggle("Let the app set the radio's frequency", c.autoTune) { v -> engine.settings.update { it.copy(autoTune = v) }; engine.retune() }
            if (c.autoTune) Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Channel saved on the radio")
                    Hint(place.replaceFirstChar { it.uppercase() } + ", named ${c.current.radioName}")
                }
                TextButton({ choosing = true }) { Text("Change") }
            }
        }
        if (!on) {
            Choices(listOf(true to "Bluetooth LE", false to "Bluetooth Classic"), c.ble) { v -> engine.settings.update { it.copy(ble = v) } }
            Choices(listOf(false to "Radio's own protocol", true to "KISS TNC"), c.kiss) { v -> engine.settings.update { it.copy(kiss = v) } }
            Hint(if (c.kiss) "For other Bluetooth TNCs, or a UV-Pro with its KISS TNC on. The app can't see or set the frequency this way." else "Turn the radio's KISS TNC off for this.")
        }
    }
    if (choosing) ChannelPicker(groups, channels, minOf(c.group, groups - 1), minOf(c.channel, channels - 1), { choosing = false }) { g, ch ->
        choosing = false
        engine.settings.update { it.copy(group = g, channel = ch) }
        engine.useChannel()
    }
}

/** Where on the radio to keep the app's channel. Everything counts from 0 here and from 1 on screen. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ChannelPicker(groups: Int, channels: Int, group: Int, channel: Int, close: () -> Unit, done: (Int, Int) -> Unit) {
    var g by rememberSaveable { mutableStateOf(group) }
    var ch by rememberSaveable { mutableStateOf(channel) }
    AlertDialog(close, { TextButton({ done(g, ch) }) { Text("Use group ${g + 1}, channel ${ch + 1}") } }, dismissButton = { TextButton(close) { Text("Cancel") } },
        title = { Text("Channel saved on the radio") }, text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Hint("If the channel is already in use, the app asks before replacing it.")
                Text("Group", style = MaterialTheme.typography.titleSmall)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { repeat(groups) { i -> androidx.compose.material3.FilterChip(g == i, { g = i }, { Text("${i + 1}") }) } }
                Text("Channel", style = MaterialTheme.typography.titleSmall)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { repeat(channels) { i -> androidx.compose.material3.FilterChip(ch == i, { ch = i }, { Text("${i + 1}") }) } }
            }
        })
}

@Composable
private fun PickRow(label: String, on: Boolean, click: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = click).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    RadioButton(on, click); Text(label)
}

@Composable
private fun DigirigSettings(engine: Engine, on: Boolean) {
    val ctx = LocalContext.current
    val c by engine.settings.config.collectAsStateWithLifecycle()
    var models by remember { mutableStateOf<List<RadioModel>?>(null) }
    var picking by remember { mutableStateOf(false) }
    Hint("Works with the standard DigiRig, the DigiRig Lite, and radios with their own USB sound card, such as the IC-705. The app tells the DigiRigs apart by itself.")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(if (c.catModel == 0) "No CAT" else c.catName); Hint(if (c.catModel == 0) "Set the frequency and FM on the radio yourself" else "CAT at ${c.catBaud} baud sets the frequency") }
        if (!on) TextButton({ picking = true }) { Text("Change") }
    }
    if (!on && c.catModel != 0) Choices(listOf(4800, 9600, 19200, 38400, 57600, 115200).map { it to "$it" }, c.catBaud) { v -> engine.settings.update { it.copy(catBaud = v) } }
    if (!on && c.catModel != 0) {
        Toggle("Key the radio over CAT", c.catPtt) { v -> engine.settings.update { it.copy(catPtt = v) } }
        Hint(if (c.catPtt) "For a radio plugged straight into the phone, with no DigiRig" else "Keys through the DigiRig")
    }
    if (on) {
        var level by remember { mutableFloatStateOf(0f) }
        LaunchedEffect(Unit) { while (true) { level = engine.inputLevel; delay(200) } }
        Text("Sound from the radio"); LinearProgressIndicator({ level.coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
        val am = ctx.getSystemService(AudioManager::class.java)
        Hint("Aim for the middle on a strong packet. The phone's media volume also sets how loud you transmit: it's at ${am.getStreamVolume(AudioManager.STREAM_MUSIC)} of ${am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}.")
    } else {
        Text("Transmit level ${(c.txLevel * 100).toInt()}%")
        Slider(c.txLevel, { v -> engine.settings.update { it.copy(txLevel = v) } }, valueRange = 0.05f..1f)
        Text("Delay after keying ${c.txDelayMs} ms")
        Slider(c.txDelayMs.toFloat(), { v -> engine.settings.update { it.copy(txDelayMs = (v / 50).toInt() * 50) } }, valueRange = 100f..800f)
    }
    if (picking) {
        var find by rememberSaveable { mutableStateOf("") }
        LaunchedEffect(Unit) { models = withContext(Dispatchers.IO) { runCatching { HamlibModels.offered(false) }.getOrNull() ?: emptyList() } }
        AlertDialog({ picking = false }, { TextButton({ picking = false }) { Text("Close") } }, title = { Text("Radio on the CAT cable") }, text = {
            Column {
                OutlinedTextField(find, { find = it }, label = { Text("Search") }, singleLine = true)
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    item { PickRow("No CAT", c.catModel == 0) { engine.settings.update { it.copy(catModel = 0, catName = "") }; picking = false } }
                    items(models.orEmpty().filter { it.title.contains(find.trim(), true) }, key = { it.id }) { m ->
                        PickRow(m.title, c.catModel == m.id) {
                            engine.settings.update { it.copy(catModel = m.id, catName = m.title, catBaud = HamlibModels.baudFor(m.id, it.catBaud), catPtt = HamlibModels.hasOwnSound(m.id)) }; picking = false
                        }
                    }
                }
            }
        })
    }
}

@Composable
private fun FrequencySettings(engine: Engine) {
    val c by engine.settings.config.collectAsStateWithLifecycle()
    var adding by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    fun about(p: Preset) = if (p.aprs) "APRS network, through digipeaters" else if (p.network) "Through your own digipeater, if one is in range" else "Direct, station to station"
    if (!choosing) Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(c.current.title, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold); Hint(about(c.current)) }
        TextButton({ choosing = true }) { Text("Change") }
    } else {
        c.presets.forEachIndexed { i, p ->
            fun use() { engine.choosePreset(i); choosing = false }
            Row(Modifier.fillMaxWidth().clickable { use() }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(c.preset == i, { use() })
                Column(Modifier.weight(1f)) { Text(p.title); Hint(about(p)) }
                if (i >= Config.DEFAULTS.size) TextButton({
                    engine.settings.update { x -> x.copy(presets = x.presets.filterIndexed { k, _ -> k != i }, preset = when { x.preset == i -> 0; x.preset > i -> x.preset - 1; else -> x.preset }) }
                    if (c.preset == i) engine.retune()
                }) { Text("Remove") }
            }
        }
        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            TextButton({ adding = true }) { Text("Add a frequency") }
            TextButton({ choosing = false }) { Text("Done") }
        }
    }
    if (adding) {
        var name by rememberSaveable { mutableStateOf("") }
        var f by rememberSaveable { mutableStateOf("") }
        var net by rememberSaveable { mutableStateOf(false) }
        val hz = f.toBigDecimalOrNull()?.movePointRight(6)?.toLong()?.takeIf { it in 28_000_000..1_300_000_000L }
        val picked = Config.SIMPLEX.firstOrNull { it.hz == hz }
        AlertDialog({ adding = false }, { TextButton({ engine.settings.update { it.copy(presets = it.presets + Preset(name.trim(), hz!!, net)) }; engine.choosePreset(engine.config.presets.lastIndex); adding = false; choosing = false }, enabled = hz != null && name.isNotBlank()) { Text("Save and use") } },
            dismissButton = { TextButton({ adding = false }) { Text("Cancel") } }, modifier = Modifier.imePadding(), properties = androidx.compose.ui.window.DialogProperties(decorFitsSystemWindows = false), title = { Text("New frequency") }, text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val ready = Config.SIMPLEX.filter { s -> c.presets.none { it.hz == s.hz } }
                    if (ready.isNotEmpty()) {
                        Text("Simplex, radio to radio")
                        Choices<Preset?>(ready.map { it to it.mhz }, picked) { p -> p?.let { name = it.name; f = it.mhz; net = false } }
                        Hint("Or type your own:")
                    }
                    OutlinedTextField(name, { name = it.take(20) }, label = { Text("Name") }, singleLine = true)
                    OutlinedTextField(f, { f = it }, label = { Text("MHz") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    Toggle("Ask digipeaters to repeat", net) { net = it }
                    Hint(if (net) "For when you run your own digipeater on this frequency. Everyone texting through it needs this on." else "Off: texts go straight from radio to radio.")
                    Hint("Both stations need the same frequency. Choose one your licence allows, away from repeaters, and listen first. Texts to cell phones only go out on 144.390.")
                }
            })
    }
}

/** Paired radios first, then Bluetooth LE ones nearby. */
@SuppressLint("MissingPermission")
@Composable
private fun DevicePicker(close: () -> Unit, pick: (String, String) -> Unit) {
    val ctx = LocalContext.current
    val adapter = remember { ctx.getSystemService(BluetoothManager::class.java)?.adapter }
    val paired = remember { runCatching { adapter?.bondedDevices.orEmpty().map { (it.name ?: it.address) to it.address } }.getOrDefault(emptyList()).sortedBy { it.first } }
    val near = remember { mutableStateMapOf<String, String>() }
    DisposableEffect(Unit) {
        val cb = object : ScanCallback() {
            override fun onScanResult(t: Int, r: ScanResult) { val n = r.scanRecord?.deviceName ?: return; if (paired.none { it.second == r.device.address }) near[r.device.address] = n }
        }
        val scanner = adapter?.bluetoothLeScanner
        if (has(ctx, Manifest.permission.BLUETOOTH_SCAN)) runCatching { scanner?.startScan(cb) }
        onDispose { runCatching { scanner?.stopScan(cb) } }
    }
    AlertDialog(close, { TextButton(close) { Text("Close") } }, title = { Text("Choose your radio") }, text = {
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            if (adapter?.isEnabled != true) item { Hint("Bluetooth is off.", warn = true) }
            item { Text("Paired", style = MaterialTheme.typography.titleSmall) }
            items(paired, key = { "p" + it.second }) { (n, a) -> Text(n, Modifier.fillMaxWidth().clickable { pick(n, a) }.padding(vertical = 12.dp)) }
            item { Text("Nearby (Bluetooth LE)", style = MaterialTheme.typography.titleSmall) }
            items(near.toList().sortedBy { it.second }, key = { "n" + it.first }) { (a, n) -> Text(n, Modifier.fillMaxWidth().clickable { pick(n, a) }.padding(vertical = 12.dp)) }
        }
    })
}

@Composable
fun SettingsScreen(engine: Engine, back: () -> Unit) {
    val ctx = LocalContext.current
    val c by engine.settings.config.collectAsStateWithLifecycle()
    val s by engine.status.collectAsStateWithLifecycle()
    var call by rememberSaveable { mutableStateOf(c.call) }
    var licensed by rememberSaveable { mutableStateOf(c.call.isNotEmpty()) }
    var showLog by rememberSaveable { mutableStateOf(false) }
    var licence by remember { mutableStateOf<String?>(null) }
    Page("Settings", back) { pad ->
        Column(Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Section("Your call sign") {
                OutlinedTextField(call, { call = it.uppercase().filter { x -> x.isLetterOrDigit() || x == '-' }.take(9) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Call sign") },
                    isError = call.isNotEmpty() && !Aprs.isValidCall(call), supportingText = { Text(if ('-' in call || !Aprs.isValidCall(call)) "Just your call sign. The app adds the number" else "You'll be on the air as ${Calls.withNumber(call, Calls.AUTO)}") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false))
                Row(Modifier.clickable { licensed = !licensed }, verticalAlignment = Alignment.CenterVertically) { Checkbox(licensed, { licensed = it }); Text("I hold an amateur radio licence for this call sign") }
                Button({ engine.setCall(call); call = engine.config.call }, enabled = licensed && Aprs.isValidCall(call) && call != c.call && s.link == Link.OFF) { Text(if (call == c.call && call.isNotEmpty()) "Saved" else "Save") }
                if (c.call.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Number: " + if (Calls.number(c.call) == 0) "none" else "${Calls.number(c.call)}")
                        Hint(if (Calls.number(c.call) == Calls.AUTO) "Everyone on this app gets ${Calls.AUTO}, so other users only need your call sign. From another app or radio, people text ${c.call}." else "Everyone on this app normally gets ${Calls.AUTO}. Other users can still reach you by call sign alone, but from another app or radio, people must text ${c.call}.")
                    }
                    Box {
                        var pick by remember { mutableStateOf(false) }
                        TextButton({ pick = true }, enabled = s.link == Link.OFF) { Text("Change") }
                        DropdownMenu(pick, { pick = false }) {
                            for (n in listOf(Calls.AUTO) + (0..15).filter { it != Calls.AUTO }) DropdownMenuItem({ Text(when (n) {
                                Calls.AUTO -> "$n · automatic"; 0 -> "None · main station"; 5 -> "5 · other phone apps"; 7 -> "7 · handheld radios"; 9 -> "9 · car radios"; 10 -> "10 · internet gateways"; 13 -> "13 · weather stations"; else -> "$n"
                            }) }, { pick = false; engine.setNumber(n); call = engine.config.call })
                        }
                    }
                }
                ClashNote(engine) {}
                if (s.link != Link.OFF) Hint("Disconnect the radio to change it.")
            }
            Section("Colors") {
                Choices<Boolean?>(listOf(null to "Same as phone", false to "Light", true to "Dark"), c.dark) { v -> engine.settings.update { it.copy(dark = v) } }
            }
            Section("Texts to phones") {
                Hint("Send to a phone number like any other contact. This is the only thing here that uses the internet: a volunteer gateway passes the text on. Your phone needs no signal.")
                OptInCard(c.call.ifEmpty { "your friend" })
                Hint("\"Accepted by the SMS gateway\" means the gateway has it, not that the phone does. Replies can get lost after a few hours: use Check for replies in the chat's menu. Never rely on it in an emergency.")
            }
            if (c.blocked.isNotEmpty()) Section("Blocked") {
                for (b in c.blocked.sorted()) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(nameOf(b, emptyList()), Modifier.weight(1f)); TextButton({ engine.block(b, false) }) { Text("Unblock") }
                }
            }
            Section("Staying off the internet") {
                Hint("The app has no internet permission, so it can't send anything that way. Every message and confirmation between radios also asks internet gateways to leave it alone (NOGATE). Gateways run by other people can ignore that.")
            }
            Section("Advanced") {
                Toggle("Show repeaters", c.showRepeaters) { v -> engine.settings.update { it.copy(showRepeaters = v) } }
                Hint("Tap a message to see which repeaters it went through, and whether any of the way was over the internet.")
                Toggle("Third repeat", c.thirdRepeat) { v -> engine.settings.update { it.copy(thirdRepeat = v) } }
                Hint("Asks digipeaters for three repeats instead of two. It adds traffic to a channel everyone shares, so save it for when texts aren't getting through. The other person needs it on too, or their confirmation may not make it back.")
            }
            Section("Radio log") {
                TextButton({ showLog = !showLog }) { Text(if (showLog) "Hide" else "Show") }
                if (showLog) {
                    val log by engine.log.collectAsStateWithLifecycle()
                    if (log.isEmpty()) Hint("Nothing yet")
                    else {
                        SelectionContainer { Text(log.takeLast(60).joinToString("\n"), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
                        TextButton({ copy(ctx, log.joinToString("\n")) }) { Text("Copy") }
                    }
                }
            }
            Section("About") {
                Text("APRS for Your Mother ${BuildConfig.VERSION_NAME}")
                Hint("Free software under the GNU GPL, version 3 or later, with no warranty. Based on APRS++ by Michael Howard, N4MAH, and changed. Radio control from FieldMail (MIT) and Hamlib (LGPL). Packet-origin and phone-text rules follow HTCommander by Ylian Saint-Hilaire (Apache 2.0). USB serial by mik3y (MIT).")
                TextButton({ licence = ctx.assets.open("LICENSE").bufferedReader().readText() }) { Text("Read the licence") }
            }
        }
    }
    licence?.let { t -> AlertDialog({ licence = null }, { TextButton({ licence = null }) { Text("Close") } }, text = {
        LazyColumn(Modifier.heightIn(max = 480.dp)) { items(t.split("\n\n")) { Text(it, Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodySmall) } }
    }) }
}
