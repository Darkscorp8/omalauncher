package dev.omalauncher

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import dev.omalauncher.storage.showingStorage
import kotlinx.coroutines.CompletableDeferred

class PickActivity : ComponentActivity() {
    private val pickMultiple =
        registerForActivityResult(
            object : ActivityResultContracts.OpenMultipleDocuments() {
                override fun createIntent(
                    context: Context,
                    input: Array<String>,
                ) = super.createIntent(context, input).showingStorage()
            },
        ) { uris ->
            answerOpen(uris)
            finish()
        }

    private val pickSingle =
        registerForActivityResult(
            object : ActivityResultContracts.OpenDocument() {
                override fun createIntent(
                    context: Context,
                    input: Array<String>,
                ) = super.createIntent(context, input).showingStorage()
            },
        ) { uri ->
            answerOpen(listOfNotNull(uri))
            finish()
        }

    private val saveDocument =
        registerForActivityResult(
            object : ActivityResultContracts.CreateDocument("*/*") {
                override fun createIntent(
                    context: Context,
                    input: String,
                ) = super.createIntent(context, input).apply {
                    intent.getStringExtra(EXTRA_SAVE_MIME)?.takeIf { it.isNotBlank() }?.let { type = it }
                    showingStorage()
                }
            },
        ) { uri ->
            answerSave(uri)
            finish()
        }

    private val photo =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            answerOpen(listOfNotNull(uri))
            finish()
        }

    private val photos =
        registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PHOTOS)) { uris ->
            answerOpen(uris)
            finish()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null && waitingOpen == null && waitingSave == null) return finish()
        if (savedInstanceState == null) {
            val save = intent.getBooleanExtra(EXTRA_SAVE, false)
            val photoKind = intent.getStringExtra(EXTRA_PHOTOS)
            val mimes = intent.getStringArrayExtra(EXTRA_MIME_TYPES)?.takeIf { it.isNotEmpty() } ?: arrayOf("*/*")
            val multiple = intent.getBooleanExtra(EXTRA_MULTIPLE, true)
            val currentName = intent.getStringExtra(EXTRA_CURRENT_NAME)?.takeIf { it.isNotBlank() } ?: "file"
            val images = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            runCatching {
                when {
                    save -> saveDocument.launch(currentName)
                    photoKind == PHOTO -> photo.launch(images)
                    photoKind == PHOTOS -> photos.launch(images)
                    multiple -> pickMultiple.launch(mimes)
                    else -> pickSingle.launch(mimes)
                }
            }.onFailure {
                answerOpen(emptyList())
                answerSave(null)
                finish()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) {
            answerOpen(emptyList())
            answerSave(null)
        }
    }

    companion object {
        const val EXTRA_MULTIPLE = "multiple"
        const val EXTRA_MIME_TYPES = "mime_types"
        const val EXTRA_SAVE = "save"
        const val EXTRA_CURRENT_NAME = "current_name"
        const val EXTRA_SAVE_MIME = "save_mime"
        const val EXTRA_PHOTOS = "photos"
        const val PHOTO = "one"
        const val PHOTOS = "many"
        const val MAX_PHOTOS = 20

        @Volatile private var waitingOpen: CompletableDeferred<List<Uri>>? = null

        @Volatile private var waitingSave: CompletableDeferred<Uri?>? = null

        fun picked(): CompletableDeferred<List<Uri>> =
            CompletableDeferred<List<Uri>>().also {
                waitingOpen?.complete(emptyList())
                waitingOpen = it
            }

        fun saved(): CompletableDeferred<Uri?> =
            CompletableDeferred<Uri?>().also {
                waitingSave?.complete(null)
                waitingSave = it
            }

        private fun answerOpen(uris: List<Uri>) {
            waitingOpen?.complete(uris)
            waitingOpen = null
        }

        private fun answerSave(uri: Uri?) {
            waitingSave?.complete(uri)
            waitingSave = null
        }
    }
}
