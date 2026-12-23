package com.manishfood.admin;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.util.ArrayDeque;
import java.util.Locale;

public class TtsForegroundService extends Service {
    public static final String ACTION_SPEAK = "com.manishfood.admin.action.SPEAK";
    public static final String EXTRA_TEXT = "com.manishfood.admin.extra.TEXT";
    public static final String ACTION_STOP = "com.manishfood.admin.action.STOP";

    private static final String CHANNEL_ID = "manishfood_tts";
    private static final int NOTIFICATION_ID = 10;
    private static final int MAX_TEXT_LENGTH = 5000;
    private static final long WAKE_LOCK_TIMEOUT_MS = 30 * 60 * 1000L;

    private final ArrayDeque<String> pendingTexts = new ArrayDeque<>();
    private TextToSpeech textToSpeech;
    private PowerManager.WakeLock wakeLock;
    private boolean ttsReady;
    private boolean shuttingDown;
    private int activeUtterances;
    private long utteranceCounter;

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        textToSpeech = new TextToSpeech(
                this,
                status -> runOnServiceThread(() -> onTtsInitialized(status)));
        textToSpeech.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override
            public void onStart(String utteranceId) {
            }

            @Override
            public void onDone(String utteranceId) {
                runOnServiceThread(TtsForegroundService.this::onUtteranceFinished);
            }

            @Override
            public void onError(String utteranceId) {
                runOnServiceThread(TtsForegroundService.this::onUtteranceFinished);
            }

            @Override
            public void onError(String utteranceId, int errorCode) {
                runOnServiceThread(TtsForegroundService.this::onUtteranceFinished);
            }
        });
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopPlayback();
            return START_NOT_STICKY;
        }

        if (intent == null || !ACTION_SPEAK.equals(intent.getAction())) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        String text = intent.getStringExtra(EXTRA_TEXT);
        if (text == null || text.trim().isEmpty()) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (text.length() > MAX_TEXT_LENGTH) {
            text = text.substring(0, MAX_TEXT_LENGTH);
        }

        startInForeground();
        acquireWakeLock();

        if (ttsReady) {
            speak(text);
        } else {
            pendingTexts.addLast(text);
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        shuttingDown = true;
        pendingTexts.clear();
        if (textToSpeech != null) {
            textToSpeech.stop();
            textToSpeech.shutdown();
            textToSpeech = null;
        }
        releaseWakeLock();
        super.onDestroy();
    }

    private void onTtsInitialized(int status) {
        if (shuttingDown) {
            return;
        }
        if (status != TextToSpeech.SUCCESS) {
            failSpeech(getString(R.string.tts_init_failed));
            return;
        }

        int languageResult = textToSpeech.setLanguage(new Locale("hi", "IN"));
        if (languageResult == TextToSpeech.LANG_MISSING_DATA
                || languageResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            failSpeech(getString(R.string.hindi_voice_unavailable));
            return;
        }

        ttsReady = true;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            textToSpeech.setSpeechRate(1.0f);
        }
        while (!pendingTexts.isEmpty()) {
            speak(pendingTexts.removeFirst());
        }
    }

    private void speak(String text) {
        if (textToSpeech == null || !ttsReady || shuttingDown) {
            return;
        }

        String utteranceId = "manishfood-" + (++utteranceCounter);
        int result = textToSpeech.speak(text, TextToSpeech.QUEUE_ADD, null, utteranceId);
        if (result == TextToSpeech.SUCCESS) {
            activeUtterances++;
        } else {
            if (activeUtterances == 0) {
                showErrorAndStop(getString(R.string.tts_speech_failed));
            } else {
                updateNotification(getString(R.string.tts_speech_failed));
            }
        }
    }

    private void onUtteranceFinished() {
        if (shuttingDown) {
            return;
        }
        if (activeUtterances > 0) {
            activeUtterances--;
        }
        if (activeUtterances == 0 && pendingTexts.isEmpty()) {
            finishSpeech();
        }
    }

    private void startInForeground() {
        Notification notification = buildNotification(getString(R.string.tts_speaking), true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                    NOTIFICATION_ID,
                    notification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private Notification buildNotification(String message, boolean ongoing) {
        Intent openAppIntent = new Intent(this, MainActivity.class);
        PendingIntent openAppPendingIntent = PendingIntent.getActivity(
                this,
                0,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stopIntent = new Intent(this, TtsForegroundService.class)
                .setAction(ACTION_STOP);
        PendingIntent stopPendingIntent = PendingIntent.getService(
                this,
                1,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        builder
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(message)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setOngoing(ongoing)
                .setAutoCancel(!ongoing)
                .setContentIntent(openAppPendingIntent);
        if (ongoing) {
            builder.addAction(android.R.drawable.ic_media_pause,
                    getString(R.string.tts_stop), stopPendingIntent);
        }
        return builder.build();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                getString(R.string.tts_channel_name),
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(getString(R.string.tts_channel_description));
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(channel);
    }

    private void updateNotification(String message) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.notify(NOTIFICATION_ID, buildNotification(message, true));
    }

    private void acquireWakeLock() {
        if (wakeLock == null) {
            PowerManager powerManager = getSystemService(PowerManager.class);
            wakeLock = powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "ManishFoodAdmin:TtsPlayback");
            wakeLock.setReferenceCounted(false);
        }
        if (wakeLock.isHeld()) {
            wakeLock.release();
        }
        wakeLock.acquire(WAKE_LOCK_TIMEOUT_MS);
    }

    private void releaseWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
    }

    private void failSpeech(String message) {
        pendingTexts.clear();
        showErrorAndStop(message);
    }

    private void showErrorAndStop(String message) {
        releaseWakeLock();
        stopForeground(true);
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.notify(NOTIFICATION_ID, buildNotification(message, false));
        stopSelf();
    }

    private void finishSpeech() {
        releaseWakeLock();
        stopForeground(true);
        stopSelf();
    }

    private void stopPlayback() {
        shuttingDown = true;
        pendingTexts.clear();
        if (textToSpeech != null) {
            textToSpeech.stop();
        }
        releaseWakeLock();
        stopForeground(true);
        stopSelf();
    }

    private void runOnServiceThread(Runnable action) {
        android.os.Handler handler = new android.os.Handler(getMainLooper());
        handler.post(action);
    }
}
