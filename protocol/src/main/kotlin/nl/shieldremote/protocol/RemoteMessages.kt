package nl.shieldremote.protocol

import nl.shieldremote.protocol.wire.RemoteProto.RemoteAppLinkLaunchRequest
import nl.shieldremote.protocol.wire.RemoteProto.RemoteConfigure
import nl.shieldremote.protocol.wire.RemoteProto.RemoteDeviceInfo
import nl.shieldremote.protocol.wire.RemoteProto.RemoteDirection
import nl.shieldremote.protocol.wire.RemoteProto.RemoteEditInfo
import nl.shieldremote.protocol.wire.RemoteProto.RemoteImeBatchEdit
import nl.shieldremote.protocol.wire.RemoteProto.RemoteImeObject
import nl.shieldremote.protocol.wire.RemoteProto.RemoteKeyCode
import nl.shieldremote.protocol.wire.RemoteProto.RemoteKeyInject
import nl.shieldremote.protocol.wire.RemoteProto.RemoteMessage
import nl.shieldremote.protocol.wire.RemoteProto.RemotePingResponse
import nl.shieldremote.protocol.wire.RemoteProto.RemoteSetActive

enum class RemoteKey(internal val code: RemoteKeyCode) {
    HOME(RemoteKeyCode.KEYCODE_HOME),
    BACK(RemoteKeyCode.KEYCODE_BACK),
    POWER(RemoteKeyCode.KEYCODE_POWER),
    UP(RemoteKeyCode.KEYCODE_DPAD_UP),
    DOWN(RemoteKeyCode.KEYCODE_DPAD_DOWN),
    LEFT(RemoteKeyCode.KEYCODE_DPAD_LEFT),
    RIGHT(RemoteKeyCode.KEYCODE_DPAD_RIGHT),
    OK(RemoteKeyCode.KEYCODE_DPAD_CENTER),
    VOLUME_UP(RemoteKeyCode.KEYCODE_VOLUME_UP),
    VOLUME_DOWN(RemoteKeyCode.KEYCODE_VOLUME_DOWN),
    MUTE(RemoteKeyCode.KEYCODE_VOLUME_MUTE),
    PLAY_PAUSE(RemoteKeyCode.KEYCODE_MEDIA_PLAY_PAUSE),
    REWIND(RemoteKeyCode.KEYCODE_MEDIA_REWIND),
    FAST_FORWARD(RemoteKeyCode.KEYCODE_MEDIA_FAST_FORWARD),
    ENTER(RemoteKeyCode.KEYCODE_ENTER),
    BACKSPACE(RemoteKeyCode.KEYCODE_DEL),
}

/** HOLD en RELEASE horen bij elkaar: samen vormen ze één lange druk. */
enum class KeyPress(internal val direction: RemoteDirection) {
    TAP(RemoteDirection.SHORT),
    HOLD(RemoteDirection.START_LONG),
    RELEASE(RemoteDirection.END_LONG),
}

data class Volume(val level: Int, val max: Int, val muted: Boolean)

/** Wat de Shield zelf meldt. Null betekent: (nog) niet gemeld, dus onbekend. */
data class ShieldState(
    val isOn: Boolean? = null,
    val currentApp: String? = null,
    val volume: Volume? = null,
    val model: String? = null,
    /** De tv vroeg om een toetsenbord sinds de laatste wisseling van app. */
    val wantsText: Boolean = false,
)

/** Verwerkt berichten van de Shield, zonder netwerk en dus los te testen. */
internal class RemoteMessageHandler {
    private var features = PING or KEY or IME or POWER or VOLUME or APP_LINK
    var state = ShieldState()
        private set

    // Tellers die de tv meestuurt en bij het versturen van tekst terug verwacht.
    private var imeCounter = 0
    private var fieldCounter = 0
    private var hasImeCounter = false
    private var hasFieldCounter = false

    /** Voegt [text] in op de cursor van het actieve tekstveld. */
    fun text(text: String): RemoteMessage {
        val value = RemoteImeObject.newBuilder().setStart(text.length).setEnd(text.length).setValue(text)
        return RemoteMessage.newBuilder().setRemoteImeBatchEdit(
            RemoteImeBatchEdit.newBuilder()
                .setImeCounter(imeCounter)
                .setFieldCounter(fieldCounter)
                .addEditInfo(RemoteEditInfo.newBuilder().setInsert(1).setTextFieldStatus(value)),
        ).build()
    }

    /** Past [state] aan en geeft het antwoord terug dat de Shield verwacht, als dat er is. */
    fun handle(message: RemoteMessage): RemoteMessage? {
        when {
            message.hasRemoteConfigure() -> {
                val configure = message.remoteConfigure
                state = state.copy(model = configure.deviceInfo.model.ifEmpty { null })
                features = features and configure.code1
                return RemoteMessage.newBuilder().setRemoteConfigure(
                    RemoteConfigure.newBuilder().setCode1(features).setDeviceInfo(
                        RemoteDeviceInfo.newBuilder()
                            .setUnknown1(1)
                            .setUnknown2("1")
                            .setPackageName("atvremote")
                            .setAppVersion("1.0.0"),
                    ),
                ).build()
            }
            message.hasRemoteSetActive() ->
                return RemoteMessage.newBuilder()
                    .setRemoteSetActive(RemoteSetActive.newBuilder().setActive(features)).build()
            message.hasRemotePingRequest() ->
                return RemoteMessage.newBuilder()
                    .setRemotePingResponse(RemotePingResponse.newBuilder().setVal1(message.remotePingRequest.val1)).build()
            message.hasRemoteStart() -> state = state.copy(isOn = message.remoteStart.started)
            message.hasRemoteImeKeyInject() -> {
                val inject = message.remoteImeKeyInject
                val app = inject.appInfo.appPackage.ifEmpty { null }
                state = state.copy(currentApp = app, wantsText = state.wantsText && app == state.currentApp)
                imeCounter = inject.appInfo.counter
                fieldCounter = inject.textFieldStatus.counterField
                hasImeCounter = imeCounter != 0
                hasFieldCounter = fieldCounter != 0
            }
            message.hasRemoteImeShowRequest() -> {
                state = state.copy(wantsText = true)
                if (message.remoteImeShowRequest.hasRemoteTextFieldStatus()) {
                    fieldCounter = message.remoteImeShowRequest.remoteTextFieldStatus.counterField
                    hasFieldCounter = true
                }
            }
            message.hasRemoteImeBatchEdit() -> {
                if (!hasImeCounter) imeCounter = message.remoteImeBatchEdit.imeCounter
                if (!hasFieldCounter) fieldCounter = message.remoteImeBatchEdit.fieldCounter
            }
            message.hasRemoteSetVolumeLevel() -> message.remoteSetVolumeLevel.let {
                state = state.copy(volume = Volume(it.volumeLevel, it.volumeMax, it.volumeMuted))
            }
        }
        return null
    }

    /** Bits uit androidtvremote2 (remote.py, class Feature). IME is nodig om de actieve app te horen. */
    internal companion object {
        const val PING = 1 shl 0
        const val KEY = 1 shl 1
        const val IME = 1 shl 2
        const val POWER = 1 shl 5
        const val VOLUME = 1 shl 6
        const val APP_LINK = 1 shl 9
    }
}

internal object Commands {
    fun key(key: RemoteKey, press: KeyPress = KeyPress.TAP): RemoteMessage = RemoteMessage.newBuilder()
        .setRemoteKeyInject(RemoteKeyInject.newBuilder().setKeyCode(key.code).setDirection(press.direction))
        .build()

    /** Een package-naam wordt een market-link (net als in androidtvremote2); een link gaat ongewijzigd door. */
    fun launch(packageOrLink: String): RemoteMessage {
        val hasScheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*:.+").matches(packageOrLink)
        val link = if (hasScheme) packageOrLink else "market://launch?id=$packageOrLink"
        return RemoteMessage.newBuilder()
            .setRemoteAppLinkLaunchRequest(RemoteAppLinkLaunchRequest.newBuilder().setAppLink(link))
            .build()
    }
}
