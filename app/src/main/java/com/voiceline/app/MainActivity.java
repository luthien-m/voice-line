package com.voiceline.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.UUID;

public final class MainActivity extends Activity implements RecognitionListener {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable listenAgain = this::listen;
    private final Runnable observer = this::onReply;
    private SpeechRecognizer recognizer;
    private TextToSpeech tts;
    private boolean ttsReady, active, call, listening, startVoiceOnResume;
    private String utterance;
    private EditText url, password, message;
    private TextView status, transcript;
    private ScrollView scroll;
    private Button connect, talk, send, fresh;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (android.os.Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false);
        else getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int gap = (int) (16 * getResources().getDisplayMetrics().density);
        getWindow().setDecorFitsSystemWindows(false);
        layout.setOnApplyWindowInsetsListener((view, insets) -> {
            var safe = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                    | android.view.WindowInsets.Type.displayCutout() | android.view.WindowInsets.Type.ime());
            view.setPadding(gap + safe.left, gap + safe.top, gap + safe.right, gap + safe.bottom);
            return insets;
        });
        setContentView(layout);
        url = field(layout, "Hermes API server URL", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        url.setText(getPreferences(MODE_PRIVATE).getString("url", ""));
        password = field(layout, "Password (Hermes API key)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setSaveEnabled(false);
        LinearLayout top = new LinearLayout(this);
        layout.addView(top);
        connect = button(top, "Connect", this::connect);
        fresh = button(top, "New chat", this::freshChat);
        status = new TextView(this);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        layout.addView(status);
        scroll = new ScrollView(this);
        layout.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        transcript = new TextView(this);
        transcript.setTextIsSelectable(true);
        transcript.setTextSize(17);
        scroll.addView(transcript);
        message = field(layout, "Message", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        LinearLayout actions = new LinearLayout(this);
        layout.addView(actions);
        send = button(actions, "Send", () -> send(message.getText().toString()));
        talk = button(actions, "Start voice", this::toggleCall);
        tts = new TextToSpeech(this, result -> handler.post(() -> configureTts(result)));
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { }
            @Override public void onDone(String id) { handler.post(() -> finishedSpeaking(id, false)); }
            @Override public void onError(String id) { handler.post(() -> finishedSpeaking(id, true)); }
        });
        if (TurnService.endpoint != null) url.setText(TurnService.endpoint.toString());
        render(TurnService.endpoint == null ? "Enter your server URL and password." : "Ready");
    }

    private EditText field(LinearLayout layout, String hint, int type) {
        EditText edit = new EditText(this);
        edit.setHint(hint);
        edit.setInputType(type);
        layout.addView(edit, new LinearLayout.LayoutParams(-1, -2));
        return edit;
    }

    private Button button(LinearLayout parent, String title, Runnable action) {
        Button button = new Button(this);
        button.setText(title);
        button.setOnClickListener(v -> action.run());
        parent.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
        return button;
    }

    private void connect() {
        try {
            URI endpoint = HermesClient.endpoint(url.getText().toString());
            String key = password.getText().toString().trim();
            if (key.isEmpty() || key.chars().anyMatch(c -> c <= 32 || c > 126)) throw new IllegalArgumentException();
            stopCall();
            TurnService.reset(endpoint, key);
            password.setText("");
            getPreferences(MODE_PRIVATE).edit().putString("url", url.getText().toString().trim()).apply();
            render("Ready. Send a message or start voice.");
            if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
            }
        } catch (IllegalArgumentException e) { render("Enter a valid HTTPS URL and Hermes API key."); }
    }

    private void freshChat() {
        stopCall();
        TurnService.reset(TurnService.endpoint, TurnService.password);
        render("New chat");
    }

    private void render(String state) {
        status.setText(state);
        transcript.setText(String.join("\n\n", TurnService.transcript));
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        boolean busy = TurnService.pending != null;
        boolean ready = TurnService.endpoint != null;
        connect.setEnabled(!busy);
        url.setEnabled(!busy);
        password.setEnabled(!busy);
        fresh.setEnabled(ready && !busy);
        send.setEnabled(ready && !busy);
        talk.setEnabled(ready && (!busy || call));
        talk.setText(call ? "Stop voice" : "Start voice");
    }

    private void send(String raw) {
        String text = raw.trim();
        if (!active || text.isEmpty() || TurnService.pending != null || TurnService.endpoint == null) return;
        if (text.length() > 32000) { render("Message is too long."); return; }
        stopListening();
        utterance = null;
        tts.stop();
        TurnService.pending = text;
        TurnService.speakReply = call;
        TurnService.transcript.add("You: " + text);
        message.setText("");
        try { startForegroundService(new Intent(this, TurnService.class)); }
        catch (RuntimeException e) {
            TurnService.pending = null;
            TurnService.transcript.add("Error: Android could not start the reply service.");
            stopCall();
            render("Send failed");
            return;
        }
        render("Waiting for Hermes…");
    }

    @Override protected void onResume() {
        super.onResume();
        active = true;
        TurnService.observer = observer;
        getSystemService(android.app.NotificationManager.class).cancel(2);
        if (TurnService.pending != null) render("Waiting for Hermes…");
        else if (!TurnService.transcript.isEmpty()) render("Ready");
        if (startVoiceOnResume) { startVoiceOnResume = false; toggleCall(); }
    }

    @Override protected void onPause() {
        active = false;
        if (TurnService.observer == observer) TurnService.observer = null;
        stopCall();
        if (TurnService.pending == null && talk != null && "Stop voice".contentEquals(talk.getText())) render("Voice stopped");
        super.onPause();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused && call) {
            stopCall();
            render(TurnService.pending == null ? "Voice stopped" : "Waiting for Hermes…");
        }
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (tts != null) tts.shutdown();
        super.onDestroy();
    }

    private void configureTts(int result) {
        if (isDestroyed() || result != TextToSpeech.SUCCESS || tts.getVoices() == null) return;
        var voice = tts.getVoices().stream().filter(v -> !v.isNetworkConnectionRequired())
                .filter(v -> v.getLocale().getLanguage().equals(java.util.Locale.getDefault().getLanguage()))
                .max(Comparator.comparing(v -> v.getLocale().equals(java.util.Locale.getDefault())));
        ttsReady = voice.isPresent() && tts.setVoice(voice.get()) == TextToSpeech.SUCCESS;
    }

    private void toggleCall() {
        if (call) { stopCall(); render(TurnService.pending == null ? "Voice stopped" : "Waiting for Hermes…"); return; }
        if (!ttsReady) { render("Install an offline Android text-to-speech voice for your language."); return; }
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            render("On-device speech recognition is unavailable. Text chat still works.");
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
            return;
        }
        call = true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        listen();
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] result) {
        super.onRequestPermissionsResult(code, permissions, result);
        if (code == 1 && result.length != 0 && result[0] == PackageManager.PERMISSION_GRANTED) {
            if (active) toggleCall(); else startVoiceOnResume = true;
        }
    }

    private void listen() {
        if (!active || !call || listening || utterance != null || TurnService.pending != null) return;
        if (!hasWindowFocus()) { handler.postDelayed(listenAgain, 300); return; }
        try {
            if (recognizer == null) {
                recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this);
                recognizer.setRecognitionListener(this);
            }
            listening = true;
            render("Listening…");
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
            recognizer.startListening(intent);
        } catch (RuntimeException e) { stopCall(); render("Could not start on-device speech recognition."); }
    }

    private void stopListening() {
        listening = false;
        handler.removeCallbacks(listenAgain);
        if (recognizer != null) { recognizer.destroy(); recognizer = null; }
    }

    private void stopCall() {
        call = false;
        TurnService.speakReply = false;
        utterance = null;
        stopListening();
        if (tts != null) tts.stop();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void onReply() {
        if (!call) { render("Ready"); return; }
        if (!TurnService.speakReply || TurnService.lastReply == null) {
            stopCall(); render("Voice stopped: check the transcript"); return;
        }
        TurnService.speakReply = false;
        String text = TurnService.lastReply;
        utterance = UUID.randomUUID().toString();
        render("Speaking…");
        int limit = TextToSpeech.getMaxSpeechInputLength();
        int offset = 0;
        while (offset < text.length()) {
            int end = Math.min(text.length(), offset + limit);
            if (end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))) end--;
            String id = end == text.length() ? utterance : utterance + ":" + offset;
            if (tts.speak(text.substring(offset, end), offset == 0 ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD, null, id) == TextToSpeech.ERROR) {
                stopCall(); render("Android could not speak this reply."); return;
            }
            offset = end;
        }
    }

    private void finishedSpeaking(String id, boolean error) {
        if (utterance == null || id == null) return;
        if (error && (utterance.equals(id) || id.startsWith(utterance + ":"))) {
            stopCall(); render("Android could not speak this reply.");
        } else if (utterance.equals(id)) {
            utterance = null;
            handler.postDelayed(listenAgain, 300);
        }
    }

    @Override public void onResults(Bundle results) {
        if (!listening || !call) return;
        listening = false;
        ArrayList<String> words = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (words == null || words.isEmpty() || words.get(0).trim().isEmpty()) handler.postDelayed(listenAgain, 400);
        else send(words.get(0));
    }

    @Override public void onError(int error) {
        if (!listening || !call) return;
        listening = false;
        if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
            handler.postDelayed(listenAgain, 400);
        } else { stopCall(); render("On-device recognition stopped (" + error + "). Check Android speech settings."); }
    }

    @Override public void onReadyForSpeech(Bundle params) { }
    @Override public void onBeginningOfSpeech() { }
    @Override public void onRmsChanged(float rmsdB) { }
    @Override public void onBufferReceived(byte[] buffer) { }
    @Override public void onEndOfSpeech() { }
    @Override public void onPartialResults(Bundle partialResults) { }
    @Override public void onEvent(int eventType, Bundle params) { }
}
