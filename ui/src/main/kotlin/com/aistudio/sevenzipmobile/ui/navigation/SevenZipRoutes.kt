package com.aistudio.sevenzipmobile.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
data object HomeRoute

@Serializable
data class ArchiveDetailRoute(
    val archiveUri: String,
    val archiveName: String,
)

@Serializable
data class OperationProgressRoute(
    val operationId: String,
    val operationTitle: String,
)
