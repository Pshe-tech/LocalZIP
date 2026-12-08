package com.aistudio.sevenzipmobile.ui.preview

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import androidx.core.net.toUri
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.WrapText
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.aistudio.sevenzipmobile.domain.model.ArchivePreviewContent
import com.aistudio.sevenzipmobile.ui.R
import com.aistudio.sevenzipmobile.ui.common.AdaptiveLayoutMetrics
import com.aistudio.sevenzipmobile.ui.common.formatByteSize
import com.aistudio.sevenzipmobile.ui.common.rememberAdaptiveLayout
import com.aistudio.sevenzipmobile.ui.components.ArchiveErrorCard
import com.aistudio.sevenzipmobile.ui.detail.PreviewUiState
import com.aistudio.sevenzipmobile.ui.theme.JetBrainsMonoFamily
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchivePreviewDialog(
    previewState: PreviewUiState,
    onRetry: () -> Unit,
    onExtractEntry: (String) -> Unit,
    onExternalHandoff: () -> Unit,
    onClose: () -> Unit,
) {
    if (previewState is PreviewUiState.Hidden) return

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val noExternalAppMessage = stringResource(R.string.preview_no_external_app)
    var wordWrap by rememberSaveable { mutableStateOf(true) }

    val openInExternalApp: (ArchivePreviewContent) -> Unit = { content ->
        val uri = content.contentUriString.toUri()
        val clip = ClipData.newRawUri("", uri)
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, content.mimeType)
            clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(viewIntent, content.fileName).apply {
            clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            context.startActivity(chooser)
            onExternalHandoff()
        } catch (_: ActivityNotFoundException) {
            coroutineScope.launch {
                snackbarHostState.showSnackbar(noExternalAppMessage)
            }
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
        ),
    ) {
        val headerTitle = when (previewState) {
            PreviewUiState.Hidden -> ""
            is PreviewUiState.Loading -> previewState.fileName
            is PreviewUiState.Ready -> previewState.content.fileName
            is PreviewUiState.Failed -> previewState.fileName
        }
        val readyContent = (previewState as? PreviewUiState.Ready)?.content

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val layout = rememberAdaptiveLayout(maxWidth = maxWidth, maxHeight = maxHeight)

            Scaffold(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("archive_preview_dialog"),
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                topBar = {
                    TopAppBar(
                        expandedHeight = layout.topBarHeight(hasSubtitle = readyContent != null),
                        navigationIcon = {
                            IconButton(
                                onClick = onClose,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("preview_close_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.action_close),
                                )
                            }
                        },
                        title = {
                            Column {
                                Text(
                                    text = headerTitle,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (readyContent != null) {
                                    Text(
                                        text = "${formatByteSize(readyContent.totalBytes)} • ${readyContent.mimeType}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        },
                        actions = {
                            if (readyContent is ArchivePreviewContent.Text) {
                                IconButton(
                                    onClick = { wordWrap = !wordWrap },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("preview_wrap_toggle"),
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.WrapText,
                                        contentDescription = stringResource(R.string.cd_toggle_word_wrap),
                                        tint = if (wordWrap) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                }
                            }
                            if (readyContent != null) {
                                IconButton(
                                    onClick = { onExtractEntry(readyContent.entryPath) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("preview_extract_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Unarchive,
                                        contentDescription = stringResource(R.string.preview_extract_file),
                                    )
                                }
                                IconButton(
                                    onClick = { openInExternalApp(readyContent) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("preview_open_external_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                        contentDescription = stringResource(R.string.cd_open_external),
                                    )
                                }
                            }
                        },
                    )
                },
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    when (previewState) {
                        PreviewUiState.Hidden -> Unit

                        is PreviewUiState.Loading -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                                modifier = Modifier
                                    .verticalScroll(rememberScrollState())
                                    .padding(layout.horizontalPadding),
                            ) {
                                CircularProgressIndicator(modifier = Modifier.testTag("preview_loading_indicator"))
                                Text(
                                    text = stringResource(R.string.preview_loading),
                                    style = MaterialTheme.typography.bodyLarge,
                                    textAlign = TextAlign.Center,
                                )
                                OutlinedButton(
                                    onClick = onClose,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("preview_cancel_button"),
                                ) {
                                    Text(stringResource(R.string.action_cancel))
                                }
                            }
                        }

                        is PreviewUiState.Failed -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(layout.horizontalPadding),
                                contentAlignment = Alignment.Center,
                            ) {
                                ArchiveErrorCard(
                                    error = previewState.error,
                                    onRetry = onRetry,
                                    modifier = Modifier.widthIn(max = layout.dialogMaxWidth),
                                )
                            }
                        }

                        is PreviewUiState.Ready -> {
                            when (val content = previewState.content) {
                                is ArchivePreviewContent.Text -> TextPreviewPane(
                                    content = content,
                                    wordWrap = wordWrap,
                                    layout = layout,
                                    onOpenExternal = { openInExternalApp(content) },
                                    onExtractEntry = { onExtractEntry(content.entryPath) },
                                )
                                is ArchivePreviewContent.Image -> ImagePreviewPane(
                                    content = content,
                                )
                                is ArchivePreviewContent.ExternalOnly -> ExternalOnlyPreviewPane(
                                    content = content,
                                    layout = layout,
                                    onOpenExternal = { openInExternalApp(content) },
                                    onExtractEntry = { onExtractEntry(content.entryPath) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TextPreviewPane(
    content: ArchivePreviewContent.Text,
    wordWrap: Boolean,
    layout: AdaptiveLayoutMetrics,
    onOpenExternal: () -> Unit,
    onExtractEntry: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        if (content.isTruncated) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("preview_truncated_banner"),
            ) {
                Column(
                    modifier = Modifier.padding(
                        horizontal = layout.horizontalPadding,
                        vertical = if (layout.isShortViewport) 6.dp else 10.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(
                            R.string.preview_truncated_notice,
                            formatByteSize(content.displayedBytes),
                            formatByteSize(content.totalBytes),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        TextButton(
                            onClick = onOpenExternal,
                            modifier = Modifier.minimumInteractiveComponentSize(),
                        ) {
                            Text(stringResource(R.string.preview_open_external))
                        }
                        TextButton(
                            onClick = onExtractEntry,
                            modifier = Modifier.minimumInteractiveComponentSize(),
                        ) {
                            Text(stringResource(R.string.preview_extract_file))
                        }
                    }
                }
            }
        }

        if (content.text.isEmpty() && content.totalBytes == 0L) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.preview_empty_file),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            val vScroll = rememberScrollState()
            val hScroll = rememberScrollState()
            val scrollModifier = if (wordWrap) {
                Modifier
                    .fillMaxSize()
                    .verticalScroll(vScroll)
            } else {
                Modifier
                    .fillMaxSize()
                    .verticalScroll(vScroll)
                    .horizontalScroll(hScroll)
            }
            SelectionContainer {
                Text(
                    text = content.text,
                    fontFamily = JetBrainsMonoFamily,
                    style = MaterialTheme.typography.bodyMedium,
                    softWrap = wordWrap,
                    modifier = scrollModifier
                        .padding(layout.horizontalPadding)
                        .testTag("preview_text_content"),
                )
            }
        }
    }
}

@Composable
private fun ImagePreviewPane(
    content: ArchivePreviewContent.Image,
) {
    var scale by remember(content.cacheToken) { mutableFloatStateOf(1f) }
    var offsetX by remember(content.cacheToken) { mutableFloatStateOf(0f) }
    var offsetY by remember(content.cacheToken) { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .pointerInput(content.cacheToken) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val newScale = (scale * zoom).coerceIn(1f, 6f)
                    scale = newScale
                    if (newScale > 1f) {
                        offsetX += pan.x
                        offsetY += pan.y
                    } else {
                        offsetX = 0f
                        offsetY = 0f
                    }
                }
            }
            .pointerInput(content.cacheToken) {
                detectTapGestures(
                    onDoubleTap = {
                        if (scale > 1.05f) {
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                        } else {
                            scale = 2.5f
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = File(content.cachedFilePath),
            contentDescription = stringResource(R.string.cd_preview_image),
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offsetX,
                    translationY = offsetY,
                )
                .testTag("preview_image_content"),
        )

        if (scale > 1.05f) {
            FilledTonalButton(
                onClick = {
                    scale = 1f
                    offsetX = 0f
                    offsetY = 0f
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("preview_reset_zoom_button"),
            ) {
                Icon(Icons.Filled.RestartAlt, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.preview_reset_zoom))
            }
        }
    }
}

@Composable
private fun ExternalOnlyPreviewPane(
    content: ArchivePreviewContent.ExternalOnly,
    layout: AdaptiveLayoutMetrics,
    onOpenExternal: () -> Unit,
    onExtractEntry: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                horizontal = layout.horizontalPadding,
                vertical = if (layout.isShortViewport) 12.dp else 24.dp,
            ),
        contentAlignment = Alignment.Center,
    ) {
        ElevatedCard(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 480.dp)
                .testTag("preview_external_card"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(if (layout.isNarrowWidth) 18.dp else 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.size(64.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.Description,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                }
                Text(
                    text = content.fileName,
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${formatByteSize(content.totalBytes)} • ${content.mimeType}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(R.string.preview_unsupported_inline),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = onOpenExternal,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 46.dp)
                        .minimumInteractiveComponentSize()
                        .testTag("preview_external_cta"),
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.preview_open_external),
                        maxLines = layout.itemTitleMaxLines,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedButton(
                    onClick = onExtractEntry,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 46.dp)
                        .minimumInteractiveComponentSize()
                        .testTag("preview_extract_cta"),
                ) {
                    Icon(Icons.Filled.Unarchive, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.preview_extract_file),
                        maxLines = layout.itemTitleMaxLines,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
