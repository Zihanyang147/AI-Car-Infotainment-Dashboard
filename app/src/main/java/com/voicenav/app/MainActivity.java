package com.voicenav.app;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

/**
 * MainActivity — 仅用于申请"显示在其他应用上层"权限，
 * 权限通过后启动悬浮窗服务，自身可关闭或最小化。
 */
public class MainActivity extends Activity {

    private static final int REQUEST_OVERLAY = 1001;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        TextView tvStatus = findViewById(R.id.tvStatus);
        Button btnStart = findViewById(R.id.btnStart);

        btnStart.setOnClickListener(v -> {
            if (Settings.canDrawOverlays(this)) {
                launchFloatingService();
            } else {
                // 跳转系统权限页
                Intent intent = new Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivityForResult(intent, REQUEST_OVERLAY);
            }
        });

        // 如果已有权限，自动启动
        if (Settings.canDrawOverlays(this)) {
            tvStatus.setText("悬浮窗权限已授予 ✓");
            launchFloatingService();
        } else {
            tvStatus.setText("请点击下方按钮授予悬浮窗权限");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_OVERLAY) {
            if (Settings.canDrawOverlays(this)) {
                launchFloatingService();
            } else {
                Toast.makeText(this, "未授予悬浮窗权限，App 无法运行", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void launchFloatingService() {
        Intent service = new Intent(this, FloatingWindowService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(service);
        } else {
            startService(service);
        }
        // 回到桌面，悬浮窗继续显示
        moveTaskToBack(true);
    }
}
