package me.shirazu.dshmizar.ui.conversation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.shirazu.dshmizar.FilePreviewFailure
import me.shirazu.dshmizar.FilePreviewKind
import me.shirazu.dshmizar.FilePreviewUiState
import me.shirazu.dshmizar.R
import me.shirazu.dshmizar.ui.Format
import me.shirazu.dshmizar.ui.design.Corner

/**
 * The delivered-file viewer as a sheet of its own.
 *
 * The header stays mounted while the body scrolls. PDF pages are rows, so the
 * renderer sees only pages that approach the viewport. DOCX has already been
 * reduced to bounded paragraphs before this Composable receives it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FilePreviewSheet(
    preview: FilePreviewUiState,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onShare: () -> Unit,
    onLoadPdfPage: (Int) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.fillMaxHeight(0.94f),
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
        ) {
            PreviewHeader(
                preview = preview,
                onDismiss = onDismiss,
                onShare = onShare,
            )
            Spacer(Modifier.height(10.dp))
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                PreviewBody(
                    preview = preview,
                    onRetry = onRetry,
                    onLoadPdfPage = onLoadPdfPage,
                )
            }
        }
    }
}

@Composable
private fun PreviewHeader(
    preview: FilePreviewUiState,
    onDismiss: () -> Unit,
    onShare: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                preview.name.ifBlank { stringResource(R.string.side_page_preview) },
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                preview.path,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        IconButton(
            onClick = onShare,
            enabled = !preview.loading && preview.sourceFile != null && !preview.sharing,
            modifier = Modifier.size(48.dp),
        ) {
            if (preview.sharing) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                Icon(
                    Icons.Default.Share,
                    contentDescription = stringResource(R.string.file_preview_share),
                )
            }
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
            Icon(
                Icons.Default.Close,
                contentDescription = stringResource(R.string.file_preview_close),
            )
        }
    }
    if (preview.shareFailure) {
        Text(
            stringResource(R.string.file_preview_share_failed),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
                .background(MaterialTheme.colorScheme.errorContainer, Corner.sm)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun PreviewBody(
    preview: FilePreviewUiState,
    onRetry: () -> Unit,
    onLoadPdfPage: (Int) -> Unit,
) {
    when {
        preview.loading -> PreviewNotice(
            title = stringResource(R.string.file_preview_loading),
            showProgress = true,
        )

        preview.failure != null -> PreviewFailure(preview.failure, onRetry)
        preview.unsupported -> PreviewNotice(
            title = stringResource(R.string.file_preview_unsupported, Format.bytes(preview.byteSize)),
            showProgress = false,
        )

        preview.kind == FilePreviewKind.IMAGE -> ImagePreview(preview)
        preview.kind == FilePreviewKind.PDF -> PdfPreview(preview, onLoadPdfPage)
        preview.kind == FilePreviewKind.DOCX -> TextPreview(
            text = preview.docxText.orEmpty(),
            truncated = false,
            markdown = false,
            byteSize = preview.byteSize,
        )

        preview.kind == FilePreviewKind.MARKDOWN -> TextPreview(
            text = preview.text.orEmpty(),
            truncated = preview.truncated,
            markdown = true,
            byteSize = preview.byteSize,
        )

        preview.kind == FilePreviewKind.TEXT -> TextPreview(
            text = preview.text.orEmpty(),
            truncated = preview.truncated,
            markdown = false,
            byteSize = preview.byteSize,
        )

        else -> PreviewNotice(
            title = stringResource(R.string.file_preview_unsupported, Format.bytes(preview.byteSize)),
            showProgress = false,
        )
    }
}

@Composable
private fun PreviewFailure(failure: FilePreviewFailure, onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.errorContainer, Corner.md)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            stringResource(failure.messageRes()),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onErrorContainer,
        )
        TextButton(onClick = onRetry) {
            Icon(
                Icons.Default.Refresh,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onErrorContainer,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(R.string.file_preview_retry),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }
}

@Composable
private fun PreviewNotice(title: String, showProgress: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, Corner.md)
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (showProgress) CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ImagePreview(preview: FilePreviewUiState) {
    val file = preview.sourceFile
    val bitmap by produceState<Bitmap?>(initialValue = null, file?.path, file?.length()) {
        value = withContext(Dispatchers.IO) {
            file?.takeIf { it.isFile }?.let(::decodeBoundedImage)
        }
    }
    if (bitmap == null) {
        PreviewNotice(stringResource(R.string.file_preview_image_failed), showProgress = false)
    } else {
        Image(
            bitmap = bitmap!!.asImageBitmap(),
            contentDescription = preview.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, Corner.md),
        )
    }
}

private fun decodeBoundedImage(file: java.io.File): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / sample > 4_096 ||
        bounds.outHeight / sample > 4_096 ||
        (bounds.outWidth.toLong() / sample) * (bounds.outHeight.toLong() / sample) > 12_000_000L
    ) {
        sample *= 2
    }
    return BitmapFactory.decodeFile(
        file.absolutePath,
        BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        },
    )
}

@Composable
private fun PdfPreview(
    preview: FilePreviewUiState,
    onLoadPdfPage: (Int) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(count = preview.pdfPageCount, key = { it }) { index ->
            LaunchedEffect(preview.requestId, index) { onLoadPdfPage(index) }
            val bitmap = preview.pdfPages[index]
            Column(modifier = Modifier.fillMaxWidth()) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = stringResource(R.string.file_preview_pdf_page, index + 1),
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh, Corner.md),
                    )
                } else if (index in preview.pdfFailedPages) {
                    PreviewNotice(
                        title = stringResource(R.string.file_preview_pdf_page_failed, index + 1),
                        showProgress = false,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(300.dp)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh, Corner.md),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    }
                }
                Text(
                    stringResource(R.string.file_preview_pdf_page, index + 1),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, start = 4.dp),
                )
            }
        }
        item {
            Text(
                stringResource(R.string.file_preview_pdf_pages, preview.pdfPageCount, preview.pdfPageCount),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 20.dp),
            )
        }
    }
}

@Composable
private fun TextPreview(
    text: String,
    truncated: Boolean,
    markdown: Boolean,
    byteSize: Long,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp),
    ) {
        SelectionContainer {
            if (markdown) {
                MarkdownMessage(
                    text = text,
                    color = MaterialTheme.colorScheme.onSurface,
                    codeColor = MaterialTheme.colorScheme.onSurface,
                    linkColor = MaterialTheme.colorScheme.primary,
                    onCopy = {},
                )
            } else {
                Text(
                    text,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh, Corner.md)
                        .padding(12.dp),
                )
            }
        }
        if (truncated) {
            Text(
                stringResource(R.string.file_preview_truncated, Format.bytes(byteSize)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

private fun FilePreviewFailure.messageRes(): Int = when (this) {
    FilePreviewFailure.READ -> R.string.file_preview_failed
    FilePreviewFailure.TOO_LARGE -> R.string.file_preview_too_large
    FilePreviewFailure.CACHE -> R.string.file_preview_cache_failed
    FilePreviewFailure.PDF -> R.string.file_preview_pdf_failed
    FilePreviewFailure.DOCX -> R.string.file_preview_docx_failed
    FilePreviewFailure.SHARE -> R.string.file_preview_share_failed
}
