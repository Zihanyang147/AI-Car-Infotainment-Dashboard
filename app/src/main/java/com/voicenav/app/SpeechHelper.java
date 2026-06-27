package com.voicenav.app;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Locale;

/**
 * SpeechHelper — 封装 Android 系统 SpeechRecognizer。
 *
 * 使用方式：
 *   SpeechHelper helper = new SpeechHelper(context, result -> handleText(result));
 *   长按时调用 startListening()，松开时调用 stopListening()。
 */
public class SpeechHelper {

    public interface ResultCallback {
        void onResult(String text);
    }

    public interface StateCallback {
        void onReady();       // 麦克风已就绪，等待说话
        void onSpeaking();    // 检测到用户开口
        void onProcessing();  // 录音结束，正在识别
    }

    private final SpeechRecognizer recognizer;
    private final Intent recognizerIntent;
    private final ResultCallback callback;
    private StateCallback stateCallback;
    private boolean listening = false;

    public SpeechHelper(Context context, ResultCallback callback) {
        this.callback = callback;

        recognizer = SpeechRecognizer.createSpeechRecognizer(context);
        recognizerIntent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        // 中英文混合：使用系统语言，同时允许备选
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toString());
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "zh-CN");
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false);
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);

        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override
            public void onReadyForSpeech(Bundle params) {
                if (stateCallback != null) stateCallback.onReady();
            }

            @Override
            public void onBeginningOfSpeech() {
                if (stateCallback != null) stateCallback.onSpeaking();
            }

            @Override public void onRmsChanged(float rmsdB) {}
            @Override public void onBufferReceived(byte[] buffer) {}

            @Override
            public void onEndOfSpeech() {
                if (stateCallback != null) stateCallback.onProcessing();
            }

            @Override
            public void onError(int error) {
                listening = false;
                if (error == SpeechRecognizer.ERROR_NO_MATCH) {
                    Toast.makeText(context, "没听清楚，请重试", Toast.LENGTH_SHORT).show();
                } else if (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    // 静默超时，不提示
                } else {
                    // 其他错误（含 error 9 权限不足，虚拟机常见）
                    Toast.makeText(context,
                            "语音识别错误 #" + error + "，请重试", Toast.LENGTH_SHORT).show();
                }
                callback.onResult(null);
            }

            @Override
            public void onResults(Bundle results) {
                listening = false;
                ArrayList<String> matches = results.getStringArrayList(
                        SpeechRecognizer.RESULTS_RECOGNITION);
                if (matches != null && !matches.isEmpty()) {
                    callback.onResult(matches.get(0));
                } else {
                    callback.onResult(null);
                }
            }

            @Override public void onPartialResults(Bundle partialResults) {}
            @Override public void onEvent(int eventType, Bundle params) {}
        });
    }

    public void setStateCallback(StateCallback stateCallback) {
        this.stateCallback = stateCallback;
    }

    public void startListening() {
        if (!listening) {
            listening = true;
            recognizer.startListening(recognizerIntent);
        }
    }

    public void stopListening() {
        if (listening) {
            listening = false;
            recognizer.stopListening();
        }
    }

    public void destroy() {
        recognizer.destroy();
    }
}
