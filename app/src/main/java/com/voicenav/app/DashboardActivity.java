package com.voicenav.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.core.content.ContextCompat;

import org.json.JSONObject;

import java.util.List;

public class DashboardActivity extends Activity {

    private WebView webView;
    private LocationManager locationManager;
    private float currentSpeedKmh = 0f;
    private String cachedWeather = null;
    private String cachedMusic = null;
    private Location lastKnownLocation = null;
    private Location lastSpeedLocation = null;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private SpeechHelper speechHelper;

    private final BroadcastReceiver aiReplyReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context ctx, Intent intent) {
            String action = intent.getAction();
            if ("com.voicenav.AI_REPLY".equals(action)) {
                String user  = intent.getStringExtra("user");
                String reply = intent.getStringExtra("reply");
                if (user == null) user = "";
                if (reply == null) reply = "";
                callJs("onAiReply", user, reply);
                // 切换到 AI 页面
                webView.evaluateJavascript("switchTab('ai')", null);
            } else if (FloatingWindowService.ACTION_START_VOICE.equals(action)) {
                handler.post(() -> {
                    speechHelper.startListening();
                    webView.evaluateJavascript("document.getElementById('ai-status').innerHTML='<span class=\"glow-dot\" style=\"background:#ec4899;box-shadow:0 0 8px #ec4899\"></span>录音中...'", null);
                });
            } else if (FloatingWindowService.ACTION_STOP_VOICE.equals(action)) {
                handler.post(() -> speechHelper.stopListening());
            }
        }
    };

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().setFlags(
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        webView = new WebView(this);
        setContentView(webView);

        // Enable WebView debugging
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            WebView.setWebContentsDebuggingEnabled(true);
        }

        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setAllowFileAccessFromFileURLs(true);
        ws.setAllowUniversalAccessFromFileURLs(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setGeolocationEnabled(true);

        // Critical for Google Maps rendering
        ws.setJavaScriptCanOpenWindowsAutomatically(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);

        // Enable hardware acceleration for canvas/WebGL
        webView.setLayerType(android.view.View.LAYER_TYPE_HARDWARE, null);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            ws.setMixedContentMode(android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        }

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onReceivedError(android.webkit.WebView view, int errorCode, String description, String failingUrl) {
                android.util.Log.e("WebView", "Error: " + description + " URL: " + failingUrl);
            }

            @Override
            public void onPageFinished(android.webkit.WebView view, String url) {
                super.onPageFinished(view, url);
                android.util.Log.d("WebView", "Page loaded: " + url);
                pushLocationToWebView(lastKnownLocation);
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onGeolocationPermissionsShowPrompt(String origin,
                    GeolocationPermissions.Callback callback) {
                callback.invoke(origin, true, false);
            }

            @Override
            public boolean onConsoleMessage(android.webkit.ConsoleMessage cm) {
                android.util.Log.d("WebView-Console", cm.message() + " -- From line "
                        + cm.lineNumber() + " of " + cm.sourceId());
                return true;
            }
        });
        webView.addJavascriptInterface(new AndroidBridge(), "Android");
        webView.loadUrl("file:///android_asset/dashboard.html");

        AiHelper.init(this);
        speechHelper = new SpeechHelper(this, this::onSpeechResult);

        IntentFilter filter = new IntentFilter("com.voicenav.AI_REPLY");
        filter.addAction(FloatingWindowService.ACTION_START_VOICE);
        filter.addAction(FloatingWindowService.ACTION_STOP_VOICE);
        ContextCompat.registerReceiver(this, aiReplyReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);

        ensureFloatingService();
        startSpeedTracking();
        startWeatherTracking();
        startMusicTracking();
    }

    // ── Android → JS bridge ──────────────────────────────────

    public class AndroidBridge {

        @JavascriptInterface
        public String getSpeed() {
            return String.valueOf((int) currentSpeedKmh);
        }

        @JavascriptInterface
        public String getWeather() {
            return cachedWeather;
        }

        @JavascriptInterface
        public String getMusicInfo() {
            return cachedMusic;
        }

        @JavascriptInterface
        public void mediaPrev() { sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS); }

        @JavascriptInterface
        public void mediaPlay() { sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); }

        @JavascriptInterface
        public void mediaNext() { sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT); }

        @JavascriptInterface
        public void mediaShuffle() {
            // 原生 MediaController.TransportControls 无 setShuffleMode，UI 状态由 JS 侧维护
        }

        @JavascriptInterface
        public void mediaRepeat() {
            // 原生 MediaController.TransportControls 无 setRepeatMode，UI 状态由 JS 侧维护
        }

        @JavascriptInterface
        public void mediaSeek(String pctStr) {
            // 通过 MediaController 跳转进度
            try {
                int pct = Integer.parseInt(pctStr);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    MediaSessionManager msm = (MediaSessionManager)
                            getSystemService(MEDIA_SESSION_SERVICE);
                    android.content.ComponentName cn = new android.content.ComponentName(
                            DashboardActivity.this, NotificationListenerService.class);
                    List<MediaController> controllers = msm.getActiveSessions(cn);
                    if (controllers != null && !controllers.isEmpty()) {
                        MediaController mc = controllers.get(0);
                        android.media.MediaMetadata meta = mc.getMetadata();
                        if (meta != null) {
                            long duration = meta.getLong(android.media.MediaMetadata.METADATA_KEY_DURATION);
                            mc.getTransportControls().seekTo(duration * pct / 100);
                        }
                    }
                }
            } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public void startVoice() {
            handler.post(() -> {
                speechHelper.startListening();
                webView.evaluateJavascript("document.getElementById('ai-status').innerHTML='<span class=\"glow-dot\" style=\"background:#ec4899;box-shadow:0 0 8px #ec4899\"></span>录音中...'", null);
            });
        }

        @JavascriptInterface
        public void stopVoice() {
            handler.post(() -> speechHelper.stopListening());
        }
    }

    // JS → WebView 回调（从 Java 调用 JS）
    public void callJs(String func, String... args) {
        StringBuilder sb = new StringBuilder(func).append("(");
        for (int i = 0; i < args.length; i++) {
            sb.append("'").append(args[i].replace("'", "\\'")).append("'");
            if (i < args.length - 1) sb.append(",");
        }
        sb.append(")");
        final String js = sb.toString();
        handler.post(() -> webView.evaluateJavascript(js, null));
    }

    // ── GPS 车速 ──────────────────────────────────────────────

    private void pushLocationToWebView(Location loc) {
        if (loc == null || webView == null) return;
        updateNativeLocationState(loc);
        // Push native coordinates to JS in case file:// geolocation is delayed.
        double lat = loc.getLatitude();
        double lng = loc.getLongitude();
        float bearing = loc.hasBearing() ? loc.getBearing() : -1f;
        final String js = "if(window.onLocationPush)onLocationPush("
                + lng + "," + lat + "," + bearing + ")";
        handler.post(() -> webView.evaluateJavascript(js, null));
    }

    private boolean hasLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasFineLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void updateNativeLocationState(Location loc) {
        if (loc == null) return;
        if (lastKnownLocation == null
                || loc.getTime() >= lastKnownLocation.getTime()
                || loc.getAccuracy() < lastKnownLocation.getAccuracy()) {
            lastKnownLocation = loc;
        }
        if (loc.hasSpeed()) {
            currentSpeedKmh = loc.getSpeed() * 3.6f;
        } else if (lastSpeedLocation != null) {
            long dtMs = loc.getTime() - lastSpeedLocation.getTime();
            if (dtMs > 400 && dtMs < 10000) {
                float meters = loc.distanceTo(lastSpeedLocation);
                float kmh = meters / (dtMs / 1000f) * 3.6f;
                if (!Float.isNaN(kmh) && kmh >= 0f && kmh < 220f) {
                    currentSpeedKmh = currentSpeedKmh * 0.65f + kmh * 0.35f;
                }
            }
        }
        lastSpeedLocation = loc;
    }

    private Location getBestLastKnownLocation() {
        Location best = null;
        String[] providers = new String[]{
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
        };
        for (String provider : providers) {
            try {
                if (locationManager == null || !locationManager.isProviderEnabled(provider)) continue;
                Location loc = locationManager.getLastKnownLocation(provider);
                if (loc == null) continue;
                if (best == null
                        || loc.getTime() > best.getTime()
                        || (loc.getTime() == best.getTime() && loc.getAccuracy() < best.getAccuracy())) {
                    best = loc;
                }
            } catch (Exception e) {
                android.util.Log.w("DashboardGPS", "last known failed for " + provider, e);
            }
        }
        return best;
    }

    private void requestLocationProvider(String provider, LocationListener listener) {
        try {
            if (locationManager == null || !locationManager.isProviderEnabled(provider)) return;
            locationManager.requestLocationUpdates(provider, 1000, 0, listener);
            android.util.Log.d("DashboardGPS", "listening provider=" + provider);
        } catch (SecurityException e) {
            android.util.Log.w("DashboardGPS", "location permission missing for " + provider, e);
        } catch (Exception e) {
            android.util.Log.w("DashboardGPS", "provider failed: " + provider, e);
        }
    }

    private void startSpeedTracking() {
        if (!hasLocationPermission()) {
            requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
            }, 101);
            return;
        }
        locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);
        LocationListener listener = new LocationListener() {
            @Override
            public void onLocationChanged(Location loc) {
                pushLocationToWebView(loc);
            }
            @Override public void onStatusChanged(String p, int s, Bundle e) {}
            @Override public void onProviderEnabled(String p) {}
            @Override public void onProviderDisabled(String p) {}
        };
        if (hasFineLocationPermission()) {
            requestLocationProvider(LocationManager.GPS_PROVIDER, listener);
        }
        requestLocationProvider(LocationManager.NETWORK_PROVIDER, listener);
        requestLocationProvider(LocationManager.PASSIVE_PROVIDER, listener);
        pushLocationToWebView(getBestLastKnownLocation());
    }

    // ── 天气 ──────────────────────────────────────────────────

    private void fetchWeather() {
        WeatherHelper.fetch(this, (temp, desc) -> {
            try {
                JSONObject o = new JSONObject();
                o.put("temp", temp);
                o.put("desc", desc);
                cachedWeather = o.toString();
                // 获取到后立刻推送给 WebView，不等 JS 轮询
                final String json = cachedWeather;
                handler.post(() -> webView.evaluateJavascript(
                        "onWeatherPush(" + json + ")", null));
            } catch (Exception ignored) {}
        });
    }

    private void startWeatherTracking() {
        handler.post(weatherPoller);
    }

    // ── 音乐 MediaSession ─────────────────────────────────────

    private void startMusicTracking() {
        handler.postDelayed(musicPoller, 2000);
    }

    private final Runnable musicPoller = new Runnable() {
        @Override
        public void run() {
            updateMusicCache();
            handler.postDelayed(this, 2000);
        }
    };

    private final Runnable weatherPoller = new Runnable() {
        @Override
        public void run() {
            fetchWeather();
            handler.postDelayed(this, 30 * 60 * 1000); // 每 30 分钟刷新
        }
    };

    private void updateMusicCache() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return;
        try {
            MediaSessionManager msm = (MediaSessionManager) getSystemService(MEDIA_SESSION_SERVICE);
            android.content.ComponentName cn = new android.content.ComponentName(
                    this, NotificationListenerService.class);
            List<MediaController> controllers = msm.getActiveSessions(cn);
            if (controllers == null || controllers.isEmpty()) return;
            MediaController mc = controllers.get(0);
            MediaMetadata meta = mc.getMetadata();
            if (meta == null) return;

            String title  = meta.getString(MediaMetadata.METADATA_KEY_TITLE);
            String artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST);
            long duration = meta.getLong(MediaMetadata.METADATA_KEY_DURATION);
            PlaybackState state = mc.getPlaybackState();
            boolean playing = state != null && state.getState() == PlaybackState.STATE_PLAYING;
            long position = state != null ? state.getPosition() : 0;

            JSONObject o = new JSONObject();
            o.put("title",    title  != null ? title  : "未知歌曲");
            o.put("artist",   artist != null ? artist : "--");
            o.put("playing",  playing);
            o.put("duration", duration);
            o.put("position", position);

            // 封面 base64（小图，限制大小避免卡顿）
            android.graphics.Bitmap art = meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (art != null) {
                android.graphics.Bitmap small = android.graphics.Bitmap.createScaledBitmap(art, 120, 120, true);
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, bos);
                String b64 = android.util.Base64.encodeToString(bos.toByteArray(), android.util.Base64.NO_WRAP);
                o.put("coverBase64", b64);
            }

            cachedMusic = o.toString();
        } catch (Exception ignored) {}
    }

    // ── 媒体按键 ──────────────────────────────────────────────

    private void sendMediaKey(int keyCode) {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
    }

    // ── 悬浮窗服务 ────────────────────────────────────────────

    private void ensureFloatingService() {
        if (Settings.canDrawOverlays(this)) {
            Intent service = new Intent(this, FloatingWindowService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(service);
            } else {
                startService(service);
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        if (req == 101 && hasLocationPermission()) {
            startSpeedTracking();
        }
    }

    private void onSpeechResult(String text) {
        if (text == null || text.isEmpty()) {
            webView.evaluateJavascript("document.getElementById('ai-status').innerHTML='<span class=\"glow-dot\"></span>没听清，请重试'", null);
            // 通知胶囊回到待机
            sendBroadcast(new Intent("com.voicenav.VOICE_STATE").putExtra("state", "idle"));
            return;
        }
        webView.evaluateJavascript("document.getElementById('ai-status').innerHTML='<span class=\"glow-dot\" style=\"background:#fbbf24;box-shadow:0 0 8px #fbbf24\"></span>AI 思考中...'", null);
        AiHelper.ask(this, text, (userText, reply) -> {
            callJs("onAiReply", userText, reply);
            webView.evaluateJavascript("switchTab('ai')", null);
            // 通知胶囊显示成功状态
            Intent stateIntent = new Intent("com.voicenav.AI_REPLY");
            stateIntent.putExtra("user", userText);
            stateIntent.putExtra("reply", reply);
            sendBroadcast(stateIntent);
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(musicPoller);
        handler.removeCallbacks(weatherPoller);
        unregisterReceiver(aiReplyReceiver);
        AiHelper.destroy();
        if (speechHelper != null) speechHelper.destroy();
        if (webView != null) webView.destroy();
    }

    @Override
    public void onBackPressed() {
        // 屏蔽返回键，车载屏不需要
    }
}
