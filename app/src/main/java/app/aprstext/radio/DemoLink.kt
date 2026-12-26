package app.aprstext.radio

import com.michael.aprs.core.Aprs
import com.michael.aprs.core.AprsData
import com.michael.aprs.core.Ax25Frame
import com.michael.aprs.core.Calls
import com.michael.aprs.core.Outgoing
import com.michael.aprs.core.PublicChat
import com.michael.aprs.core.SmsGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A pretend radio for trying the app out. Nothing is transmitted and nothing makes a sound. Offered in test builds only.
 * N0AAA answers on "RF", N0BBB through an "internet gateway", N0CCC never answers, and SMS acts like the gateway.
 */
class DemoLink(private val scope: CoroutineScope, private val onFrame: (Ax25Frame) -> Unit) : RfLink {
    @Volatile override var connected = true
        private set

    private var n = 500

    override fun send(frame: Ax25Frame, done: (Boolean) -> Unit) {
        scope.launch {
            delay(700); done(connected)
            if (!connected) return@launch
            val d = Aprs.parseInfo(frame.infoText) as? AprsData.Message ?: return@launch
            delay(900)
            onFrame(frame.copy(path = listOf("N0DIG*", "WIDE1*") + frame.path.drop(1)))
            onFrame(Ax25Frame("N0DIG", "APRS", emptyList(), "!4001.  N/10516.  W#pretend digipeater".toByteArray(Charsets.ISO_8859_1)))
            delay(1200)
            val me = frame.source
            fun rf(from: String, info: String) = Ax25Frame(from, "APRS", listOf("N0DIG*"), info.toByteArray(Charsets.ISO_8859_1))
            fun net(from: String, info: String) = Ax25Frame("N0GAT", "APRS", listOf("WIDE1-1"), "}$from>APRS,TCPIP,N0GAT*:$info".toByteArray(Charsets.ISO_8859_1))
            val to = d.addressee
            when (Calls.base(to)) {
                "N0AAA" -> {
                    onFrame(rf(to, Aprs.ackInfo(me, d.rawId!!))); delay(1500)
                    onFrame(rf(to, Aprs.messageInfo(me, "Heard you fine here", "${n++}")))
                }
                "N0BBB" -> {
                    onFrame(net(to, Aprs.ackInfo(me, d.rawId!!))); delay(1500)
                    onFrame(net(to, Aprs.messageInfo(me, "Got that through a gateway", "${n++}")))
                }
                PublicChat.KEY -> {
                    onFrame(rf("N0AAA", Aprs.messageInfo(PublicChat.KEY, "Morning! Loud and clear", null))); delay(1500)
                    onFrame(net("N0BBB-9", Aprs.messageInfo("CQ", "Anyone else around today?", null)))
                    // A second phone with this app under our own name, and a text to our other number.
                    onFrame(rf(me, Aprs.messageInfo("N0CCC", "Sent from another phone", "9")).copy(dest = Outgoing.TOCALL)); onFrame(rf("N0AAA", Aprs.messageInfo(Calls.base(me), "Trying your plain call", "${n++}")))
                }
                SmsGateway.CALL -> {
                    onFrame(net("SMS", Aprs.ackInfo(me, d.rawId!!))); delay(1500)
                    val to = d.text.substringBefore(' ')
                    // Numbers ending in 0000 haven't opted in.
                    if (to.endsWith("0000")) onFrame(net("SMS", Aprs.messageInfo(me, "NUMBER NOT OPTED IN! ${SmsGateway.WEBSITE}", "${n++}")))
                    else if (to.startsWith("@")) onFrame(net("SMS", Aprs.messageInfo(me, "$to Thanks, see you soon", "${n++}")))
                }
            }
        }
    }

    override fun close() { connected = false }
}
