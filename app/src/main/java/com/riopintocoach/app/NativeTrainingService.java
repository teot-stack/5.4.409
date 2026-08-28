package com.riopintocoach.app;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.SoundPool;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Locale;

/**
 * Servicio nativo persistente de Río Pinto Coach.
 * Mantiene cronómetro, fases, GPS, TTS, música y notificación aunque la WebView
 * quede suspendida por bloqueo de pantalla.
 */
public class NativeTrainingService extends Service implements LocationListener, TextToSpeech.OnInitListener {
    public static final String ACTION_START = "com.riopintocoach.app.START_NATIVE_TRAINING";
    public static final String ACTION_RESTORE = "com.riopintocoach.app.RESTORE_NATIVE_TRAINING";
    public static final String ACTION_PAUSE = "com.riopintocoach.app.SET_NATIVE_PAUSE";
    public static final String ACTION_TOGGLE_PAUSE = "com.riopintocoach.app.TOGGLE_NATIVE_PAUSE";
    public static final String ACTION_CHANGE_PHASE = "com.riopintocoach.app.CHANGE_NATIVE_PHASE";
    public static final String ACTION_STOP = "com.riopintocoach.app.STOP_NATIVE_TRAINING";
    public static final String ACTION_SPEAK = "com.riopintocoach.app.SPEAK_NATIVE";
    public static final String ACTION_SETTINGS = "com.riopintocoach.app.UPDATE_NATIVE_SETTINGS";
    public static final String ACTION_SET_MUSIC_QUEUE = "com.riopintocoach.app.SET_MUSIC_QUEUE";
    public static final String ACTION_MUSIC_PAUSE = "com.riopintocoach.app.MUSIC_PAUSE";
    public static final String ACTION_MUSIC_RESUME = "com.riopintocoach.app.MUSIC_RESUME";
    public static final String ACTION_MUSIC_NEXT = "com.riopintocoach.app.MUSIC_NEXT";
    public static final String ACTION_MUSIC_STOP = "com.riopintocoach.app.MUSIC_STOP";
    public static final String ACTION_MUSIC_VOLUME = "com.riopintocoach.app.MUSIC_VOLUME";

    private static final String CHANNEL_ID = "rio_pinto_training";
    private static final int NOTIFICATION_ID = 2027;
    private static final String PREFS = "rio_pinto_native";
    private static final String PREF_SNAPSHOT = "trainingSnapshot";
    private static final String PREF_CONFIG = "trainingConfig";
    private static final String PREF_LAST_GPS_ANALYSIS = "lastGpsAnalysis";
    private static final String TRACK_DIR = "gps_tracks";
    private static final double MAX_ACCEPTED_ACCURACY_M = 30.0;
    private static final double MIN_MOVING_SPEED_KMH = 2.0;
    private static final double MAX_PLAUSIBLE_SPEED_KMH = 90.0;
    private static final double MAX_SPEED_ACCURACY_MPS = 2.5;
    private static final double MAX_VERTICAL_ACCURACY_M = 15.0;
    private static final double MAX_VERTICAL_SPEED_MPS = 5.0;
    private static final long GAP_THRESHOLD_MS = 10_000L;
    private static final long SPEED_STALE_MS = 3_000L;
    private static final long GPS_STALE_MS = 10_000L;
    private static final int MOVEMENT_CONFIRMATIONS = 2;
    private static final int STATIONARY_CONFIRMATIONS = 3;
    private static final int ALTITUDE_WINDOW_SIZE = 5;
    private static final int SPEED_MEDIAN_WINDOW_SIZE = 3;
    private static final double DISPLAY_MAX_ACCEL_KMH_PER_S = 8.0;
    private static final double DISPLAY_MAX_DECEL_KMH_PER_S = 14.0;
    private static final float CADENCE_OUTPUT_BOOST = 2.0f;
    private static final float WARNING_OUTPUT_BOOST = 1.5f;
    private static final float VOICE_OUTPUT_BOOST = 1.25f;

    public static volatile NativeTrainingService instance;

    private final IBinder binder = new LocalBinder();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ArrayList<Phase> phases = new ArrayList<>();
    private final ArrayList<String> phaseStatuses = new ArrayList<>();
    private final ArrayList<Double> phaseResultElapsedMs = new ArrayList<>();
    private final ArrayList<MusicTrack> musicQueue = new ArrayList<>();
    private final ArrayDeque<Double> altitudeWindow = new ArrayDeque<>();
    private final ArrayDeque<Double> speedMedianWindow = new ArrayDeque<>();
    private String gpsTrackId = "";
    private File gpsTrackFile;
    private BufferedWriter gpsTrackWriter;
    private int gpsTrackBufferedSamples = 0;
    private final Object gpsTrackLock = new Object();

    private SharedPreferences prefs;
    private LocationManager locationManager;
    private PowerManager.WakeLock wakeLock;
    private TextToSpeech tts;
    private AudioManager audioManager;
    private AudioFocusRequest speechFocusRequest;
    private final AudioManager.OnAudioFocusChangeListener speechFocusListener = focusChange -> { };
    private SoundPool soundPool;
    private int cadenceSoundId = 0;
    private int warningSoundId = 0;
    private int phaseStartSoundId = 0;
    private String currentSpeechUtteranceId = "";
    private boolean ttsReady = false;
    private String pendingSpeech = null;
    private float pendingSpeechVolume = 1f;
    private float pendingSpeechRate = 1.08f;
    private MediaPlayer mediaPlayer;

    private boolean running = false;
    private boolean paused = false;
    private boolean finished = false;
    private boolean transition = true;
    private int phaseIndex = 0;
    private long transitionDurationMs = 10_000L;
    private double transitionRemainingMs = 10_000.0;
    private double phaseElapsedMs = 0.0;
    private double totalElapsedMs = 0.0;
    private long lastRealtimeMs = 0L;
    private long lastNotificationMs = 0L;
    private long lastSnapshotMs = 0L;
    private boolean warningEnabled = true;
    private float warningVolume = 1.0f;
    private boolean voiceEnabled = true;
    private float voiceVolume = 1.0f;
    private boolean cadenceEnabled = true;
    private float cadenceVolume = 1.0f;
    private double cadenceOverrideRpm = 0.0;
    private int lastWarningSecond = -1;
    private boolean gpsEnabled = true;

    private Location lastValidLocation;
    private Location distanceAnchor;
    private boolean gpsSignalLost = false;
    private boolean hasGps = false;
    private boolean motionConfirmed = false;
    private int movementStreak = 0;
    private int stationaryStreak = 0;
    private long lastGoodGpsRealtimeMs = 0L;
    private long lastReliableSpeedRealtimeMs = 0L;
    private boolean speedHeld = false;
    private double speedKmh = 0.0;
    private long lastDisplaySpeedRealtimeMs = 0L;
    private double distanceKm = 0.0;
    private double elevationM = 0.0;
    private Double elevationAnchor = null;

    private int musicIndex = 0;
    private boolean musicPausedByUser = false;
    private boolean musicLoopSingle = false;
    private float musicVolume = 0.35f;
    private String currentMusicName = "";

    public class LocalBinder extends Binder {
        NativeTrainingService getService() { return NativeTrainingService.this; }
    }

    private static class Phase {
        String name;
        long durationMs;
        String voiceText;
        double cadenceRpm = 0.0;
        boolean metronome = true;
        final ArrayList<MusicTrack> musicQueue = new ArrayList<>();
        int musicStartIndex = 0;
        boolean musicOff = false;
        boolean musicLoopSingle = false;
    }

    private static class MusicTrack {
        String uri;
        String name;
    }

    private static class TrackSample {
        long ts;
        double lat;
        double lon;
        double accuracy;
        Double altitude;
        Double verticalAccuracy;
        Double speedKmh;
        Double displaySpeedKmh;
        boolean speedAccepted;
        boolean positionAccepted;
        boolean paused;
        boolean gap;
        String reason;

        static TrackSample fromJson(JSONObject json) {
            TrackSample sample = new TrackSample();
            sample.ts = json.optLong("ts", 0L);
            sample.lat = json.optDouble("lat", Double.NaN);
            sample.lon = json.optDouble("lon", Double.NaN);
            sample.accuracy = json.optDouble("accuracy", 999.0);
            sample.altitude = json.has("altitude") && !json.isNull("altitude") ? json.optDouble("altitude") : null;
            sample.verticalAccuracy = json.has("verticalAccuracy") && !json.isNull("verticalAccuracy")
                ? json.optDouble("verticalAccuracy") : null;
            sample.speedKmh = json.has("speedKmh") && !json.isNull("speedKmh") ? json.optDouble("speedKmh") : null;
            sample.displaySpeedKmh = json.has("displaySpeedKmh") && !json.isNull("displaySpeedKmh") ? json.optDouble("displaySpeedKmh") : null;
            sample.speedAccepted = json.optBoolean("speedAccepted", false);
            sample.positionAccepted = json.optBoolean("positionAccepted", false);
            sample.paused = json.optBoolean("paused", false);
            sample.gap = json.optBoolean("gap", false);
            sample.reason = json.optString("reason", "");
            return sample;
        }

        Location toLocation() {
            Location location = new Location(LocationManager.GPS_PROVIDER);
            location.setTime(ts);
            location.setLatitude(lat);
            location.setLongitude(lon);
            location.setAccuracy((float) accuracy);
            if (altitude != null) location.setAltitude(altitude);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && verticalAccuracy != null) {
                location.setVerticalAccuracyMeters(verticalAccuracy.floatValue());
            }
            return location;
        }
    }

    private static class CorrectedElevationState {
        final ArrayDeque<Double> window = new ArrayDeque<>();
        Double anchor = null;
        double gain = 0.0;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        createNotificationChannel();
        locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        rebuildToneGenerators();
        tts = new TextToSpeech(this, this);
        acquireWakeLock();
        handler.post(tickRunnable);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            restoreSnapshotIfPossible();
            return START_STICKY;
        }
        String action = intent.getAction();
        if (ACTION_START.equals(action)) {
            startTraining(intent.getStringExtra("config"));
        } else if (ACTION_RESTORE.equals(action)) {
            if (!running) restoreSnapshotIfPossible();
        } else if (ACTION_PAUSE.equals(action)) {
            setPaused(intent.getBooleanExtra("paused", false));
        } else if (ACTION_TOGGLE_PAUSE.equals(action)) {
            setPaused(!paused);
        } else if (ACTION_CHANGE_PHASE.equals(action)) {
            changePhase(intent.getIntExtra("phaseIndex", phaseIndex));
        } else if (ACTION_STOP.equals(action)) {
            stopTrainingAndService();
        } else if (ACTION_SETTINGS.equals(action)) {
            updateSettings(intent.getStringExtra("settings"));
        } else if (ACTION_SPEAK.equals(action)) {
            speakText(
                intent.getStringExtra("text"),
                intent.getFloatExtra("volume", voiceVolume),
                intent.getFloatExtra("rate", 1.08f)
            );
        } else if (ACTION_SET_MUSIC_QUEUE.equals(action)) {
            setMusicQueue(
                intent.getStringExtra("queue"),
                intent.getIntExtra("startIndex", 0),
                intent.getFloatExtra("volume", musicVolume),
                intent.getBooleanExtra("paused", false),
                intent.getBooleanExtra("loopSingle", false)
            );
        } else if (ACTION_MUSIC_PAUSE.equals(action)) {
            pauseMusic();
        } else if (ACTION_MUSIC_RESUME.equals(action)) {
            resumeMusic();
        } else if (ACTION_MUSIC_NEXT.equals(action)) {
            nextMusic();
        } else if (ACTION_MUSIC_STOP.equals(action)) {
            stopMusicInternal(true);
        } else if (ACTION_MUSIC_VOLUME.equals(action)) {
            setMusicVolume(intent.getFloatExtra("volume", musicVolume));
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) { return binder; }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        stopLocationUpdates();
        closeGpsTrackWriter();
        stopCadencePulseNative();
        releaseToneGenerators();
        stopMusicInternal(true);
        abandonSpeechAudioFocus();
        if (tts != null) {
            tts.stop();
            tts.shutdown();
            tts = null;
        }
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        instance = null;
        super.onDestroy();
    }

    private double parsePhaseCadenceRpm(JSONObject item) {
        double explicit = item.optDouble("cadenceRpm", 0.0);
        if (Double.isFinite(explicit) && explicit > 0) return explicit;
        String text = item.optString("cadence", "");
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("(\\d{2,3})").matcher(text);
        ArrayList<Double> values = new ArrayList<>();
        while (matcher.find() && values.size() < 2) {
            try { values.add(Double.parseDouble(matcher.group(1))); } catch (Exception ignored) {}
        }
        if (values.size() >= 2) return Math.round((values.get(0) + values.get(1)) / 2.0);
        return values.size() == 1 ? values.get(0) : 0.0;
    }

    private double parseCadenceOverrideRpm(JSONObject object, double fallback) {
        if (object == null || !object.has("cadenceOverride")) return Math.max(0.0, fallback);
        Object raw = object.opt("cadenceOverride");
        if (raw == null || raw == JSONObject.NULL) return 0.0;
        if (raw instanceof Number) return Math.max(0.0, ((Number) raw).doubleValue());
        String text = String.valueOf(raw).trim();
        if (text.isEmpty() || "AUTO".equalsIgnoreCase(text)) return 0.0;
        try { return Math.max(0.0, Double.parseDouble(text)); }
        catch (Exception ignored) { return Math.max(0.0, fallback); }
    }

    private void parsePhaseMusic(JSONObject item, Phase phase) {
        phase.musicOff = item.optBoolean("musicOff", false);
        phase.musicLoopSingle = item.optBoolean("musicLoopSingle", false);
        phase.musicStartIndex = Math.max(0, item.optInt("musicStartIndex", 0));
        JSONArray queue = item.optJSONArray("musicQueue");
        if (queue == null) return;
        for (int i = 0; i < queue.length(); i++) {
            JSONObject entry = queue.optJSONObject(i);
            if (entry == null) continue;
            String uri = entry.optString("uri", "");
            if (uri.isEmpty()) continue;
            MusicTrack track = new MusicTrack();
            track.uri = uri;
            track.name = entry.optString("name", "Tema");
            phase.musicQueue.add(track);
        }
    }

    private void applyCurrentPhaseMusic() {
        if (phases.isEmpty() || phaseIndex < 0 || phaseIndex >= phases.size()) return;
        Phase phase = phases.get(phaseIndex);
        if (phase.musicOff || phase.musicQueue.isEmpty()) {
            stopMusicInternal(true);
            return;
        }
        musicQueue.clear();
        musicQueue.addAll(phase.musicQueue);
        musicLoopSingle = phase.musicLoopSingle;
        musicIndex = Math.min(Math.max(0, phase.musicStartIndex), musicQueue.size() - 1);
        playMusicIndex(musicIndex);
    }

    private void startTraining(String configJson) {
        if (configJson == null || configJson.isEmpty()) return;
        try {
            JSONObject config = new JSONObject(configJson);
            JSONArray phaseArray = config.optJSONArray("phases");
            phases.clear();
            if (phaseArray != null) {
                for (int i = 0; i < phaseArray.length(); i++) {
                    JSONObject item = phaseArray.getJSONObject(i);
                    Phase phase = new Phase();
                    phase.name = item.optString("name", "Etapa");
                    phase.durationMs = Math.max(1000L, Math.round(item.optDouble("durationSeconds", 1) * 1000.0));
                    phase.voiceText = item.optString("voiceText", phase.name);
                    phase.cadenceRpm = parsePhaseCadenceRpm(item);
                    phase.metronome = item.optBoolean("metronome", true);
                    parsePhaseMusic(item, phase);
                    phases.add(phase);
                }
            }
            if (phases.isEmpty()) return;
            phaseStatuses.clear();
            phaseResultElapsedMs.clear();
            for (int i = 0; i < phases.size(); i++) {
                phaseStatuses.add("pending");
                phaseResultElapsedMs.add(0.0);
            }

            transitionDurationMs = Math.max(0L, Math.round(config.optDouble("transitionSeconds", 10) * 1000.0));
            warningEnabled = config.optBoolean("warningEnabled", true);
            warningVolume = (float) clamp(config.optDouble("warningVolume", 1.0), 0, 1);
            voiceEnabled = config.optBoolean("voiceEnabled", true);
            voiceVolume = (float) clamp(config.optDouble("voiceVolume", 1.0), 0, 1);
            cadenceEnabled = config.optBoolean("cadenceEnabled", true);
            cadenceVolume = (float) clamp(config.optDouble("cadenceVolume", 1.0), 0, 1);
            cadenceOverrideRpm = parseCadenceOverrideRpm(config, 0.0);
            gpsEnabled = config.optBoolean("gpsEnabled", true);
            musicVolume = (float) clamp(config.optDouble("musicVolume", 0.35), 0, 1);
            rebuildToneGenerators();

            phaseIndex = 0;
            transition = true;
            transitionRemainingMs = transitionDurationMs;
            phaseElapsedMs = 0;
            totalElapsedMs = 0;
            paused = false;
            finished = false;
            running = true;
            distanceKm = 0;
            elevationM = 0;
            speedKmh = 0;
            speedHeld = false;
            speedMedianWindow.clear();
            lastDisplaySpeedRealtimeMs = 0L;
            hasGps = false;
            lastGoodGpsRealtimeMs = 0L;
            lastReliableSpeedRealtimeMs = 0L;
            lastValidLocation = null;
            resetDistanceTracking();
            lastRealtimeMs = SystemClock.elapsedRealtime();
            startGpsTrack();
            prefs.edit()
                .putString(PREF_CONFIG, configJson)
                .remove(PREF_LAST_GPS_ANALYSIS)
                .apply();

            startForeground(NOTIFICATION_ID, buildNotification());
            if (gpsEnabled) startLocationUpdates(); else stopLocationUpdates();
            if (voiceEnabled) speakCurrentPhase();
            applyCurrentPhaseMusic();
            persistSnapshot(true);
        } catch (JSONException error) {
            error.printStackTrace();
        }
    }

    private void restoreSnapshotIfPossible() {
        String snapshot = prefs.getString(PREF_SNAPSHOT, "");
        String config = prefs.getString(PREF_CONFIG, "");
        if (snapshot.isEmpty() || config.isEmpty()) return;
        try {
            JSONObject snap = new JSONObject(snapshot);
            if (!snap.optBoolean("running", false) || snap.optBoolean("finished", false)) return;
            JSONObject cfg = new JSONObject(config);
            JSONArray phaseArray = cfg.optJSONArray("phases");
            phases.clear();
            if (phaseArray != null) {
                for (int i = 0; i < phaseArray.length(); i++) {
                    JSONObject item = phaseArray.getJSONObject(i);
                    Phase phase = new Phase();
                    phase.name = item.optString("name", "Etapa");
                    phase.durationMs = Math.max(1000L, Math.round(item.optDouble("durationSeconds", 1) * 1000.0));
                    phase.voiceText = item.optString("voiceText", phase.name);
                    phase.cadenceRpm = parsePhaseCadenceRpm(item);
                    phase.metronome = item.optBoolean("metronome", true);
                    parsePhaseMusic(item, phase);
                    phases.add(phase);
                }
            }
            if (phases.isEmpty()) return;
            phaseStatuses.clear();
            phaseResultElapsedMs.clear();
            JSONArray restoredResults = snap.optJSONArray("phaseResults");
            for (int i = 0; i < phases.size(); i++) {
                JSONObject result = restoredResults != null ? restoredResults.optJSONObject(i) : null;
                phaseStatuses.add(result != null ? result.optString("status", "pending") : "pending");
                phaseResultElapsedMs.add(result != null ? result.optDouble("elapsed", 0) * 1000.0 : 0.0);
            }
            transitionDurationMs = Math.max(0L, Math.round(cfg.optDouble("transitionSeconds", 10) * 1000.0));
            warningEnabled = cfg.optBoolean("warningEnabled", true);
            warningVolume = (float) clamp(cfg.optDouble("warningVolume", 1.0), 0, 1);
            voiceEnabled = cfg.optBoolean("voiceEnabled", true);
            voiceVolume = (float) clamp(cfg.optDouble("voiceVolume", 1.0), 0, 1);
            cadenceEnabled = cfg.optBoolean("cadenceEnabled", true);
            cadenceVolume = (float) clamp(cfg.optDouble("cadenceVolume", 1.0), 0, 1);
            cadenceOverrideRpm = parseCadenceOverrideRpm(cfg, 0.0);
            rebuildToneGenerators();
            gpsEnabled = cfg.optBoolean("gpsEnabled", true);
            phaseIndex = Math.min(phases.size() - 1, Math.max(0, snap.optInt("phaseIndex", 0)));
            transition = snap.optBoolean("transition", true);
            transitionRemainingMs = snap.optDouble("transitionRemaining", transitionDurationMs / 1000.0) * 1000.0;
            phaseElapsedMs = snap.optDouble("phaseElapsed", 0) * 1000.0;
            totalElapsedMs = snap.optDouble("totalElapsed", 0) * 1000.0;
            paused = snap.optBoolean("paused", false);
            finished = false;
            running = true;
            distanceKm = snap.optDouble("distance", 0);
            elevationM = snap.optDouble("elevation", 0);
            speedKmh = Math.max(0, snap.optDouble("speed", 0));
            speedHeld = snap.optBoolean("speedHeld", true);
            hasGps = snap.optBoolean("hasGps", false);
            gpsTrackId = snap.optString("gpsTrackId", "");
            reopenGpsTrackWriter();
            lastGoodGpsRealtimeMs = 0L;
            lastReliableSpeedRealtimeMs = 0L;
            lastRealtimeMs = SystemClock.elapsedRealtime();
            startForeground(NOTIFICATION_ID, buildNotification());
            if (gpsEnabled) startLocationUpdates();
            applyCurrentPhaseMusic();
            if (!paused && !transition) restartCadencePulseNative();
        } catch (Exception ignored) {}
    }

    private final Runnable tickRunnable = new Runnable() {
        @Override public void run() {
            long now = SystemClock.elapsedRealtime();
            if (running && lastRealtimeMs == 0) lastRealtimeMs = now;
            double elapsedMs = running ? Math.max(0, now - lastRealtimeMs) : 0;
            lastRealtimeMs = now;
            if (running && !paused && !finished && elapsedMs > 0) consumeTime(elapsedMs);

            if (running && gpsEnabled) {
                if (lastReliableSpeedRealtimeMs > 0
                    && now - lastReliableSpeedRealtimeMs >= SPEED_STALE_MS) {
                    // La última velocidad fiable se conserva únicamente para visualización.
                    // No se acredita como distancia ni interviene en la velocidad promedio.
                    speedHeld = true;
                }
                if (lastGoodGpsRealtimeMs > 0 && now - lastGoodGpsRealtimeMs >= GPS_STALE_MS) {
                    gpsSignalLost = true;
                }
            }

            if (running && now - lastNotificationMs >= 1000) {
                updateNotification();
                lastNotificationMs = now;
            }
            if (running && now - lastSnapshotMs >= 1000) {
                persistSnapshot(false);
                lastSnapshotMs = now;
            }
            handler.postDelayed(this, 250);
        }
    };

    private void consumeTime(double elapsedMs) {
        double pending = elapsedMs;
        while (pending > 0.001 && running && !paused && !finished) {
            if (transition) {
                double step = Math.min(pending, Math.max(0, transitionRemainingMs));
                transitionRemainingMs -= step;
                totalElapsedMs += step;
                pending -= step;
                if (transitionRemainingMs <= 0.1) {
                    transition = false;
                    transitionRemainingMs = 0;
                    phaseElapsedMs = 0;
                    lastWarningSecond = -1;
                    playPhaseStartTone();
                    restartCadencePulseNative();
                }
                continue;
            }

            Phase phase = phases.get(phaseIndex);
            double remaining = Math.max(0, phase.durationMs - phaseElapsedMs);
            double step = Math.min(pending, remaining);
            phaseElapsedMs += step;
            totalElapsedMs += step;
            pending -= step;
            maybePlayWarningTone(Math.max(0.0, phase.durationMs - phaseElapsedMs));

            if (phaseElapsedMs >= phase.durationMs - 0.1) {
                phaseStatuses.set(phaseIndex, "completed");
                phaseResultElapsedMs.set(phaseIndex, (double) phase.durationMs);
                stopCadencePulseNative();
                lastWarningSecond = -1;
                if (phaseIndex >= phases.size() - 1) {
                    finished = true;
                    paused = true;
                    stopLocationUpdates();
                    stopMusicInternal(true);
                    persistSnapshot(true);
                } else {
                    phaseIndex++;
                    transition = true;
                    transitionRemainingMs = transitionDurationMs;
                    phaseElapsedMs = 0;
                    resetDistanceTrackingAfterPhaseOnly();
                    if (voiceEnabled) speakCurrentPhase();
                    applyCurrentPhaseMusic();
                }
            }
        }
    }

    private void setPaused(boolean value) {
        if (!running || finished) return;
        paused = value;
        lastRealtimeMs = SystemClock.elapsedRealtime();
        if (paused) stopCadencePulseNative();
        else if (!transition) restartCadencePulseNative();
        resetDistanceTracking();
        persistSnapshot(true);
        updateNotification();
    }

    private void changePhase(int newIndex) {
        if (!running || finished || phases.isEmpty()) return;
        if (newIndex < 0 || newIndex >= phases.size()) return;
        if (!"completed".equals(phaseStatuses.get(phaseIndex))) {
            phaseStatuses.set(phaseIndex, "skipped");
            phaseResultElapsedMs.set(phaseIndex, Math.min(phaseElapsedMs, phases.get(phaseIndex).durationMs));
        }
        stopCadencePulseNative();
        lastWarningSecond = -1;
        phaseIndex = newIndex;
        transition = true;
        transitionRemainingMs = transitionDurationMs;
        phaseElapsedMs = 0;
        lastRealtimeMs = SystemClock.elapsedRealtime();
        if (voiceEnabled) speakCurrentPhase();
        applyCurrentPhaseMusic();
        persistSnapshot(true);
        updateNotification();
    }

    private void stopTrainingAndService() {
        String analysis = finalizeGpsAnalysis();
        stopCadencePulseNative();
        running = false;
        finished = true;
        paused = true;
        persistSnapshot(true);
        stopLocationUpdates();
        closeGpsTrackWriter();
        stopMusicInternal(true);
        prefs.edit()
            .putString(PREF_LAST_GPS_ANALYSIS, analysis)
            .remove(PREF_CONFIG)
            .apply();
        stopForeground(true);
        stopSelf();
    }

    private void updateSettings(String settingsJson) {
        if (settingsJson == null || settingsJson.isEmpty()) return;
        try {
            JSONObject settings = new JSONObject(settingsJson);
            boolean previousGps = gpsEnabled;
            gpsEnabled = settings.optBoolean("gpsEnabled", gpsEnabled);
            warningEnabled = settings.optBoolean("warningEnabled", warningEnabled);
            warningVolume = (float) clamp(settings.optDouble("warningVolume", warningVolume), 0, 1);
            voiceEnabled = settings.optBoolean("voiceEnabled", voiceEnabled);
            voiceVolume = (float) clamp(settings.optDouble("voiceVolume", voiceVolume), 0, 1);
            cadenceEnabled = settings.optBoolean("cadenceEnabled", cadenceEnabled);
            cadenceVolume = (float) clamp(settings.optDouble("cadenceVolume", cadenceVolume), 0, 1);
            cadenceOverrideRpm = parseCadenceOverrideRpm(settings, cadenceOverrideRpm);
            rebuildToneGenerators();
            if (cadenceEnabled && !paused && !transition && !finished) restartCadencePulseNative();
            else stopCadencePulseNative();
            setMusicVolume((float) clamp(settings.optDouble("musicVolume", musicVolume), 0, 1));
            if (gpsEnabled && !previousGps) startLocationUpdates();
            else if (!gpsEnabled && previousGps) {
                stopLocationUpdates();
                speedKmh = 0;
                speedHeld = false;
                speedMedianWindow.clear();
                lastDisplaySpeedRealtimeMs = 0L;
                hasGps = false;
                lastGoodGpsRealtimeMs = 0L;
                lastReliableSpeedRealtimeMs = 0L;
                resetDistanceTracking();
            }
            updateNotification();
            persistSnapshot(true);
        } catch (JSONException ignored) {}
    }

    private void startLocationUpdates() {
        if (locationManager == null) return;
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
            && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        try {
            locationManager.removeUpdates(this);
            // Las métricas deportivas se basan exclusivamente en GPS. El proveedor de red
            // puede saltar decenas o cientos de metros aun con el teléfono inmóvil.
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    1000L,
                    0f,
                    this,
                    Looper.getMainLooper()
                );
            }
        } catch (Exception ignored) {}
    }

    private void stopLocationUpdates() {
        if (locationManager == null) return;
        try { locationManager.removeUpdates(this); } catch (Exception ignored) {}
    }

    @Override
    public void onLocationChanged(Location location) {
        if (!running || location == null) return;
        if (!LocationManager.GPS_PROVIDER.equals(location.getProvider())) return;

        long nowWallMs = location.getTime() > 0 ? location.getTime() : System.currentTimeMillis();
        long nowRealtimeMs = SystemClock.elapsedRealtime();
        float accuracy = location.hasAccuracy() ? location.getAccuracy() : 999f;

        double sensorSpeedKmh = Double.NaN;
        double reliableSpeedKmh = Double.NaN;
        boolean speedAccepted = false;
        if (location.hasSpeed()) {
            boolean speedAccuracyAcceptable = true;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && location.hasSpeedAccuracy()) {
                speedAccuracyAcceptable = location.getSpeedAccuracyMetersPerSecond() <= MAX_SPEED_ACCURACY_MPS;
            }
            double candidate = Math.max(0, location.getSpeed() * 3.6);
            if (speedAccuracyAcceptable && candidate <= MAX_PLAUSIBLE_SPEED_KMH) {
                sensorSpeedKmh = candidate;
                reliableSpeedKmh = candidate;
                speedAccepted = true;
                updateDisplayedSpeed(candidate, nowRealtimeMs);
                hasGps = true;
            }
        }

        // La calidad de velocidad y la de posición son independientes.
        if (accuracy > MAX_ACCEPTED_ACCURACY_M) {
            gpsSignalLost = true;
            if (!speedAccepted && lastReliableSpeedRealtimeMs > 0) speedHeld = true;
            appendGpsSample(location, false, speedAccepted, reliableSpeedKmh, 0.0, false, "accuracy");
            return;
        }

        Location current = new Location(location);
        hasGps = true;
        lastGoodGpsRealtimeMs = nowRealtimeMs;

        double derivedSpeedKmh = Double.NaN;
        if (lastValidLocation != null) {
            long dtMs = nowWallMs - lastValidLocation.getTime();
            if (dtMs > 0) {
                double meters = lastValidLocation.distanceTo(current);
                double uncertainty = Math.max(6.0,
                    (accuracy + Math.max(1f, lastValidLocation.getAccuracy())) * 0.8);
                double candidate = meters / (dtMs / 1000.0) * 3.6;
                if (meters > uncertainty && candidate <= MAX_PLAUSIBLE_SPEED_KMH) {
                    derivedSpeedKmh = candidate;
                }
            }
        }

        if (!speedAccepted && Double.isFinite(derivedSpeedKmh)) {
            reliableSpeedKmh = derivedSpeedKmh;
            speedAccepted = true;
            updateDisplayedSpeed(derivedSpeedKmh, nowRealtimeMs);
        }

        // Durante pausa: conservar instrumentación, pero cortar toda continuidad de distancia.
        if (paused || finished) {
            lastValidLocation = current;
            distanceAnchor = new Location(current);
            gpsSignalLost = false;
            motionConfirmed = false;
            movementStreak = 0;
            stationaryStreak = 0;
            resetElevationAnchor();
            appendGpsSample(location, true, speedAccepted, reliableSpeedKmh, 0.0, false, "paused");
            return;
        }

        if (distanceAnchor == null) {
            lastValidLocation = current;
            distanceAnchor = new Location(current);
            gpsSignalLost = false;
            motionConfirmed = false;
            movementStreak = 0;
            stationaryStreak = 0;
            resetElevationAnchor();
            appendGpsSample(location, true, speedAccepted, reliableSpeedKmh, 0.0, false, "anchor");
            return;
        }

        long dtMs = nowWallMs - distanceAnchor.getTime();
        if (dtMs <= 0) {
            appendGpsSample(location, false, speedAccepted, reliableSpeedKmh, 0.0, false, "timestamp");
            return;
        }

        double meters = distanceAnchor.distanceTo(current);
        double anchorAccuracy = Math.max(1.0, distanceAnchor.hasAccuracy() ? distanceAnchor.getAccuracy() : accuracy);
        double normalUncertainty = Math.max(7.0, (accuracy + anchorAccuracy) * 0.85);
        double gapUncertainty = Math.max(12.0, (accuracy + anchorAccuracy) * 1.35);
        double impliedKmh = meters / (dtMs / 1000.0) * 3.6;
        boolean recoveredGap = gpsSignalLost || dtMs > GAP_THRESHOLD_MS;

        if (!Double.isFinite(impliedKmh) || impliedKmh > MAX_PLAUSIBLE_SPEED_KMH) {
            // Un outlier rechazado NO se convierte en ancla ni en último punto aceptado.
            // Así el siguiente punto bueno vuelve a compararse contra la trayectoria válida.
            gpsSignalLost = gpsSignalLost || recoveredGap;
            appendGpsSample(location, false, speedAccepted, reliableSpeedKmh, 0.0, recoveredGap, "impossible_jump");
            return;
        }

        // A partir de aquí la posición es geométricamente plausible y puede ser
        // referencia para velocidad derivada futura, aunque todavía no acredite distancia.
        lastValidLocation = current;

        if (recoveredGap) {
            double credited = 0.0;
            if (meters > gapUncertainty && impliedKmh >= MIN_MOVING_SPEED_KMH) {
                accumulateDistanceSegment(current, meters, dtMs / 1000.0);
                credited = meters;
                motionConfirmed = true;
            } else {
                distanceAnchor = new Location(current);
                resetElevationAnchor();
                motionConfirmed = false;
            }
            gpsSignalLost = false;
            movementStreak = 0;
            stationaryStreak = 0;
            appendGpsSample(location, true, speedAccepted, reliableSpeedKmh, credited, true,
                credited > 0 ? "gap_accepted" : "gap_stationary");
            return;
        }

        boolean sensorMoving = Double.isFinite(sensorSpeedKmh) && sensorSpeedKmh >= MIN_MOVING_SPEED_KMH;
        boolean spatialMoving = !Double.isFinite(sensorSpeedKmh)
            && meters > normalUncertainty
            && impliedKmh >= MIN_MOVING_SPEED_KMH;
        boolean movementEvidence = sensorMoving || spatialMoving;
        double credited = 0.0;
        String reason;

        if (movementEvidence) {
            movementStreak++;
            stationaryStreak = 0;
            if (!motionConfirmed) {
                if (movementStreak >= MOVEMENT_CONFIRMATIONS && meters > normalUncertainty) {
                    motionConfirmed = true;
                    accumulateDistanceSegment(current, meters, dtMs / 1000.0);
                    credited = meters;
                    movementStreak = 0;
                    reason = "movement_confirmed";
                } else {
                    reason = "movement_pending";
                }
            } else if (meters > normalUncertainty) {
                accumulateDistanceSegment(current, meters, dtMs / 1000.0);
                credited = meters;
                reason = "accepted";
            } else {
                reason = "below_uncertainty";
            }
        } else {
            movementStreak = 0;
            stationaryStreak++;
            reason = "stationary";
            if (stationaryStreak >= STATIONARY_CONFIRMATIONS) {
                motionConfirmed = false;
                speedKmh = 0.0;
                speedHeld = false;
                speedMedianWindow.clear();
                lastDisplaySpeedRealtimeMs = nowRealtimeMs;
                lastReliableSpeedRealtimeMs = nowRealtimeMs;
                // Una velocidad Doppler fiable en cero permite recentrar el ancla y
                // evita acumular deriva estacionaria para el siguiente arranque.
                if (speedAccepted && reliableSpeedKmh < MIN_MOVING_SPEED_KMH) {
                    distanceAnchor = new Location(current);
                    resetElevationAnchor();
                }
            }
        }
        gpsSignalLost = false;
        appendGpsSample(location, true, speedAccepted, reliableSpeedKmh, credited, false, reason);
    }

    private void startGpsTrack() {
        closeGpsTrackWriter();
        gpsTrackId = "gps-" + System.currentTimeMillis();
        File directory = new File(getFilesDir(), TRACK_DIR);
        if (!directory.exists()) directory.mkdirs();
        gpsTrackFile = new File(directory, gpsTrackId + ".ndjson");
        openGpsTrackWriter(false);
    }

    private void reopenGpsTrackWriter() {
        closeGpsTrackWriter();
        if (gpsTrackId == null || gpsTrackId.isEmpty()) {
            startGpsTrack();
            return;
        }
        File directory = new File(getFilesDir(), TRACK_DIR);
        if (!directory.exists()) directory.mkdirs();
        gpsTrackFile = new File(directory, gpsTrackId + ".ndjson");
        openGpsTrackWriter(true);
    }

    private void openGpsTrackWriter(boolean append) {
        if (gpsTrackFile == null) return;
        try {
            gpsTrackWriter = new BufferedWriter(new FileWriter(gpsTrackFile, append));
            gpsTrackBufferedSamples = 0;
        } catch (IOException ignored) {
            gpsTrackWriter = null;
        }
    }

    private void closeGpsTrackWriter() {
        synchronized (gpsTrackLock) {
            if (gpsTrackWriter != null) {
                try {
                    gpsTrackWriter.flush();
                    gpsTrackWriter.close();
                } catch (IOException ignored) {}
                gpsTrackWriter = null;
            }
            gpsTrackBufferedSamples = 0;
        }
    }

    private void appendGpsSample(
        Location location,
        boolean positionAccepted,
        boolean speedAccepted,
        double reliableSpeedKmh,
        double distanceCreditedM,
        boolean gap,
        String reason
    ) {
        if (location == null) return;
        synchronized (gpsTrackLock) {
            if (gpsTrackWriter == null) return;
            JSONObject json = new JSONObject();
            try {
            json.put("ts", location.getTime() > 0 ? location.getTime() : System.currentTimeMillis());
            json.put("lat", location.getLatitude());
            json.put("lon", location.getLongitude());
            json.put("accuracy", location.hasAccuracy() ? location.getAccuracy() : JSONObject.NULL);
            json.put("altitude", location.hasAltitude() ? location.getAltitude() : JSONObject.NULL);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && location.hasVerticalAccuracy()) {
                json.put("verticalAccuracy", location.getVerticalAccuracyMeters());
            } else {
                json.put("verticalAccuracy", JSONObject.NULL);
            }
            json.put("speedKmh", Double.isFinite(reliableSpeedKmh) ? reliableSpeedKmh : JSONObject.NULL);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && location.hasSpeedAccuracy()) {
                json.put("speedAccuracyMps", location.getSpeedAccuracyMetersPerSecond());
            } else {
                json.put("speedAccuracyMps", JSONObject.NULL);
            }
            json.put("bearing", location.hasBearing() ? location.getBearing() : JSONObject.NULL);
            json.put("positionAccepted", positionAccepted);
            json.put("speedAccepted", speedAccepted);
            json.put("distanceCreditedM", Math.max(0.0, distanceCreditedM));
            json.put("gap", gap);
            json.put("paused", paused);
            json.put("phaseIndex", phaseIndex);
            json.put("reason", reason == null ? "" : reason);
            json.put("displaySpeedKmh", speedKmh);
            gpsTrackWriter.write(json.toString());
            gpsTrackWriter.newLine();
            gpsTrackBufferedSamples++;
                if (gpsTrackBufferedSamples >= 10) {
                    gpsTrackWriter.flush();
                    gpsTrackBufferedSamples = 0;
                }
            } catch (Exception ignored) {}
        }
    }

    private void updateCorrectedElevation(CorrectedElevationState state, TrackSample sample, double dtSeconds) {
        if (sample.altitude == null) return;
        if (sample.accuracy > MAX_ACCEPTED_ACCURACY_M) return;
        if (sample.verticalAccuracy != null && sample.verticalAccuracy > MAX_VERTICAL_ACCURACY_M) return;

        state.window.addLast(sample.altitude);
        while (state.window.size() > ALTITUDE_WINDOW_SIZE) state.window.removeFirst();
        ArrayList<Double> values = new ArrayList<>(state.window);
        Collections.sort(values);
        double altitude = values.get(values.size() / 2);
        if (state.anchor == null) {
            state.anchor = altitude;
            return;
        }

        double delta = altitude - state.anchor;
        double verticalAccuracy = sample.verticalAccuracy != null ? sample.verticalAccuracy : 6.0;
        double threshold = Math.max(3.0, Math.min(8.0, verticalAccuracy * 0.65));
        double verticalSpeed = dtSeconds > 0 ? Math.abs(delta) / dtSeconds : 0.0;
        if (verticalSpeed > MAX_VERTICAL_SPEED_MPS) {
            state.anchor = altitude;
            return;
        }
        if (delta >= threshold) {
            state.gain += delta;
            state.anchor = altitude;
        } else if (delta <= -threshold) {
            state.anchor = altitude;
        }
    }

    public String finalizeGpsAnalysis() {
        synchronized (gpsTrackLock) {
            if (gpsTrackWriter != null) {
                try { gpsTrackWriter.flush(); } catch (IOException ignored) {}
            }

            JSONObject result = new JSONObject();
        int totalSamples = 0;
        int acceptedSamples = 0;
        int rejectedSamples = 0;
        int outliers = 0;
        int gaps = 0;
        double correctedDistanceM = 0.0;
        double movingSeconds = 0.0;
        double stoppedSeconds = 0.0;
        double unclassifiedSeconds = 0.0;
        double maxReliableSpeed = 0.0;
        double maxFilteredSpeed = 0.0;

        TrackSample distanceAnchorSample = null;
        TrackSample previousChronological = null;
        CorrectedElevationState correctedElevation = new CorrectedElevationState();

        if (gpsTrackFile != null && gpsTrackFile.exists()) {
            try (BufferedReader reader = new BufferedReader(new FileReader(gpsTrackFile))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.trim().isEmpty()) continue;
                    TrackSample sample;
                    try {
                        sample = TrackSample.fromJson(new JSONObject(line));
                    } catch (Exception malformed) {
                        continue;
                    }
                    totalSamples++;
                    if (sample.positionAccepted) acceptedSamples++; else rejectedSamples++;
                    if ("impossible_jump".equals(sample.reason)) outliers++;
                    if (sample.gap) gaps++;
                    if (sample.speedAccepted && sample.speedKmh != null) {
                        maxReliableSpeed = Math.max(maxReliableSpeed, sample.speedKmh);
                    }
                    if (sample.displaySpeedKmh != null && Double.isFinite(sample.displaySpeedKmh)) {
                        maxFilteredSpeed = Math.max(maxFilteredSpeed, sample.displaySpeedKmh);
                    }

                    if (previousChronological != null && sample.ts > previousChronological.ts) {
                        double dt = (sample.ts - previousChronological.ts) / 1000.0;
                        if (!sample.paused && !previousChronological.paused) {
                            if (dt <= 5.0) {
                                if (sample.speedAccepted && sample.speedKmh != null) {
                                    if (sample.speedKmh >= MIN_MOVING_SPEED_KMH) movingSeconds += dt;
                                    else stoppedSeconds += dt;
                                } else if (sample.positionAccepted && previousChronological.positionAccepted) {
                                    Location a = previousChronological.toLocation();
                                    Location b = sample.toLocation();
                                    double implied = a.distanceTo(b) / dt * 3.6;
                                    if (Double.isFinite(implied) && implied <= MAX_PLAUSIBLE_SPEED_KMH) {
                                        if (implied >= MIN_MOVING_SPEED_KMH) movingSeconds += dt;
                                        else stoppedSeconds += dt;
                                    } else {
                                        unclassifiedSeconds += dt;
                                    }
                                } else {
                                    unclassifiedSeconds += dt;
                                }
                            } else {
                                unclassifiedSeconds += dt;
                            }
                        }
                    }
                    previousChronological = sample;

                    if (sample.paused) {
                        distanceAnchorSample = null;
                        correctedElevation.window.clear();
                        correctedElevation.anchor = null;
                        continue;
                    }
                    if (!sample.positionAccepted || !Double.isFinite(sample.lat) || !Double.isFinite(sample.lon)) {
                        continue;
                    }
                    if (distanceAnchorSample == null) {
                        distanceAnchorSample = sample;
                        continue;
                    }

                    double dt = (sample.ts - distanceAnchorSample.ts) / 1000.0;
                    if (dt <= 0) continue;
                    Location anchorLoc = distanceAnchorSample.toLocation();
                    Location currentLoc = sample.toLocation();
                    double meters = anchorLoc.distanceTo(currentLoc);
                    double implied = meters / dt * 3.6;
                    if (!Double.isFinite(implied) || implied > MAX_PLAUSIBLE_SPEED_KMH) {
                        continue;
                    }

                    double uncertainty = Math.max(7.0,
                        (sample.accuracy + Math.max(1.0, distanceAnchorSample.accuracy)) * 0.85);
                    double gapUncertainty = Math.max(12.0,
                        (sample.accuracy + Math.max(1.0, distanceAnchorSample.accuracy)) * 1.35);
                    boolean isGap = sample.gap || (sample.ts - distanceAnchorSample.ts) > GAP_THRESHOLD_MS;

                    boolean credit = false;
                    if (isGap) {
                        credit = meters > gapUncertainty && implied >= MIN_MOVING_SPEED_KMH;
                        distanceAnchorSample = sample;
                    } else if (sample.speedAccepted && sample.speedKmh != null) {
                        if (sample.speedKmh < MIN_MOVING_SPEED_KMH) {
                            distanceAnchorSample = sample;
                            correctedElevation.window.clear();
                            correctedElevation.anchor = null;
                        } else if (meters > uncertainty) {
                            credit = true;
                            distanceAnchorSample = sample;
                        }
                    } else if (meters > uncertainty && implied >= MIN_MOVING_SPEED_KMH) {
                        credit = true;
                        distanceAnchorSample = sample;
                    }

                    if (credit) {
                        correctedDistanceM += meters;
                        updateCorrectedElevation(correctedElevation, sample, dt);
                    }
                }
            } catch (IOException ignored) {}
        }

        double correctedDistanceKm = correctedDistanceM / 1000.0;
        double correctedAvgSpeed = movingSeconds > 0
            ? correctedDistanceKm / (movingSeconds / 3600.0)
            : 0.0;
        double distanceDifferenceKm = correctedDistanceKm - distanceKm;
        if (Math.abs(distanceDifferenceKm) < 0.005) distanceDifferenceKm = 0.0;

        try {
            result.put("engine", "native-5.4.409");
            result.put("trackId", gpsTrackId == null ? "" : gpsTrackId);
            result.put("recordedDistance", distanceKm);
            result.put("correctedDistance", correctedDistanceKm);
            result.put("distanceDifference", distanceDifferenceKm);
            result.put("recordedElevation", elevationM);
            result.put("correctedElevation", correctedElevation.gain);
            result.put("movingTime", movingSeconds);
            result.put("stoppedTime", stoppedSeconds);
            result.put("unclassifiedTime", unclassifiedSeconds);
            result.put("correctedAvgSpeed", correctedAvgSpeed);
            result.put("maxReliableSpeed", maxReliableSpeed);
            result.put("maxRawSpeed", maxReliableSpeed);
            result.put("maxDisplaySpeed", maxFilteredSpeed);
            // Máxima final: usa la mayor velocidad GPS válida tras excluir outliers imposibles;
            // no aplica el suavizado visual que recortaba picos reales.
            result.put("maxFilteredSpeed", maxReliableSpeed);
            result.put("samples", totalSamples);
            result.put("acceptedSamples", acceptedSamples);
            result.put("rejectedSamples", rejectedSamples);
            result.put("gaps", gaps);
            result.put("outliers", outliers);
        } catch (JSONException ignored) {}

            String json = result.toString();
            prefs.edit().putString(PREF_LAST_GPS_ANALYSIS, json).apply();
            return json;
        }
    }

    public static String storedGpsAnalysis(Context context) {
        return context.getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_LAST_GPS_ANALYSIS, "{}");
    }

    private void updateDisplayedSpeed(double rawSpeedKmh, long nowRealtimeMs) {
        if (!Double.isFinite(rawSpeedKmh) || rawSpeedKmh > MAX_PLAUSIBLE_SPEED_KMH) return;

        double normalized = rawSpeedKmh < MIN_MOVING_SPEED_KMH ? 0.0 : rawSpeedKmh;
        speedMedianWindow.addLast(normalized);
        while (speedMedianWindow.size() > SPEED_MEDIAN_WINDOW_SIZE) speedMedianWindow.removeFirst();

        ArrayList<Double> ordered = new ArrayList<>(speedMedianWindow);
        Collections.sort(ordered);
        double median = ordered.size() == 2
            ? (ordered.get(0) + ordered.get(1)) / 2.0
            : ordered.get(ordered.size() / 2);

        if (speedKmh <= 0.0 || speedHeld || lastDisplaySpeedRealtimeMs <= 0L) {
            // Al iniciar o recuperar señal se toma directamente la mediana corta.
            speedKmh = median;
        } else {
            double dt = Math.max(0.25, Math.min(3.0, (nowRealtimeMs - lastDisplaySpeedRealtimeMs) / 1000.0));
            double maxRise = Math.max(3.5, DISPLAY_MAX_ACCEL_KMH_PER_S * dt);
            double maxDrop = Math.max(5.0, DISPLAY_MAX_DECEL_KMH_PER_S * dt);
            double bounded = median;
            if (bounded > speedKmh + maxRise) bounded = speedKmh + maxRise;
            if (bounded < speedKmh - maxDrop) bounded = Math.max(0.0, speedKmh - maxDrop);

            // EMA adaptativo: responde rápido ante tendencia real y amortigua alternancias GPS.
            double alpha = 0.35;
            if (speedMedianWindow.size() >= 3) {
                Double[] samples = speedMedianWindow.toArray(new Double[0]);
                boolean monotonic = (samples[0] <= samples[1] && samples[1] <= samples[2])
                    || (samples[0] >= samples[1] && samples[1] >= samples[2]);
                alpha = monotonic ? 0.65 : 0.30;
            }
            speedKmh = speedKmh * (1.0 - alpha) + bounded * alpha;
        }

        if (speedKmh < 0.4) speedKmh = 0.0;
        lastDisplaySpeedRealtimeMs = nowRealtimeMs;
        lastReliableSpeedRealtimeMs = nowRealtimeMs;
        speedHeld = false;
    }

    private void accumulateDistanceSegment(Location current, double meters, double dtSeconds) {
        if (meters <= 0 || !Double.isFinite(meters)) return;
        distanceKm += meters / 1000.0;
        updateElevation(current, dtSeconds);
        distanceAnchor = new Location(current);
    }

    @Override public void onProviderEnabled(String provider) {}
    @Override public void onProviderDisabled(String provider) {
        gpsSignalLost = true;
        if (lastReliableSpeedRealtimeMs > 0) speedHeld = true;
    }
    @SuppressWarnings("deprecation")
    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}

    private void resetDistanceTracking() {
        distanceAnchor = null;
        gpsSignalLost = false;
        motionConfirmed = false;
        movementStreak = 0;
        stationaryStreak = 0;
        resetElevationAnchor();
    }

    private void resetDistanceTrackingAfterPhaseOnly() {
        // No corta distancia al cambiar de etapa: preparación y etapas forman un continuo.
    }

    private void resetElevationAnchor() {
        elevationAnchor = null;
        altitudeWindow.clear();
    }

    private void updateElevation(Location location, double dtSeconds) {
        if (!location.hasAltitude()) return;
        if (!LocationManager.GPS_PROVIDER.equals(location.getProvider())) return;
        if (location.hasAccuracy() && location.getAccuracy() > MAX_ACCEPTED_ACCURACY_M) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && location.hasVerticalAccuracy()
            && location.getVerticalAccuracyMeters() > MAX_VERTICAL_ACCURACY_M) return;

        altitudeWindow.addLast(location.getAltitude());
        while (altitudeWindow.size() > ALTITUDE_WINDOW_SIZE) altitudeWindow.removeFirst();
        ArrayList<Double> values = new ArrayList<>(altitudeWindow);
        Collections.sort(values);
        double altitude = values.get(values.size() / 2);
        if (elevationAnchor == null) {
            elevationAnchor = altitude;
            return;
        }

        double delta = altitude - elevationAnchor;
        double verticalAccuracy = 6.0;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && location.hasVerticalAccuracy()) {
            verticalAccuracy = location.getVerticalAccuracyMeters();
        }
        double threshold = Math.max(3.0, Math.min(8.0, verticalAccuracy * 0.65));
        double verticalSpeed = dtSeconds > 0 ? Math.abs(delta) / dtSeconds : 0;
        if (verticalSpeed > MAX_VERTICAL_SPEED_MPS) {
            elevationAnchor = altitude;
            return;
        }
        if (delta >= threshold) {
            elevationM += delta;
            elevationAnchor = altitude;
        } else if (delta <= -threshold) {
            elevationAnchor = altitude;
        }
    }

    @Override
    public void onInit(int status) {
        ttsReady = status == TextToSpeech.SUCCESS;
        if (ttsReady) {
            tts.setLanguage(new Locale("es", "AR"));
            tts.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build());
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String utteranceId) { duckMusic(true); }
                @Override public void onDone(String utteranceId) { handler.post(() -> finishSpeechAudio(utteranceId)); }
                @Override public void onError(String utteranceId) { handler.post(() -> finishSpeechAudio(utteranceId)); }
                @Override public void onStop(String utteranceId, boolean interrupted) { handler.post(() -> finishSpeechAudio(utteranceId)); }
            });
            if (pendingSpeech != null) {
                String text = pendingSpeech;
                float volume = pendingSpeechVolume;
                float rate = pendingSpeechRate;
                pendingSpeech = null;
                speakText(text, volume, rate);
            }
        }
    }

    private void rebuildToneGenerators() {
        // v5.4.408: conserva la ganancia nativa de v5.4.407 y restaura
        // los timbres históricos mediante muestras seno precargadas.
        if (soundPool != null) return;
        try {
            AudioAttributes attributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
            soundPool = new SoundPool.Builder()
                .setMaxStreams(3)
                .setAudioAttributes(attributes)
                .build();
            cadenceSoundId = soundPool.load(this, R.raw.rpc_cadence_1100, 1);
            warningSoundId = soundPool.load(this, R.raw.rpc_warning_720, 1);
            phaseStartSoundId = soundPool.load(this, R.raw.rpc_phase_900, 1);
        } catch (Exception ignored) {
            releaseToneGenerators();
        }
    }

    private void releaseToneGenerators() {
        if (soundPool != null) { try { soundPool.release(); } catch (Exception ignored) {} }
        soundPool = null;
        cadenceSoundId = 0;
        warningSoundId = 0;
        phaseStartSoundId = 0;
    }

    private double currentCadenceRpm() {
        if (!cadenceEnabled || phases.isEmpty() || phaseIndex < 0 || phaseIndex >= phases.size()) return 0.0;
        // Prioridad histórica restaurada: un valor manual siempre manda, incluso si la fase no prescribe cadencia.
        if (cadenceOverrideRpm > 0) return cadenceOverrideRpm;
        Phase phase = phases.get(phaseIndex);
        if (!phase.metronome) return 0.0;
        return phase.cadenceRpm > 0 ? phase.cadenceRpm : 0.0;
    }

    private final Runnable cadencePulseRunnable = new Runnable() {
        @Override public void run() {
            if (!running || paused || finished || transition || !cadenceEnabled) return;
            double rpm = currentCadenceRpm();
            if (rpm <= 0) return;
            playCadenceTone();
            long interval = Math.max(250L, Math.round(60_000.0 / rpm));
            handler.postDelayed(this, interval);
        }
    };

    private void restartCadencePulseNative() {
        stopCadencePulseNative();
        if (!running || paused || finished || transition || !cadenceEnabled) return;
        double rpm = currentCadenceRpm();
        if (rpm <= 0) return;
        playCadenceTone();
        handler.postDelayed(cadencePulseRunnable, Math.max(250L, Math.round(60_000.0 / rpm)));
    }

    private void stopCadencePulseNative() {
        handler.removeCallbacks(cadencePulseRunnable);
    }

    private void playNativeSample(int soundId, float configuredVolume, float boost) {
        if (soundPool == null || soundId == 0 || configuredVolume <= 0) return;
        float output = boostedUnitVolume(configuredVolume, boost);
        try { soundPool.play(soundId, output, output, 1, 0, 1.0f); } catch (Exception ignored) {}
    }

    private void playCadenceTone() {
        playNativeSample(cadenceSoundId, cadenceVolume, CADENCE_OUTPUT_BOOST);
    }

    private void playPhaseStartTone() {
        if (!warningEnabled) return;
        playNativeSample(phaseStartSoundId, warningVolume, WARNING_OUTPUT_BOOST);
    }

    private void maybePlayWarningTone(double remainingMs) {
        if (!warningEnabled || warningVolume <= 0) return;
        int sec = (int) Math.ceil(remainingMs / 1000.0);
        if (sec < 1 || sec > 5 || sec == lastWarningSecond) return;
        lastWarningSecond = sec;
        playNativeSample(warningSoundId, warningVolume, WARNING_OUTPUT_BOOST);
    }

    private void speakCurrentPhase() {
        if (!voiceEnabled || phases.isEmpty() || phaseIndex < 0 || phaseIndex >= phases.size()) return;
        speakText(phases.get(phaseIndex).voiceText, voiceVolume, 1.08f);
    }

    public void speakText(String text, float volume, float rate) {
        if (text == null || text.trim().isEmpty()) return;
        if (!ttsReady || tts == null) {
            pendingSpeech = text;
            pendingSpeechVolume = volume;
            pendingSpeechRate = rate;
            return;
        }
        Bundle params = new Bundle();
        params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, boostedUnitVolume(volume, VOICE_OUTPUT_BOOST));
        tts.setSpeechRate((float) clamp(rate, 0.6, 1.5));
        tts.stop();
        currentSpeechUtteranceId = "rpc-phase-" + System.nanoTime();
        requestSpeechAudioFocus();
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, currentSpeechUtteranceId);
    }

    private float boostedUnitVolume(float volume, float boost) {
        return (float) clamp(volume * boost, 0, 1);
    }

    private void requestSpeechAudioFocus() {
        if (audioManager == null) return;
        abandonSpeechAudioFocus();
        try {
            AudioAttributes speechAttributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();
            speechFocusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(speechAttributes)
                .setOnAudioFocusChangeListener(speechFocusListener, handler)
                .setWillPauseWhenDucked(false)
                .build();
            audioManager.requestAudioFocus(speechFocusRequest);
        } catch (Exception ignored) {
            speechFocusRequest = null;
        }
    }

    private void finishSpeechAudio(String utteranceId) {
        if (utteranceId == null || !utteranceId.equals(currentSpeechUtteranceId)) return;
        currentSpeechUtteranceId = "";
        duckMusic(false);
        abandonSpeechAudioFocus();
    }

    private void abandonSpeechAudioFocus() {
        if (audioManager == null || speechFocusRequest == null) return;
        try { audioManager.abandonAudioFocusRequest(speechFocusRequest); } catch (Exception ignored) {}
        speechFocusRequest = null;
    }

    private void setMusicQueue(String queueJson, int startIndex, float volume, boolean userPaused, boolean loopSingle) {
        musicQueue.clear();
        try {
            JSONArray array = new JSONArray(queueJson == null ? "[]" : queueJson);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.getJSONObject(i);
                String uri = item.optString("uri", "");
                if (uri.isEmpty()) continue;
                MusicTrack track = new MusicTrack();
                track.uri = uri;
                track.name = item.optString("name", "Tema");
                musicQueue.add(track);
            }
        } catch (JSONException ignored) {}
        if (musicQueue.isEmpty()) {
            stopMusicInternal(true);
            return;
        }
        musicVolume = (float) clamp(volume, 0, 1);
        musicPausedByUser = userPaused;
        musicLoopSingle = loopSingle;
        musicIndex = Math.max(0, Math.min(startIndex, musicQueue.size() - 1));
        playMusicIndex(musicIndex);
    }

    private void playMusicIndex(int index) {
        if (musicQueue.isEmpty()) return;
        musicIndex = ((index % musicQueue.size()) + musicQueue.size()) % musicQueue.size();
        MusicTrack track = musicQueue.get(musicIndex);
        stopMusicInternal(false);
        try {
            MediaPlayer player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build());
            player.setDataSource(this, Uri.parse(track.uri));
            player.setVolume(musicVolume, musicVolume);
            player.setOnPreparedListener(mp -> {
                currentMusicName = track.name;
                if (!musicPausedByUser && running && !finished) mp.start();
            });
            player.setOnCompletionListener(mp -> {
                if (musicLoopSingle) {
                    mp.seekTo(0);
                    if (!musicPausedByUser) mp.start();
                } else {
                    nextMusic();
                }
            });
            player.setOnErrorListener((mp, what, extra) -> {
                handler.postDelayed(this::nextMusic, 250);
                return true;
            });
            mediaPlayer = player;
            player.prepareAsync();
        } catch (Exception error) {
            handler.postDelayed(this::nextMusic, 250);
        }
    }

    public void pauseMusic() {
        musicPausedByUser = true;
        try { if (mediaPlayer != null && mediaPlayer.isPlaying()) mediaPlayer.pause(); } catch (Exception ignored) {}
    }

    public void resumeMusic() {
        musicPausedByUser = false;
        try {
            if (mediaPlayer != null) mediaPlayer.start();
            else if (!musicQueue.isEmpty()) playMusicIndex(musicIndex);
        } catch (Exception ignored) {}
    }

    public void nextMusic() {
        if (musicQueue.isEmpty()) return;
        playMusicIndex(musicIndex + 1);
    }

    public void setMusicVolume(float volume) {
        musicVolume = (float) clamp(volume, 0, 1);
        try { if (mediaPlayer != null) mediaPlayer.setVolume(musicVolume, musicVolume); } catch (Exception ignored) {}
    }

    private void stopMusicInternal(boolean clearQueue) {
        if (mediaPlayer != null) {
            try { mediaPlayer.setOnCompletionListener(null); } catch (Exception ignored) {}
            try { mediaPlayer.stop(); } catch (Exception ignored) {}
            try { mediaPlayer.release(); } catch (Exception ignored) {}
            mediaPlayer = null;
        }
        currentMusicName = "";
        if (clearQueue) musicQueue.clear();
    }

    private void duckMusic(boolean duck) {
        try {
            if (mediaPlayer != null) {
                float v = duck ? Math.max(0.02f, musicVolume * 0.08f) : musicVolume;
                mediaPlayer.setVolume(v, v);
            }
        } catch (Exception ignored) {}
    }

    public boolean isMusicPlaying() {
        try { return mediaPlayer != null && mediaPlayer.isPlaying() && !musicPausedByUser; }
        catch (Exception ignored) { return false; }
    }

    public int getMusicPositionMs() {
        try { return mediaPlayer != null ? mediaPlayer.getCurrentPosition() : 0; }
        catch (Exception ignored) { return 0; }
    }

    public String getCurrentMusicName() { return currentMusicName == null ? "" : currentMusicName; }

    public String getSnapshotJson() {
        JSONObject json = new JSONObject();
        try {
            json.put("running", running);
            json.put("phaseIndex", phaseIndex);
            json.put("phaseElapsed", phaseElapsedMs / 1000.0);
            json.put("totalElapsed", totalElapsedMs / 1000.0);
            json.put("transition", transition);
            json.put("transitionRemaining", transitionRemainingMs / 1000.0);
            json.put("paused", paused);
            json.put("finished", finished);
            json.put("distance", distanceKm);
            json.put("elevation", elevationM);
            json.put("speed", speedKmh);
            json.put("speedHeld", speedHeld);
            json.put("hasGps", hasGps);
            json.put("gpsTrackId", gpsTrackId);
            json.put("musicPlaying", isMusicPlaying());
            json.put("musicPausedByUser", musicPausedByUser);
            json.put("musicTrack", getCurrentMusicName());
            JSONArray results = new JSONArray();
            for (int i = 0; i < phaseStatuses.size(); i++) {
                JSONObject result = new JSONObject();
                result.put("status", phaseStatuses.get(i));
                result.put("elapsed", phaseResultElapsedMs.get(i) / 1000.0);
                results.put(result);
            }
            json.put("phaseResults", results);
        } catch (JSONException ignored) {}
        return json.toString();
    }

    private void persistSnapshot(boolean force) {
        if (!running && !force) return;
        prefs.edit().putString(PREF_SNAPSHOT, getSnapshotJson()).apply();
    }

    public static String storedSnapshot(Context context) {
        return context.getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_SNAPSHOT, "{}");
    }

    public static String storedConfig(Context context) {
        return context.getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_CONFIG, "");
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "Entrenamiento en curso",
                NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Mantiene activo GPS, cronómetro, música y voz durante el entrenamiento.");
            channel.setSound(null, null);
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification() {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPending = PendingIntent.getActivity(
            this, 10, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent pauseIntent = new Intent(this, NativeTrainingService.class).setAction(ACTION_TOGGLE_PAUSE);
        PendingIntent pausePending = PendingIntent.getService(
            this, 11, pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        String phaseName = phases.isEmpty() ? "Preparando entrenamiento" : phases.get(Math.min(phaseIndex, phases.size() - 1)).name;
        String stateText = finished
            ? "Entrenamiento completado"
            : paused
                ? "Pausado · " + formatDuration(totalElapsedMs)
                : (transition ? "Preparación · " : "Etapa · ") + formatDuration(totalElapsedMs);

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ? new Notification.Builder(this, CHANNEL_ID)
            : new Notification.Builder(this);
        builder.setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Río Pinto Coach")
            .setContentText(phaseName + " · " + stateText)
            .setSubText(String.format(Locale.US, "%.2f km · %.1f km/h prom.", distanceKm, totalElapsedMs > 0 ? distanceKm * 3_600_000.0 / totalElapsedMs : 0))
            .setOngoing(!finished)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC);
        if (!finished) {
            builder.addAction(new Notification.Action.Builder(
                android.R.drawable.ic_media_pause,
                paused ? "Continuar" : "Pausa",
                pausePending
            ).build());
        }
        return builder.build();
    }

    private void updateNotification() {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) manager.notify(NOTIFICATION_ID, buildNotification());
    }

    private void acquireWakeLock() {
        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        if (powerManager == null) return;
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RioPintoCoach::TrainingWakeLock");
        wakeLock.setReferenceCounted(false);
        try { wakeLock.acquire(); } catch (Exception ignored) {}
    }

    private static String formatDuration(double milliseconds) {
        long seconds = Math.max(0, (long) Math.floor(milliseconds / 1000.0));
        long hours = seconds / 3600;
        long minutes = (seconds % 3600) / 60;
        long secs = seconds % 60;
        return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, secs);
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
