package com.onconsent.sdk

enum class ApprovalMode(val wire: String) { ONCE("once"), ALWAYS("always") }

enum class ApprovalStatus {
    PENDING, APPROVED, DENIED, EXPIRED, FAILED, OTHER;
    companion object { fun from(s: String?) = values().firstOrNull { it.name.equals(s, ignoreCase = true) } ?: OTHER }
}

/** One thing an agent wants to do that needs the customer's decision. */
data class Approval(
    val id: String,
    val agentId: String?,
    val tool: String,
    val argsHash: String,
    /** Decimal string such as "482.00", or null when the action has no amount. */
    val amount: String?,
    val status: ApprovalStatus,
    val createdAt: Long,
    val expiresAt: Long,
) { val isPending: Boolean get() = status == ApprovalStatus.PENDING }

/** Shown once, right after connectAgent. The customer pastes [urlWithToken] (or [url] plus [token]) into their AI assistant. */
data class AgentConnection(val agentId: String, /** Secret: show once, never log. */ val token: String, val expiresAt: Long, val url: String, val urlWithToken: String)

data class Agent(val id: String, val name: String, val createdAt: Long, val active: Boolean)

data class Device(val id: String, val name: String, val publicKey: String)

/** Thrown for every failure. [code] is stable and safe to branch on, for example "not_pending" or "invalid_signature". */
sealed class OnConsentException(message: String) : Exception(message) {
    class Api(val status: Int, val code: String, message: String) : OnConsentException(message)
    class Network(message: String) : OnConsentException(message)
    class NoDeviceKey : OnConsentException("This phone has no approval key yet.")
    class Cancelled : OnConsentException("Cancelled.")
    class TokenUnavailable(message: String) : OnConsentException(message)
}
