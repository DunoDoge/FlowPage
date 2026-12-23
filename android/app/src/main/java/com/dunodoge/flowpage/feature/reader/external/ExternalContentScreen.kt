package com.dunodoge.flowpage.feature.reader.external

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.dunodoge.flowpage.core.media.MediaPlaybackHandle
import com.dunodoge.flowpage.core.ui.component.FeedbackBanner
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind

/**
 * Temporary overlay for videos / body links / scheme confirmation (task 8.5 / design D17 / R18-R25).
 *
 * The WebView is only ever a temporary surface: it never writes a bookmark or a reading position. Embedded
 * video pages are loaded with a desktop user agent so the verified platform page can play inline; the
 * single [MediaPlaybackHandle] is attached to the shared media session so closing/backgrounding stops
 * audio. Everything is readable for screen readers and every action meets the 48dp touch target.
 */
@Composable
fun ExternalContentScreen(
    layer: ExternalContentViewModel.Layer?,
    message: String?,
    webFailed: Boolean,
    schemeConfirm: String?,
    onClose: () -> Unit,
    onWebError: () -> Unit,
    onOpenInBrowser: () -> Unit,
    onConfirmScheme: () -> Unit,
    onCancelScheme: () -> Unit,
    onDismissMessage: () -> Unit,
    onAttachPlayer: (MediaPlaybackHandle) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (layer == null && message == null && schemeConfirm == null) return

    // A message with no layer (e.g. a play page that failed to open externally) must not cover the reader:
    // show only the banner so the article and its anchor stay visible.
    if (layer == null && schemeConfirm == null) {
        Box(modifier = modifier.fillMaxWidth().padding(AppTheme.spacing.md)) {
            FeedbackBanner(
                kind = FeedbackKind.WARNING,
                message = message.orEmpty(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("external.message"),
                actionLabel = "知道了",
                onAction = onDismissMessage,
            )
        }
        return
    }

    val darkBackground = layer is ExternalContentViewModel.Layer.Video
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(if (darkBackground) Color.Black else AppTheme.colors.surface)
            .testTag("external.screen"),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AppTheme.spacing.md, vertical = AppTheme.spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
            ) {
                ExternalActionButton(
                    label = "关闭",
                    description = "关闭临时页面",
                    tag = "external.close",
                    dark = darkBackground,
                    onClick = onClose,
                )
                Text(
                    text = titleOf(layer),
                    style = AppTheme.typography.labelLarge,
                    color = if (darkBackground) Color.White else AppTheme.colors.contentSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }

            if (message != null) {
                FeedbackBanner(
                    kind = FeedbackKind.WARNING,
                    message = message,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = AppTheme.spacing.md, vertical = AppTheme.spacing.xs)
                        .testTag("external.message"),
                    actionLabel = "知道了",
                    onAction = onDismissMessage,
                )
            }

            when (layer) {
                is ExternalContentViewModel.Layer.Video -> MediaPage(
                    url = layer.pageUrl,
                    desktopUserAgent = true,
                    onWebError = onWebError,
                    onAttachPlayer = onAttachPlayer,
                    modifier = Modifier.weight(1f),
                )

                is ExternalContentViewModel.Layer.Web -> MediaPage(
                    url = layer.url,
                    desktopUserAgent = false,
                    onWebError = onWebError,
                    onAttachPlayer = onAttachPlayer,
                    modifier = Modifier.weight(1f),
                )

                null -> Box(modifier = Modifier.weight(1f))
            }

            if (layer is ExternalContentViewModel.Layer.Web && webFailed) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(AppTheme.spacing.md),
                    horizontalArrangement = Arrangement.End,
                ) {
                    ExternalActionButton(
                        label = "用浏览器打开",
                        description = "用系统浏览器打开当前链接",
                        tag = "external.openInBrowser",
                        dark = false,
                        onClick = onOpenInBrowser,
                    )
                }
            }
        }
    }

    if (schemeConfirm != null) {
        AlertDialog(
            onDismissRequest = onCancelScheme,
            title = { Text("打开外部应用") },
            text = { Text("将离开应用打开：$schemeConfirm") },
            confirmButton = {
                TextButton(onClick = onConfirmScheme, modifier = Modifier.testTag("external.schemeConfirm")) {
                    Text("确认打开")
                }
            },
            dismissButton = {
                TextButton(onClick = onCancelScheme, modifier = Modifier.testTag("external.schemeCancel")) {
                    Text("取消")
                }
            },
        )
    }
}

private fun titleOf(layer: ExternalContentViewModel.Layer?): String = when (layer) {
    is ExternalContentViewModel.Layer.Video ->
        layer.video.title?.takeIf { it.isNotBlank() } ?: "视频"

    is ExternalContentViewModel.Layer.Web -> layer.url
    null -> ""
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun MediaPage(
    url: String,
    desktopUserAgent: Boolean,
    onWebError: () -> Unit,
    onAttachPlayer: (MediaPlaybackHandle) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val currentOnWebError by rememberUpdatedState(onWebError)
    val currentOnAttach by rememberUpdatedState(onAttachPlayer)
    val webView = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = true
            if (desktopUserAgent) {
                settings.userAgentString = DESKTOP_USER_AGENT
            }
            webViewClient = object : WebViewClient() {
                override fun onReceivedError(
                    view: WebView,
                    request: android.webkit.WebResourceRequest,
                    error: android.webkit.WebResourceError,
                ) {
                    if (request.isForMainFrame) currentOnWebError()
                }
            }
        }
    }
    LaunchedEffect(webView, url) {
        currentOnAttach(WebViewPlaybackHandle(webView))
        webView.loadUrl(url)
    }
    DisposableEffect(webView) {
        onDispose {
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.destroy()
        }
    }
    AndroidView(
        factory = { webView },
        modifier = modifier
            .fillMaxSize()
            .testTag("external.webPage"),
    )
}

/** Stops audio/load and releases the WebView; handed to the single [MediaSessionController]. */
private class WebViewPlaybackHandle(private val webView: WebView) : MediaPlaybackHandle {

    override fun stopPlayback() {
        webView.evaluateJavascript(
            "document.querySelectorAll('video,audio').forEach(function(m){try{m.pause();m.currentTime=0}catch(e){}});",
            null,
        )
        webView.onPause()
    }

    override fun release() {
        runCatching {
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.onPause()
            webView.removeAllViews()
            webView.destroy()
        }
    }
}

@Composable
private fun ExternalActionButton(
    label: String,
    description: String,
    tag: String,
    dark: Boolean,
    onClick: () -> Unit,
) {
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
        Text(
            text = label,
            style = AppTheme.typography.labelLarge,
            color = if (dark) Color.White else AppTheme.colors.contentPrimary,
        )
    }
}

/** Desktop UA so a verified platform page renders its player instead of the mobile download shell. */
private const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/124.0.0.0 Safari/537.36"