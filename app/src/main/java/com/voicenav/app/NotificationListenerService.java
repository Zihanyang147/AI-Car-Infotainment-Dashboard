package com.voicenav.app;

/**
 * 空实现，仅用于 MediaSessionManager.getActiveSessions() 的 ComponentName 参数。
 * 实际通知监听功能不需要，只借用这个类名获取 MediaSession 列表。
 */
public class NotificationListenerService
        extends android.service.notification.NotificationListenerService {
}
