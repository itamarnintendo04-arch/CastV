package com.castv.tv

import fi.iki.elonen.NanoHTTPD
import org.json.JSONObject

/**
 * Tiny HTTP endpoint the phone calls after scanning the TV's QR code.
 * `POST /connect {phoneUrl, token, code, phoneName}` – accepted only if `code` matches the
 * one currently shown on screen, so only someone who can see the TV can connect to it.
 */
class PairServer(
    port: Int,
    private val currentCode: () -> String,
    private val tvName: String,
    private val onConnect: (phoneUrl: String, token: String, phoneName: String) -> Unit,
) : NanoHTTPD(port) {

    override fun serve(session: IHTTPSession): Response {
        val response = when {
            session.method == Method.OPTIONS -> newFixedLengthResponse(Response.Status.OK, MIME_PLAINTEXT, "")
            session.uri == "/info" -> json(Response.Status.OK, JSONObject().put("name", tvName).put("app", "castv-tv"))
            session.uri == "/connect" && session.method == Method.POST -> connect(session)
            else -> newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found")
        }
        response.addHeader("Access-Control-Allow-Origin", "*")
        response.addHeader("Access-Control-Allow-Headers", "Content-Type")
        return response
    }

    private fun connect(session: IHTTPSession): Response {
        val files = HashMap<String, String>()
        val body = try {
            session.parseBody(files)
            JSONObject(files["postData"] ?: "{}")
        } catch (e: Exception) {
            return json(Response.Status.BAD_REQUEST, JSONObject().put("error", "bad request"))
        }
        if (body.optString("code") != currentCode()) {
            return json(Response.Status.FORBIDDEN, JSONObject().put("error", "wrong code"))
        }
        val phoneUrl = body.optString("phoneUrl").trimEnd('/')
        val token = body.optString("token")
        if (!phoneUrl.startsWith("http://") || token.isBlank()) {
            return json(Response.Status.BAD_REQUEST, JSONObject().put("error", "missing fields"))
        }
        onConnect(phoneUrl, token, body.optString("phoneName"))
        return json(Response.Status.OK, JSONObject().put("ok", true).put("name", tvName))
    }

    private fun json(status: Response.Status, o: JSONObject) =
        newFixedLengthResponse(status, "application/json", o.toString())
}
