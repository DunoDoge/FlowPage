package com.dunodoge.flowpage.feature.reader.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.dunodoge.flowpage.core.contracts.MediaErrorKind
import com.dunodoge.flowpage.core.contracts.ReaderImageState
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import java.io.File
import kotlin.math.abs

/**
 * Full-screen image viewer for ONE bookmark (task 8.4 / design D16 / R12-R16 / R25).
 *
 * Pinch and double-tap zoom, vertical scrolling of a tall image at 1x, horizontal swipe/buttons to switch
 * pages when there is more than one image (never a fake switch for a single image), an accessible close
 * button, and the real per-image state (Loading / Unavailable with single retry / Hidden). It renders only
 * the [images] it is given — the current bookmark's list — so no other bookmark can leak in.
 */
@Composable
fun ImageViewerScreen(
    images: List<ImageViewerViewModel.ViewerImage>,
    currentIndex: Int,
    imageState: ReaderImageState?,
    onClose: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val current = images.getOrNull(currentIndex)
    val hasMultiple = images.size > 1
    var scale by remember(current?.imageId) { mutableFloatStateOf(1f) }
    var offset by remember(current?.imageId) { mutableStateOf(Offset.Zero) }
    var dragAccumulator by remember(currentIndex) { mutableFloatStateOf(0f) }

    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        val nextScale = (scale * zoomChange).coerceIn(MIN_SCALE, MAX_SCALE)
        if (nextScale <= 1f) {
            scale = 1f
            offset = Offset.Zero
        } else {
            scale = nextScale
            offset += panChange
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("viewer.screen"),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AppTheme.spacing.md, vertical = AppTheme.spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                ViewerButton(
                    label = "关闭",
                    description = "关闭图片查看器",
                    tag = "viewer.close",
                    onClick = onClose,
                )
                if (hasMultiple) {
                    Text(
                        text = "${currentIndex + 1} / ${images.size}",
                        style = AppTheme.typography.labelLarge,
                        color = Color.White,
                        modifier = Modifier.testTag("viewer.counter"),
                    )
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .pointerInput(current?.imageId) {
                        detectTapGestures(
                            onDoubleTap = {
                                if (scale > 1f) {
                                    scale = 1f
                                    offset = Offset.Zero
                                } else {
                                    scale = DOUBLE_TAP_SCALE
                                }
                            },
                        )
                    }
                    .pointerInput(current?.imageId, scale, hasMultiple) {
                        if (!hasMultiple || scale != 1f) return@pointerInput
                        detectHorizontalDragGestures(
                            onHorizontalDrag = { _, dragAmount -> dragAccumulator += dragAmount },
                            onDragEnd = {
                                if (abs(dragAccumulator) > SWIPE_THRESHOLD_PX) {
                                    if (dragAccumulator < 0f) onNext() else onPrevious()
                                }
                                dragAccumulator = 0f
                            },
                            onDragCancel = { dragAccumulator = 0f },
                        )
                    }
                    .transformable(transformState),
                contentAlignment = Alignment.Center,
            ) {
                when (val state = imageState) {
                    is ReaderImageState.Cached -> ZoomableImage(
                        path = state.localPath,
                        description = current?.altText?.takeIf { it.isNotBlank() } ?: "图片",
                        scale = scale,
                        offset = offset,
                    )

                    is ReaderImageState.Unavailable -> ViewerUnavailable(
                        kind = state.kind,
                        onRetry = onRetry,
                    )

                    is ReaderImageState.Hidden -> ViewerLabel("图片已隐藏")

                    is ReaderImageState.Loading, null -> ViewerLoading()
                }
            }

            if (hasMultiple) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = AppTheme.spacing.md, vertical = AppTheme.spacing.xs),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    ViewerButton(
                        label = "上一张",
                        description = "上一张图片",
                        tag = "viewer.previous",
                        onClick = onPrevious,
                    )
                    ViewerButton(
                        label = "下一张",
                        description = "下一张图片",
                        tag = "viewer.next",
                        onClick = onNext,
                    )
                }
            }
        }
    }
}

@Composable
private fun ZoomableImage(path: String, description: String, scale: Float, offset: Offset) {
    val scrollState = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState, enabled = scale <= 1f),
    ) {
        AsyncImage(
            model = File(path),
            contentDescription = description,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentHeight()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                }
                .testTag("viewer.image"),
        )
    }
}

@Composable
private fun ViewerLoading() {
    Column(
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(color = Color.White)
        Text("正在加载图片…", style = AppTheme.typography.bodyMedium, color = Color.White)
    }
}

@Composable
private fun ViewerLabel(label: String) {
    Text(
        text = label,
        style = AppTheme.typography.bodyMedium,
        color = Color.White,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(AppTheme.spacing.xl),
    )
}

@Composable
private fun ViewerUnavailable(kind: MediaErrorKind, onRetry: () -> Unit) {
    val label = when (kind) {
        MediaErrorKind.OFFLINE -> "离线，图片未加载"
        MediaErrorKind.DECODE_FAILED -> "图片无法显示"
        MediaErrorKind.NOT_FOUND -> "图片不存在"
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ViewerLabel(label)
        ViewerButton(label = "重试", description = "重新加载图片", tag = "viewer.retry", onClick = onRetry)
    }
}

/**
 * Minimal viewer-local action with a guaranteed 48dp touch target, a readable white label on the dark
 * viewer surface and an explicit accessibility name/role (R25).
 */
@Composable
private fun ViewerButton(label: String, description: String, tag: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = description
                role = Role.Button
            }
            .padding(horizontal = AppTheme.spacing.md, vertical = AppTheme.spacing.sm)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, style = AppTheme.typography.labelLarge, color = Color.White)
    }
}

private const val MIN_SCALE = 1f
private const val MAX_SCALE = 5f
private const val DOUBLE_TAP_SCALE = 2.5f
private const val SWIPE_THRESHOLD_PX = 120f