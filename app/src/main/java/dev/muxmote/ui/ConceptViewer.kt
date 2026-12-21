package dev.muxmote.ui

import android.annotation.SuppressLint
import android.view.ViewGroup.LayoutParams
import android.webkit.MimeTypeMap
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.muxmote.remote.Concept
import dev.muxmote.remote.Concepts

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ConceptViewer(gallery: Concepts, item: Concept) {
  var files by remember { mutableStateOf<Map<String, ByteArray>?>(null) }
  var error by remember { mutableStateOf<String?>(null) }
  LaunchedEffect(item) { error = remote { files = gallery.open(item) } }
  Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    val snapshot = files
    when {
      error != null -> Text(error.orEmpty(), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
      snapshot == null -> CircularProgressIndicator()
      else -> AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
          WebView(context).apply {
            // WebView treats wrap_content as a zero-height CSS viewport, even inside a full-size AndroidView.
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            val origin = "https://${item.id}.invalid"
            settings.apply {
              allowFileAccess = false
              allowContentAccess = false
              blockNetworkLoads = true
              javaScriptEnabled = true
              builtInZoomControls = true
              displayZoomControls = false
              useWideViewPort = true
              loadWithOverviewMode = true
            }
            webViewClient = SnapshotClient(origin, snapshot)
            loadUrl("$origin/index.html")
          }
        },
        onRelease = WebView::destroy,
      )
    }
  }
}

/** A private origin per snapshot. No JavaScript bridge, filesystem, external navigation or network fallback. */
private class SnapshotClient(private val origin: String, private val files: Map<String, ByteArray>) : WebViewClient() {
  override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = !request.url.toString().startsWith("$origin/")

  override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
    val name = request.url.path.orEmpty().removePrefix("/").ifEmpty { "index.html" }
    val data = files[name]
    if (shouldOverrideUrlLoading(view, request) || data == null) {
      return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), null)
    }
    val mime = when (val extension = name.substringAfterLast('.').lowercase()) {
      "js", "mjs" -> "text/javascript"
      else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
    }
    val policy = "default-src 'self' data: blob:; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; connect-src 'self'; worker-src 'none'; form-action 'none'; object-src 'none'"
    return WebResourceResponse(mime, null, 200, "OK", mapOf("Content-Security-Policy" to policy, "Cache-Control" to "no-store"), data.inputStream())
  }
}
