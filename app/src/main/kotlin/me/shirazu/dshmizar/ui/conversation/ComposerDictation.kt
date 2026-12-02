package me.shirazu.dshmizar.ui.conversation

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import me.shirazu.dshmizar.ComposerDictationPhase
import me.shirazu.dshmizar.ComposerEdit
import me.shirazu.dshmizar.ComposerNotice
import java.util.Locale

/**
 * The API 31+ on-device speech entry.
 *
 * Service availability, permission and language are separate gates. Failure never
 * substitutes a network recognizer: the ordinary IME remains the fallback, and the
 * draft is untouched.
 */
internal class ComposerDictation(
    context: Context,
    private val onPhase: (ComposerDictationPhase) -> Unit,
    private val onEdit: (ComposerEdit) -> Unit,
    private val onNotice: (ComposerNotice) -> Unit,
) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var rangeStart = 0
    private var rangeEnd = 0
    private var released = false
    private var generation = 0L
    private var timeout: Runnable? = null

    fun begin(selectionStart: Int, selectionEnd: Int) {
        if (recognizer != null) return
        rangeStart = selectionStart
        rangeEnd = selectionEnd
        released = false
        val token = ++generation
        if (!isSupported(appContext)) {
            onNotice(ComposerNotice.DICTATION_UNAVAILABLE)
            return
        }
        if (!hasPermission(appContext)) {
            onNotice(ComposerNotice.DICTATION_NEEDS_PERMISSION)
            return
        }
        onPhase(ComposerDictationPhase.PREPARING)
        val created = runCatching {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
        }.getOrElse {
            finishWithNotice(token, ComposerNotice.DICTATION_UNAVAILABLE)
            return
        }
        recognizer = created
        created.setRecognitionListener(listener(token))
        val intent = recognitionIntent()
        if (Build.VERSION.SDK_INT >= 33) {
            created.checkRecognitionSupport(
                intent,
                appContext.mainExecutor,
                object : RecognitionSupportCallback {
                    override fun onSupportResult(support: android.speech.RecognitionSupport) {
                        if (token != generation || recognizer !== created) return
                        val supported = supportsLanguage(
                            requestedLanguage = intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE),
                            installed = support.installedOnDeviceLanguages,
                            pending = support.pendingOnDeviceLanguages,
                            supported = support.supportedOnDeviceLanguages,
                        )
                        if (!supported) {
                            finishWithNotice(token, ComposerNotice.DICTATION_LANGUAGE_UNAVAILABLE)
                            return
                        }
                        startListening(token, created, intent)
                    }

                    override fun onError(error: Int) {
                        if (token != generation || recognizer !== created) return
                        finishWithNotice(token, ComposerNotice.DICTATION_UNAVAILABLE)
                    }
                },
            )
        } else {
            startListening(token, created, intent)
        }
    }

    /** The finger lifted. Keep listening briefly for the final utterance. */
    fun finish() {
        released = true
        val current = recognizer ?: return
        if (Build.VERSION.SDK_INT >= 23) {
            runCatching { current.stopListening() }
        }
        val token = generation
        val pending = Runnable {
            if (token == generation && recognizer === current) {
                finishWithNotice(token, ComposerNotice.DICTATION_EMPTY)
            }
        }
        timeout?.let(main::removeCallbacks)
        timeout = pending
        main.postDelayed(pending, RESULT_GRACE_MILLIS)
    }

    fun cancel() {
        ++generation
        timeout?.let(main::removeCallbacks)
        timeout = null
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
        onPhase(ComposerDictationPhase.IDLE)
    }

    fun close() = cancel()

    private fun startListening(token: Long, current: SpeechRecognizer, intent: Intent) {
        if (token != generation || recognizer !== current) return
        if (released) {
            finishWithNotice(token, ComposerNotice.DICTATION_EMPTY)
            return
        }
        val started = runCatching { current.startListening(intent) }.isSuccess
        if (!started) {
            finishWithNotice(token, ComposerNotice.DICTATION_FAILED)
            return
        }
        onPhase(ComposerDictationPhase.LISTENING)
    }

    private fun listener(token: Long) = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            if (token == generation && recognizer != null) {
                onPhase(ComposerDictationPhase.LISTENING)
            }
        }

        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit

        override fun onError(error: Int) {
            if (token != generation) return
            when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                    finishWithNotice(token, ComposerNotice.DICTATION_NEEDS_PERMISSION)

                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                -> finishWithNotice(token, ComposerNotice.DICTATION_LANGUAGE_UNAVAILABLE)

                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                -> finishWithNotice(token, ComposerNotice.DICTATION_EMPTY)

                else -> finishWithNotice(token, ComposerNotice.DICTATION_FAILED)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) = Unit

        override fun onResults(results: Bundle?) {
            if (token != generation) return
            val transcript = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull { it.isNotBlank() }
                ?.trim()
            if (transcript.isNullOrBlank()) {
                finishWithNotice(token, ComposerNotice.DICTATION_EMPTY)
                return
            }
            val start = rangeStart.coerceAtLeast(0)
            val end = rangeEnd.coerceAtLeast(start)
            complete(token)
            onEdit(ComposerEdit(start, end, transcript))
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun finishWithNotice(token: Long, notice: ComposerNotice) {
        if (token != generation) return
        complete(token)
        onNotice(notice)
    }

    private fun complete(token: Long) {
        if (token != generation) return
        timeout?.let(main::removeCallbacks)
        timeout = null
        val current = recognizer
        recognizer = null
        runCatching { current?.cancel() }
        runCatching { current?.destroy() }
        onPhase(ComposerDictationPhase.IDLE)
    }

    private fun recognitionIntent(): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }

    internal companion object {
        private const val RESULT_GRACE_MILLIS = 6_000L

        fun isSupported(context: Context): Boolean =
            Build.VERSION.SDK_INT >= 31 &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

        fun hasPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED

        /**
         * A language is usable now only when an installed or supported on-device
         * model matches it. Pending means downloadable, not ready, so it keeps the
         * feature off until the system has the model.
         */
        fun supportsLanguage(
            requestedLanguage: String?,
            installed: List<String>,
            pending: List<String>,
            supported: List<String>,
        ): Boolean {
            val requested = primaryLanguage(requestedLanguage) ?: return false
            val installedNow = installed.mapNotNull(::primaryLanguage).toSet()
            val waiting = pending.mapNotNull(::primaryLanguage).toSet()
            val supportedNow = supported.mapNotNull(::primaryLanguage).toSet()
            return requested in installedNow ||
                (requested !in waiting && requested in supportedNow)
        }

        private fun primaryLanguage(tag: String?): String? =
            tag?.takeIf { it.isNotBlank() }
                ?.let(Locale::forLanguageTag)
                ?.language
                ?.takeIf { it.isNotBlank() }
    }
}
