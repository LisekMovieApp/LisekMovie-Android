package com.lisekmovie.android.panel

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.ApiClient
import com.lisekmovie.android.data.ApiException
import com.lisekmovie.android.data.AppLanguage
import com.lisekmovie.android.data.Capabilities
import com.lisekmovie.android.data.Fingerprints
import com.lisekmovie.android.data.PanelSite
import com.lisekmovie.android.ui.components.IconAction
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.errorMessage
import com.lisekmovie.android.ui.settings.openUrl
import com.lisekmovie.android.ui.theme.LisekTheme
import com.lisekmovie.android.ui.theme.Tokens
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The administrator's panel: the server's own web panel in a WebView, signed in with a ticket
 * (data/Panel.kt), so every page of it is here and nobody types the password again.
 *
 * Only pages of this server open in it. Its session ends, and its cookies go, when it closes.
 * On a TV it fills the screen: the web app has its own navigation for the remote.
 */
class PanelActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    private val app get() = application as LisekApp
    private var web: WebView? = null
    private var site: PanelSite? = null
    private var loading by mutableStateOf(true)

    /** Text to show instead of the page. */
    private var problem by mutableStateOf<Int?>(null)

    /** The page waits for the files the user picks. */
    private var fileAnswer: ValueCallback<Array<Uri>>? = null
    private val pickFiles = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        fileAnswer?.onReceiveValue(if (result.resultCode == Activity.RESULT_OK) filesIn(result.data) else null)
        fileAnswer = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val session = app.session.value ?: return finish()
        val panel = PanelSite(session.baseUrl)
        site = panel
        val isTv = Capabilities.isTv(this)
        // Some televisions have no WebView at all.
        val view = runCatching {
            forgetPanel(panel)
            createWeb(panel)
        }.getOrNull()
        web = view
        setContent {
            LisekTheme(isTv = isTv) {
                Column(Modifier.fillMaxSize().background(Tokens.Base).safeDrawingPadding()) {
                    if (!isTv) Bar(session.server.name)
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (view != null) AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
                        val text = problem
                        when {
                            text != null -> Problem(text)
                            loading -> CircularProgressIndicator(color = Tokens.Gold)
                        }
                    }
                }
            }
        }
        onBackPressedDispatcher.addCallback(this) {
            val page = web
            if (problem == null && page != null && page.canGoBack()) page.goBack() else finish()
        }
        // Signed out, or another server: the panel is not theirs.
        lifecycleScope.launch {
            app.session.collect { if (it?.server?.id != session.server.id) finish() }
        }
        if (view == null) {
            loading = false
            problem = R.string.panel_no_webview
        } else {
            open(panel, view)
        }
    }

    private fun open(panel: PanelSite, view: WebView) {
        loading = true
        problem = null
        lifecycleScope.launch {
            val page = try {
                ApiClient.join(panel.base, app.api.panelTicket(inApp = true).path)
            } catch (e: ApiException) {
                if (e.status != 404) {
                    loading = false
                    problem = if (e.status == 403) R.string.panel_not_admin else errorMessage(e)
                    return@launch
                }
                // A server without tickets: its page asks to sign in.
                panel.signInPage
            }
            view.loadUrl(page.toString())
            view.requestFocus()
        }
    }

    /** The same panel in the browser, signed in there as well. */
    private fun openInBrowser() {
        val panel = site ?: return
        lifecycleScope.launch {
            val page = runCatching { ApiClient.join(panel.base, app.api.panelTicket(inApp = false).path) }.getOrDefault(panel.signInPage)
            openUrl(page.toString())
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWeb(panel: PanelSite): WebView = WebView(this).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(Color.BLACK)
        isFocusable = true
        isFocusableInTouchMode = true
        settings.apply {
            // The server's web app; pages of others never open here.
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
        }
        webViewClient = Pages(panel)
        webChromeClient = Files()
        // The panel makes its files in the page, where only a browser can save them.
        setDownloadListener { _, _, _, _, _ ->
            Toast.makeText(this@PanelActivity, R.string.panel_download, Toast.LENGTH_LONG).show()
        }
    }

    private inner class Pages(private val panel: PanelSite) : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false
            val url = request.url.toString()
            if (panel.owns(url)) return false
            if (request.url.scheme == "https" || request.url.scheme == "http") openUrl(url)
            return true
        }

        override fun onPageFinished(view: WebView, url: String) {
            loading = false
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) failed(R.string.error_connect)
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (!request.isForMainFrame) return
            // The address of the API alone, without the web panel in front of it.
            failed(if (response.statusCode == 404) R.string.panel_missing else R.string.error_generic)
        }

        /** The one certificate the user accepted for this server (data/Tls.kt), and no other. */
        @SuppressLint("WebViewClientOnReceivedSslError")
        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            val url = error.url?.toHttpUrlOrNull()
            val expected = url?.let { app.pinFor(it) }
            if (expected != null && panel.owns(url.toString()) && fingerprint(error) == expected) {
                handler.proceed()
            } else {
                handler.cancel()
                failed(R.string.error_certificate_untrusted)
            }
        }

        @RequiresApi(Build.VERSION_CODES.O)
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            // The system took its memory. Without this answer the whole app would end.
            web = null
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
            finish()
            return true
        }

        private fun failed(@StringRes text: Int) {
            loading = false
            problem = text
        }
    }

    private inner class Files : WebChromeClient() {
        override fun onShowFileChooser(view: WebView, answer: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            fileAnswer?.onReceiveValue(null)
            fileAnswer = answer
            return try {
                pickFiles.launch(params.createIntent())
                true
            } catch (_: ActivityNotFoundException) {
                fileAnswer = null
                Toast.makeText(this@PanelActivity, R.string.panel_no_files, Toast.LENGTH_LONG).show()
                false
            }
        }
    }

    /** Ends the panel's session on the server and forgets everything the WebView kept. */
    private fun forgetPanel(panel: PanelSite) {
        val cookies = CookieManager.getInstance()
        val token = PanelSite.sessionIn(cookies.getCookie(panel.base.toString()))
        if (token != null) app.appScope.launch { runCatching { app.api.endPanelSession(panel.base, token) } }
        cookies.removeAllCookies(null)
        cookies.flush()
        WebStorage.getInstance().deleteAllData()
    }

    override fun onDestroy() {
        super.onDestroy()
        fileAnswer?.onReceiveValue(null)
        fileAnswer = null
        val view = web ?: return
        web = null
        site?.let { runCatching { forgetPanel(it) } }
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
    }

    @Composable
    private fun Bar(server: String) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(R.drawable.ic_close, stringResource(R.string.panel_close), { finish() })
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(stringResource(R.string.panel_title), style = MaterialTheme.typography.titleMedium, color = Tokens.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(server, style = MaterialTheme.typography.bodySmall, color = Tokens.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconAction(R.drawable.ic_refresh, stringResource(R.string.panel_reload), { again() })
            IconAction(R.drawable.ic_globe, stringResource(R.string.panel_in_browser), { openInBrowser() })
        }
    }

    private fun again() {
        val view = web ?: return
        val panel = site ?: return
        if (problem != null) open(panel, view) else view.reload()
    }

    @Composable
    private fun Problem(@StringRes text: Int) {
        val focus = remember { FocusRequester() }
        LaunchedEffect(text) { runCatching { focus.requestFocus() } }
        Column(
            Modifier.fillMaxSize().background(Tokens.Base).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        ) {
            Text(
                stringResource(text),
                style = MaterialTheme.typography.bodyLarge,
                color = Tokens.TextPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 480.dp),
            )
            if (web != null) {
                LisekButton(stringResource(R.string.retry), onClick = { again() }, modifier = Modifier.focusRequester(focus))
            } else {
                LisekButton(stringResource(R.string.panel_in_browser), onClick = { openInBrowser() }, modifier = Modifier.focusRequester(focus))
            }
        }
    }

    companion object {
        fun intent(context: Context) = Intent(context, PanelActivity::class.java)

        /** The files of a finished file dialog: one, or several. */
        private fun filesIn(data: Intent?): Array<Uri>? {
            val many = data?.clipData
            if (many != null && many.itemCount > 0) return Array(many.itemCount) { many.getItemAt(it).uri }
            return data?.data?.let { arrayOf(it) }
        }

        /** SHA-256 of the certificate the page's server showed, or null. */
        private fun fingerprint(error: SslError): String? {
            val certificate = error.certificate ?: return null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                return certificate.x509Certificate?.let { Fingerprints.of(it.encoded) }
            }
            // Before Android 10 the certificate itself is only in the saved state.
            val der = android.net.http.SslCertificate.saveState(certificate)?.getByteArray("x509-certificate")
            return der?.let(Fingerprints::of)
        }
    }
}
