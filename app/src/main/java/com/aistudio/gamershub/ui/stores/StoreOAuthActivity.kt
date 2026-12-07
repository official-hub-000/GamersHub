package com.aistudio.gamershub.ui.stores

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.aistudio.gamershub.data.model.StoreType
import com.aistudio.gamershub.data.network.StoreClients
import com.aistudio.gamershub.ui.theme.GamersHubTheme
import kotlinx.coroutines.launch
import org.json.JSONObject

class StoreOAuthActivity : ComponentActivity() {
    private var amazonSession: StoreClients.AmazonPkceSession? = null
    private var loadingPage by mutableStateOf(true)
    private var statusText by mutableStateOf("")

    @OptIn(ExperimentalMaterial3Api::class)
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val storeName = intent.getStringExtra(EXTRA_STORE) ?: StoreType.GOG.name
        val store = runCatching { StoreType.valueOf(storeName) }.getOrDefault(StoreType.GOG)
        statusText = "Sign in to ${store.label}"

        val initialUrl = when (store) {
            StoreType.GOG -> StoreClients.GOG_AUTH_URL
            StoreType.EPIC -> StoreClients.EPIC_AUTH_URL
            StoreType.AMAZON -> StoreClients.createAmazonAuthSession().also { amazonSession = it }.authUrl
        }

        setContent {
            GamersHubTheme {
                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = { Text(statusText) },
                            navigationIcon = {
                                IconButton(onClick = { finish() }) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Cancel login")
                                }
                            }
                        )
                    }
                ) { padding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                    ) {
                        if (loadingPage) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    if (store == StoreType.GOG) {
                                        settings.userAgentString = StoreClients.GOG_USER_AGENT
                                    }
                                    webViewClient = object : WebViewClient() {
                                        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                            loadingPage = true
                                            if (url != null) handleUrl(store, view, url)
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            loadingPage = false
                                            if (store == StoreType.EPIC && url != null && url.contains("/id/api/redirect")) {
                                                view?.evaluateJavascript("document.body.innerText") { raw ->
                                                    val unquoted = raw.trim('"').replace("\\\"", "\"")
                                                    val code = runCatching { JSONObject(unquoted).optString("authorizationCode", "") }.getOrDefault("")
                                                    if (code.isNotEmpty()) completeEpicLogin(code)
                                                }
                                            }
                                        }

                                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                            val url = request?.url?.toString() ?: return false
                                            return handleUrl(store, view, url)
                                        }
                                    }
                                    loadUrl(initialUrl)
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    private fun handleUrl(store: StoreType, webView: WebView?, url: String): Boolean {
        return when (store) {
            StoreType.GOG -> {
                if (url.startsWith("https://embed.gog.com/on_login_success")) {
                    val frag = Uri.parse(url).fragment ?: return false
                    val fragUri = Uri.parse("x://x?$frag")
                    val access = fragUri.getQueryParameter("access_token") ?: return false
                    val refresh = fragUri.getQueryParameter("refresh_token")
                    val userId = fragUri.getQueryParameter("user_id")
                    statusText = "Finishing GOG sign-in..."
                    lifecycleScope.launch {
                        StoreClients.completeGogImplicitLogin(this@StoreOAuthActivity, access, refresh, userId)
                            .onSuccess {
                                setResult(RESULT_OK)
                                finish()
                            }
                            .onFailure {
                                Toast.makeText(this@StoreOAuthActivity, it.message, Toast.LENGTH_SHORT).show()
                                webView?.loadUrl(StoreClients.GOG_AUTH_URL)
                            }
                    }
                    true
                } else {
                    false
                }
            }
            StoreType.EPIC -> {
                val uri = Uri.parse(url)
                val code = uri.getQueryParameter("code") ?: uri.getQueryParameter("authorizationCode")
                if (!code.isNullOrEmpty() && url.contains("epicgames.com/id/api/redirect")) {
                    completeEpicLogin(code)
                    true
                } else {
                    false
                }
            }
            StoreType.AMAZON -> {
                val uri = Uri.parse(url)
                val code = uri.getQueryParameter("openid.oa2.authorization_code")
                val session = amazonSession
                if (!code.isNullOrEmpty() && session != null) {
                    statusText = "Registering Amazon device..."
                    lifecycleScope.launch {
                        StoreClients.exchangeAmazonAuthCode(this@StoreOAuthActivity, code, session)
                            .onSuccess {
                                setResult(RESULT_OK)
                                finish()
                            }
                            .onFailure {
                                Toast.makeText(this@StoreOAuthActivity, it.message, Toast.LENGTH_SHORT).show()
                            }
                    }
                    true
                } else {
                    false
                }
            }
        }
    }

    private fun completeEpicLogin(code: String) {
        statusText = "Exchanging Epic auth code..."
        lifecycleScope.launch {
            StoreClients.exchangeEpicAuthCode(this@StoreOAuthActivity, code)
                .onSuccess {
                    setResult(RESULT_OK)
                    finish()
                }
                .onFailure {
                    Toast.makeText(this@StoreOAuthActivity, it.message, Toast.LENGTH_SHORT).show()
                }
        }
    }

    companion object {
        private const val EXTRA_STORE = "extra_store"
        fun intentFor(ctx: Context, store: StoreType): Intent =
            Intent(ctx, StoreOAuthActivity::class.java).putExtra(EXTRA_STORE, store.name)
    }
}
