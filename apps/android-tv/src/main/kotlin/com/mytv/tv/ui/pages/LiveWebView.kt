package com.mytv.tv.ui.pages

import android.annotation.SuppressLint
import android.graphics.Color
import android.view.ViewGroup
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.mytv.tv.ui.uiNode

private const val DESKTOP_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
private const val WEBVIEW_PREFIX = "webview://"

/**
 * 官方网页直播（央视网/央视频等）：全屏 WebView 播放，隐藏页面外壳，只保留视频。
 * 线路格式：`webview://https://tv.cctv.com/live/cctv1/`。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun WebLiveStage(
    url: String,
    modifier: Modifier = Modifier,
) {
    val pageUrl = remember(url) { url.removePrefix(WEBVIEW_PREFIX) }
    var loadedUrl by remember { mutableStateOf("") }
    AndroidView(
        factory = { context ->
            WebView(context).apply {
                setBackgroundColor(Color.BLACK)
                layoutParams =
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    mediaPlaybackRequiresUserGesture = false
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    cacheMode = WebSettings.LOAD_DEFAULT
                    mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                    userAgentString = DESKTOP_UA
                    setSupportZoom(false)
                    builtInZoomControls = false
                    displayZoomControls = false
                    javaScriptCanOpenWindowsAutomatically = true
                }
                isHorizontalScrollBarEnabled = false
                isVerticalScrollBarEnabled = false
                webViewClient =
                    object : WebViewClient() {
                        override fun onPageFinished(
                            view: WebView?,
                            page: String?,
                        ) {
                            view?.evaluateJavascript(FULLSCREEN_JS, null)
                        }
                    }
            }
        },
        update = { view ->
            if (loadedUrl != pageUrl) {
                loadedUrl = pageUrl
                view.loadUrl(pageUrl)
            }
        },
        modifier =
            modifier
                .fillMaxSize()
                .uiNode(
                    id = "player.web",
                    role = "PAGE",
                    text = { "网页直播" },
                    focusable = false,
                ),
    )
}

/** 隐藏页面头尾与控件，把 video 铺满视口，并静音自动播放。 */
private const val FULLSCREEN_JS = """
(function() {
  var css = 'header,footer,nav,.header,.footer,.nav,.top,.bottom,.menu,.sidebar,' +
            '[class*="header"],[class*="footer"],[class*="nav"]{display:none!important}' +
            'body{margin:0!important;background:#000!important;overflow:hidden!important}' +
            'video{position:fixed!important;left:0!important;top:0!important;' +
            'width:100vw!important;height:100vh!important;object-fit:contain!important;' +
            'z-index:2147483647!important;background:#000!important}';
  var style = document.getElementById('mytv-web-style');
  if (!style) {
    style = document.createElement('style');
    style.id = 'mytv-web-style';
    (document.head || document.documentElement).appendChild(style);
  }
  style.innerHTML = css;
  var play = function() {
    var v = document.querySelector('video');
    if (!v) return;
    v.muted = false;
    v.controls = false;
    var p = v.play && v.play();
    if (p && p.catch) p.catch(function() { v.muted = true; v.play && v.play(); });
  };
  play();
  setInterval(play, 2000);
})();
"""
