package com.onconsent.sdk

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Entry point. Make one per signed-in customer and keep it for the life of the screen or app session.
 *
 *     val oc = OnConsent(context, tokenProvider = { myBackend.fetchOnConsentToken() })
 *     oc.registerDevice("Alex's Pixel")
 *     val waiting = oc.pendingApprovals()
 *     oc.approve(waiting.first(), confirm = { showBiometricPrompt() })
 *
 * @param tokenProvider returns the customer's OnConsent token. Your server gets it from POST /issuer/v1/customers and hands
 *   it to the app. It is called before every request, so you can cache it and refresh when it nears expiry.
 */
class OnConsent(
    context: Context,
    private val tokenProvider: suspend () -> String,
    private val baseUrl: String = "https://onconsent.com",
    val keys: DeviceKeyStore = DeviceKeyStore(context),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val isRegistered: Boolean get() = keys.deviceId != null && keys.publicKeyBase64 != null

    /** Creates the approval key on this phone and registers it. Does nothing if already registered. */
    suspend fun registerDevice(name: String): Device {
        val id = keys.deviceId; val pub = keys.publicKeyBase64
        if (id != null && pub != null) return Device(id, name, pub)
        val newPub = keys.createKey()
        val res = call("POST", "/api/devices", JSONObject().put("name", name).put("publicKey", newPub))
        keys.saveDeviceId(res.getString("id"))
        return Device(res.getString("id"), res.getString("name"), res.getString("publicKey"))
    }

    suspend fun pendingApprovals(): List<Approval> = approvals(listOf(ApprovalStatus.PENDING))

    suspend fun approvals(status: List<ApprovalStatus>? = null): List<Approval> {
        val path = "/api/approvals" + (status?.let { "?status=" + it.joinToString(",") { s -> s.name.lowercase() } } ?: "")
        val arr: JSONArray = call("GET", path).getJSONArray("approvals")
        return (0 until arr.length()).map { parseApproval(arr.getJSONObject(it)) }
    }

    suspend fun approval(id: String): Approval = parseApproval(call("GET", "/api/approvals/$id"))

    /**
     * Signs the decision on the phone and sends it.
     * @param confirm show your fingerprint/face prompt here and return true if the customer passed. Required: the SDK never
     *   signs without it.
     * @param validFor how long the signed approval can be used, in milliseconds. The server caps this.
     */
    suspend fun approve(approval: Approval, mode: ApprovalMode = ApprovalMode.ONCE, validFor: Long = 300_000, confirm: suspend () -> Boolean): Approval {
        val deviceId = keys.deviceId ?: throw OnConsentException.NoDeviceKey()
        if (!confirm()) throw OnConsentException.Cancelled()
        val expiry = clock() + validFor
        val message = Signing.approvalMessage(approval.id, approval.tool, approval.argsHash, approval.amount, expiry, mode)
        val signature = withContext(Dispatchers.Default) { keys.sign(message) }
        return parseApproval(call("POST", "/api/approvals/${approval.id}/approve",
            JSONObject().put("deviceId", deviceId).put("mode", mode.wire).put("expiry", expiry).put("signature", signature)))
    }

    suspend fun deny(approval: Approval): Approval = parseApproval(call("POST", "/api/approvals/${approval.id}/deny", JSONObject()))

    /** Makes an address and secret the customer pastes into their AI assistant. Shown once: display it, then discard it. */
    suspend fun connectAgent(name: String, validForSeconds: Long = 30L * 86400): AgentConnection {
        val o = call("POST", "/api/agents", JSONObject().put("name", name).put("expiresInSec", validForSeconds))
        return AgentConnection(o.getString("agentId"), o.getString("token"), o.optLong("expiresAt"), o.getString("mcpUrl"), o.getString("mcpUrlWithToken"))
    }

    suspend fun agents(): List<Agent> {
        val arr = call("GET", "/api/agents").getJSONArray("agents")
        return (0 until arr.length()).map { arr.getJSONObject(it).let { a -> Agent(a.getString("id"), a.getString("name"), a.optLong("createdAt"), a.optBoolean("active")) } }
    }

    /** Cuts off one agent immediately. */
    suspend fun revokeAgent(id: String) { call("DELETE", "/api/agents/$id") }

    /** Stops every agent for this customer immediately. */
    suspend fun pauseAllAgents(paused: Boolean = true) { call("PUT", "/api/pause", JSONObject().put("paused", paused)) }

    private fun parseApproval(o: JSONObject) = Approval(
        id = o.getString("id"), agentId = o.optString("agentId").ifEmpty { null }, tool = o.getString("tool"), argsHash = o.getString("argsHash"),
        amount = if (o.isNull("amount")) null else o.getString("amount"), status = ApprovalStatus.from(o.optString("status")),
        createdAt = o.optLong("createdAt"), expiresAt = o.optLong("expiresAt"),
    )

    private suspend fun call(method: String, path: String, body: JSONObject? = null): JSONObject {
        val token = try { tokenProvider() } catch (e: Exception) { throw OnConsentException.TokenUnavailable(e.message ?: "Could not get a token.") }
        return withContext(Dispatchers.IO) {
            val conn = (URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection)
            try {
                conn.requestMethod = method; conn.connectTimeout = 15_000; conn.readTimeout = 30_000
                conn.setRequestProperty("Authorization", "Bearer $token")
                conn.setRequestProperty("x-onconsent-sdk", "onconsent-sdk-android/0.1.0")
                if (body != null) { conn.doOutput = true; conn.setRequestProperty("Content-Type", "application/json"); conn.outputStream.use { it.write(body.toString().toByteArray()) } }
                val status = try { conn.responseCode } catch (e: Exception) { throw OnConsentException.Network(e.message ?: "No connection.") }
                val text = (if (status in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                if (status in 200..299) return@withContext if (text.isBlank()) JSONObject() else JSONObject(text)
                val j = runCatching { JSONObject(text) }.getOrNull()
                throw OnConsentException.Api(status, j?.optString("error")?.ifEmpty { null } ?: "error", j?.optString("message")?.ifEmpty { null } ?: "Request failed ($status).")
            } finally { conn.disconnect() }
        }
    }
}
