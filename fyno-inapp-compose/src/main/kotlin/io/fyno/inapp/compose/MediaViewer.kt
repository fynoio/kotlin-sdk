package io.fyno.inapp.compose

import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import androidx.compose.foundation.Image
import io.fyno.inapp.model.Attachment
import io.fyno.inapp.model.AttachmentType

/**
 * Full-screen in-app viewer for an attachment.
 *
 * Images are pinch-zoomable, video plays inline, documents render in a WebView.
 * Nothing leaves the app unless the user explicitly asks to open externally.
 */
@Composable
fun FynoMediaViewer(
    attachment: Attachment,
    onDismiss: () -> Unit,
    onOpenExternally: ((Attachment) -> Unit)? = null,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                // Scrim strong enough to isolate the foreground.
                .background(FynoTokens.Scrim),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(top = 64.dp, bottom = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                when (attachment.type) {
                    AttachmentType.IMAGE -> ZoomableImage(attachment)
                    AttachmentType.VIDEO, AttachmentType.AUDIO -> VideoPlayer(attachment)
                    else -> DocumentView(attachment)
                }
            }

            // Top bar: title on the left, close on the right. 48dp touch targets.
            Row(
                Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    attachment.name ?: attachment.type.name.lowercase()
                        .replaceFirstChar { it.uppercase() },
                    Modifier.weight(1f).padding(start = 8.dp),
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                )
                if (onOpenExternally != null) {
                    IconButton(
                        onClick = { onOpenExternally(attachment) },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(Icons.Filled.Download, "Open externally", tint = Color.White)
                    }
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Filled.Close, "Close", tint = Color.White)
                }
            }
        }
    }
}

@Composable
private fun ZoomableImage(attachment: Attachment) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    val painter = rememberAsyncImagePainter(attachment.url)
    val state = painter.state

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when (state) {
            is AsyncImagePainter.State.Loading ->
                CircularProgressIndicator(color = Color.White)
            is AsyncImagePainter.State.Error ->
                MediaError(
                    "Couldn't load this image",
                    state.result.throwable.message ?: attachment.url,
                )
            else -> Image(
                painter = painter,
                contentDescription = attachment.name ?: "Attachment image",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 5f)
                            if (scale > 1f) {
                                offsetX += pan.x
                                offsetY += pan.y
                            } else {
                                offsetX = 0f; offsetY = 0f
                            }
                        }
                    }
                    .graphicsLayer(
                        scaleX = scale, scaleY = scale,
                        translationX = offsetX, translationY = offsetY,
                    ),
            )
        }
    }
}

@Composable
private fun VideoPlayer(attachment: Attachment) {
    var failed by remember { mutableStateOf<String?>(null) }
    if (failed != null) {
        MediaError("Couldn't play this media", failed!!)
        return
    }
    AndroidView(
        modifier = Modifier.fillMaxWidth().heightIn(min = 200.dp),
        factory = { ctx ->
            VideoView(ctx).apply {
                setMediaController(MediaController(ctx).also { it.setAnchorView(this) })
                setOnPreparedListener { it.isLooping = false; start() }
                setOnErrorListener { _, what, extra ->
                    failed = "player error $what/$extra"
                    true
                }
                setVideoPath(attachment.url)
            }
        },
    )
}

@Composable
private fun DocumentView(attachment: Attachment) {
    var failed by remember { mutableStateOf<String?>(null) }
    if (failed != null) {
        MediaError("Couldn't display this document", failed!!)
        return
    }
    Surface(Modifier.fillMaxSize().padding(horizontal = 8.dp), color = Color.White) {
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    // No JS: this renders remote content the app did not author.
                    settings.javaScriptEnabled = false
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.loadWithOverviewMode = true
                    settings.useWideViewPort = true
                    webViewClient = object : WebViewClient() {
                        override fun onReceivedError(
                            view: WebView?,
                            request: android.webkit.WebResourceRequest?,
                            error: android.webkit.WebResourceError?,
                        ) {
                            if (request?.isForMainFrame == true) {
                                failed = error?.description?.toString() ?: "load failed"
                            }
                        }
                    }
                    loadUrl(attachment.url)
                }
            },
        )
    }
}

@Composable
private fun MediaError(headline: String, detail: String) {
    Column(
        Modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            Icons.Filled.ErrorOutline, null,
            tint = Color.White, modifier = Modifier.size(40.dp),
        )
        Text(headline, color = Color.White, style = MaterialTheme.typography.titleMedium)
        Text(
            detail,
            color = Color.White.copy(alpha = 0.7f),
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center,
        )
        Text(
            "Media must be served over HTTPS.",
            color = Color.White.copy(alpha = 0.7f),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}
