package com.voiceline.app;

import android.app.*;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class TurnService extends Service {
    private static final String CHANNEL = "turns";
    private static final int RUNNING = 1, REPLY = 2;
    static final ArrayList<String> transcript = new ArrayList<>();
    static Runnable observer;
    static URI endpoint;
    static String password, previous, pending, lastReply;
    static boolean speakReply;

    static void reset(URI url, String key) {
        endpoint = url;
        password = key;
        previous = lastReply = null;
        transcript.clear();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        var manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Hermes replies", NotificationManager.IMPORTANCE_DEFAULT));
        startForeground(RUNNING, notification("Waiting for Hermes", true));
        if (pending == null || endpoint == null || password == null) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        URI url = endpoint;
        String key = password, text = pending, continuation = previous;
        var request = new FutureTask<>(() -> HermesClient.send(url, key, text, continuation));
        var transport = new Thread(request, "hermes-transport");
        transport.setDaemon(true);
        transport.start();
        new Thread(() -> {
            HermesClient.Reply reply = null;
            String error = null;
            try { reply = request.get(4, TimeUnit.MINUTES); }
            catch (TimeoutException e) { error = "The turn timed out. Hermes may still be processing it."; }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); error = "The turn was interrupted."; }
            catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause.getClass() == IOException.class) error = cause.getMessage();
                else if (cause instanceof IOException) error = "Network or TLS error. Check the server and try again.";
                else error = "Unexpected response from Hermes.";
            } finally { request.cancel(true); }
            HermesClient.Reply result = reply;
            String failure = error;
            new Handler(Looper.getMainLooper()).post(() -> {
                pending = null;
                if (result != null) {
                    previous = result.id;
                    lastReply = result.text;
                    transcript.add("Hermes: " + result.text);
                } else {
                    speakReply = false;
                    transcript.add("Error: " + failure);
                }
                stopForeground(STOP_FOREGROUND_REMOVE);
                if (observer != null) observer.run();
                else {
                    speakReply = false;
                    try { manager.notify(REPLY, notification(result == null ? "Hermes turn failed" : "Hermes replied", false)); }
                    catch (SecurityException ignored) { }
                }
                stopSelf(startId);
            });
        }, "hermes-turn").start();
        return START_NOT_STICKY;
    }

    private Notification notification(String title, boolean active) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title).setContentIntent(open).setVisibility(Notification.VISIBILITY_PRIVATE)
                .setOnlyAlertOnce(true).setOngoing(active).setAutoCancel(!active).build();
    }
}
