package com.dunodoge.flowpage.feature.reader.external

import androidx.lifecycle.ViewModel
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ExternalContentNavigator
import com.dunodoge.flowpage.core.contracts.ExternalContentTarget
import com.dunodoge.flowpage.core.contracts.ExternalOpenOutcome
import com.dunodoge.flowpage.core.media.MediaPlaybackHandle
import com.dunodoge.flowpage.core.media.MediaSessionController
import com.dunodoge.flowpage.core.media.SchemeLauncher
import com.dunodoge.flowpage.core.media.VideoOpenPolicy
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.VideoContent
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Temporary external layer for videos, body links and the phase where an open failed (task 8.5 / design
 * D17 / R18-R25).
 *
 * - Video: [VideoOpenPolicy] decides. Embedded → an in-app WebView player layer (single instance, managed
 *   by [MediaSessionController]); PlayPage → the typed navigator opens it externally; NoVerifiedAction →
 *   an honest message, never a fake player (R27).
 * - Body link → an in-app temporary WebView layer. It NEVER writes a bookmark or a reading position, so
 *   the library count cannot change and the reading anchor is untouched when the layer closes (R22).
 * - Non-HTTP scheme → a confirmation is requested first; nothing is delivered unless the user confirms
 *   (R23). A missing handler or a failed open is reported honestly.
 * - [onStop]/[closeLayer] release the single media session, so leaving the reader, closing the layer,
 *   switching bookmarks or backgrounding the app stops audio with no background/double sound (R20/R21).
 *   The layer is fully closed on stop, so playback only restarts on an explicit user tap.
 */
class ExternalContentViewModel(
    private val navigator: ExternalContentNavigator?,
    private val schemeLauncher: SchemeLauncher?,
    private val mediaSession: MediaSessionController?,
) : ViewModel() {

    sealed interface Layer {
        data class Web(val url: String) : Layer
        data class Video(val video: VideoContent, val pageUrl: String) : Layer
    }

    private val _layer = MutableStateFlow<Layer?>(null)
    val layer: StateFlow<Layer?> = _layer.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _webFailed = MutableStateFlow(false)
    val webFailed: StateFlow<Boolean> = _webFailed.asStateFlow()

    private val _schemeConfirm = MutableStateFlow<String?>(null)
    val schemeConfirm: StateFlow<String?> = _schemeConfirm.asStateFlow()

    fun openVideo(video: VideoContent) {
        when (val target = VideoOpenPolicy.resolve(video)) {
            is ExternalContentTarget.Embedded -> {
                _webFailed.value = false
                _layer.value = Layer.Video(video, target.url.value)
            }

            is ExternalContentTarget.PlayPage -> openHttpTarget(target)

            is ExternalContentTarget.NoVerifiedAction ->
                _message.value = "该视频暂无可用的播放方式"

            // VideoOpenPolicy never produces these, but the sealed target stays exhaustive.
            else -> _message.value = "该视频暂无可用的播放方式"
        }
    }

    /** Opens a body link in the in-app temporary layer; non-HTTP links require explicit confirmation. */
    fun openLink(rawUrl: String) {
        if (!isHttp(rawUrl)) {
            requestScheme(rawUrl)
            return
        }
        _webFailed.value = false
        _layer.value = Layer.Web(rawUrl)
    }

    fun onWebLoadError() {
        if (_layer.value !is Layer.Web) return
        _webFailed.value = true
        _message.value = "网页加载失败，可改用浏览器打开"
    }

    /** R23/R24: fall back to the system browser for the current link when the in-app page fails. */
    fun openCurrentInBrowser() {
        val web = _layer.value as? Layer.Web ?: return
        openHttpTarget(ExternalContentTarget.HttpLink(requireHttp(web.url) ?: return))
    }

    /** Shows the explicit confirmation for a non-HTTP scheme (nothing is delivered yet). */
    fun requestScheme(schemeUri: String) {
        _schemeConfirm.value = schemeUri
    }

    /** User confirmed: attempt delivery exactly once; honest message when no handler accepts it. */
    fun confirmScheme() {
        val uri = _schemeConfirm.value
        _schemeConfirm.value = null
        if (uri == null) return
        val launched = schemeLauncher?.launch(uri) == true
        if (launched) {
            close()
        } else {
            _message.value = "未找到可打开该链接的应用"
        }
    }

    fun cancelScheme() {
        _schemeConfirm.value = null
    }

    fun dismissMessage() {
        _message.value = null
    }

    /** Attaches the embedded player surface to the single media session (stops any previous one). */
    fun attachPlayer(handle: MediaPlaybackHandle) {
        mediaSession?.attach(handle)
    }

    /** Background/leave/close: release the single media session and close the layer (no background audio). */
    fun onStop() {
        close()
    }

    fun closeLayer() {
        close()
    }

    private fun close() {
        mediaSession?.release()
        _layer.value = null
        _webFailed.value = false
        _message.value = null
        _schemeConfirm.value = null
    }

    private fun openHttpTarget(target: ExternalContentTarget): Unit {
        val navigator = navigator
        if (navigator == null) {
            _message.value = "暂无可用的打开方式"
            return
        }
        viewModelScope.launch {
            when (val result = navigator.open(target)) {
                is AppResult.Failure -> applyMessage(result.error.userMessage)
                is AppResult.Success -> when (val outcome = result.value) {
                    is ExternalOpenOutcome.Opened -> close()
                    ExternalOpenOutcome.Cancelled -> Unit
                    ExternalOpenOutcome.Unsupported -> applyMessage("该来源暂无可用打开方式")
                    is ExternalOpenOutcome.Failed -> applyMessage(outcome.error.userMessage)
                }
            }
        }
    }

    private fun applyMessage(text: String) {
        _message.value = text
    }

    private fun isHttp(raw: String): Boolean =
        raw.startsWith("http://", true) || raw.startsWith("https://", true)

    private fun requireHttp(raw: String): NormalizedUrl? =
        runCatching { NormalizedUrl.requireValid(raw) }.getOrNull()
}