package nl.shieldremote.protocol

import nl.shieldremote.protocol.wire.RemoteProto.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteMessageHandlerTest {
    private val handler = RemoteMessageHandler()
    private fun handle(fill: RemoteMessage.Builder.() -> Unit) = handler.handle(RemoteMessage.newBuilder().apply(fill).build())

    @Test fun `biedt alleen functies aan die de Shield ook heeft`() {
        val device = RemoteMessageHandler.PING or RemoteMessageHandler.KEY or (1 shl 3) or (1 shl 20)
        val reply = handle { setRemoteConfigure(RemoteConfigure.newBuilder().setCode1(device)) }
        assertEquals(3, reply!!.remoteConfigure.code1)
        assertEquals("atvremote", reply.remoteConfigure.deviceInfo.packageName)
        assertEquals(3, handle { setRemoteSetActive(RemoteSetActive.newBuilder().setActive(622)) }!!.remoteSetActive.active)
    }

    @Test fun `beantwoordt ping met dezelfde waarde`() {
        assertEquals(4242, handle { setRemotePingRequest(RemotePingRequest.newBuilder().setVal1(4242)) }!!.remotePingResponse.val1)
    }

    @Test fun `status is onbekend tot de Shield hem meldt`() {
        assertNull(handler.state.isOn)
        // started=false is de proto3-standaardwaarde: een leeg start-bericht betekent dus echt "uit".
        assertNull(handle { setRemoteStart(RemoteStart.getDefaultInstance()) })
        assertEquals(false, handler.state.isOn)
        handle { setRemoteStart(RemoteStart.newBuilder().setStarted(true)) }
        assertEquals(true, handler.state.isOn)
    }

    @Test fun `toetsenbordvraag vervalt bij wisselen van app`() {
        fun app(name: String) = handle { setRemoteImeKeyInject(RemoteImeKeyInject.newBuilder().setAppInfo(RemoteAppInfo.newBuilder().setAppPackage(name))) }
        app("a")
        handle { setRemoteImeShowRequest(RemoteImeShowRequest.newBuilder().setRemoteTextFieldStatus(RemoteTextFieldStatus.newBuilder().setCounterField(7))) }
        assertEquals(true, handler.state.wantsText)
        assertEquals(7, handler.text("x").remoteImeBatchEdit.fieldCounter)
        app("a")
        assertEquals(true, handler.state.wantsText)
        app("b")
        assertEquals(false, handler.state.wantsText)
    }

    @Test fun `zonder tellers in key inject gelden die uit batch edit`() {
        handle { setRemoteImeBatchEdit(RemoteImeBatchEdit.newBuilder().setImeCounter(9).setFieldCounter(4)) }
        val edit = handler.text("x").remoteImeBatchEdit
        assertEquals(9 to 4, edit.imeCounter to edit.fieldCounter)
    }

    @Test fun `onthoudt actieve app en volume`() {
        handle { setRemoteImeKeyInject(RemoteImeKeyInject.newBuilder().setAppInfo(RemoteAppInfo.newBuilder().setAppPackage("a.b"))) }
        handle { setRemoteSetVolumeLevel(RemoteSetVolumeLevel.newBuilder().setVolumeLevel(3).setVolumeMax(15).setVolumeMuted(true)) }
        assertEquals("a.b", handler.state.currentApp)
        assertEquals(Volume(3, 15, true), handler.state.volume)
    }
}
