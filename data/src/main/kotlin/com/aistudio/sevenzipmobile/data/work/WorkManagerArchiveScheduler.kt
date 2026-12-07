package com.aistudio.sevenzipmobile.data.work

import android.content.Context
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.aistudio.sevenzipmobile.data.security.KeystoreCipher
import com.aistudio.sevenzipmobile.domain.model.ArchiveError
import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.domain.model.OperationProgress
import com.aistudio.sevenzipmobile.domain.model.OperationType
import com.aistudio.sevenzipmobile.domain.model.SafSourceItem
import com.aistudio.sevenzipmobile.domain.repository.BackgroundArchiveScheduler
import com.aistudio.sevenzipmobile.domain.security.ArchiveExceptionHandler
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WorkManagerArchiveScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val keystoreCipher: KeystoreCipher,
) : BackgroundArchiveScheduler {

    private val workManager = WorkManager.getInstance(context)
    private val payloadDir = File(context.noBackupFilesDir, ArchiveWorker.PAYLOAD_DIR_NAME)
    private val payloadFilesByOperationId = ConcurrentHashMap<String, File>()
    private val immediateFailures = ConcurrentHashMap<String, OperationProgress.Failed>()

    override fun enqueueCreateArchive(
        sources: List<SafSourceItem>,
        destinationUri: String,
        destinationName: String,
        format: ArchiveFormat,
        password: CharArray?,
    ): String = enqueueSafely(OperationType.CREATE) { payloads ->
        Data.Builder()
            .putString(ArchiveWorker.KEY_OPERATION_TYPE, OperationType.CREATE.name)
            .attachSources(sources, payloads)
            .putString(ArchiveWorker.KEY_DEST_URI, destinationUri)
            .putString(ArchiveWorker.KEY_DEST_NAME, destinationName)
            .putString(ArchiveWorker.KEY_FORMAT, format.name)
            .attachEncryptedPassword(password)
            .build()
    }

    override fun enqueueExtractArchive(
        archiveUri: String,
        archiveName: String,
        destinationTreeUri: String,
        selectedPaths: Set<String>?,
        password: CharArray?,
    ): String = enqueueSafely(OperationType.EXTRACT) { payloads ->
        Data.Builder()
            .putString(ArchiveWorker.KEY_OPERATION_TYPE, OperationType.EXTRACT.name)
            .putString(ArchiveWorker.KEY_ARCHIVE_URI, archiveUri)
            .putString(ArchiveWorker.KEY_ARCHIVE_NAME, archiveName)
            .putString(ArchiveWorker.KEY_DEST_URI, destinationTreeUri)
            .attachSelectedPaths(selectedPaths, payloads)
            .attachEncryptedPassword(password)
            .build()
    }

    override fun enqueueAddEntries(
        archiveUri: String,
        archiveName: String,
        sources: List<SafSourceItem>,
        password: CharArray?,
    ): String = enqueueSafely(OperationType.ADD_ENTRIES) { payloads ->
        Data.Builder()
            .putString(ArchiveWorker.KEY_OPERATION_TYPE, OperationType.ADD_ENTRIES.name)
            .putString(ArchiveWorker.KEY_ARCHIVE_URI, archiveUri)
            .putString(ArchiveWorker.KEY_ARCHIVE_NAME, archiveName)
            .attachSources(sources, payloads)
            .attachEncryptedPassword(password)
            .build()
    }

    override fun enqueueDeleteEntries(
        archiveUri: String,
        archiveName: String,
        entryPaths: Set<String>,
        password: CharArray?,
    ): String = enqueueSafely(OperationType.DELETE_ENTRIES) { payloads ->
        Data.Builder()
            .putString(ArchiveWorker.KEY_OPERATION_TYPE, OperationType.DELETE_ENTRIES.name)
            .putString(ArchiveWorker.KEY_ARCHIVE_URI, archiveUri)
            .putString(ArchiveWorker.KEY_ARCHIVE_NAME, archiveName)
            .attachSelectedPaths(entryPaths, payloads)
            .attachEncryptedPassword(password)
            .build()
    }

    override fun observeOperation(operationId: String): Flow<OperationProgress> {
        immediateFailures[operationId]?.let { failed ->
            return flowOf(failed)
        }
        val uuid = runCatching { UUID.fromString(operationId) }.getOrNull()
            ?: return flowOf(OperationProgress.Idle)
        return workManager.getWorkInfoByIdFlow(uuid).map { info ->
            if (info == null) return@map OperationProgress.Idle
            val tagOpType = info.tags
                .firstOrNull { it.startsWith(ArchiveWorker.TAG_OP_TYPE_PREFIX) }
                ?.removePrefix(ArchiveWorker.TAG_OP_TYPE_PREFIX)
            val opTypeName = info.outputData.getString(ArchiveWorker.KEY_OPERATION_TYPE)
                ?: info.progress.getString(ArchiveWorker.KEY_OPERATION_TYPE)
                ?: tagOpType
                ?: OperationType.EXTRACT.name
            val opType = runCatching { OperationType.valueOf(opTypeName) }.getOrDefault(OperationType.EXTRACT)

            if (info.state.isFinished) {
                payloadFilesByOperationId.remove(operationId)?.let { file ->
                    runCatching { file.delete() }
                }
            }
            when (info.state) {
                WorkInfo.State.ENQUEUED,
                WorkInfo.State.BLOCKED,
                WorkInfo.State.RUNNING -> OperationProgress.Running(
                    operationType = opType,
                    processedBytes = info.progress.getLong(ArchiveWorker.KEY_PROCESSED_BYTES, 0L),
                    totalBytes = info.progress.getLong(ArchiveWorker.KEY_TOTAL_BYTES, 0L),
                    currentEntry = info.progress.getString(ArchiveWorker.KEY_CURRENT_ENTRY).orEmpty(),
                    completedEntries = info.progress.getInt(ArchiveWorker.KEY_COMPLETED_ENTRIES, 0),
                    totalEntries = info.progress.getInt(ArchiveWorker.KEY_TOTAL_ENTRIES, 0),
                )
                WorkInfo.State.SUCCEEDED -> OperationProgress.Succeeded(
                    operationType = opType,
                    outputName = info.outputData.getString(ArchiveWorker.KEY_OUTPUT_NAME).orEmpty(),
                    processedEntries = info.outputData.getInt(ArchiveWorker.KEY_COMPLETED_ENTRIES, 0),
                )
                WorkInfo.State.CANCELLED -> OperationProgress.Cancelled
                WorkInfo.State.FAILED -> {
                    if (info.outputData.getBoolean(ArchiveWorker.KEY_CANCELLED, false)) {
                        OperationProgress.Cancelled
                    } else {
                        OperationProgress.Failed(opType, decodeError(info.outputData))
                    }
                }
            }
        }
    }

    override fun cancelOperation(operationId: String) {
        immediateFailures.remove(operationId)
        payloadFilesByOperationId.remove(operationId)?.let { file ->
            runCatching { file.delete() }
        }
        runCatching {
            workManager.cancelWorkById(UUID.fromString(operationId))
        }
    }

    private inline fun enqueueSafely(
        opType: OperationType,
        buildData: (MutableList<File>) -> Data,
    ): String {
        cleanupStalePayloads()
        val createdPayloads = mutableListOf<File>()
        return try {
            val data = buildData(createdPayloads)
            val request = OneTimeWorkRequestBuilder<ArchiveWorker>()
                .setInputData(data)
                .addTag("${ArchiveWorker.TAG_OP_TYPE_PREFIX}${opType.name}")
                .build()
            val opId = request.id.toString()
            createdPayloads.firstOrNull()?.let { payloadFilesByOperationId[opId] = it }
            workManager.enqueue(request)
            opId
        } catch (t: Throwable) {
            createdPayloads.forEach { runCatching { it.delete() } }
            val syntheticId = UUID.randomUUID().toString()
            immediateFailures[syntheticId] = OperationProgress.Failed(
                operationType = opType,
                error = ArchiveExceptionHandler.handle(t),
            )
            syntheticId
        }
    }

    private fun Data.Builder.attachSources(
        sources: List<SafSourceItem>,
        createdPayloads: MutableList<File>,
    ): Data.Builder {
        val sourcesArray = ArchiveWorker.encodeSourcesArray(sources)
        val encoded = sourcesArray.toString()
        if (encoded.toByteArray(Charsets.UTF_8).size <= MAX_INLINE_DATA_BYTES) {
            putString(ArchiveWorker.KEY_SOURCES_JSON, encoded)
        } else {
            val payloadFile = writePayloadFile(
                JSONObject().put(ArchiveWorker.PAYLOAD_KEY_SOURCES, sourcesArray),
            )
            createdPayloads += payloadFile
            putString(ArchiveWorker.KEY_PAYLOAD_FILE, payloadFile.absolutePath)
        }
        return this
    }

    private fun Data.Builder.attachSelectedPaths(
        selectedPaths: Set<String>?,
        createdPayloads: MutableList<File>,
    ): Data.Builder {
        if (selectedPaths == null) return this
        val estimatedBytes = selectedPaths.sumOf { it.toByteArray(Charsets.UTF_8).size + 4 }
        if (estimatedBytes <= MAX_INLINE_DATA_BYTES) {
            putStringArray(ArchiveWorker.KEY_SELECTED_PATHS, selectedPaths.toTypedArray())
        } else {
            val pathsArray = JSONArray()
            selectedPaths.forEach { pathsArray.put(it) }
            val payloadFile = writePayloadFile(
                JSONObject().put(ArchiveWorker.PAYLOAD_KEY_SELECTED_PATHS, pathsArray),
            )
            createdPayloads += payloadFile
            putString(ArchiveWorker.KEY_PAYLOAD_FILE, payloadFile.absolutePath)
        }
        return this
    }

    private fun writePayloadFile(payload: JSONObject): File {
        if (!payloadDir.exists()) {
            payloadDir.mkdirs()
            restrictPermissions(payloadDir)
        }
        val file = File(payloadDir, "${UUID.randomUUID()}.json")
        file.writeText(payload.toString(), Charsets.UTF_8)
        restrictPermissions(file)
        return file
    }

    private fun restrictPermissions(file: File) {
        runCatching {
            file.setReadable(false, false)
            file.setReadable(true, true)
            file.setWritable(false, false)
            file.setWritable(true, true)
            if (file.isDirectory) {
                file.setExecutable(false, false)
                file.setExecutable(true, true)
            }
        }
    }

    private fun cleanupStalePayloads() {
        runCatching {
            val files = payloadDir.listFiles() ?: return
            val cutoff = System.currentTimeMillis() - STALE_PAYLOAD_MAX_AGE_MS
            for (file in files) {
                if (file.lastModified() < cutoff) {
                    file.delete()
                }
            }
        }
    }

    private fun Data.Builder.attachEncryptedPassword(password: CharArray?): Data.Builder {
        if (password != null && password.isNotEmpty()) {
            val encrypted = keystoreCipher.encrypt(password)
            putString(ArchiveWorker.KEY_PASSWORD_IV, encrypted.ivBase64)
            putString(ArchiveWorker.KEY_PASSWORD_CIPHER, encrypted.ciphertextBase64)
        }
        return this
    }

    private fun decodeError(data: Data): ArchiveError {
        val code = data.getString(ArchiveWorker.KEY_ERROR_CODE)
        val detail = data.getString(ArchiveWorker.KEY_ERROR_DETAIL)
        return when (code) {
            ArchiveWorker.ERROR_CORRUPTED -> ArchiveError.CorruptedArchive(
                detail = detail,
                possibleWrongPassword = data.getBoolean(ArchiveWorker.KEY_ERROR_POSSIBLE_WRONG_PASSWORD, false),
            )
            ArchiveWorker.ERROR_PASSWORD_REQUIRED -> ArchiveError.PasswordRequired
            ArchiveWorker.ERROR_INVALID_PASSWORD -> ArchiveError.InvalidPassword
            ArchiveWorker.ERROR_INSUFFICIENT_SPACE -> ArchiveError.InsufficientSpace(detail)
            ArchiveWorker.ERROR_ACCESS_DENIED -> ArchiveError.AccessDenied(detail)
            ArchiveWorker.ERROR_PATH_TRAVERSAL -> ArchiveError.PathTraversalDetected(detail.orEmpty())
            ArchiveWorker.ERROR_UNSUPPORTED_FORMAT -> ArchiveError.UnsupportedFormat(detail.orEmpty())
            ArchiveWorker.ERROR_UNSUPPORTED_OP -> ArchiveError.UnsupportedOperation(detail.orEmpty())
            else -> ArchiveError.IoFailure(detail)
        }
    }

    private companion object {
        const val MAX_INLINE_DATA_BYTES = 3072
        const val STALE_PAYLOAD_MAX_AGE_MS = 24L * 60L * 60L * 1000L
    }
}
