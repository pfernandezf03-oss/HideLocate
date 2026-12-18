package com.example.qr

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import com.example.model.GeoPoint
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.net.URLEncoder
import java.util.Locale

data class JoinLinkPayload(
    val hostIp: String,
    val hostPort: Int,
    val roomCode: String
)

data class PingLinkPayload(
    val roomCode: String,
    val playerId: String,
    val playerName: String,
    val point: GeoPoint,
    val accuracyMeters: Float,
    val timestampMs: Long
)

object QrCodeUtil {

    fun generateQrBitmap(content: String, sizePx: Int = 640): Bitmap? {
        return try {
            val hints = mapOf(
                EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.MARGIN to 1
            )
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val pixels = IntArray(sizePx * sizePx)
            for (y in 0 until sizePx) {
                val offset = y * sizePx
                for (x in 0 until sizePx) {
                    pixels[offset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
                }
            }
            Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
                setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun buildCloudJoinLink(roomCode: String): String {
        return "escondite://join?mode=cloud&code=$roomCode"
    }

    fun buildAppJoinLink(hostIp: String, hostPort: Int, roomCode: String): String {
        return if (hostIp.equals("NUBE", ignoreCase = true) || hostIp.isBlank()) {
            buildCloudJoinLink(roomCode)
        } else {
            "escondite://join?host=$hostIp&port=$hostPort&code=$roomCode"
        }
    }

    fun buildWebJoinLink(hostIp: String, hostPort: Int, roomCode: String): String {
        return if (hostIp.equals("NUBE", ignoreCase = true) || hostIp.isBlank()) {
            buildCloudJoinLink(roomCode)
        } else {
            "http://$hostIp:$hostPort/?code=$roomCode"
        }
    }

    fun buildPingLink(
        roomCode: String,
        playerId: String,
        playerName: String,
        point: GeoPoint,
        accuracyMeters: Float
    ): String {
        val encodedName = URLEncoder.encode(playerName.take(24), "UTF-8")
        val latStr = String.format(Locale.US, "%.6f", point.lat)
        val lngStr = String.format(Locale.US, "%.6f", point.lng)
        val ts = System.currentTimeMillis()
        return "escondite://ping?code=$roomCode&uid=$playerId&name=$encodedName&lat=$latStr&lng=$lngStr&acc=${accuracyMeters.toInt()}&ts=$ts"
    }

    fun parseJoinLink(raw: String): JoinLinkPayload? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        // Allow entering bare 5-digit cloud room code directly
        if (trimmed.length == 5 && trimmed.all { it.isDigit() }) {
            return JoinLinkPayload("NUBE", 0, trimmed)
        }
        return try {
            val uri = Uri.parse(trimmed)
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            when (scheme) {
                "escondite" -> {
                    val mode = uri.getQueryParameter("mode")?.lowercase(Locale.ROOT)
                    val host = uri.getQueryParameter("host")?.trim().orEmpty()
                    val port = uri.getQueryParameter("port")?.toIntOrNull() ?: 8765
                    val code = uri.getQueryParameter("code")?.trim().orEmpty().uppercase(Locale.ROOT)
                    when {
                        mode == "cloud" && code.isNotBlank() -> JoinLinkPayload("NUBE", 0, code)
                        host.isNotBlank() && code.isNotBlank() -> JoinLinkPayload(host, port, code)
                        code.length == 5 && code.all { it.isDigit() } -> JoinLinkPayload("NUBE", 0, code)
                        else -> null
                    }
                }
                "http", "https" -> {
                    val host = uri.host?.trim().orEmpty()
                    val port = if (uri.port > 0) uri.port else 8765
                    val code = uri.getQueryParameter("code")?.trim().orEmpty().uppercase(Locale.ROOT)
                    if (host.isNotBlank()) JoinLinkPayload(host, port, code) else null
                }
                else -> {
                    val parts = trimmed.split(":")
                    val host = parts[0].trim()
                    val port = parts.getOrNull(1)?.toIntOrNull() ?: 8765
                    if (host.count { it == '.' } == 3) JoinLinkPayload(host, port, "") else null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    fun parsePingLink(raw: String): PingLinkPayload? {
        val trimmed = raw.trim()
        return try {
            val uri = Uri.parse(trimmed)
            if (uri.scheme?.lowercase(Locale.ROOT) != "escondite" || uri.host?.lowercase(Locale.ROOT) != "ping") {
                return null
            }
            val code = uri.getQueryParameter("code")?.trim().orEmpty().uppercase(Locale.ROOT)
            val uid = uri.getQueryParameter("uid")?.trim().orEmpty()
            val name = uri.getQueryParameter("name")?.trim().orEmpty().ifBlank { "Jugador" }
            val lat = uri.getQueryParameter("lat")?.toDoubleOrNull() ?: return null
            val lng = uri.getQueryParameter("lng")?.toDoubleOrNull() ?: return null
            val acc = uri.getQueryParameter("acc")?.toFloatOrNull() ?: 10f
            val ts = uri.getQueryParameter("ts")?.toLongOrNull() ?: System.currentTimeMillis()
            if (uid.isBlank()) return null
            PingLinkPayload(
                roomCode = code,
                playerId = uid,
                playerName = name,
                point = GeoPoint(lat, lng),
                accuracyMeters = acc,
                timestampMs = ts
            )
        } catch (_: Exception) {
            null
        }
    }
}
