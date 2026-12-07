package com.aistudio.sevenzipmobile.data.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.WorkerParameters
import com.aistudio.sevenzipmobile.data.security.KeystoreCipher
import com.aistudio.sevenzipmobile.domain.model.ArchiveError
import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.domain.model.OperationProgress
import com.aistudio.sevenzipmobile.domain.model.OperationType
import com.aistudio.sevenzipmobile.domain.model.SafSourceItem
import com.aistudio.sevenzipmobile.domain.repository.ArchiveRepository
import com.aistudio.sevenzipmobile.domain.security.ArchiveExceptionHandler
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

@HiltWorker
class ArchiveWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val repository: ArchiveRepository,
    private val keystoreCipher: KeystoreCipher,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val opTypeName = inputData.getString(KEY_OPERATION_TYPE) ?: return Result.failure()
        val opType = runCatching { OperationType.valueOf(opTypeName) }.getOrNull() ?: return Result.failure()
        val payloadFile = inputData.getString(KEY_PAYLOAD_FILE)?.takeIf { it.isNotBlank() }?.let(::File)
        var password: CharArray? = null
        var deletePayloadOnExit = false

        try {
            val payloadJson = if (payloadFile != null) {
                if (!payloadFile.exists()) {
                    throw IOException("Missing worker payload file")
                }
                JSONObject(payloadFile.readText(Charsets.UTF_8))
            } else {
                null
            }

            val pwdIv = inputData.getString(KEY_PASSWORD_IV)
            val pwdCipher = inputData.getString(KEY_PASSWORD_CIPHER)
            if (!pwdIv.isNullOrBlank() && !pwdCipher.isNullOrBlank()) {
                password = keystoreCipher.decrypt(pwdIv, pwdCipher)
            }

            val flow = when (opType) {
                OperationType.CREATE -> {
                    val sources = resolveSources(payloadJson)
                    val destUri = inputData.getString(KEY_DEST_URI).orEmpty()
                    val destName = inputData.getString(KEY_DEST_NAME).orEmpty()
                    val format = ArchiveFormat.valueOf(inputData.getString(KEY_FORMAT).orEmpty())
                    repository.createArchive(sources, destUri, destName, format, password)
                }
                OperationType.EXTRACT -> {
                    val archiveUri = inputData.getString(KEY_ARCHIVE_URI).orEmpty()
                    val archiveName = inputData.getString(KEY_ARCHIVE_NAME).orEmpty()
                    val destTreeUri = inputData.getString(KEY_DEST_URI).orEmpty()
                    val selected = resolveSelectedPaths(payloadJson)
                    repository.extractArchive(archiveUri, archiveName, destTreeUri, selected, password)
                }
                OperationType.ADD_ENTRIES -> {
                    val archiveUri = inputData.getString(KEY_ARCHIVE_URI).orEmpty()
                    val archiveName = inputData.getString(KEY_ARCHIVE_NAME).orEmpty()
                    val sources = resolveSources(payloadJson)
                    repository.addEntries(archiveUri, archiveName, sources, password)
                }
                OperationType.DELETE_ENTRIES -> {
                    val archiveUri = inputData.getString(KEY_ARCHIVE_URI).orEmpty()
                    val archiveName = inputData.getString(KEY_ARCHIVE_NAME).orEmpty()
                    val paths = resolveSelectedPaths(payloadJson).orEmpty()
                    repository.deleteEntries(archiveUri, archiveName, paths, password)
                }
            }

            var finalResult: Result = Result.success()
            var lastProgressEmitMs = 0L
            var lastReportedEntry = ""
            var lastCompletedEntries = -1
            flow.collect { progress ->
                when (progress) {
                    is OperationProgress.Running -> {
                        val now = android.os.SystemClock.elapsedRealtime()
                        val entryChanged = progress.currentEntry != lastReportedEntry ||
                            progress.completedEntries != lastCompletedEntries
                        if (entryChanged || now - lastProgressEmitMs >= PROGRESS_THROTTLE_MS) {
                            lastProgressEmitMs = now
                            lastReportedEntry = progress.currentEntry
                            lastCompletedEntries = progress.completedEntries
                            setProgress(
                                Data.Builder()
                                    .putString(KEY_OPERATION_TYPE, progress.operationType.name)
                                    .putLong(KEY_PROCESSED_BYTES, progress.processedBytes)
                                    .putLong(KEY_TOTAL_BYTES, progress.totalBytes)
                                    .putString(KEY_CURRENT_ENTRY, progress.currentEntry.take(MAX_ENTRY_CHARS))
                                    .putInt(KEY_COMPLETED_ENTRIES, progress.completedEntries)
                                    .putInt(KEY_TOTAL_ENTRIES, progress.totalEntries)
                                    .build(),
                            )
                        }
                    }
                    is OperationProgress.Succeeded -> {
                        finalResult = Result.success(
                            Data.Builder()
                                .putString(KEY_OPERATION_TYPE, progress.operationType.name)
                                .putString(KEY_OUTPUT_NAME, progress.outputName.take(MAX_ENTRY_CHARS))
                                .putInt(KEY_COMPLETED_ENTRIES, progress.processedEntries)
                                .build(),
                        )
                    }
                    OperationProgress.Cancelled -> {
                        finalResult = Result.failure(
                            Data.Builder()
                                .putString(KEY_OPERATION_TYPE, opType.name)
                                .putBoolean(KEY_CANCELLED, true)
                                .build(),
                        )
                    }
                    is OperationProgress.Failed -> {
                        finalResult = Result.failure(encodeError(progress.operationType, progress.error))
                    }
                    OperationProgress.Idle -> Unit
                }
            }
            deletePayloadOnExit = true
            return finalResult
        } catch (c: CancellationException) {
            if (isStopped) {
                deletePayloadOnExit = true
            }
            throw c
        } catch (t: Throwable) {
            deletePayloadOnExit = true
            return Result.failure(encodeError(opType, ArchiveExceptionHandler.handle(t)))
        } finally {
            password?.fill('\u0000')
            if (deletePayloadOnExit && payloadFile != null) {
                runCatching { payloadFile.delete() }
            }
        }
    }

    private fun resolveSources(payloadJson: JSONObject?): List<SafSourceItem> {
        val arr = payloadJson?.optJSONArray(PAYLOAD_KEY_SOURCES)
        if (arr != null) {
            return decodeSourcesArray(arr)
        }
        return decodeSources(inputData.getString(KEY_SOURCES_JSON).orEmpty())
    }

    private fun resolveSelectedPaths(payloadJson: JSONObject?): Set<String>? {
        if (payloadJson != null && payloadJson.has(PAYLOAD_KEY_SELECTED_PATHS)) {
            val arr = payloadJson.getJSONArray(PAYLOAD_KEY_SELECTED_PATHS)
            return buildSet(arr.length()) {
                for (i in 0 until arr.length()) {
                    add(arr.getString(i))
                }
            }
        }
        return inputData.getStringArray(KEY_SELECTED_PATHS)?.toSet()
    }

    private fun decodeSources(json: String): List<SafSourceItem> {
        if (json.isBlank()) return emptyList()
        return decodeSourcesArray(JSONArray(json))
    }

    private fun decodeSourcesArray(arr: JSONArray): List<SafSourceItem> =
        buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                add(
                    SafSourceItem(
                        uriString = obj.getString("uri"),
                        displayName = obj.getString("name"),
                        isDirectory = obj.getBoolean("dir"),
                        sizeBytes = obj.optLong("size", 0L),
                    ),
                )
            }
        }

    private fun encodeError(opType: OperationType, error: ArchiveError): Data {
        val builder = Data.Builder()
            .putString(KEY_OPERATION_TYPE, opType.name)
        val rawDetail = error.technicalDetail
        if (!rawDetail.isNullOrBlank()) {
            builder.putString(KEY_ERROR_DETAIL, rawDetail.take(MAX_DETAIL_CHARS))
        }
        when (error) {
            is ArchiveError.CorruptedArchive -> {
                builder.putString(KEY_ERROR_CODE, ERROR_CORRUPTED)
                builder.putBoolean(KEY_ERROR_POSSIBLE_WRONG_PASSWORD, error.possibleWrongPassword)
            }
            ArchiveError.PasswordRequired -> builder.putString(KEY_ERROR_CODE, ERROR_PASSWORD_REQUIRED)
            ArchiveError.InvalidPassword -> builder.putString(KEY_ERROR_CODE, ERROR_INVALID_PASSWORD)
            is ArchiveError.InsufficientSpace -> builder.putString(KEY_ERROR_CODE, ERROR_INSUFFICIENT_SPACE)
            is ArchiveError.AccessDenied -> builder.putString(KEY_ERROR_CODE, ERROR_ACCESS_DENIED)
            is ArchiveError.PathTraversalDetected -> {
                builder.putString(KEY_ERROR_CODE, ERROR_PATH_TRAVERSAL)
                builder.putString(KEY_ERROR_DETAIL, error.offendingPath.take(MAX_DETAIL_CHARS))
            }
            is ArchiveError.UnsupportedFormat -> {
                builder.putString(KEY_ERROR_CODE, ERROR_UNSUPPORTED_FORMAT)
                builder.putString(KEY_ERROR_DETAIL, error.formatName.take(MAX_DETAIL_CHARS))
            }
            is ArchiveError.UnsupportedOperation -> {
                builder.putString(KEY_ERROR_CODE, ERROR_UNSUPPORTED_OP)
                builder.putString(KEY_ERROR_DETAIL, error.reason.take(MAX_DETAIL_CHARS))
            }
            is ArchiveError.IoFailure -> {
                builder.putString(KEY_ERROR_CODE, ERROR_IO)
            }
        }
        return builder.build()
    }

    companion object {
        const val KEY_OPERATION_TYPE = "op_type"
        const val KEY_ARCHIVE_URI = "archive_uri"
        const val KEY_ARCHIVE_NAME = "archive_name"
        const val KEY_DEST_URI = "dest_uri"
        const val KEY_DEST_NAME = "dest_name"
        const val KEY_FORMAT = "format"
        const val KEY_SOURCES_JSON = "sources_json"
        const val KEY_SELECTED_PATHS = "selected_paths"
        const val KEY_PAYLOAD_FILE = "payload_file"
        const val KEY_PASSWORD_IV = "pwd_iv"
        const val KEY_PASSWORD_CIPHER = "pwd_cipher"

        const val KEY_PROCESSED_BYTES = "processed_bytes"
        const val KEY_TOTAL_BYTES = "total_bytes"
        const val KEY_CURRENT_ENTRY = "current_entry"
        const val KEY_COMPLETED_ENTRIES = "completed_entries"
        const val KEY_TOTAL_ENTRIES = "total_entries"
        const val KEY_OUTPUT_NAME = "output_name"
        const val KEY_CANCELLED = "cancelled"
        const val KEY_ERROR_CODE = "error_code"
        const val KEY_ERROR_DETAIL = "error_detail"
        const val KEY_ERROR_POSSIBLE_WRONG_PASSWORD = "error_possible_wrong_password"

        const val ERROR_CORRUPTED = "corrupted"
        const val ERROR_PASSWORD_REQUIRED = "pwd_required"
        const val ERROR_INVALID_PASSWORD = "pwd_invalid"
        const val ERROR_INSUFFICIENT_SPACE = "no_space"
        const val ERROR_ACCESS_DENIED = "access_denied"
        const val ERROR_PATH_TRAVERSAL = "zip_slip"
        const val ERROR_UNSUPPORTED_FORMAT = "unsupported_format"
        const val ERROR_UNSUPPORTED_OP = "unsupported_op"
        const val ERROR_IO = "io"

        const val PAYLOAD_DIR_NAME = "work_payloads"
        const val PAYLOAD_KEY_SOURCES = "sources"
        const val PAYLOAD_KEY_SELECTED_PATHS = "selectedPaths"
        const val TAG_OP_TYPE_PREFIX = "op_type:"

        private const val MAX_ENTRY_CHARS = 512
        private const val MAX_DETAIL_CHARS = 1024
        private const val PROGRESS_THROTTLE_MS = 80L

        fun encodeSources(sources: List<SafSourceItem>): String =
            encodeSourcesArray(sources).toString()

        fun encodeSourcesArray(sources: List<SafSourceItem>): JSONArray {
            val arr = JSONArray()
            sources.forEach { src ->
                arr.put(
                    JSONObject().apply {
                        put("uri", src.uriString)
                        put("name", src.displayName)
                        put("dir", src.isDirectory)
                        put("size", src.sizeBytes)
                    },
                )
            }
            return arr
        }
    }
}
