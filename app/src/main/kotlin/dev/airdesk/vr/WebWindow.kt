package dev.airdesk.vr

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.hypot

/**
 * Built-in Shizuku-free YouTube / web window rendered at full hardware acceleration via a private
 * VirtualDisplay + Presentation hosting a WebView directly onto a 3D SurfaceTexture.
 */
class WebWindow(
    private val activity: Activity,
    private val startUrl: String = YOUTUBE_URL,
    override val title: String = "YouTube",
) : Window3D(externalTexture = true) {
    private val texture = SurfaceTexture(tex)
    private val surface = Surface(texture)
    private val frameReady = AtomicBoolean()

    @Volatile private var virtualDisplay: VirtualDisplay? = null
    @Volatile private var presentation: WebPresentation? = null
    @Volatile private var webView: WebView? = null
    @Volatile var pageStatus = "Loading $title…"
        private set
    @Volatile private var canGoBackCached = false
    var onChanged: (() -> Unit)? = null

    init {
        pixelW = WEB_W
        pixelH = WEB_H
        hadContent = true
        texture.setDefaultBufferSize(pixelW, pixelH)
        texture.setOnFrameAvailableListener { frameReady.set(true) }
        activity.runOnUiThread(::startPresentation)
    }

    private fun startPresentation() {
        if (closed) return
        try {
            val dm = activity.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val vd = dm.createVirtualDisplay(
                "VYRA-Web",
                pixelW,
                pixelH,
                WEB_DPI,
                surface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION,
            )
            if (vd == null) {
                pageStatus = "Couldn't create web display"
                onChanged?.invoke()
                return
            }
            virtualDisplay = vd
            val pres = WebPresentation(activity, vd.display)
            presentation = pres
            pres.show()
            Log.i("VYRA", "WebWindow started: ${pixelW}x${pixelH}")
        } catch (e: Exception) {
            Log.e("VYRA", "WebWindow start failed", e)
            pageStatus = "Web error: ${e.message ?: e.javaClass.simpleName}"
            onChanged?.invoke()
        }
    }

    /** Mirrors Batash VR's FocusedWebView: keeps HTML input focus/carets active inside a VirtualDisplay. */
    private class FocusedWebView(ctx: Context) : WebView(ctx) {
        init { isFocusableInTouchMode = true }
        override fun hasWindowFocus(): Boolean = true
    }

    private var lookAttempts = 0
    private val lookRunnable = object : Runnable {
        override fun run() {
            val wv = webView ?: return
            if (closed) return
            wv.evaluateJavascript(JS_IS_TEXT_INPUT) { value ->
                if (closed) return@evaluateJavascript
                if (value == "true") {
                    onWantKeyboard?.invoke()
                } else if (++lookAttempts < 5) {
                    wv.postDelayed(this, 300L)
                }
            }
        }
    }

    private fun checkForTextField() {
        activity.runOnUiThread {
            val wv = webView ?: return@runOnUiThread
            wv.removeCallbacks(lookRunnable)
            lookAttempts = 0
            wv.postDelayed(lookRunnable, 120L)
        }
    }

    private inner class WebPresentation(ctx: Context, display: Display) : Presentation(ctx, display) {
        private lateinit var container: FrameLayout
        private var customView: View? = null
        private var customCallback: WebChromeClient.CustomViewCallback? = null

        @SuppressLint("SetJavaScriptEnabled")
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            container = FrameLayout(context).apply { setBackgroundColor(Color.BLACK) }
            val wv = FocusedWebView(context).apply {
                setBackgroundColor(Color.BLACK)
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    mediaPlaybackRequiresUserGesture = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    setSupportZoom(false)
                    builtInZoomControls = false
                    displayZoomControls = false
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val scheme = request.url.scheme?.lowercase() ?: return true
                        // Keep http/https navigation inside the VR WebView; block intent:// popouts.
                        return scheme != "http" && scheme != "https"
                    }

                    override fun onPageFinished(view: WebView, url: String) {
                        canGoBackCached = view.canGoBack()
                        pageStatus = "Ready"
                        onChanged?.invoke()
                    }

                    override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                        canGoBackCached = view.canGoBack()
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                        if (customView != null) {
                            callback.onCustomViewHidden()
                            return
                        }
                        customView = view
                        customCallback = callback
                        visibility = View.GONE
                        container.addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                    }

                    override fun onHideCustomView() {
                        val view = customView ?: return
                        container.removeView(view)
                        customView = null
                        customCallback?.onCustomViewHidden()
                        customCallback = null
                        visibility = View.VISIBLE
                    }
                }
                loadUrl(startUrl)
            }
            webView = wv
            container.addView(wv, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            setContentView(container, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
    }

    override fun updateTexture() {
        if (frameReady.getAndSet(false)) {
            try {
                texture.updateTexImage()
                texture.getTransformMatrix(texMatrix)
                hasFrame = true
            } catch (e: RuntimeException) {
                Log.w("VYRA", "WebWindow texture update", e)
            }
        }
    }

    override fun resizeTo(widthM: Float, heightM: Float) {
        size = (widthM / (pixelW * METERS_PER_PX)).coerceIn(0.6f, 2.6f)
    }

    fun navigate(url: String) {
        activity.runOnUiThread { if (!closed) webView?.loadUrl(url) }
    }

    fun goBack(): Boolean {
        if (!canGoBackCached) return false
        activity.runOnUiThread {
            val wv = webView ?: return@runOnUiThread
            if (wv.canGoBack()) wv.goBack()
            canGoBackCached = wv.canGoBack()
        }
        return true
    }

    fun reload() {
        activity.runOnUiThread { webView?.reload() }
    }

    fun scrollPage(direction: Int) {
        activity.runOnUiThread {
            val wv = webView ?: return@runOnUiThread
            val delta = direction * 420
            if (wv.canScrollVertically(direction)) wv.scrollBy(0, delta)
            else wv.evaluateJavascript("window.scrollBy({top:$delta,behavior:'smooth'})", null)
        }
    }

    fun mediaControl(play: Boolean) {
        val js = "(function(){var v=document.querySelector('video');if(!v)return;if($play)v.play();else v.pause();})()"
        activity.runOnUiThread { if (!closed) webView?.evaluateJavascript(js, null) }
    }

    fun openResult(index: Int) {
        if (index !in 1..9) return
        val js = JS_OPEN_RESULT.replace("INDEX", (index - 1).toString())
        activity.runOnUiThread { if (!closed) webView?.evaluateJavascript(js, null) }
    }

    fun showNumberMarkers(show: Boolean) {
        val js = if (show) JS_SHOW_NUMBERS else JS_HIDE_NUMBERS
        activity.runOnUiThread { if (!closed) webView?.evaluateJavascript(js, null) }
    }

    fun clickNumberedMarker(number: Int) {
        if (number !in 1..9) return
        val js = JS_CLICK_NUMBER.replace("INDEX", (number - 1).toString())
        activity.runOnUiThread { if (!closed) webView?.evaluateJavascript(js, null) }
    }

    fun setActive(on: Boolean) {
        activity.runOnUiThread {
            val wv = webView ?: return@runOnUiThread
            if (on) wv.onResume() else wv.onPause()
        }
    }

    private var downTime = 0L
    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false
    private var deadZone = 26f

    override fun touchDown(u: Float, v: Float, hand: Boolean) {
        deadZone = if (hand) 12f else 24f
        downTime = SystemClock.uptimeMillis()
        startX = (u * pixelW).coerceIn(0f, pixelW - 1f)
        startY = (v * pixelH).coerceIn(0f, pixelH - 1f)
        lastX = startX
        lastY = startY
        dragging = false
        dispatchTouch(MotionEvent.ACTION_DOWN, startX, startY)
    }

    override fun touchMove(u: Float, v: Float) {
        val x = (u * pixelW).coerceIn(0f, pixelW - 1f)
        val y = (v * pixelH).coerceIn(0f, pixelH - 1f)
        if (!dragging) {
            if (hypot(x - startX, y - startY) < deadZone) return
            dragging = true
        }
        dispatchTouch(MotionEvent.ACTION_MOVE, x, y)
        lastX = x
        lastY = y
    }

    override fun touchCancel() {
        dispatchTouch(MotionEvent.ACTION_CANCEL, lastX, lastY)
        dragging = false
    }

    override fun touchUp(allowTap: Boolean) {
        if (!dragging && !allowTap) return touchCancel()
        val wasDrag = dragging
        val x = if (wasDrag) lastX else startX
        val y = if (wasDrag) lastY else startY
        dispatchTouch(MotionEvent.ACTION_UP, x, y)
        if (!wasDrag) checkForTextField()
    }

    override fun typeText(text: String) {
        if (text.isEmpty()) return
        val quoted = JSONObject.quote(text)
        val js = JS_INSERT.replace("TEXT", quoted)
        activity.runOnUiThread { webView?.evaluateJavascript(js, null) }
    }

    override fun pressKey(keyCode: Int) {
        activity.runOnUiThread {
            val wv = webView ?: return@runOnUiThread
            when (keyCode) {
                KeyEvent.KEYCODE_DEL -> wv.evaluateJavascript(JS_DELETE, null)
                KeyEvent.KEYCODE_ENTER -> wv.evaluateJavascript(JS_ENTER, null)
            }
        }
    }

    private fun dispatchTouch(action: Int, x: Float, y: Float) {
        val dt = downTime
        activity.runOnUiThread {
            val target = presentation?.window?.decorView ?: webView ?: return@runOnUiThread
            val ev = MotionEvent.obtain(dt, SystemClock.uptimeMillis(), action, x, y, 0)
            target.dispatchTouchEvent(ev)
            ev.recycle()
        }
    }

    override fun scroll(u: Float, v: Float, h: Float, amount: Float) {
        activity.runOnUiThread {
            webView?.scrollBy((-h * 120f).toInt(), (-amount * 160f).toInt())
        }
    }

    override fun releaseTexture() {
        closed = true
        val pres = presentation
        val vd = virtualDisplay
        val wv = webView
        val st = texture
        val sf = surface
        presentation = null
        virtualDisplay = null
        webView = null
        st.setOnFrameAvailableListener(null)
        activity.runOnUiThread {
            runCatching {
                wv?.removeCallbacks(lookRunnable)
                wv?.stopLoading()
                wv?.loadUrl("about:blank")
                wv?.destroy()
            }
            runCatching { pres?.dismiss() }
            runCatching { vd?.release() }
            runCatching { sf.release() }
            runCatching { st.release() }
        }
        super.releaseTexture()
    }

    companion object {
        const val YOUTUBE_URL = "https://m.youtube.com"
        const val WEB_W = 1280
        const val WEB_H = 720
        const val WEB_DPI = 220

        // Shadow-DOM-aware JS hooks reverse-engineered from Batash VR (BrowserPanel.kt)
        private const val ACTIVE_JS =
            "var e=document.activeElement;while(e&&e.shadowRoot&&e.shadowRoot.activeElement)e=e.shadowRoot.activeElement;"
        private const val JS_IS_TEXT_INPUT =
            "(function(){${ACTIVE_JS}return !!e&&(e.isContentEditable||e.tagName=='TEXTAREA'||(e.tagName=='INPUT'&&!/button|submit|checkbox|radio|range|file|image|reset/.test(e.type)))})()"
        private const val JS_INSERT =
            "(function(t){${ACTIVE_JS}if(!e)return;var old=e.value;var ok=document.execCommand('insertText',false,t);if(old===undefined||(ok&&e.value!==old))return;var p=e.tagName=='TEXTAREA'?HTMLTextAreaElement:HTMLInputElement;var d=Object.getOwnPropertyDescriptor(p.prototype,'value');if(d&&d.set){d.set.call(e,old+t);e.dispatchEvent(new Event('input',{bubbles:true}));}})(TEXT)"
        private const val JS_DELETE =
            "(function(){${ACTIVE_JS}if(!e)return;var old=e.value;var ok=document.execCommand('delete',false,null);if(old===undefined||(ok&&e.value!==old))return;var p=e.tagName=='TEXTAREA'?HTMLTextAreaElement:HTMLInputElement;var d=Object.getOwnPropertyDescriptor(p.prototype,'value');if(d&&d.set&&old.length>0){d.set.call(e,old.slice(0,-1));e.dispatchEvent(new Event('input',{bubbles:true}));}})()"
        private const val JS_ENTER =
            "(function(){${ACTIVE_JS}if(!e)return;var o={key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true,cancelable:true};var go=e.dispatchEvent(new KeyboardEvent('keydown',o));e.dispatchEvent(new KeyboardEvent('keyup',o));if(!go)return;if(e.isContentEditable||(e.tagName=='TEXTAREA'&&!(e.form&&e.name=='q')))document.execCommand('insertText',false,'\\n');else if(e.form){if(e.form.requestSubmit)e.form.requestSubmit();else e.form.submit();}})()"
        private const val JS_OPEN_RESULT =
            "(function(){var seen=new Set();var items=[];var els=document.querySelectorAll('ytm-video-with-context-renderer a[href*=\"/watch\"],ytm-compact-video-renderer a[href*=\"/watch\"],ytd-video-renderer a#video-title,a[href*=\"/watch?v=\"],#search a[href]');for(var i=0;i<els.length;i++){var a=els[i],r=a.getBoundingClientRect(),h=a.href||'';if(!h||seen.has(h)||r.width<24||r.height<20)continue;seen.add(h);items.push(a);if(items.length>=9)break;}var t=items[INDEX];if(t){t.scrollIntoView({block:'center'});t.click();}})()"
        private const val JS_SHOW_NUMBERS =
            "(function(){var old=document.getElementById('vyra-num-badges');if(old)old.remove();var box=document.createElement('div');box.id='vyra-num-badges';box.style.cssText='position:fixed;inset:0;pointer-events:none;z-index:2147483647;';var list=[];var els=document.querySelectorAll('a[href],button,input:not([type=hidden]),[role=button]');for(var i=0;i<els.length&&list.length<9;i++){var el=els[i],r=el.getBoundingClientRect();if(r.width<16||r.height<16||r.bottom<0||r.top>window.innerHeight)continue;list.push(el);var b=document.createElement('span');b.textContent=String(list.length);b.style.cssText='position:fixed;left:'+Math.max(4,r.left)+'px;top:'+Math.max(4,r.top)+'px;background:rgba(16,132,255,0.92);color:#fff;font:bold 13px/18px sans-serif;padding:1px 6px;border-radius:9px;box-shadow:0 1px 4px rgba(0,0,0,0.45);';box.appendChild(b);}window.__vyraNumTargets=list;document.body.appendChild(box);})()"
        private const val JS_HIDE_NUMBERS =
            "(function(){var old=document.getElementById('vyra-num-badges');if(old)old.remove();window.__vyraNumTargets=[];})()"
        private const val JS_CLICK_NUMBER =
            "(function(){var t=(window.__vyraNumTargets||[])[INDEX];if(t){t.scrollIntoView({block:'center'});t.focus&&t.focus();t.click();}var old=document.getElementById('vyra-num-badges');if(old)old.remove();window.__vyraNumTargets=[];})()"
    }
}
