package com.voicenav.app;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * AiNavigationHelper — 将用户语音文字发给 AI API，
 * 解析出目的地后构建 Google Maps 导航 URI 并自动打开。
 */
public class AiNavigationHelper {

    private static final String AI_API_KEY  = BuildConfig.AI_API_KEY;
    private static final String AI_API_URL  = BuildConfig.AI_API_URL;
    private static final String AI_MODEL    = BuildConfig.AI_MODEL;

    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    // 网络超时：连接 10s，读取 15s
    private static final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build();

    private static final ExecutorService executor = Executors.newSingleThreadExecutor();
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    /**
     * 入口：接收语音文字，异步请求 AI，完成后在主线程打开 Google Maps。
     */
    public static void parseAndNavigate(Context context, String userText) {
        // 立即提示用户 AI 正在处理
        showToast(context, "⏳ 正在请求 AI 解析目的地...");

        executor.execute(() -> {
            try {
                String destination = callAiApi(userText);
                if (destination == null || destination.isEmpty()) {
                    showToast(context, "AI 未能识别目的地，请重试");
                    return;
                }
                showToast(context, "✅ AI 解析成功：" + destination);
                mainHandler.post(() -> openGoogleMapsNavigation(context, destination));
            } catch (IOException e) {
                String msg = e.getMessage();
                if (msg != null && (msg.contains("timeout") || msg.contains("timed out"))) {
                    showToast(context, "网络超时，请检查网络后重试");
                } else if (msg != null && msg.contains("API 响应错误")) {
                    showToast(context, "AI 接口错误：" + msg + "，请稍后重试");
                } else {
                    showToast(context, "AI 请求失败：" + msg);
                }
            } catch (Exception e) {
                showToast(context, "未知错误：" + e.getMessage());
            }
        });
    }

    // ── AI API 调用 ───────────────────────────────────────────

    private static String callAiApi(String userText) throws IOException {
        if (AI_API_KEY == null || AI_API_KEY.trim().isEmpty()) {
            throw new IOException("AI_API_KEY is not configured in local.properties");
        }

        String systemPrompt =
                "You are a navigation assistant. " +
                "The user will tell you where they want to go in natural language (Chinese or English). " +
                "Extract ONLY the destination as a concise search query suitable for Google Maps " +
                "(e.g. 'Starbucks near me', 'Times Square New York', '北京天安门'). " +
                "Reply with ONLY the destination string, nothing else.";

        // OpenAI-compatible JSON body
        JSONObject body = new JSONObject();
        try {
            body.put("model", AI_MODEL);
            JSONObject sysMsg = new JSONObject();
            sysMsg.put("role", "system");
            sysMsg.put("content", systemPrompt);

            JSONObject userMsg = new JSONObject();
            userMsg.put("role", "user");
            userMsg.put("content", userText);

            org.json.JSONArray messages = new org.json.JSONArray();
            messages.put(sysMsg);
            messages.put(userMsg);
            body.put("messages", messages);
            body.put("max_tokens", 60);
            body.put("temperature", 0);
        } catch (Exception e) {
            throw new IOException("构建请求体失败: " + e.getMessage());
        }

        Request request = new Request.Builder()
                .url(AI_API_URL)
                .addHeader("Authorization", "Bearer " + AI_API_KEY)
                .addHeader("Content-Type", "application/json")
                .post(RequestBody.create(body.toString(), JSON))
                .build();

        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new IOException("API 响应错误: " + response.code());
            }
            String responseBody = response.body().string();
            JSONObject json = new JSONObject(responseBody);
            return json.getJSONArray("choices")
                    .getJSONObject(0)
                    .getJSONObject("message")
                    .getString("content")
                    .trim();
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException(e.getMessage());
        }
    }

    // ── Google Maps 导航 URI ──────────────────────────────────

    /**
     * 构建 Google Maps 导航 URI 并启动。
     *
     * URI 格式：google.navigation:q=<目的地>&mode=d
     * 若用户没有安装 Google Maps，回退到网页版。
     */
    private static void openGoogleMapsNavigation(Context context, String destination) {
        // 优先使用 Google Maps App 导航模式
        Uri navUri = Uri.parse("google.navigation:q=" + Uri.encode(destination) + "&mode=d");
        Intent navIntent = new Intent(Intent.ACTION_VIEW, navUri);
        navIntent.setPackage("com.google.android.apps.maps");

        if (navIntent.resolveActivity(context.getPackageManager()) != null) {
            navIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(navIntent);
        } else {
            // 回退：浏览器打开 Google Maps 网页
            showToast(context, "未检测到 Google Maps App，将在浏览器打开");
            Uri webUri = Uri.parse(
                    "https://www.google.com/maps/dir/?api=1&destination="
                    + Uri.encode(destination) + "&travelmode=driving");
            Intent webIntent = new Intent(Intent.ACTION_VIEW, webUri);
            webIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(webIntent);
        }

        showToast(context, "🗺 正在导航至：" + destination);
    }

    private static void showToast(Context context, String msg) {
        mainHandler.post(() ->
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show());
    }
}
