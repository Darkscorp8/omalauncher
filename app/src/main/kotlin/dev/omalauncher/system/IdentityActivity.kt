package dev.omalauncher.system

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.util.Log
import dev.omalauncher.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class IdentityActivity : Activity() {
    private val cancel = CancellationSignal()
    private var question: Question? = null
    private var asking = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        question = pending
        if (question == null) finish()
    }

    override fun onResume() {
        super.onResume()
        val question = question ?: return
        if (asking) return
        asking = true
        question.shown.complete(Unit)
        runCatching { prompt().authenticate(cancel, mainExecutor, callback) }
            .onFailure {
                Log.w(TAG, "cannot ask who this is", it)
                close(false)
            }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!cancel.isCanceled) cancel.cancel()
        question?.answer?.complete(false)
    }

    private fun close(confirmed: Boolean) {
        question?.answer?.complete(confirmed)
        finish()
    }

    @Suppress("DEPRECATION")
    private fun prompt(): BiometricPrompt {
        val builder = BiometricPrompt.Builder(this).setTitle(getString(R.string.identity_prompt))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setAllowedAuthenticators(Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL)
        } else {
            builder.setDeviceCredentialAllowed(true)
        }
        return builder.build()
    }

    private val callback =
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = close(true)

            override fun onAuthenticationError(
                errorCode: Int,
                errString: CharSequence,
            ) = close(false)
        }

    private class Question {
        val shown = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Boolean>()
    }

    companion object {
        private const val TAG = "identity"
        private const val SHOWS_MS = 5_000L

        private val one = Mutex()
        private var pending: Question? = null

        suspend fun confirm(context: Context): Boolean =
            withContext(Dispatchers.Main) {
                one.withLock {
                    val question = Question()
                    pending = question
                    try {
                        context.startActivity(Intent(context, IdentityActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
                        if (withTimeoutOrNull(SHOWS_MS) { question.shown.await() } == null) {
                            Log.w(TAG, "Android didn't open the prompt")
                            return@withLock false
                        }
                        question.answer.await()
                    } finally {
                        pending = null
                    }
                }
            }
    }
}
