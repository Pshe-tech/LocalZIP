package com.aistudio.sevenzipmobile.ui.common

import android.content.Context
import com.aistudio.sevenzipmobile.domain.model.ArchiveError
import com.aistudio.sevenzipmobile.ui.R
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow

fun formatByteSize(bytes: Long): String {
    if (bytes < 0L) return "—"
    if (bytes < 1024L) return "$bytes B"
    val exp = (ln(bytes.toDouble()) / ln(1024.0)).toInt().coerceIn(1, 4)
    val prefix = "KMGT"[exp - 1]
    val value = bytes / 1024.0.pow(exp.toDouble())
    return String.format(Locale.getDefault(), "%.1f %sB", value, prefix)
}

fun formatTimestamp(epochMillis: Long): String {
    if (epochMillis <= 0L) return "—"
    val formatter = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
    return formatter.format(Date(epochMillis))
}

fun ArchiveError.toLocalizedMessage(context: Context): String = when (this) {
    is ArchiveError.CorruptedArchive -> if (possibleWrongPassword) {
        context.getString(R.string.error_corrupted_or_password)
    } else {
        context.getString(R.string.error_corrupted_archive)
    }
    ArchiveError.PasswordRequired -> context.getString(R.string.error_password_required)
    ArchiveError.InvalidPassword -> context.getString(R.string.error_invalid_password)
    is ArchiveError.InsufficientSpace -> context.getString(R.string.error_insufficient_space)
    is ArchiveError.AccessDenied -> context.getString(R.string.error_access_denied)
    is ArchiveError.PathTraversalDetected ->
        context.getString(R.string.error_path_traversal, offendingPath)
    is ArchiveError.UnsupportedFormat ->
        context.getString(R.string.error_unsupported_format, formatName)
    is ArchiveError.UnsupportedOperation ->
        context.getString(R.string.error_unsupported_operation, reason)
    is ArchiveError.IoFailure ->
        context.getString(R.string.error_io_failure, detail ?: "Unknown")
}
