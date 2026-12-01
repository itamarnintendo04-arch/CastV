package com.castv.app.pairing

import android.net.Uri
import android.os.Build
import com.castv.app.AppGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Pairing with the CastV TV app: the TV shows a QR code
 * `castv://pair?h=<ip>&p=<port>&id=<tvId>&n=<name>&c=<one-time code>`.
 * Scanning it proves the user can see the TV, so the phone approves the TV right away and
 * tells it where to find the phone.
 */
object TvPairing {

    data class Info(val host: String, val port: Int, val id: String, val name: String, val code: String)

    fun parse(raw: String?): Info? {
        val uri = runCatching { Uri.parse(raw ?: return null) }.getOrNull() ?: return null
        if (uri.scheme != "castv" || uri.host != "pair") return null
        val host = uri.getQueryParameter("h") ?: return null
        val port = uri.getQueryParameter("p")?.toIntOrNull() ?: return null
        val id = uri.getQueryParameter("id")?.takeIf { it.isNotBlank() } ?: return null
        val code = uri.getQueryParameter("c") ?: return null
        val name = uri.getQueryParameter("n")?.takeIf { it.isNotBlank() } ?: "טלוויזיה"
        return Info(host, port, id, name.take(40), code)
    }

    /** Returns a user-facing message describing the outcome. */
    suspend fun pair(graph: AppGraph, info: Info): String = withContext(Dispatchers.IO) {
        // The server may still be starting if the app was just opened from the camera.
        withTimeoutOrNull(4000) { graph.server.port.first { it != null } }
        val base = graph.server.baseUrl() ?: return@withContext "הטלפון לא מחובר ל-Wi-Fi"

        val token = graph.trust.approve(info.id, info.name)
        val status = try {
            val conn = URL("http://${info.host}:${info.port}/connect").openConnection() as HttpURLConnection
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            val body = JSONObject()
                .put("phoneUrl", base)
                .put("token", token)
                .put("code", info.code)
                .put("phoneName", Build.MODEL)
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            conn.responseCode.also { conn.disconnect() }
        } catch (e: Exception) {
            -1
        }
        if (status == 200) {
            graph.controller.preferTarget(info.id)
            "מתחבר ל-${info.name}…"
        } else {
            graph.trust.revoke(info.id)
            when (status) {
                403 -> "הקוד בטלוויזיה התחלף – סרוק שוב"
                -1 -> "לא ניתן להגיע לטלוויזיה – ודא ששניהם באותה רשת"
                else -> "הטלוויזיה סירבה לחיבור ($status)"
            }
        }
    }
}
