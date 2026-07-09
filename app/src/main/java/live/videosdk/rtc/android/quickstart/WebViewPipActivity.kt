package live.videosdk.rtc.android.quickstart

import android.Manifest
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.Rational
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat

/**
 * Loads the VideoSDK prebuilt (embed.videosdk.live) meeting in a WebView
 * and keeps the call visible via native Picture-in-Picture.
 *
 * In PIP the window cannot receive touches, so the prebuilt's own buttons
 * are unusable there — native RemoteActions (cam / mic) drive the WebView
 * via injected JS instead, and the web controls are hidden while in PIP.
 */
class WebViewPipActivity : ComponentActivity() {

    private lateinit var webView: WebView

    private var micOn = true
    private var camOn = true

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            loadMeeting()
        }

    private val pipControlReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getStringExtra(EXTRA_CONTROL)) {
                CONTROL_MIC -> toggleMic()
                CONTROL_CAM -> toggleCam()
                // debug-only hook: adb shell am broadcast -a <ACTION_PIP_CONTROL> --es control js --es js "<code>"
                CONTROL_JS -> if (BuildConfig.DEBUG) intent.getStringExtra("js")?.let { js ->
                    webView.evaluateJavascript(js) { r -> Log.d(TAG, "js result: $r") }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            // let the prebuilt start mic/cam without a tap
            settings.mediaPlaybackRequiresUserGesture = false
            webViewClient = WebViewClient()
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest) {
                    // forward the page's mic/cam request to the already-granted app permissions
                    runOnUiThread { request.grant(request.resources) }
                }
            }
            keepScreenOn = true
        }
        setContentView(webView)

        ContextCompat.registerReceiver(
            this, pipControlReceiver, IntentFilter(ACTION_PIP_CONTROL),
            if (BuildConfig.DEBUG) ContextCompat.RECEIVER_EXPORTED else ContextCompat.RECEIVER_NOT_EXPORTED
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Android 12+: auto-enter PIP when the user swipes home
            setPictureInPictureParams(pipParams())
        }

        val missing = REQUIRED_PERMISSIONS.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) loadMeeting() else permissionLauncher.launch(missing.toTypedArray())
    }

    private fun loadMeeting() {
        val app = application as MainApplication
        val params = mapOf(
            "name" to "Deepak-Android",
            "meetingId" to app.sampleMeetingId,
            "token" to app.sampleToken,
            "webcamEnabled" to "true",
            "micEnabled" to "true",
            // extra prebuilt flags, enable as needed:
            // "chatEnabled" to "true",
            // "screenShareEnabled" to "true",
            // "pollEnabled" to "true",
            // "canCreatePoll" to "false",
            // "realtimeTranscriptionEnabled" to "true",
            // "participantCanToggleRealtimeTranscription" to "true",
            // "realtimeTranscriptionVisible" to "true",
            // "recordingEnabled" to "true",
            // "participantCanToggleRecording" to "true",
            // "participantCanToggleHls" to "true",
            // "hlsEnabled" to "true",
            // "toggleParticipantMode" to "true",
            // "liveStreamEnabled" to "true",
            // "participantCanToggleLivestream" to "true",
            // "mode" to "CONFERENCE",
            // "cameraMultiStream" to "true",
            // "whiteboardEnabled" to "true",
            // "canDrawOnWhiteboard" to "true",
            // "canToggleWhiteboard" to "true",
            // "cameraResolution" to "h720p_w1280p",
            // "participantCanEndMeeting" to "true",
            // "canRemoveOtherParticipant" to "true",
            // "canPin" to "true"
        )
        val builder = Uri.Builder()
            .scheme("https")
            .authority("embed.videosdk.live")
            .appendPath("rtc-js-prebuilt")
            .appendPath(PREBUILT_VERSION)
            .appendPath("") // trailing slash — the SPA redirect otherwise drops query params
        params.forEach { (k, v) -> builder.appendQueryParameter(k, v) }
        webView.loadUrl(builder.build().toString())
    }

    // ---- PIP ----

    @RequiresApi(Build.VERSION_CODES.O)
    private fun pipParams(): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
            .setActions(pipActions())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(true)
            builder.setSeamlessResizeEnabled(true) // smooth pinch / double-tap resize
        }
        return builder.build()
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun pipActions(): List<RemoteAction> {
        fun action(control: String, iconRes: Int, title: String, requestCode: Int): RemoteAction {
            val intent = Intent(ACTION_PIP_CONTROL)
                .setPackage(packageName)
                .putExtra(EXTRA_CONTROL, control)
            val pi = PendingIntent.getBroadcast(
                this, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            return RemoteAction(Icon.createWithResource(this, iconRes), title, title, pi)
        }
        return listOf(
            action(
                CONTROL_CAM, android.R.drawable.ic_menu_camera,
                if (camOn) "Camera off" else "Camera on", 1
            ),
            action(
                CONTROL_MIC, android.R.drawable.ic_btn_speak_now,
                if (micOn) "Mic off" else "Mic on", 2
            )
        )
    }

    private fun toggleCam() {
        webView.evaluateJavascript(JS_CLICK_CAM, null)
        camOn = !camOn
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) setPictureInPictureParams(pipParams())
    }

    private fun toggleMic() {
        webView.evaluateJavascript(JS_CLICK_MIC, null)
        micOn = !micOn
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) setPictureInPictureParams(pipParams())
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 8-11 have no auto-enter; enter PIP manually on home press
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.O until Build.VERSION_CODES.S) {
            enterPictureInPictureMode(pipParams())
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        // hide the prebuilt's own controls in PIP — the window can't be touched anyway
        webView.evaluateJavascript(if (isInPictureInPictureMode) JS_HIDE_CONTROLS else JS_SHOW_CONTROLS, null)
    }

    override fun onDestroy() {
        unregisterReceiver(pipControlReceiver)
        webView.destroy()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "WebViewPip"
        private const val PREBUILT_VERSION = "0.3.45"
        private const val ACTION_PIP_CONTROL = "live.videosdk.rtc.android.quickstart.PIP_CONTROL"
        private const val EXTRA_CONTROL = "control"
        private const val CONTROL_MIC = "mic"
        private const val CONTROL_CAM = "cam"
        private const val CONTROL_JS = "js"

        // selectors discovered from the deployed prebuilt DOM (0.3.45): #btnWebcam / #btnMic
        private const val JS_CLICK_CAM = "document.getElementById('btnWebcam')?.click();"
        private const val JS_CLICK_MIC = "document.getElementById('btnMic')?.click();"
        // control-bar groups have no stable ids, only MUI style hashes (valid for 0.3.45):
        // css-1jjwf1f = end-call, css-1qhmto6 = toggle groups, css-d0uhtl = "more".
        // A CSS rule keyed on <html class="native-pip"> survives React re-renders on PIP resize.
        private const val JS_HIDE_CONTROLS =
            "(function(){var s=document.getElementById('nativePipCss');if(!s){s=document.createElement('style');s.id='nativePipCss';" +
                    "s.textContent='html.native-pip .css-1qhmto6,html.native-pip .css-1jjwf1f,html.native-pip .css-d0uhtl{display:none !important}';" +
                    "document.head.appendChild(s);}document.documentElement.classList.add('native-pip');})();"
        private const val JS_SHOW_CONTROLS =
            "document.documentElement.classList.remove('native-pip');"

        private val REQUIRED_PERMISSIONS = arrayOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO
        )
    }
}
