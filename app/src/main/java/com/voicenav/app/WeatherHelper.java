package com.voicenav.app;

import android.content.Context;
import android.location.Location;
import android.location.LocationManager;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 天气查询 — 使用 Open-Meteo（免费，无需 API Key）
 * 先用 GPS 定位，再请求当前温度和天气代码。
 */
import java.util.concurrent.TimeUnit;

public class WeatherHelper {

    interface Callback {
        void onResult(String temp, String desc);
    }

    private static final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build();
    private static final ExecutorService executor = Executors.newSingleThreadExecutor();
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    // WMO 天气代码 → 中文描述（常用子集）
    private static String wmoToDesc(int code) {
        if (code == 0)              return "晴";
        if (code <= 2)              return "多云";
        if (code == 3)              return "阴";
        if (code <= 49)             return "雾";
        if (code <= 59)             return "毛毛雨";
        if (code <= 69)             return "雨";
        if (code <= 79)             return "雪";
        if (code <= 82)             return "阵雨";
        if (code <= 86)             return "阵雪";
        if (code <= 99)             return "雷雨";
        return "未知";
    }

    public static void fetch(Context context, Callback callback) {
        executor.execute(() -> {
            try {
                // 尝试获取最后已知位置
                LocationManager lm = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
                Location loc = null;
                try {
                    loc = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
                    if (loc == null)
                        loc = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
                } catch (SecurityException ignored) {}

                double lat = loc != null ? loc.getLatitude()  : 39.9042; // 默认北京
                double lon = loc != null ? loc.getLongitude() : 116.4074;

                String url = "https://api.open-meteo.com/v1/forecast" +
                        "?latitude=" + lat +
                        "&longitude=" + lon +
                        "&current_weather=true";

                Request req = new Request.Builder().url(url).build();
                try (Response resp = client.newCall(req).execute()) {
                    if (!resp.isSuccessful()) {
                        mainHandler.post(() -> callback.onResult("--", "获取失败"));
                        return;
                    }
                    JSONObject json = new JSONObject(resp.body().string());
                    JSONObject cw = json.getJSONObject("current_weather");
                    int temp = (int) cw.getDouble("temperature");
                    int code = cw.getInt("weathercode");
                    mainHandler.post(() -> callback.onResult(String.valueOf(temp), wmoToDesc(code)));
                }
            } catch (Exception e) {
                mainHandler.post(() -> callback.onResult("--", "获取失败"));
            }
        });
    }
}
