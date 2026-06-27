package com.voicenav.app;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;

import org.json.JSONObject;

import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * AiHelper v2.0 — 通用车载 AI 助手
 *
 * AI 返回结构化 JSON：
 *   { "intent": "chat|navigate|call|music", "reply": "...", "param": "..." }
 *
 * intent 分发：
 *   navigate → 打开 Google Maps（param = 目的地）
 *   call     → 拨号（param = 联系人/号码）
 *   music    → 媒体控制（param = play/pause/next/prev）
 *   chat     → 只显示回复文字 + TTS 朗读
 */
public class AiHelper {

    public interface Callback {
        /** 在主线程回调，userText = 用户说的话，reply = AI 回复文字 */
        void onReply(String userText, String reply);
    }

    private static final String AI_API_KEY = BuildConfig.AI_API_KEY;
    private static final String AI_API_URL = BuildConfig.AI_API_URL;
    private static final String AI_MODEL   = BuildConfig.AI_MODEL;

    private static final MediaType JSON_TYPE = MediaType.get("application/json; charset=utf-8");

    private static final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build();

    private static final ExecutorService executor = Executors.newSingleThreadExecutor();
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    private static TextToSpeech tts;

    // 对话历史，最多保留最近 10 轮（20 条消息）
    private static final int MAX_HISTORY_TURNS = 10;
    private static final java.util.List<JSONObject> chatHistory = new java.util.ArrayList<>();

    public static void init(Context context) {
        tts = new TextToSpeech(context, status -> {
            if (status == TextToSpeech.SUCCESS) {
                tts.setLanguage(Locale.CHINESE);
            }
        });
    }

    public static void destroy() {
        if (tts != null) { tts.stop(); tts.shutdown(); tts = null; }
        chatHistory.clear();
    }

    // ── 主入口 ────────────────────────────────────────────────

    public static void ask(Context context, String userText, Callback callback) {
        executor.execute(() -> {
            try {
                JSONObject result = callAi(userText);
                String intent = result.optString("intent", "chat");
                String reply  = result.optString("reply", "好的");
                String param  = result.optString("param", "");

                // 主线程：回调 UI + 执行动作
                mainHandler.post(() -> {
                    callback.onReply(userText, reply);
                    speak(reply);
                    dispatch(context, intent, param);
                });

            } catch (Exception e) {
                String errMsg = "抱歉，AI 暂时无法响应，请稍后再试。";
                mainHandler.post(() -> {
                    callback.onReply(userText, errMsg);
                    speak(errMsg);
                });
            }
        });
    }

    // ── AI API ────────────────────────────────────────────────

    private static JSONObject callAi(String userText) throws IOException {
        if (AI_API_KEY == null || AI_API_KEY.trim().isEmpty()) {
            throw new IOException("AI_API_KEY is not configured in local.properties");
        }

        String systemPrompt =
            "你是一个车载 AI 助手，简洁、友好、专业。\n" +
            "用户用中文或英文说话，你必须返回一个 JSON 对象，格式如下：\n" +
            "{\"intent\": \"<意图>\", \"reply\": \"<回复文字>\", \"param\": \"<参数>\"}\n\n" +
            "意图类型：\n" +
            "- navigate：用户想导航去某地，param = 目的地名称\n" +
            "- call：用户想打电话，param = 联系人名字或号码\n" +
            "- music_play：播放/继续音乐，param = \"\"\n" +
            "- music_pause：暂停音乐，param = \"\"\n" +
            "- music_next：下一首，param = \"\"\n" +
            "- music_prev：上一首，param = \"\"\n" +
            "- chat：其他所有对话，param = \"\"\n\n" +
            "reply 字段是你对用户说的话，简短自然，不超过 30 字。\n" +
            "只返回 JSON，不要有任何其他内容。";

        JSONObject body = new JSONObject();
        try {
            body.put("model", AI_MODEL);
            body.put("temperature", 0.7);
            body.put("max_tokens", 120);

            org.json.JSONArray messages = new org.json.JSONArray();

            // system prompt
            JSONObject sys = new JSONObject();
            sys.put("role", "system");
            sys.put("content", systemPrompt);
            messages.put(sys);

            // 历史对话（最近 MAX_HISTORY_TURNS 轮）
            synchronized (chatHistory) {
                for (JSONObject msg : chatHistory) {
                    messages.put(msg);
                }
            }

            // 当前用户消息
            JSONObject userMsg = new JSONObject();
            userMsg.put("role", "user");
            userMsg.put("content", userText);
            messages.put(userMsg);

            body.put("messages", messages);
        } catch (Exception e) {
            throw new IOException("构建请求失败: " + e.getMessage());
        }

        Request req = new Request.Builder()
                .url(AI_API_URL)
                .addHeader("Authorization", "Bearer " + AI_API_KEY)
                .addHeader("Content-Type", "application/json")
                .post(RequestBody.create(body.toString(), JSON_TYPE))
                .build();

        try (Response resp = client.newCall(req).execute()) {
            if (!resp.isSuccessful()) throw new IOException("API错误: " + resp.code());
            String raw = resp.body().string();
            JSONObject json = new JSONObject(raw);
            String content = json.getJSONArray("choices")
                    .getJSONObject(0)
                    .getJSONObject("message")
                    .getString("content")
                    .trim();
            // 清理可能的 markdown 代码块包裹
            if (content.startsWith("```")) {
                content = content.replaceAll("```[a-z]*\\n?", "").trim();
            }
            JSONObject result = new JSONObject(content);

            // 保存本轮到历史
            String reply = result.optString("reply", "");
            synchronized (chatHistory) {
                try {
                    JSONObject uMsg = new JSONObject();
                    uMsg.put("role", "user");
                    uMsg.put("content", userText);
                    chatHistory.add(uMsg);

                    JSONObject aMsg = new JSONObject();
                    aMsg.put("role", "assistant");
                    aMsg.put("content", reply);
                    chatHistory.add(aMsg);

                    // 超出限制时移除最早的一轮（2条）
                    while (chatHistory.size() > MAX_HISTORY_TURNS * 2) {
                        chatHistory.remove(0);
                        chatHistory.remove(0);
                    }
                } catch (Exception ignored) {}
            }

            return result;
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("解析响应失败: " + e.getMessage());
        }
    }

    // ── 意图分发 ──────────────────────────────────────────────

    private static void dispatch(Context context, String intent, String param) {
        switch (intent) {
            case "navigate":
                if (!param.isEmpty()) openMaps(context, param);
                break;
            case "call":
                if (!param.isEmpty()) makeCall(context, param);
                break;
            case "music_play":
                sendMediaKey(context, android.view.KeyEvent.KEYCODE_MEDIA_PLAY);
                break;
            case "music_pause":
                sendMediaKey(context, android.view.KeyEvent.KEYCODE_MEDIA_PAUSE);
                break;
            case "music_next":
                sendMediaKey(context, android.view.KeyEvent.KEYCODE_MEDIA_NEXT);
                break;
            case "music_prev":
                sendMediaKey(context, android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS);
                break;
            // chat: 只回复，不执行动作
        }
    }

    private static void openMaps(Context context, String destination) {
        Uri uri = Uri.parse("google.navigation:q=" + Uri.encode(destination) + "&mode=d");
        Intent i = new Intent(Intent.ACTION_VIEW, uri);
        i.setPackage("com.google.android.apps.maps");
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (i.resolveActivity(context.getPackageManager()) != null) {
            context.startActivity(i);
        } else {
            Uri web = Uri.parse("https://www.google.com/maps/dir/?api=1&destination="
                    + Uri.encode(destination) + "&travelmode=driving");
            Intent wi = new Intent(Intent.ACTION_VIEW, web);
            wi.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(wi);
        }
    }

    private static void makeCall(Context context, String target) {
        try {
            Uri uri = Uri.parse("tel:" + Uri.encode(target));
            Intent i = new Intent(Intent.ACTION_DIAL, uri);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(i);
        } catch (Exception ignored) {}
    }

    private static void sendMediaKey(Context context, int keyCode) {
        android.media.AudioManager am =
                (android.media.AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        am.dispatchMediaKeyEvent(new android.view.KeyEvent(
                android.view.KeyEvent.ACTION_DOWN, keyCode));
        am.dispatchMediaKeyEvent(new android.view.KeyEvent(
                android.view.KeyEvent.ACTION_UP, keyCode));
    }

    // ── TTS 朗读 ──────────────────────────────────────────────

    private static void speak(String text) {
        if (tts != null && text != null && !text.isEmpty()) {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ai_reply");
        }
    }
}
