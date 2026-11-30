// A complete, minimal approvals screen with no layout files. Add this file to your app module, register the activity in
// AndroidManifest.xml, and add implementation("androidx.biometric:biometric:1.1.0") and "androidx.appcompat:appcompat:1.7.0".
// Replace fetchToken() with a call to YOUR server, which calls POST /issuer/v1/customers (or .../token) with your issuer key.
package com.example.approvals

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.onconsent.sdk.Approval
import com.onconsent.sdk.OnConsent
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

suspend fun fetchToken(): String = throw IllegalStateException("Return the customer token from your server here.")

class ApprovalsActivity : AppCompatActivity() {
    private lateinit var oc: OnConsent
    private lateinit var list: LinearLayout
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        oc = OnConsent(applicationContext, tokenProvider = { fetchToken() })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 32, 32, 32) }
        status = TextView(this)
        val connect = Button(this).apply { text = "Connect my AI assistant"; setOnClickListener { connectAgent() } }
        val pause = Button(this).apply { text = "Pause all agents"; setOnClickListener { run { oc.pauseAllAgents() } } }
        list.addView(status); list.addView(connect); list.addView(pause)
        setContentView(android.widget.ScrollView(this).apply { addView(list) })
        run { oc.registerDevice(Build.MODEL); refresh() }
    }

    private fun run(block: suspend () -> Unit) = lifecycleScope.launch {
        try { block(); status.text = "" } catch (e: Exception) { status.text = e.message ?: "Something went wrong." }
    }

    private suspend fun refresh() {
        // keep the three fixed views, rebuild the rest
        while (list.childCount > 3) list.removeViewAt(3)
        val waiting = oc.pendingApprovals()
        if (waiting.isEmpty()) list.addView(TextView(this).apply { text = "Nothing waiting." })
        waiting.forEach { a -> list.addView(row(a)) }
    }

    private fun row(a: Approval) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(0, 24, 0, 24)
        addView(TextView(context).apply { text = a.tool + (a.amount?.let { "  $$it" } ?: ""); textSize = 18f })
        addView(Button(context).apply { text = "Approve"; setOnClickListener {
            run { oc.approve(a, confirm = { askBiometric() }); refresh() } } })
        addView(Button(context).apply { text = "Deny"; setOnClickListener { run { oc.deny(a); refresh() } } })
    }

    private fun connectAgent() = run {
        val c = oc.connectAgent("My assistant")
        list.addView(TextView(this).apply { text = "Add this address to your assistant's connectors. It is shown once.\n\n${c.urlWithToken}"; setTextIsSelectable(true) })
        list.addView(Button(this).apply { text = "Copy"; setOnClickListener {
            (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("OnConsent address", c.urlWithToken)) } })
    }

    private suspend fun askBiometric(): Boolean = suspendCancellableCoroutine { cont ->
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) { if (cont.isActive) cont.resume(true) }
            override fun onAuthenticationError(code: Int, msg: CharSequence) { if (cont.isActive) cont.resume(false) }
        })
        prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle("Approve this request")
            .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL).build())
    }
}
