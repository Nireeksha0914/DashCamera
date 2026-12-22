package com.cpark.dashcamera

import android.os.Bundle
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import android.content.pm.ActivityInfo
import android.view.ViewGroup
import android.widget.FrameLayout
import android.view.Gravity
import android.widget.TextView
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.widget.Toast
import android.util.Log
import android.util.Base64
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.MediaStore
import android.content.ContentValues
import android.os.Handler
import android.os.Looper
import java.net.URL
import java.net.HttpURLConnection
import java.io.IOException

class MainActivity : AppCompatActivity() {

    private lateinit var connectScreen: View
    private var isCheckingCamera = false
    private var cameraPageLoaded = false
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var webView: WebView

    private var currentDownloadId: Long = -1L
    private var downloadReceiverRegistered = false

    private val downloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {

            if (intent?.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return

            val id = intent.getLongExtra(
                DownloadManager.EXTRA_DOWNLOAD_ID, -1L
            )

            if (id != currentDownloadId) return

            val manager = getSystemService(Context.DOWNLOAD_SERVICE)
                    as DownloadManager

            val query = DownloadManager.Query().setFilterById(id)
            val cursor = manager.query(query)

            if (cursor != null && cursor.moveToFirst()) {

                val status = cursor.getInt(
                    cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
                )

                if (status == DownloadManager.STATUS_SUCCESSFUL) {
                    Toast.makeText(
                        this@MainActivity,
                        "Video downloaded successfully!",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    Toast.makeText(
                        this@MainActivity,
                        "Video download failed!",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }

            cursor?.close()
            currentDownloadId = -1L
        }
    }

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private lateinit var chromeClient: WebChromeClient
    private var originalSystemUiVisibility = 0

    private val cameraUrl = "http://192.168.1.1:442/set"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.webView)
        val loadingText = findViewById<TextView>(R.id.loadingText)

        connectScreen = findViewById(R.id.connectScreen)

        loadingText.visibility = View.GONE
        webView.visibility = View.GONE
        connectScreen.visibility = View.VISIBLE


        WebView.setWebContentsDebuggingEnabled(true)

        webView.settings.javaScriptEnabled = true
        webView.settings.allowFileAccess = true
        webView.settings.mediaPlaybackRequiresUserGesture = false
        webView.settings.domStorageEnabled = true
        webView.settings.loadsImagesAutomatically = true
        webView.settings.useWideViewPort = true
        webView.settings.loadWithOverviewMode = true
        // Register download completion receiver
        val downloadFilter = IntentFilter(
            DownloadManager.ACTION_DOWNLOAD_COMPLETE
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(
                downloadReceiver,
                downloadFilter,
                Context.RECEIVER_NOT_EXPORTED
            )
        } else {
            registerReceiver(downloadReceiver, downloadFilter)
        }

        downloadReceiverRegistered = true

        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->

            Log.d("CAMERA_DOWNLOAD_TRACE", "VIDEO URL: $url")

            downloadVideoToGallery(url)
        }

        chromeClient = object : WebChromeClient() {

            override fun onShowCustomView(
                view: View,
                callback: CustomViewCallback
            ) {
                if (customView != null) {
                    callback.onCustomViewHidden()
                    return
                }

                customView = view
                customViewCallback = callback

                val decorView = window.decorView as FrameLayout
                originalSystemUiVisibility = decorView.systemUiVisibility

                webView.visibility = View.GONE

                val screenWidth = resources.displayMetrics.widthPixels
                val screenHeight = resources.displayMetrics.heightPixels

                view.rotation = 90f

                decorView.addView(
                    view,
                    FrameLayout.LayoutParams(
                        screenHeight,
                        screenWidth,
                        Gravity.CENTER
                    )
                )

                decorView.systemUiVisibility = (
                        View.SYSTEM_UI_FLAG_FULLSCREEN
                                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        )
            }

            override fun onHideCustomView() {
                val decorView = window.decorView as FrameLayout

                customView?.let {
                    decorView.removeView(it)
                }

                customView = null
                webView.visibility = View.VISIBLE


                decorView.systemUiVisibility = originalSystemUiVisibility

                customViewCallback?.onCustomViewHidden()
                customViewCallback = null
            }
        }

        webView.webChromeClient = chromeClient

        webView.webViewClient = object : WebViewClient() {

            override fun shouldInterceptRequest(
                view: WebView?,
                request: android.webkit.WebResourceRequest
            ): android.webkit.WebResourceResponse? {

                Log.d(
                    "CAMERA_DOWNLOAD_TRACE",
                    "REQUEST: ${request.method} ${request.url}"
                )

                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageStarted(
                view: WebView?,
                url: String?,
                favicon: android.graphics.Bitmap?
            ) {
                super.onPageStarted(view, url, favicon)


            }

            override fun onPageFinished(
                view: WebView?,
                url: String?
            ) {
                super.onPageFinished(view, url)

                val logoDataUri = assets.open("cpark_logo.png").use {
                    val bytes = it.readBytes()
                    "data:image/png;base64," +
                            Base64.encodeToString(bytes, Base64.NO_WRAP)
                }

                val redesignScript = """
                    (function() {
                    
                        if (window.cameraPageObserver) {
                            window.cameraPageObserver.disconnect();
                        }
                        
                        function removeStaModeSection() {
                            const allElements = Array.from(document.querySelectorAll("body *"));

                            const staHeading = allElements.find(el =>
                                el.children.length === 0 &&
                                (el.textContent || "").trim().toLowerCase() === "sta mode"
                            );

                            const apHeading = allElements.find(el =>
                                el.children.length === 0 &&
                                (el.textContent || "").trim().toLowerCase() === "ap mode"
                            );

                            if (!staHeading || !apHeading) return;

                            const staParents = [];
                            let current = staHeading;

                            while (current && current !== document.body) {
                                staParents.push(current);
                                current = current.parentElement;
                            }

                            let commonParent = apHeading;

                            while (
                                commonParent &&
                                commonParent !== document.body &&
                                !staParents.includes(commonParent)
                            ) {
                                commonParent = commonParent.parentElement;
                            }

                            if (!commonParent || commonParent === document.body) return;

                            const staBranch = staParents[staParents.indexOf(commonParent) - 1];

                            let apBranch = apHeading;

                            while (
                                apBranch.parentElement &&
                                apBranch.parentElement !== commonParent
                            ) {
                                apBranch = apBranch.parentElement;
                            }

                            if (!staBranch || !apBranch || staBranch === apBranch) return;

                            const children = Array.from(commonParent.children);
                            const staIndex = children.indexOf(staBranch);
                            const apIndex = children.indexOf(apBranch);

                            if (staIndex === -1 || apIndex <= staIndex) return;

                            children.slice(staIndex, apIndex).forEach(el => {
                                el.style.setProperty("display", "none", "important");
                            });
                        }
                        
                        window.cameraPageObserver = new MutationObserver(function() {
                            applyChannelSelectionDesign();
                            applyVideoPlaybackDesign();
                            applyLiveVideoSpacing();
                            removeStaModeSection();
                        });
                        
                        window.cameraPageObserver.observe(document.documentElement, {
                            childList: true,
                            subtree: true,
                            characterData: true
                        });
                        
                        removeStaModeSection();

                        setTimeout(removeStaModeSection, 500);
                        setTimeout(removeStaModeSection, 1500);
                        setTimeout(removeStaModeSection, 3000);
                        
                        
                        function applyChannelSelectionDesign() {
                            const pageText = (
                                document.body.innerText || ""
                            ).toLowerCase().replace(/\s+/g, " ");

                            const isChannelSelectionPage =
                                pageText.includes("channel number") &&
                                pageText.includes("play all") &&
                                /single[\s-]*channel/.test(pageText);

                            if (!isChannelSelectionPage) return;

                            document.body.setAttribute("data-page", "channel-selection");

                            if (!document.getElementById("channelSelectionStyle")) {
                                const style = document.createElement("style");
                                style.id = "channelSelectionStyle";

                                style.textContent = `
                                    html, body {
                                        background: #e6faf1 !important;
                                    }

                                    body[data-page="channel-selection"] {
                                        background: #e6faf1 !important;
                                        font-family: Arial, sans-serif !important;
                                        margin: 0 !important;
                                        padding: 100px 14px 20px !important;
                                        color: #075438 !important;
                                    }

                                    body[data-page="channel-selection"] table {
                                        width: 100% !important;
                                        background: #ffffff !important;
                                        border: none !important;
                                        border-radius: 22px !important;
                                        border-collapse: separate !important;
                                        border-spacing: 0 !important;
                                        padding: 14px !important;
                                        box-shadow: 0 6px 18px rgba(20,111,76,.10) !important;
                                        overflow: hidden !important;
                                    }

                                    body[data-page="channel-selection"] td,
                                    body[data-page="channel-selection"] th {
                                        background: #ffffff !important;
                                        border: none !important;
                                        color: #075438 !important;
                                        padding: 12px 8px !important;
                                        font-size: 17px !important;
                                        vertical-align: middle !important;
                                    }

                                    body[data-page="channel-selection"] select {
                                        width: 100% !important;
                                        min-height: 54px !important;
                                        box-sizing: border-box !important;
                                        border: 1px solid #c8ded3 !important;
                                        border-radius: 13px !important;
                                        background: #f7fcf9 !important;
                                        padding: 10px 14px !important;
                                        font-size: 17px !important;
                                    }

                                    body[data-page="channel-selection"] button,
                                    body[data-page="channel-selection"] input[type="button"],
                                    body[data-page="channel-selection"] input[type="submit"],
                                    body[data-page="channel-selection"] a {
                                        min-height: 76px !important;
                                        border: none !important;
                                        border-radius: 17px !important;
                                        background: #087b43 !important;
                                        color: #ffffff !important;
                                        font-size: 15px !important;
                                        font-weight: bold !important;
                                        padding: 12px 8px !important;
                                        white-space: normal !important;
                                        line-height: 1.3 !important;
                                        box-shadow: 0 5px 12px rgba(0,100,50,.12) !important;
                                    }

                                    body[data-page="channel-selection"] .channel-back-button {
                                        background: #e74c3c !important;
                                    }
                                `;

                                document.head.appendChild(style);
                            }

                            document.querySelectorAll(
                                "button, input[type='button'], input[type='submit'], a"
                            ).forEach(function(el) {
                                const label = (
                                    el.innerText || el.value || el.textContent || ""
                                ).trim().toLowerCase().replace(/\s+/g, " ");

                                if (label === "back") {
                                    el.classList.add("channel-back-button");
                                }
                            });
                        }

                        // Apply immediately
                        applyChannelSelectionDesign();

                        // Watch for dynamically loaded camera content
                        if (!window.channelSelectionObserver) {
                            window.channelSelectionObserver = new MutationObserver(function() {
                                applyChannelSelectionDesign();
                            });

                            window.channelSelectionObserver.observe(document.body, {
                                childList: true,
                                subtree: true,
                                characterData: true
                            });
                        }

                        // Retry after rendering
                        setTimeout(applyChannelSelectionDesign, 500);
                        setTimeout(applyChannelSelectionDesign, 1500);
                        setTimeout(applyChannelSelectionDesign, 3000);

                        
                        function applyVideoPlaybackDesign() {
                            const pageText = (
                                document.body.innerText || ""
                            ).toLowerCase().replace(/\s+/g, " ");

                            const isVideoPlaybackPage =
                                pageText.includes("channel number") &&
                                pageText.includes("stream type") &&
                                pageText.includes("start time") &&
                                pageText.includes("end time");

                            if (!isVideoPlaybackPage) return;

                            document.body.setAttribute("data-page", "video-playback");

                            if (!document.getElementById("videoPlaybackStyle")) {
                                const style = document.createElement("style");
                                style.id = "videoPlaybackStyle";

                                style.textContent = `
                                    html, body {
                                        background: #e6faf1 !important;
                                    }

                                    body[data-page="video-playback"] {
                                        background: #e6faf1 !important;
                                        font-family: Arial, sans-serif !important;
                                        margin: 0 !important;
                                        padding: 70px 14px 14px !important;
                                        color: #075438 !important;
                                    }

                                    body[data-page="video-playback"] table {
                                        width: 100% !important;
                                        background: #ffffff !important;
                                        border: none !important;
                                        border-radius: 20px !important;
                                        border-collapse: separate !important;
                                        border-spacing: 0 !important;
                                        overflow: hidden !important;
                                        box-shadow: 0 5px 16px rgba(0,100,60,.09) !important;
                                        margin: 12px 0 20px !important;
                                    }

                                    body[data-page="video-playback"] td,
                                    body[data-page="video-playback"] th {
                                        background: #ffffff !important;
                                        border-color: #e1eee7 !important;
                                        padding: 13px 10px !important;
                                        color: #075438 !important;
                                        font-size: 15px !important;
                                    }

                                    body[data-page="video-playback"] input:not([type="button"]):not([type="submit"]):not([type="checkbox"]),
                                    body[data-page="video-playback"] select {
                                        width: 100% !important;
                                        min-height: 48px !important;
                                        box-sizing: border-box !important;
                                        border: 1px solid #c8ded3 !important;
                                        border-radius: 12px !important;
                                        background: #f7fcf9 !important;
                                        padding: 10px !important;
                                        color: #172b22 !important;
                                        font-size: 15px !important;
                                    }

                                    body[data-page="video-playback"] button,
                                    body[data-page="video-playback"] input[type="button"],
                                    body[data-page="video-playback"] input[type="submit"] {
                                        min-height: 52px !important;
                                        border: none !important;
                                        border-radius: 14px !important;
                                        background: #087b43 !important;
                                        color: #ffffff !important;
                                        font-size: 16px !important;
                                        font-weight: bold !important;
                                        padding: 10px 18px !important;
                                    }

                                    body[data-page="video-playback"] .video-back-button {
                                        background: #e74c3c !important;
                                    }

                                    body[data-page="video-playback"] table:last-of-type th {
                                        background: #d5f5e5 !important;
                                        color: #075438 !important;
                                        font-weight: bold !important;
                                    }
                                `;

                                document.head.appendChild(style);
                            }

                            document.querySelectorAll(
                                "button, input[type='button'], input[type='submit'], a"
                            ).forEach(function(el) {
                                const label = (
                                    el.innerText || el.value || el.textContent || ""
                                ).trim().toLowerCase();

                                if (label === "back") {
                                    el.classList.add("video-back-button");
                                }
                            });
                        }

                        // Check immediately
                        applyVideoPlaybackDesign();

                        // Watch for camera page content loaded dynamically
                        if (!window.videoPlaybackObserver) {
                            window.videoPlaybackObserver = new MutationObserver(function() {
                                applyVideoPlaybackDesign();
                            });

                            window.videoPlaybackObserver.observe(document.body, {
                                childList: true,
                                subtree: true,
                                characterData: true
                            });
                        }

                        // Retry after the page finishes rendering
                        setTimeout(applyVideoPlaybackDesign, 500);
                        setTimeout(applyVideoPlaybackDesign, 1500);
                        setTimeout(applyVideoPlaybackDesign, 3000);
        
                        
                        // Separate Single Channel and Play All layouts
                        function applyLiveVideoSpacing() {
                            const videos = document.querySelectorAll("video");

                            if (!videos.length) return;

                            const pageText = (
                                document.body.innerText || ""
                            ).toLowerCase();

                            // Do not affect Video Playback settings page
                            if (
                                pageText.includes("stream type") &&
                                pageText.includes("start time") &&
                                pageText.includes("end time")
                            ) return;

                            // PLAY ALL: 2 or more camera videos
                            if (videos.length >= 2) {
                                document.body.setAttribute("data-page", "play-all");

                                document.documentElement.style.setProperty(
                                    "height", "100%", "important"
                                );

                                document.body.style.setProperty(
                                    "margin", "0", "important"
                                );

                                document.body.style.setProperty(
                                    "padding", "0", "important"
                                );

                                document.body.style.setProperty(
                                    "width", "100%", "important"
                                );

                                document.body.style.setProperty(
                                    "height", "100vh", "important"
                                );

                                document.body.style.setProperty(
                                    "display", "block", "important"
                                );

                                document.body.style.setProperty(
                                    "overflow", "hidden", "important"
                                );

                                videos.forEach(function(video) {
                                    const playerContainer = video.parentElement;

                                    playerContainer.style.setProperty(
                                        "display", "block", "important"
                                    );

                                    playerContainer.style.setProperty(
                                        "width", "100vw", "important"
                                    );

                                    playerContainer.style.setProperty(
                                        "height", "32.5vh", "important"
                                    );

                                    playerContainer.style.setProperty(
                                        "margin", "0 auto 0.5vh", "important"
                                    );

                                    playerContainer.style.setProperty(
                                        "padding", "0", "important"
                                    );

                                    video.style.setProperty(
                                        "display", "block", "important"
                                    );

                                    video.style.setProperty(
                                        "width", "100vw", "important"
                                    );

                                    video.style.setProperty(
                                        "max-width", "100vw", "important"
                                    );

                                    video.style.setProperty(
                                        "height", "32.5vh", "important"
                                    );

                                    video.style.setProperty(
                                        "object-fit", "fill", "important"
                                    );

                                    video.style.setProperty(
                                        "margin", "0", "important"
                                    );
                                });

                                return;
                            }

                            // SINGLE CHANNEL: preserve the existing layout
                            if (videos.length === 1) {
                                document.body.removeAttribute("data-page");

                                const video = videos[0];
                                const playerContainer = video.parentElement;

                                document.documentElement.style.setProperty(
                                    "height", "100%", "important"
                                );

                                document.body.style.setProperty(
                                    "width", "100%", "important"
                                );

                                document.body.style.setProperty(
                                    "height", "100vh", "important"
                                );

                                document.body.style.setProperty(
                                    "min-height", "100vh", "important"
                                );

                                document.body.style.setProperty(
                                    "margin", "0", "important"
                                );

                                document.body.style.setProperty(
                                    "display", "flex", "important"
                                );

                                document.body.style.setProperty(
                                    "flex-direction", "column", "important"
                                );

                                document.body.style.setProperty(
                                    "justify-content", "center", "important"
                                );

                                document.body.style.setProperty(
                                    "align-items", "center", "important"
                                );

                                playerContainer.style.setProperty(
                                    "width", "100vw", "important"
                                );

                                playerContainer.style.setProperty(
                                    "max-width", "100vw", "important"
                                );

                                video.style.setProperty(
                                    "width", "100vw", "important"
                                );

                                video.style.setProperty(
                                    "max-width", "100vw", "important"
                                );

                                video.style.setProperty(
                                    "height", "500px", "important"
                                );

                                video.style.setProperty(
                                    "object-fit", "fill", "important"
                                );

                                video.style.setProperty(
                                    "margin", "0", "important"
                                );
                            }
                        }


                        applyLiveVideoSpacing();
                        
                        // Detect Media settings page only
                        const mediaPageText = (
                            document.body.innerText || ""
                        ).toLowerCase();

                        const isMediaPage =
                            mediaPageText.includes("channel count") &&
                            mediaPageText.includes("external camera") &&
                            mediaPageText.includes("pre-allocation");

if (isMediaPage) {
    document.body.setAttribute("data-page", "media");

    const mediaStyle = document.createElement("style");

    mediaStyle.textContent = `
        body[data-page="media"] {
            background: #e6faf1 !important;
            font-family: Arial, sans-serif !important;
            padding: 60px 12px 12px !important;
            margin: 0 !important;
        }

        body[data-page="media"] table {
            width: 100% !important;
            background: #ffffff !important;
            border-radius: 18px !important;
            overflow: hidden !important;
            border-collapse: separate !important;
            border-spacing: 0 !important;
            box-shadow: 0 5px 15px rgba(0,100,60,.08);
        }

        body[data-page="media"] th {
            background: #d5f5e5 !important;
            color: #075438 !important;
            font-weight: bold !important;
        }

        body[data-page="media"] td {
            background: #ffffff !important;
            border-color: #dceee5 !important;
        }

        body[data-page="media"] select,
        body[data-page="media"] input {
            border: 1px solid #d6e4dc !important;
            border-radius: 12px !important;
            background: #f9fcfa !important;
            padding: 9px !important;
        }

        body[data-page="media"] button {
            background: #087b43 !important;
            color: white !important;
            border: none !important;
            border-radius: 14px !important;
        }
    `;
        const saveControl = Array.from(
            document.querySelectorAll("button, input, [role='button'], a")
        ).find(function(el) {
            const label = (
                el.innerText ||
                el.value ||
                el.getAttribute("aria-label") ||
                el.title ||
                ""
            ).trim().toLowerCase();

            return label === "save";
        });

        if (saveControl) {
            saveControl.style.setProperty(
                "background", "#087b43", "important"
            );
            saveControl.style.setProperty(
                "color", "#ffffff", "important"
            );
            saveControl.style.setProperty(
                "border", "none", "important"
            );
            saveControl.style.setProperty(
                "border-radius", "14px", "important"
            );
            saveControl.style.setProperty(
                "visibility", "visible", "important"
            );
        }
    document.head.appendChild(mediaStyle);
}
                        else {
                            document.body.removeAttribute("data-page");
                            const oldMediaStyle =
                                document.getElementById("mediaReferenceStyle");
                            if (oldMediaStyle) oldMediaStyle.remove();
                            const oldMediaHeader =
                                document.getElementById("mediaCustomHeader");
                            if (oldMediaHeader) oldMediaHeader.remove();
                        }
                       
                        // Detect WLAN page only
                        const wlanPageText = (document.body.innerText || "").toLowerCase();
                        const isWlanPage =
                            wlanPageText.includes("ap mode") &&
                            wlanPageText.includes("wlan mode");

                        if (isWlanPage) {
                            document.body.setAttribute("data-page", "wlan");
                            const oldWlanStyle = document.getElementById("wlanReferenceStyle");
                            if (oldWlanStyle) oldWlanStyle.remove();

                            // Find the original WLAN controls without replacing them.
                            function wlanText(el) {
                                return (el.innerText || el.value || el.textContent || "")
                                    .trim().toLowerCase();
                            }

                            function findWlanLabel(label) {
                                return Array.from(document.querySelectorAll("body *")).find(el =>
                                    el.children.length === 0 &&
                                    wlanText(el) === label
                                );
                            }

                            // Mark the original rows containing each section heading.
                            ["sta mode", "ap mode", "wlan mode"].forEach(label => {
                                const heading = findWlanLabel(label);
                                if (!heading) return;

                                const row = heading.closest("tr");
                                if (row) row.classList.add("wlan-heading-row");
                            });
                            
                            
                            // Remove the complete STA MODE section
                            const wlanTable = findWlanLabel("sta mode")?.closest("table");

                            if (wlanTable) {
                                const rows = Array.from(wlanTable.querySelectorAll("tr"));

                                const staIndex = rows.findIndex(row =>
                                    row.innerText.toLowerCase().includes("sta mode")
                                );

                                if (staIndex !== -1) {
                                    let apIndex = rows.findIndex((row, index) =>
                                        index > staIndex &&
                                        row.innerText.toLowerCase().includes("ap mode")
                                    );

                                    if (apIndex !== -1) {
                                        rows.slice(staIndex, apIndex).forEach(row => {
                                            row.style.setProperty("display", "none", "important");
                                        });
                                    }
                                }
                            }

                            // Mark the original action buttons.
                            const actionNames = ["sync", "save", "reboot", "back"];
                            const actionButtons = actionNames.map(name =>
                                Array.from(document.querySelectorAll(
                                    "button, input[type='button'], input[type='submit'], a"
                                )).find(el => wlanText(el) === name)
                            );

                            actionButtons.forEach((button, index) => {
                                if (button) button.classList.add(
                                    ["wlan-sync", "wlan-save", "wlan-reboot", "wlan-back"][index]
                                );
                            });

                            const wlanStyle = document.createElement("style");
                            wlanStyle.id = "wlanReferenceStyle";

                            wlanStyle.textContent = `
                                body[data-page="wlan"] {
                                    background: #e6faf1 !important;
                                    font-family: Arial, sans-serif !important;
                                    margin: 0 !important;
                                    padding: 12px !important;
                                    color: #075438 !important;
                                }

                                body[data-page="wlan"] table {
                                    width: 100% !important;
                                    background: #fff !important;
                                    border: none !important;
                                    border-radius: 20px !important;
                                    border-collapse: separate !important;
                                    border-spacing: 0 10px !important;
                                    padding: 12px !important;
                                    box-shadow: 0 6px 18px rgba(20,111,76,.10) !important;
                                }

                                body[data-page="wlan"] th {
                                    color: #075438 !important;
                                    font-size: 20px !important;
                                    font-weight: 700 !important;
                                    text-align: left !important;
                                    padding: 16px 10px !important;
                                }

                                body[data-page="wlan"] td {
                                    padding: 12px 8px !important;
                                    color: #075438 !important;
                                    font-size: 16px !important;
                                    vertical-align: middle !important;
                                }

                                body[data-page="wlan"] input:not([type="button"]):not([type="submit"]),
                                body[data-page="wlan"] select {
                                    width: 100% !important;
                                    max-width: 100% !important;
                                    min-width: 0 !important;
                                    min-height: 48px !important;
                                    box-sizing: border-box !important;
                                    border: 1px solid #c8ded3 !important;
                                    border-radius: 12px !important;
                                    background: #f7fcf9 !important;
                                    padding: 10px 12px !important;
                                    font-size: 16px !important;
                                }

                                body[data-page="wlan"] button,
                                body[data-page="wlan"] input[type="button"],
                                body[data-page="wlan"] input[type="submit"],
                                body[data-page="wlan"] a {
                                    min-height: 56px !important;
                                    border: none !important;
                                    border-radius: 15px !important;
                                    background: #087b43 !important;
                                    color: #fff !important;
                                    font-size: 17px !important;
                                    font-weight: 700 !important;
                                    padding: 12px 18px !important;
                                    box-shadow: 0 4px 10px rgba(0,100,50,.12) !important;
                                }

                                body[data-page="wlan"] .wlan-reboot {
                                    background: #d9362b !important;
                                }

                                body[data-page="wlan"] .wlan-heading-row th,
                                body[data-page="wlan"] .wlan-heading-row td {
                                    color: #075438 !important;
                                    font-weight: 700 !important;
                                    font-size: 20px !important;
                                    padding-top: 22px !important;
                                }

                                body[data-page="wlan"] {
                                    overflow-x: hidden !important;
                                }
                            `;

                            document.head.appendChild(wlanStyle);
                        }
                       
                        
                        // Hide Media information / warning section
                        const warningItems = Array.from(
                            document.querySelectorAll("li")
                        );

                        warningItems.forEach(function(item) {
                            if (
                                item.innerText.toLowerCase().includes(
                                    "the number of channels is greater than 2"
                                )
                            ) {
                                const list = item.closest("ul, ol");

                                if (list) {
                                    list.style.setProperty(
                                        "display", "none", "important"
                                    );
                                }
                            }
                        });
                        const unwanted = [
                            "Status Info",
                            "AI",
                            "System",
                            "Platform",
                            "GPS",
                            "Dial",
                            "Log Parameters"
                        ];

                        const elements = Array.from(
                            document.querySelectorAll(
                                "button, a, [role='button'], input"
                            )
                        );

                        function getText(element) {
                            return (
                                element.innerText ||
                                element.value ||
                                element.textContent ||
                                ""
                            ).trim().replace(/\s+/g, " ").toLowerCase();
                        }

                        unwanted.forEach(function(label) {
                            elements.forEach(function(element) {
                                if (getText(element) === label.toLowerCase()) {
                                    element.style.setProperty(
                                        "display", "none", "important"
                                    );
                                }
                            });
                        });
                       
                       // Remove complete Looping Rec row
                       const loopingElements = Array.from(
                           document.querySelectorAll("body *")
                       );

                       const loopingLabel = loopingElements.find(function(el) {
                           return el.children.length === 0 &&
                               el.textContent.trim().toLowerCase() === "looping rec";
                       });

                       if (loopingLabel) {
                           let row = loopingLabel;

                           for (let i = 0; i < 6; i++) {
                               if (!row.parentElement) break;

                               row = row.parentElement;

                               if (
                                   row.querySelector("select, input") &&
                                   row.textContent.toLowerCase().includes("looping rec")
                               ) {
                                   row.style.setProperty(
                                       "display", "none", "important"
                                   );
                                   break;
                               }
                           }
                       }
                       
                       
                        // Find the four original camera buttons.
                        function findControl(label) {
                            return elements.find(function(element) {
                                return getText(element) === label.toLowerCase();
                            });
                        }

                        const media = findControl("Media");
                        const wlan = findControl("Wlan");
                        const live = findControl("Real-time monitoring");
                        const download = findControl("Video download");
                        const system = findControl("System");

                        // Redesign only the main menu.
                        // Other camera pages remain unchanged.
                        if (!media || !wlan || !live || !download) {
                            return;
                        }

                        if (document.getElementById("dashHomeDesign")) {
                            return;
                        }

                        const originalControls = [
                            media, wlan, live, download
                        ];

                        originalControls.forEach(function(element) {
                            element.style.setProperty(
                                "display", "none", "important"
                            );
                        });

                        const overlay = document.createElement("div");
                        overlay.id = "dashHomeDesign";

                        overlay.innerHTML = `
                            <style>
                                #dashHomeDesign {
                                    position: fixed;
                                    inset: 0;
                                    z-index: 999999;
                                    width: 100%;
                                    height: 100vh;
                                    height: 100dvh;
                                    overflow: hidden;
                                    overscroll-behavior: none;
                                    touch-action: pan-x;
                                    background: #eafaf3;
                                    font-family: Arial, sans-serif;
                                    color: #073e2c;
                                    box-sizing: border-box;
                                    padding: 42px 20px 100px;
                                }

                                #dashHomeDesign * {
                                    box-sizing: border-box;
                                }

                                #dashHomeDesign .header {
                                    background: #ffffff;
                                    border-radius: 24px;
                                    padding: 20px 16px;
                                    display: flex;
                                    align-items: center;
                                    gap: 8px;
                                    box-shadow: 0 8px 18px
                                        rgba(23, 110, 75, 0.10);
                                    margin-bottom: 42px;
                                }

                                #dashHomeDesign .logo-icon {
                                    width: 75px;
                                    height: 75px;
                                    object-fit: contain;
                                    flex-shrink: 0;
                                    order: 0;
                                    margin-left: 0;
                                }
                                
                                #dashHomeDesign .camera-icon {
                                    width: 58px;
                                    height: 58px;
                                    flex-shrink: 0;
                                    order: 2;
                                    display: flex;
                                    align-items: center;
                                    justify-content: center;
                                }

                                #dashHomeDesign .camera-icon svg {
                                    width: 100%;
                                    height: 100%;
                                }
                                
                                #dashHomeDesign .brand {
                                    border-left: none;
                                    padding-left: 0;
                                    flex: 1;
                                    min-width: 0;
                                    order: 1;
                                }
                                #dashHomeDesign .brand {
                                    border-left: none;
                                    padding-left: 0;
                                    flex: 1;
                                    min-width: 0;
                                    order: 1;
                                }

                                #dashHomeDesign .brand-title {
                                    font-size: 23px;
                                    font-weight: 700;
                                    color: #073e2c;
                                }

                                #dashHomeDesign .brand-subtitle {
                                    font-size: 15px;
                                    color: #626b68;
                                    margin-top: 5px;
                                }

                                #dashHomeDesign .connected {
                                    background: #e4f9ed;
                                    border: 1px solid #bcebd0;
                                    border-radius: 30px;
                                    padding: 9px 11px;
                                    font-size: 12px;
                                    font-weight: 700;
                                    color: #087b43;
                                    white-space: nowrap;
                                }

                                #dashHomeDesign .dot {
                                    display: inline-block;
                                    width: 10px;
                                    height: 10px;
                                    background: #13b957;
                                    border-radius: 50%;
                                    margin-right: 5px;
                                }

                                #dashHomeDesign .section {
                                    margin-bottom: 32px;
                                }

                                #dashHomeDesign .section-heading {
                                    display: flex;
                                    align-items: center;
                                    gap: 12px;
                                    margin-bottom: 22px;
                                }

                                #dashHomeDesign .heading-icon {
                                    width: 34px;
                                    height: 34px;
                                    color: #086344;
                                    flex-shrink: 0;
                                }

                                #dashHomeDesign .heading-text {
                                    font-size: 22px;
                                    font-weight: 700;
                                    white-space: nowrap;
                                    color: #075438;
                                }

                                #dashHomeDesign .heading-line {
                                    height: 2px;
                                    background: #55c99a;
                                    flex: 1;
                                    min-width: 10px;
                                }

                                #dashHomeDesign .tiles {
                                    display: grid;
                                    grid-template-columns: repeat(2, minmax(0, 1fr));
                                    gap: 16px;
                                    padding: 0 4px;
                                }

                                #dashHomeDesign .single-tile {
                                    grid-template-columns: 145px;
                                }

                                #dashHomeDesign .tile {
                                    min-height: 130px;
                                    border: none;
                                    border-radius: 24px;
                                    background: #ffffff;
                                    box-shadow: 0 9px 17px
                                        rgba(20, 111, 76, 0.12);
                                    display: flex;
                                    flex-direction: column;
                                    align-items: center;
                                    justify-content: center;
                                    gap: 12px;
                                    padding: 13px 8px;
                                    cursor: pointer;
                                    color: #101820;
                                    font-size: 17px;
                                    font-weight: 600;
                                    text-align: center;
                                    font-family: Arial, sans-serif;
                                    width: 100%;
                                }

                                #dashHomeDesign .tile:active {
                                    transform: scale(0.97);
                                    background: #f5fff9;
                                }

                                #dashHomeDesign .tile-icon {
                                    width: 43px;
                                    height: 43px;
                                    color: #07996a;
                                }

                                #dashHomeDesign .tile-label {
                                    line-height: 1.25;
                                }

                                @media (max-width: 350px) {
                                    #dashHomeDesign {
                                        padding-left: 12px;
                                        padding-right: 12px;
                                    }

                                    #dashHomeDesign .heading-text {
                                        font-size: 19px;
                                    }

                                    #dashHomeDesign .brand-title {
                                        font-size: 19px;
                                    }

                                    #dashHomeDesign .connected {
                                        font-size: 10px;
                                    }

                                    #dashHomeDesign .tile {
                                        font-size: 15px;
                                    }
                                }
                                
                                
                                /* HOME LIVE CAMERA CARD */
                                #dashHomeDesign .home-live-card {
                                    background: #ffffff;
                                    border-radius: 22px;
                                    padding: 18px;
                                    margin-top: 20px;
                                    box-shadow: 0 6px 18px rgba(20,111,76,.10);
                                }

                                #dashHomeDesign .channel-label {
                                    font-size: 17px;
                                    font-weight: 700;
                                    color: #073e2c;
                                    margin-bottom: 10px;
                                }

                                #dashHomeDesign .channel-select {
                                    width: 100%;
                                    height: 50px;
                                    border: 1px solid #c8ded3;
                                    border-radius: 12px;
                                    background: #f7fcf9;
                                    padding: 0 12px;
                                    font-size: 16px;
                                    color: #073e2c;
                                    margin-bottom: 16px;
                                }

                                #dashHomeDesign .home-video-frame {
                                    width: 100%;
                                    height: 220px;
                                    background: #101820;
                                    border-radius: 16px;
                                    display: flex;
                                    align-items: center;
                                    justify-content: center;
                                    position: relative;
                                }

                                #dashHomeDesign .home-play-button {
                                    width: 62px;
                                    height: 62px;
                                    border: none;
                                    border-radius: 50%;
                                    background: #ffffff;
                                    color: #087b43;
                                    font-size: 28px;
                                }
                                
                                #dashHomeDesign .home-download-button {
                                    width: 100%;
                                    height: 52px;
                                    margin-top: 15px;
                                    border: none;
                                    border-radius: 13px;
                                    background: #087b43;
                                    color: white;
                                    font-size: 16px;
                                    font-weight: bold;
                                }
                                
                                #dashHomeDesign .bottom-nav {
                                    position: fixed;
                                    bottom: 25px;
                                    left: 0;
                                    right: 0;
                                    height: 85px;
                                    background: #ffffff;
                                    border: none;
                                    border-radius: 0;
                                    display: flex;
                                    align-items: center;
                                    justify-content: space-between;
                                    padding: 0 22%;
                                    box-shadow: none;
                                    z-index: 1000000;
                                }

                                

                                #dashHomeDesign .bottom-nav button {
                                    border: none;
                                    background: transparent;
                                    box-shadow: none;
                                    color: #087b43;
                                    width: 45px;
                                    height: 50px;
                                    padding: 0;
                                    display: flex;
                                    align-items: center;
                                    justify-content: center;
                                }

                                #dashHomeDesign .bottom-nav svg {
                                    width: 30px;
                                    height: 30px;
                                }
                                
                                
                                /* SETTINGS PAGE */
                                #dashHomeDesign .settings-screen {
                                    position: fixed;
                                    inset: 0;
                                    z-index: 100;
                                    display: none;
                                    background: #ffffff;
                                    color: #111111;
                                    padding: 35px 22px 105px;
                                    overflow-y: auto;
                                    font-family: Arial, sans-serif;
                                }

                                #dashHomeDesign .settings-header {
                                    display: flex;
                                    align-items: center;
                                    gap: 22px;
                                    height: 55px;
                                    margin-bottom: 0px;
                                }
 
                                #dashHomeDesign .settings-back {
                                    width: 48px;
                                    height: 48px;
                                    border: none;
                                    background: transparent;
                                    color: #111111;
                                    padding: 5px;
                                }

                                #dashHomeDesign .settings-title {
                                    font-size: 29px;
                                    font-weight: 600;
                                    color: #111111;
                                }

                                #dashHomeDesign .settings-row {
                                    width: 100%;
                                    min-height: 105px;
                                    display: flex;
                                    align-items: center;
                                    gap: 25px;
                                    padding: 12px 5px;
                                    background: #ffffff;
                                    border: none;
                                    border-bottom: 2px solid #e5e5e5;
                                    border-radius: 0;
                                    box-shadow: none;
                                    color: #111111;
                                    text-align: left;
                                    font-size: 21px;
                                    font-weight: 600;
                                }

                                #dashHomeDesign .settings-row-icon {
                                    width: 48px;
                                    height: 48px;
                                    flex-shrink: 0;
                                    color: #000000;
                                    filter: none;
                                }

                                #dashHomeDesign .settings-row-label {
                                    flex: 1;
                                }

                                #dashHomeDesign .settings-chevron {
                                    width: 25px;
                                    height: 25px;
                                    color: #111111;
                                }

                                #dashHomeDesign .settings-subpage {
                                    display: none;
                                }
                                
                                /* RESPONSIVE SCALING FOR DIFFERENT PHONE SCREENS */
                                @media screen and (max-width: 400px) {

                                    #dashHomeDesign {
                                        padding: 24px 12px 85px;
                                    }

                                    #dashHomeDesign .header {
                                        padding: 12px 10px;
                                        gap: 5px;
                                        margin-bottom: 24px;
                                    }

                                    #dashHomeDesign .logo-icon {
                                        width: 58px;
                                        height: 58px;
                                    }

                                    #dashHomeDesign .camera-icon {
                                        width: 42px;
                                        height: 42px;
                                    }

                                    #dashHomeDesign .brand-title {
                                        font-size: 18px;
                                    }

                                    #dashHomeDesign .brand-subtitle {
                                        font-size: 12px;
                                    }

                                    #dashHomeDesign .section-heading {
                                        gap: 8px;
                                        margin-bottom: 14px;
                                    }

                                    #dashHomeDesign .heading-text {
                                        font-size: 18px;
                                    }

                                    #dashHomeDesign .tiles {
                                        gap: 10px;
                                    }

                                    #dashHomeDesign .single-tile {
                                        grid-template-columns: minmax(0, 145px);
                                    }

                                    #dashHomeDesign .tile {
                                        min-height: 105px;
                                        padding: 10px 5px;
                                        font-size: 14px;
                                        border-radius: 18px;
                                    }

                                    #dashHomeDesign .tile-icon {
                                        width: 34px;
                                        height: 34px;
                                    }

                                    #dashHomeDesign .home-live-card {
                                        padding: 12px;
                                    }

                                    #dashHomeDesign .home-video-frame {
                                        height: 180px;
                                    }

                                    #dashHomeDesign .bottom-nav {
                                        bottom: 8px;
                                        height: 65px;
                                        padding: 0 18%;
                                    }

                                    #dashHomeDesign .settings-screen {
                                        padding: 5px 14px 85px;
                                    }

                                    #dashHomeDesign .settings-title {
                                        font-size: 24px;
                                    }

                                    #dashHomeDesign .settings-row {
                                        min-height: 80px;
                                        gap: 15px;
                                        font-size: 17px;
                                    }
                                }

                                @media screen and (max-height: 700px) {

                                    #dashHomeDesign {
                                        padding-top: 18px;
                                        padding-bottom: 75px;
                                    }

                                    #dashHomeDesign .header {
                                        margin-bottom: 18px;
                                    }

                                    #dashHomeDesign .home-video-frame {
                                        height: 150px;
                                    }

                                    #dashHomeDesign .bottom-nav {
                                        bottom: 5px;
                                        height: 60px;
                                    }
                                }
                                

                            </style>

                            <div class="header">

                                <div class="brand">
                                    <div class="brand-title">Cpark Dash Cam</div>
                                    <div class="brand-subtitle">
                                        Device Management
                                    </div>
                                </div>

                                <img
                                    class="logo-icon"
                                    src="${logoDataUri}"
                                    alt="CPARK Logo"
                                />
                                
                                <div class="camera-icon">
                                    <svg viewBox="0 0 64 64"
                                         fill="none"
                                         stroke="#087b43"
                                         stroke-width="4"
                                         stroke-linecap="round"
                                         stroke-linejoin="round">

                                        <path d="M8 19h12l5-7h15l5 7h11a4 4 0 0 1 4 4v29a4 4 0 0 1-4 4H8a4 4 0 0 1-4-4V23a4 4 0 0 1 4-4z"/>
                                        <circle cx="32" cy="36" r="12"/>
                                        <circle cx="32" cy="36" r="6"/>
                                    </svg>
                                </div>
                                
                            </div>
                                
                            <div class="home-live-card">

                                <div class="channel-label">Channel Number</div>

                                <select class="channel-select" id="homeChannel">
                                    <option value="1">Channel 1</option>
                                    <option value="2">Channel 2</option>
                                    <option value="3">Channel 3</option>
                                </select>

                                <div class="home-video-frame">
                                    <iframe
                                        id="homeLiveStream"
                                        src="http://192.168.1.1:442/stream?channel=0"
                                        allow="autoplay; fullscreen"
                                        style="
                                            width: 100%;
                                            height: 100%;
                                            border: none;
                                            border-radius: 16px;
                                            display: block;
                                        ">
                                    </iframe>
                                </div>
                                <button class="home-download-button" id="homeDownloadButton">
                                    Video Download
                                </button>
                            </div>
                                
                            <div class="section">
                                <div class="section-heading">
                                    <svg class="heading-icon"
                                        viewBox="0 0 24 24" fill="none"
                                        stroke="currentColor"
                                        stroke-width="2">
                                        <circle cx="12" cy="12" r="3"/>
                                        <path d="M19.4 15a1.7 1.7 0 0 0 .3 1.9l.1.1-1.7 2.9-.2-.1a1.7 1.7 0 0 0-1.8.4l-.1.1h-3.4l-.1-.2a1.7 1.7 0 0 0-1.7-.9l-.2.1-2.9-1.7.1-.2a1.7 1.7 0 0 0-.4-1.8l-.1-.1v-3.4l.2-.1a1.7 1.7 0 0 0 .9-1.7l-.1-.2 1.7-2.9.2.1a1.7 1.7 0 0 0 1.8-.4l.1-.1h3.4l.1.2a1.7 1.7 0 0 0 1.7.9l.2-.1 2.9 1.7-.1.2a1.7 1.7 0 0 0 .4 1.8l.1.1z"/>
                                    </svg>
                                    <span class="heading-text">Device Settings</span>
                                    <span class="heading-line"></span>
                                </div>

                                <div class="tiles single-tile">
                                    <button class="tile" id="wlanTile">
                                        <svg class="tile-icon"
                                            viewBox="0 0 24 24" fill="none"
                                            stroke="currentColor"
                                            stroke-width="2">
                                            <path d="M2 8.5a16 16 0 0 1 20 0"/>
                                            <path d="M5 12a11 11 0 0 1 14 0"/>
                                            <path d="M8.5 15.5a5.5 5.5 0 0 1 7 0"/>
                                            <circle cx="12" cy="19" r="1"
                                                fill="currentColor"/>
                                        </svg>
                                        <span class="tile-label">WLAN</span>
                                    </button>
                                </div>
                            </div>

                            <div class="section">
                                <div class="section-heading">
                                    <svg class="heading-icon"
                                        viewBox="0 0 24 24" fill="none"
                                        stroke="currentColor"
                                        stroke-width="2">
                                        <rect x="3" y="3" width="18"
                                            height="18" rx="2"/>
                                        <circle cx="8.5" cy="8.5" r="1.5"/>
                                        <path d="m21 15-5-5L5 21"/>
                                    </svg>
                                    <span class="heading-text">Media Settings</span>
                                    <span class="heading-line"></span>
                                </div>

                                <div class="tiles single-tile">
                                    <button class="tile" id="mediaTile">
                                        <svg class="tile-icon"
                                            viewBox="0 0 24 24" fill="none"
                                            stroke="currentColor"
                                            stroke-width="2">
                                            <rect x="3" y="5" width="16"
                                                height="16" rx="2"/>
                                            <path d="M7 3h12a2 2 0 0 1 2 2v12"/>
                                            <circle cx="14" cy="10" r="1.5"/>
                                            <path d="m4 18 5-5 4 4 2-2 4 4"/>
                                        </svg>
                                        <span class="tile-label">Camera Resolution</span>
                                    </button>
                                </div>
                            </div>

                            <div class="section">
                                <div class="section-heading">
                                    <svg class="heading-icon"
                                        viewBox="0 0 24 24" fill="none"
                                        stroke="currentColor"
                                        stroke-width="2">
                                        <rect x="2" y="5" width="15"
                                            height="14" rx="2"/>
                                        <path d="m17 10 5-3v10l-5-3z"/>
                                    </svg>
                                    <span class="heading-text">Record &amp; Video</span>
                                    <span class="heading-line"></span>
                                </div>

                                <div class="tiles">
                                    <button class="tile" id="liveTile">
                                        <svg class="tile-icon"
                                            viewBox="0 0 24 24" fill="none"
                                            stroke="currentColor"
                                            stroke-width="2">
                                            <rect x="2" y="5" width="15"
                                                height="14" rx="2"/>
                                            <path d="m17 10 5-3v10l-5-3z"/>
                                            <path d="m9 9 5 3-5 3z"
                                                fill="currentColor"/>
                                        </svg>
                                        <span class="tile-label">
                                            Real-time monitoring
                                        </span>
                                    </button>

                                    <button class="tile" id="downloadTile">
                                        <svg class="tile-icon"
                                            viewBox="0 0 24 24" fill="none"
                                            stroke="currentColor"
                                            stroke-width="2">
                                            <path d="M12 3v12"/>
                                            <path d="m7 10 5 5 5-5"/>
                                            <path d="M4 17v4h16v-4"/>
                                        </svg>
                                        <span class="tile-label">
                                            Video download
                                        </span>
                                    </button>
                                </div>
                                </div>
                                <div class="bottom-nav">

                                    <button type="button" id="homeNav">
                                        <svg viewBox="0 0 24 24" fill="none"
                                             stroke="currentColor" stroke-width="2">
                                            <path d="M3 10.5L12 3l9 7.5"/>
                                            <path d="M5 9.5V21h14V9.5"/>
                                            <path d="M9 21v-7h6v7"/>
                                        </svg>
                                    </button>
                                 
                                    
                                    <button type="button" id="settingsNav">
                                        <svg viewBox="0 0 24 24"
                                             fill="none"
                                             stroke="#087b43"
                                             stroke-width="2.2"
                                             stroke-linecap="round"
                                             stroke-linejoin="round">
                                             <circle cx="12" cy="12" r="4"/>
                                             <circle cx="12" cy="12" r="8"/>
                                            <path d="M12 1.5v2.5 M12 20v2.5
                                                     M1.5 12H4 M20 12h2.5
                                                     M4.6 4.6l1.8 1.8
                                                     M17.6 17.6l1.8 1.8
                                                     M19.4 4.6l-1.8 1.8
                                                     M6.4 17.6l-1.8 1.8"/>
                                        </svg>
                                    </button>


                                </div>
                                
                            
                            <div class="settings-screen" id="settingsScreen">

                                <div class="settings-header">
                                    <button class="settings-back" id="settingsBack">
                                        <svg viewBox="0 0 24 24" fill="none"
                                             stroke="currentColor" stroke-width="2">
                                            <path d="M19 12H5"/>
                                            <path d="m12 19-7-7 7-7"/>
                                        </svg>
                                    </button>
                                    <div class="settings-title">Settings</div>
                                </div>

                                <div id="settingsMain">

                                    <button class="settings-row" id="settingsWlan">
                                        <svg class="settings-row-icon" viewBox="0 0 24 24"
                                             fill="none" stroke="currentColor" stroke-width="2.5">
                                            <path d="M2 8.5a16 16 0 0 1 20 0"/>
                                            <path d="M5 12a11 11 0 0 1 14 0"/>
                                            <path d="M8.5 15.5a5.5 5.5 0 0 1 7 0"/>
                                            <circle cx="12" cy="19" r="1.5" fill="currentColor"/>
                                        </svg>
                                        <span class="settings-row-label">WLAN</span>
                                        <svg class="settings-chevron" viewBox="0 0 24 24"
                                             fill="none" stroke="currentColor" stroke-width="2.5">
                                            <path d="m9 5 7 7-7 7"/>
                                        </svg>
                                    </button>

                                    <button class="settings-row" id="settingsMedia">
                                        <svg class="settings-row-icon" viewBox="0 0 24 24"
                                             fill="none" stroke="currentColor" stroke-width="2">
                                            <rect x="3" y="4" width="18" height="16" rx="2"/>
                                            <circle cx="9" cy="9" r="2"/>
                                            <path d="m21 15-5-5L5 20"/>
                                        </svg>
                                        <span class="settings-row-label">Camera Resolution</span>
                                        <svg class="settings-chevron" viewBox="0 0 24 24"
                                             fill="none" stroke="currentColor" stroke-width="2.5">
                                            <path d="m9 5 7 7-7 7"/>
                                        </svg>
                                    </button>

                                    <button class="settings-row" id="settingsRecord">
                                        <svg class="settings-row-icon" viewBox="0 0 24 24"
                                             fill="none" stroke="currentColor" stroke-width="2">
                                            <rect x="2" y="5" width="15" height="14" rx="2"/>
                                            <path d="m17 10 5-3v10l-5-3z"/>
                                        </svg>
                                        <span class="settings-row-label">Record &amp; Video</span>
                                        <svg class="settings-chevron" viewBox="0 0 24 24"
                                             fill="none" stroke="currentColor" stroke-width="2.5">
                                            <path d="m9 5 7 7-7 7"/>
                                        </svg>
                                    </button>
                                    
                                    <button class="settings-row" id="settingsSystem">
                                        <svg class="settings-row-icon"
                                             viewBox="0 0 64 64"
                                             fill="none"
                                             stroke="currentColor"
                                             stroke-width="2.8"
                                             stroke-linecap="round"
                                             stroke-linejoin="round">

                                            <!-- Laptop -->
                                            <rect x="7" y="21" width="50" height="34" rx="3"/>
                                            <path d="M3 58 H61 L57 55 H7 Z"/>

                                            <!-- Top gear -->
                                            <g>
                                                <circle cx="32" cy="15" r="8"/>
                                                <circle cx="32" cy="15" r="3.5"/>
                                                <path d="M32 3 V7 M32 23 V27 M20 15 H24 M40 15 H44
                                                         M23.5 6.5 L26.5 9.5 M37.5 20.5 L40.5 23.5
                                                         M40.5 6.5 L37.5 9.5 M26.5 20.5 L23.5 23.5"/>
                                            </g>

                                            <!-- Left small gear -->
                                            <g>
                                                <circle cx="22" cy="39" r="7"/>
                                                <circle cx="22" cy="39" r="3"/>
                                                <path d="M22 29 V32 M22 46 V49 M12 39 H15 M29 39 H32
                                                         M15 32 L17 34 M27 44 L29 46
                                                         M29 32 L27 34 M17 44 L15 46"/>
                                            </g>

                                            <!-- Right small gear -->
                                            <g>
                                                <circle cx="42" cy="39" r="7"/>
                                                <circle cx="42" cy="39" r="3"/>
                                                <path d="M42 29 V32 M42 46 V49 M32 39 H35 M49 39 H52
                                                         M35 32 L37 34 M47 44 L49 46
                                                         M49 32 L47 34 M37 44 L35 46"/>
                                            </g>
                                        </svg>
                                        <span class="settings-row-label">System</span>
                                        <svg class="settings-chevron" viewBox="0 0 24 24"
                                             fill="none" stroke="currentColor" stroke-width="2.5">
                                             <path d="m9 5 7 7-7 7"/>
                                        </svg>
                                    </button>
                                    
                                    <div id="systemSubSection" style="display:none;">

                                        <div class="settings-row" style="cursor:default;">
                                            <span class="settings-row-label">TF Card</span>
                                            <span id="tfCardValue"
                                                  style="font-size:17px;font-weight:400;">
                                                Loading...
                                            </span>
                                        </div>

                                        <div style="padding:15px 5px;border-bottom:2px solid #e5e5e5;">
                                            <button id="formatTfCardButton"
                                                    style="
                                                        width:100%;
                                                        min-height:58px;
                                                        background:#087b43;
                                                        color:white;
                                                        border:none;
                                                        border-radius:14px;
                                                        font-size:17px;
                                                        font-weight:600;
                                                    ">
                                                Formatted TF Card
                                            </button>
                                        </div>

                                    </div>

                                </div>

                                <div id="recordSubScreen" class="settings-subpage">
                                    <button class="settings-row" id="settingsLive">
                                        <span class="settings-row-label">Real-time monitoring</span>
                                        <svg class="settings-chevron" viewBox="0 0 24 24"
                                             fill="none" stroke="currentColor" stroke-width="2.5">
                                            <path d="m9 5 7 7-7 7"/>
                                        </svg>
                                    </button>

                                    <button class="settings-row" id="settingsDownload">
                                        <span class="settings-row-label">Video download</span>
                                        <svg class="settings-chevron" viewBox="0 0 24 24"
                                             fill="none" stroke="currentColor" stroke-width="2.5">
                                            <path d="m9 5 7 7-7 7"/>
                                        </svg>
                                    </button>
                                </div>

                            </div>

                        `;

                        document.body.appendChild(overlay);
                        
 // Open original camera pages and remember the correct return page
function openCameraPage(control, returnPage) {
    sessionStorage.setItem("returnPage", returnPage);
    control.click();
}

document.getElementById("wlanTile").onclick =
    function() { openCameraPage(wlan, "settings"); };

document.getElementById("mediaTile").onclick =
    function() { openCameraPage(media, "settings"); };

document.getElementById("liveTile").onclick =
    function() { openCameraPage(live, "home"); };

document.getElementById("downloadTile").onclick =
    function() { openCameraPage(download, "home"); };

document.getElementById("homeDownloadButton").onclick =
    function() { openCameraPage(download, "home"); };
  
  
// Change Home live preview based on selected channel
document.getElementById("homeChannel").addEventListener("change", function() {
    const channel = Number(this.value) - 1;

    document.getElementById("homeLiveStream").src =
        "http://192.168.1.1:442/stream?channel=" + channel;
});
 

// Read TF Card storage from the original Status Info page
const statusFrame = document.createElement("iframe");

statusFrame.src = "http://192.168.1.1:442/status";

statusFrame.style.cssText = `
    position:fixed;
    width:1px;
    height:1px;
    opacity:0;
    pointer-events:none;
    border:0;
`;

document.body.appendChild(statusFrame);


// Keep the original System page for TF Card formatting
const systemFrame = document.createElement("iframe");

systemFrame.src = "http://192.168.1.1:442/system";

systemFrame.style.cssText = `
    position:fixed;
    width:1px;
    height:1px;
    opacity:0;
    pointer-events:none;
    border:0;
`;

document.body.appendChild(systemFrame);


// Read TF Card storage value
let tfCardReadTimer = null;

function updateTfCardValue() {
    try {
        const doc = statusFrame.contentDocument;
        if (!doc || !doc.body) return false;

        // Match TF Card storage format: 4.3/59.4G
        const storagePattern =
            /[0-9]+(?:\.[0-9]+)?\s*\/\s*[0-9]+(?:\.[0-9]+)?\s*[A-Za-z]+/i;
        let value = "";

        // First, search all input fields
        const fields = Array.from(
            doc.querySelectorAll("input, textarea")
        );
        for (const field of fields) {
            const match = (field.value || "").match(storagePattern);
            if (match) {
                value = match[0];
                break;
            }
        }

        // Fallback: search the complete page text
        if (!value) {
            const match = (
                doc.body.innerText || doc.body.textContent || ""
            ).match(storagePattern);
            if (match) {
                value = match[0];
            }
        }
        if (value) {
            document.getElementById("tfCardValue").textContent =
                value.replace(/\s+/g, "");
            return true;
        }
    } catch (error) {
        console.log("TF Card reading:", error);
    }
    return false;
}

function startTfCardReading() {
    if (tfCardReadTimer) {
        clearInterval(tfCardReadTimer);
    }

    let attempts = 0;

    tfCardReadTimer = setInterval(function() {
        attempts++;

        if (updateTfCardValue() || attempts >= 30) {
            clearInterval(tfCardReadTimer);
            tfCardReadTimer = null;

            if (attempts >= 30) {
                console.log("TF Card value could not be read.");
            }
        }
    }, 500);
}

statusFrame.onload = function() {
    updateTfCardValue();
};


// Expand / collapse System section
document.getElementById("settingsSystem").onclick = function() {
    const section = document.getElementById("systemSubSection");
    const arrow = this.querySelector(".settings-chevron");

    const isOpen = section.style.display === "block";

    section.style.display = isOpen ? "none" : "block";

    arrow.style.transform = isOpen ? "" : "rotate(90deg)";

    if (!isOpen) {
        startTfCardReading();
    } else if (tfCardReadTimer) {
        clearInterval(tfCardReadTimer);
        tfCardReadTimer = null;
    }
};


// Original TF Card formatting action
document.getElementById("formatTfCardButton").onclick = function() {
    try {
        const doc = systemFrame.contentDocument;

        const formatButton = Array.from(
            doc.querySelectorAll(
                "button, input[type='button'], input[type='submit'], a"
            )
        ).find(function(el) {
            return (
                el.innerText ||
                el.value ||
                el.textContent ||
                ""
            ).trim().replace(/\s+/g, " ").toLowerCase()
                === "formatted tf card";
        });

        if (formatButton) {
            formatButton.click();
        }
    } catch (error) {
        console.log("Format TF Card:", error);
    }
};
       

// Home and Settings navigation
const homeNav = document.getElementById("homeNav");
const settingsNav = document.getElementById("settingsNav");

const settingsScreen = document.getElementById("settingsScreen");

const homeSections = Array.from(
    overlay.children
).filter(function(el) {
    return el.classList.contains("header") ||
       el.classList.contains("section") ||
       el.classList.contains("home-live-card");
});

// Restore the correct page after returning from a camera page
const returnPage = sessionStorage.getItem("returnPage");

sessionStorage.removeItem("returnPage");

// App opens with an empty Home page
homeSections.forEach(function(el) {
    if (el.classList.contains("section")) {
        el.style.display = "none";
    } else if (el.classList.contains("header")) {
        el.style.display = "";
    }
});

if (returnPage === "settings" || returnPage === "record") {
    homeSections.forEach(function(el) {
        el.style.display = "none";
    });

    settingsScreen.style.display = "block";

    if (returnPage === "record") {
        document.getElementById("settingsMain").style.display = "none";
        document.getElementById("recordSubScreen").style.display = "block";
    } else {
        document.getElementById("settingsMain").style.display = "block";
        document.getElementById("recordSubScreen").style.display = "none";
    }
}
settingsNav.onclick = function() {
    homeSections.forEach(function(el) {
        el.style.display = "none";
    });

    settingsScreen.style.display = "block";
};

document.getElementById("settingsRecord").onclick = function() {
    document.getElementById("settingsMain").style.display = "none";
    document.getElementById("recordSubScreen").style.display = "block";
};

homeNav.onclick = function() {
    settingsScreen.style.display = "none";

    homeSections.forEach(function(el) {
        if (
            el.classList.contains("header") ||
            el.classList.contains("home-live-card")
        ) {
            el.style.display = "";
        } else {
            el.style.display = "none";
        }
    });
};

// Settings screen uses the original camera controls

document.getElementById("settingsBack").onclick = function() {

    const recordSubScreen = document.getElementById("recordSubScreen");
    const settingsMain = document.getElementById("settingsMain");

    if (recordSubScreen.style.display === "block") {
        recordSubScreen.style.display = "none";
        settingsMain.style.display = "block";
        return;
    }

    settingsScreen.style.display = "none";

    homeSections.forEach(function(el) {
        if (
            el.classList.contains("header") ||
            el.classList.contains("home-live-card")
        ) {
            el.style.display = "";
        } else {
            el.style.display = "none";
        }
    });
};


document.getElementById("settingsWlan").onclick =
    function() { openCameraPage(wlan, "settings"); };

document.getElementById("settingsMedia").onclick =
    function() { openCameraPage(media, "settings"); };

document.getElementById("settingsLive").onclick =
    function() { openCameraPage(live, "record"); };

document.getElementById("settingsDownload").onclick =
    function() { openCameraPage(download, "record"); };

                    })();
                """.trimIndent()

                fun applyRedesignWhenReady() {

                    val checkControlsScript = """
        (function() {
            const elements = Array.from(
                document.querySelectorAll(
                    "button, a, [role='button'], input"
                )
            );

            function hasControl(label) {
                return elements.some(function(el) {
                    const text = (
                        el.innerText ||
                        el.value ||
                        el.textContent ||
                        ""
                    ).trim().replace(/\s+/g, " ").toLowerCase();

                    return text === label;
                });
            }

            return (
                hasControl("media") &&
                hasControl("wlan") &&
                hasControl("real-time monitoring") &&
                hasControl("video download")
            );
        })();
    """.trimIndent()

                    view?.evaluateJavascript(checkControlsScript) { result ->

                        if (result == "true") {

                            view.evaluateJavascript(redesignScript) {
                                view.post {
                                    loadingText.visibility = View.GONE
                                    webView.visibility = View.VISIBLE
                                }
                            }

                        } else {

                            view?.postDelayed({
                                applyRedesignWhenReady()
                            }, 300)

                        }
                    }
                }

                if (url == cameraUrl) {
                    applyRedesignWhenReady()
                } else {
                    view?.evaluateJavascript(redesignScript) {
                        view?.post {
                            loadingText.visibility = View.GONE
                            webView.visibility = View.VISIBLE
                        }
                    }
                }
            }
        }

        // Camera will load only after dash camera Wi-Fi is detected.
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {

                    if (customView != null) {
                        chromeClient.onHideCustomView()
                        return
                    }

                    webView.evaluateJavascript(
                        """
                (function() {
                    const overlay = document.getElementById("dashHomeDesign");

                    if (!overlay) return "camera";

                    const settingsScreen = document.getElementById("settingsScreen");

                    if (settingsScreen.style.display === "block") {

                        const record = document.getElementById("recordSubScreen");
                        const main = document.getElementById("settingsMain");

                        if (record.style.display === "block") {
                            record.style.display = "none";
                            main.style.display = "block";
                            return "handled";
                        }

                        settingsScreen.style.display = "none";

                        document.querySelectorAll(
                            "#dashHomeDesign > .header, #dashHomeDesign > .section, #dashHomeDesign > .home-live-card"
                        ).forEach(function(el) {
                            if (
                                el.classList.contains("header") ||
                                el.classList.contains("home-live-card")
                            ) {
                                el.style.display = "";
                            } else {
                                el.style.display = "none";
                            }
                        });

                        return "handled";
                    }

                    return "home";
                })();
                """.trimIndent()
                    ) { result ->

                        when (result) {
                            "\"handled\"" -> {
                                // Navigation handled inside the app
                            }

                            "\"home\"" -> {
                                finish()
                            }

                            else -> {
                                if (webView.canGoBack()) {
                                    webView.goBack()
                                } else {
                                    finish()
                                }
                            }
                        }
                    }
                }
            }
        )

        mainHandler.post(cameraCheckRunnable)
    }
private fun downloadVideoToGallery(url: String) {

    Toast.makeText(
        this,
        "Video downloading...",
        Toast.LENGTH_SHORT
    ).show()

    Thread {
        var savedUri: android.net.Uri? = null
        var connection: HttpURLConnection? = null

        try {
            val connectivityManager =
                getSystemService(Context.CONNECTIVITY_SERVICE)
                        as ConnectivityManager

            val wifiNetwork = connectivityManager.allNetworks.firstOrNull {
                connectivityManager.getNetworkCapabilities(it)
                    ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            } ?: throw IOException("Dashcam Wi-Fi not connected")

            connection = wifiNetwork.openConnection(URL(url))
                    as HttpURLConnection

            connection.requestMethod = "GET"
            connection.connectTimeout = 15000
            connection.readTimeout = 60000
            connection.useCaches = false

            val responseCode = connection.responseCode

            if (responseCode !in 200..299) {
                throw IOException("Server error: $responseCode")
            }

            val fileName = URLUtil.guessFileName(
                url, null, "video/mp4"
            ).let {
                if (it.endsWith(".mp4", true)) it else "$it.mp4"
            }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    "${Environment.DIRECTORY_MOVIES}/CparkDashCamera"
                )
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val resolver = contentResolver

            savedUri = resolver.insert(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                values
            ) ?: throw IOException("Cannot create video file")

            val outputStream = resolver.openOutputStream(savedUri!!)
                ?: throw IOException("Cannot open video file")

            outputStream.use { output ->
                connection.inputStream.use { input ->
                    input.copyTo(output)
                }
            }

            val completedValues = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }

            resolver.update(savedUri!!, completedValues, null, null)

            runOnUiThread {
                Toast.makeText(
                    this@MainActivity,
                    "Video downloaded successfully!",
                    Toast.LENGTH_LONG
                ).show()
            }

        } catch (e: Exception) {
            savedUri?.let {
                contentResolver.delete(it, null, null)
            }

            Log.e("CAMERA_DOWNLOAD_TRACE", "Download failed", e)

            runOnUiThread {
                Toast.makeText(
                    this,
                    "Download failed: ${e.message}",
                    Toast.LENGTH_LONG
                ).show()
            }

        } finally {
            connection?.disconnect()
        }
    }.start()
}

    override fun onSaveInstanceState(outState: Bundle) {
        webView.saveState(outState)
        super.onSaveInstanceState(outState)
    }
    override fun onDestroy() {
        mainHandler.removeCallbacks(cameraCheckRunnable)

        if (downloadReceiverRegistered) {
            unregisterReceiver(downloadReceiver)
            downloadReceiverRegistered = false
        }

        super.onDestroy()
    }


    private val cameraCheckRunnable = object : Runnable {
        override fun run() {
            checkCameraConnection()
            mainHandler.postDelayed(this, 3000)
        }
    }

    private fun checkCameraConnection() {
        if (isCheckingCamera) return

        isCheckingCamera = true

        Thread {
            var cameraConnected = false

            try {
                val manager = getSystemService(
                    Context.CONNECTIVITY_SERVICE
                ) as ConnectivityManager

                for (network in manager.allNetworks) {
                    val capabilities = manager.getNetworkCapabilities(network)

                    if (capabilities?.hasTransport(
                            NetworkCapabilities.TRANSPORT_WIFI
                        ) == true
                    ) {
                        try {
                            val connection = network.openConnection(
                                URL(cameraUrl)
                            ) as HttpURLConnection

                            connection.connectTimeout = 2000
                            connection.readTimeout = 2000
                            connection.requestMethod = "GET"

                            cameraConnected =
                                connection.responseCode in 200..399

                            connection.disconnect()

                            if (cameraConnected) break

                        } catch (_: Exception) {
                            // This Wi-Fi is not the dash camera.
                        }
                    }
                }

            } catch (e: Exception) {
                Log.e("WIFI_CHECK", "Connection check failed", e)
            }

            runOnUiThread {
                isCheckingCamera = false

                if (cameraConnected && !cameraPageLoaded) {
                    cameraPageLoaded = true
                    connectScreen.visibility = View.GONE
                    webView.visibility = View.GONE
                    webView.loadUrl(cameraUrl)

                } else if (!cameraConnected && cameraPageLoaded) {
                    cameraPageLoaded = false
                    webView.stopLoading()
                    webView.loadUrl("about:blank")
                    webView.visibility = View.GONE
                    connectScreen.visibility = View.VISIBLE
                }
            }

        }.start()
    }
}

