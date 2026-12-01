package com.castv.app.server

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/**
 * Devices the user explicitly allowed. Each approved device receives a secret token
 * that it must present on reconnect and on every media request.
 */
class TrustStore(context: Context) {

    data class Device(val id: String, val name: String, val token: String)

    private val prefs = context.getSharedPreferences("trusted_devices", Context.MODE_PRIVATE)
    private val _devices = MutableStateFlow(load())
    val devices: StateFlow<List<Device>> = _devices.asStateFlow()

    fun isValid(id: String, token: String): Boolean =
        _devices.value.any { it.id == id && it.token == token }

    fun isTokenValid(token: String): Boolean =
        token.isNotEmpty() && _devices.value.any { it.token == token }

    fun tokenFor(id: String): String? = _devices.value.firstOrNull { it.id == id }?.token

    @Synchronized
    fun approve(id: String, name: String): String {
        val token = randomToken()
        _devices.value = _devices.value.filterNot { it.id == id } + Device(id, name, token)
        save()
        return token
    }

    @Synchronized
    fun revoke(id: String) {
        _devices.value = _devices.value.filterNot { it.id == id }
        save()
    }

    private fun load(): List<Device> = runCatching {
        val arr = JSONArray(prefs.getString(KEY, "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Device(o.getString("id"), o.getString("name"), o.getString("token"))
        }
    }.getOrDefault(emptyList())

    private fun save() {
        val arr = JSONArray()
        _devices.value.forEach {
            arr.put(JSONObject().put("id", it.id).put("name", it.name).put("token", it.token))
        }
        prefs.edit().putString(KEY, arr.toString()).apply()
    }

    companion object {
        private const val KEY = "devices"
        private val random = SecureRandom()

        fun randomToken(bytes: Int = 16): String {
            val b = ByteArray(bytes)
            random.nextBytes(b)
            return b.joinToString("") { "%02x".format(it) }
        }

        fun randomCode(): String = "%04d".format(random.nextInt(10000))
    }
}
