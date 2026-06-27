package com.voicenav.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

/**
 * FloatingWindowService v2.0 — 动态岛风格悬浮胶囊
 *
 * 设计：顶部居中固定黑色胶囊，4种状态：
 *   待机(120dp) → 录音(220dp，波形) → 识别中(180dp，三点) → 成功(220dp，对勾+文字)
 */
public class FloatingWindowService extends Service {

    private static final String CHANNEL_ID = "voicenav_channel";
    private static final int NOTIF_ID = 1;
    private static final long LONG_PRESS_THRESHOLD_MS = 500;

    // Broadcast actions — 委托 DashboardActivity 的 SpeechHelper 处理，避免双实例冲突
    static final String ACTION_START_VOICE = "com.voicenav.START_VOICE";
    static final String ACTION_STOP_VOICE  = "com.voicenav.STOP_VOICE";

    private WindowManager windowManager;
    private View floatingView;
    private WindowManager.LayoutParams params;

    // UI 控件
    private ConstraintLayout islandPill;
    private ImageView ivMic;
    private ImageView ivCheck;
    private TextView tvStatus;
    private LinearLayout layoutWave;
    private LinearLayout layoutDots;
    private View dot1, dot2, dot3;
    private View[] waveBars = new View[5];

    // 胶囊宽度（px）
    private int pillWidthIdle;
    private int pillWidthRecord;
    private int pillWidthProcess;

    // 长按计时
    private final Handler longPressHandler = new Handler(Looper.getMainLooper());

    // 触摸意图锁（两态：NONE / RECORD，动态岛不支持拖动）
    private static final int INTENT_NONE   = 0;
    private static final int INTENT_RECORD = 1;
    private int touchIntent = INTENT_NONE;

    // 动画
    private AnimatorSet dotsAnimator;
    private AnimatorSet waveAnimator;
    private ValueAnimator pillWidthAnimator;

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        startForeground(NOTIF_ID, buildNotification());
        showFloatingWindow();
    }

    // ── 悬浮窗 ────────────────────────────────────────────────

    private void showFloatingWindow() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        floatingView = LayoutInflater.from(this).inflate(R.layout.floating_mic, null);

        // 计算 dp → px
        float density = getResources().getDisplayMetrics().density;
        pillWidthIdle    = (int)(120 * density);
        pillWidthRecord  = (int)(220 * density);
        pillWidthProcess = (int)(180 * density);

        // 绑定控件
        islandPill  = floatingView.findViewById(R.id.islandPill);
        ivMic       = floatingView.findViewById(R.id.ivMic);
        ivCheck     = floatingView.findViewById(R.id.ivCheck);
        tvStatus    = floatingView.findViewById(R.id.tvStatus);
        layoutWave  = floatingView.findViewById(R.id.layoutWave);
        layoutDots  = floatingView.findViewById(R.id.layoutDots);
        dot1        = floatingView.findViewById(R.id.dot1);
        dot2        = floatingView.findViewById(R.id.dot2);
        dot3        = floatingView.findViewById(R.id.dot3);
        waveBars[0] = floatingView.findViewById(R.id.waveBar1);
        waveBars[1] = floatingView.findViewById(R.id.waveBar2);
        waveBars[2] = floatingView.findViewById(R.id.waveBar3);
        waveBars[3] = floatingView.findViewById(R.id.waveBar4);
        waveBars[4] = floatingView.findViewById(R.id.waveBar5);

        int layoutFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                layoutFlag,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);

        params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        params.x = 0;
        params.y = (int)(12 * density);  // 状态栏下方 12dp

        windowManager.addView(floatingView, params);

        // 入场动画
        playEnterAnimation();

        // 注册接收 AI 回复广播，用于更新胶囊状态
        IntentFilter filter = new IntentFilter("com.voicenav.AI_REPLY");
        filter.addAction("com.voicenav.VOICE_STATE");
        ContextCompat.registerReceiver(this, voiceStateReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);

        islandPill.setOnTouchListener((v, event) -> {
            switch (event.getAction()) {

                case MotionEvent.ACTION_DOWN:
                    touchIntent = INTENT_NONE;

                    // 300ms：视觉预反馈（胶囊微微变亮）
                    longPressHandler.postDelayed(() -> {
                        if (touchIntent == INTENT_NONE) {
                            islandPill.setAlpha(0.75f);
                        }
                    }, 300);

                    // 500ms：启动录音（通过 broadcast 委托 DashboardActivity）
                    longPressHandler.postDelayed(() -> {
                        if (touchIntent == INTENT_NONE) {
                            touchIntent = INTENT_RECORD;
                            islandPill.setAlpha(1f);
                            // 展开胶囊 + 波形（本地动画）
                            animatePillWidth(pillWidthRecord, 300);
                            showWaveOnly();
                            startWaveAnimation();
                            sendBroadcast(new Intent(ACTION_START_VOICE));
                        }
                    }, LONG_PRESS_THRESHOLD_MS);
                    return true;

                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    longPressHandler.removeCallbacksAndMessages(null);
                    islandPill.setAlpha(1f);

                    if (touchIntent == INTENT_RECORD) {
                        // 收窄 + 三点（识别中动画）
                        stopWaveAnimation();
                        animatePillWidth(pillWidthProcess, 200);
                        showDotsOnly();
                        startDotsAnimation();
                        sendBroadcast(new Intent(ACTION_STOP_VOICE));
                    } else {
                        // 短按：胶囊短暂闪烁提示
                        animateShortPressFeedback();
                    }

                    touchIntent = INTENT_NONE;
                    return true;
            }
            return false;
        });
    }

    // ── 状态显示控制 ──────────────────────────────────────────

    private void showWaveOnly() {
        ivMic.setVisibility(View.VISIBLE);
        layoutWave.setVisibility(View.VISIBLE);
        layoutDots.setVisibility(View.GONE);
        ivCheck.setVisibility(View.GONE);
        tvStatus.setVisibility(View.GONE);
    }

    private void showDotsOnly() {
        ivMic.setVisibility(View.VISIBLE);
        layoutWave.setVisibility(View.GONE);
        layoutDots.setVisibility(View.VISIBLE);
        ivCheck.setVisibility(View.GONE);
        tvStatus.setVisibility(View.GONE);
    }

    private void showSuccessState(String destination) {
        stopDotsAnimation();
        animatePillWidth(pillWidthRecord, 250);
        ivMic.setVisibility(View.GONE);
        layoutWave.setVisibility(View.GONE);
        layoutDots.setVisibility(View.GONE);
        ivCheck.setVisibility(View.VISIBLE);
        tvStatus.setText(destination);
        tvStatus.setVisibility(View.VISIBLE);

        // 1.5s 后收回待机
        longPressHandler.postDelayed(this::resetToIdle, 1500);
    }

    private void resetToIdle() {
        stopWaveAnimation();
        stopDotsAnimation();
        animatePillWidth(pillWidthIdle, 300);
        ivMic.setVisibility(View.VISIBLE);
        layoutWave.setVisibility(View.GONE);
        layoutDots.setVisibility(View.GONE);
        ivCheck.setVisibility(View.GONE);
        tvStatus.setVisibility(View.GONE);
    }

    // ── 动画 ─────────────────────────────────────────────────

    /** 入场：从顶部滑入 + 淡入 */
    private void playEnterAnimation() {
        islandPill.setTranslationY(-80f);
        islandPill.setAlpha(0f);
        islandPill.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(400)
                .setInterpolator(new OvershootInterpolator(0.8f))
                .start();
    }

    /** 胶囊宽度平滑过渡 */
    private void animatePillWidth(int targetPx, int duration) {
        if (pillWidthAnimator != null) pillWidthAnimator.cancel();

        int currentWidth = islandPill.getLayoutParams().width;
        // 首次可能是 wrap_content(-2)，用 idle 宽度作为起点
        if (currentWidth < 0) currentWidth = pillWidthIdle;

        pillWidthAnimator = ValueAnimator.ofInt(currentWidth, targetPx);
        pillWidthAnimator.setDuration(duration);
        pillWidthAnimator.setInterpolator(new OvershootInterpolator(0.6f));
        pillWidthAnimator.addUpdateListener(anim -> {
            android.view.ViewGroup.LayoutParams lp = islandPill.getLayoutParams();
            lp.width = (int) anim.getAnimatedValue();
            islandPill.setLayoutParams(lp);
        });
        pillWidthAnimator.start();
    }

    /** 短按反馈：胶囊快速变暗再恢复 */
    private void animateShortPressFeedback() {
        islandPill.animate().alpha(0.4f).setDuration(80)
                .withEndAction(() ->
                    islandPill.animate().alpha(1f).setDuration(150).start()
                ).start();
    }

    /** 波形动画：5根柱子用 scaleY 模拟音频波形 */
    private void startWaveAnimation() {
        if (waveAnimator != null && waveAnimator.isRunning()) return;

        float[] scales = {0.2f, 0.5f, 1.0f, 0.7f, 0.3f};
        ObjectAnimator[] animators = new ObjectAnimator[5];

        for (int i = 0; i < 5; i++) {
            final View bar = waveBars[i];
            float targetScale = scales[(int)(Math.random() * scales.length)];
            ObjectAnimator anim = ObjectAnimator.ofFloat(bar, "scaleY", 0.15f, targetScale);
            anim.setDuration(250 + (long)(Math.random() * 250));
            anim.setStartDelay(i * 50L);
            anim.setRepeatCount(ValueAnimator.INFINITE);
            anim.setRepeatMode(ValueAnimator.REVERSE);
            anim.setInterpolator(new DecelerateInterpolator());
            animators[i] = anim;
        }

        waveAnimator = new AnimatorSet();
        waveAnimator.playTogether(animators);
        waveAnimator.start();
    }

    private void stopWaveAnimation() {
        if (waveAnimator != null) waveAnimator.cancel();
    }

    /** 三点跳动动画 */
    private void startDotsAnimation() {
        if (dotsAnimator != null && dotsAnimator.isRunning()) return;

        ObjectAnimator a1 = makeDotAnimator(dot1, 0);
        ObjectAnimator a2 = makeDotAnimator(dot2, 150);
        ObjectAnimator a3 = makeDotAnimator(dot3, 300);

        dotsAnimator = new AnimatorSet();
        dotsAnimator.playTogether(a1, a2, a3);
        dotsAnimator.start();
    }

    private ObjectAnimator makeDotAnimator(View dot, long delay) {
        ObjectAnimator anim = ObjectAnimator.ofFloat(dot, "translationY", 0f, -5f, 0f);
        anim.setDuration(500);
        anim.setStartDelay(delay);
        anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.setRepeatMode(ValueAnimator.RESTART);
        anim.setInterpolator(new DecelerateInterpolator());
        return anim;
    }

    private void stopDotsAnimation() {
        if (dotsAnimator != null) dotsAnimator.cancel();
        if (dot1 != null) dot1.setTranslationY(0);
        if (dot2 != null) dot2.setTranslationY(0);
        if (dot3 != null) dot3.setTranslationY(0);
    }

    // ── 语音结果回调 ──────────────────────────────────────────

    /**
     * 接收 DashboardActivity 广播回来的 AI 回复，更新胶囊状态
     */
    private final BroadcastReceiver voiceStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if ("com.voicenav.AI_REPLY".equals(action)) {
                String reply = intent.getStringExtra("reply");
                showSuccessState(reply != null ? reply : "完成");
            } else if ("com.voicenav.VOICE_STATE".equals(action)) {
                String state = intent.getStringExtra("state");
                if ("processing".equals(state)) {
                    stopWaveAnimation();
                    animatePillWidth(pillWidthProcess, 200);
                    showDotsOnly();
                    startDotsAnimation();
                } else if ("idle".equals(state)) {
                    resetToIdle();
                }
            }
        }
    };

    // ── 前台通知 ──────────────────────────────────────────────

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "语音导航悬浮窗", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("保持悬浮麦克风运行");
            getSystemService(NotificationManager.class).createNotificationChannel(channel);
        }
    }

    private Notification buildNotification() {
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("语音导航")
                .setContentText("长按胶囊开始说话")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();
    }

    // ── 生命周期 ──────────────────────────────────────────────

    @Override
    public void onDestroy() {
        super.onDestroy();
        longPressHandler.removeCallbacksAndMessages(null);
        stopWaveAnimation();
        stopDotsAnimation();
        try { unregisterReceiver(voiceStateReceiver); } catch (Exception ignored) {}
        if (floatingView != null) windowManager.removeView(floatingView);
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
