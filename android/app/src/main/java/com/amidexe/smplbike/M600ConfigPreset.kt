package com.amidexe.smplbike

import java.nio.ByteBuffer
import java.util.Base64
import org.json.JSONObject

internal enum class M600ConfigStatus {
    Idle, FileInvalid, Writing, Applied, Unsupported, StationaryRequired, BatteryVoltage, Throttle, Unconfirmed,
}

internal class M600ConfigPreset private constructor(
    val name: String,
    private val controllerUids: Set<String>,
    val motor: ByteArray,
    val app: ByteArray,
    val battery: ControllerBattery,
) {
    val motorAmps get() = ByteBuffer.wrap(motor).getFloat(9)
    val temperatureType get() = motor[437].toInt()
    val temperatureBeta get() = ByteBuffer.wrap(motor).getFloat(432)
    val temperatureResistance get() = ByteBuffer.wrap(motor).getShort(442).toInt() * 10
    val throttleStart get() = ByteBuffer.wrap(app).getShort(96) / 1000.0
    val throttleEnd get() = ByteBuffer.wrap(app).getShort(98) / 1000.0

    fun supports(uid: String) = uid in controllerUids

    companion object {
        const val MAX_FILE_SIZE = 8_192
        private val uidPattern = Regex("[0-9a-f]{24}")

        fun read(bytes: ByteArray): M600ConfigPreset? = runCatching {
            if (bytes.size !in 1..MAX_FILE_SIZE) return null
            val doc = JSONObject(bytes.decodeToString(throwOnInvalidSequence = true))
            if (doc.getString("format") != "smpl-bike-m600-settings-1") return null
            val uids = doc.getJSONArray("controllerUids")
            if (uids.length() !in 1..16) return null
            create(
                doc.getString("name"),
                (0 until uids.length()).map(uids::getString).toSet(),
                Base64.getDecoder().decode(doc.getString("motor")),
                Base64.getDecoder().decode(doc.getString("app")),
            )
        }.getOrNull()

        fun create(name: String, uids: Set<String>, motor: ByteArray, app: ByteArray): M600ConfigPreset? {
            if (name.isBlank() || name.length > 100 || name.any(Char::isISOControl) ||
                uids.size !in 1..16 || uids.any { !uidPattern.matches(it) || it.all { digit -> digit == '0' } }
            ) return null
            val battery = VescProfileWire.battery(motor, BatteryController.Rev5, null) ?: return null
            if (!VescProfileWire.validM600Import(motor, app, battery)) return null
            return M600ConfigPreset(name, uids, motor.copyOf(), app.copyOf(), battery)
        }
    }
}
