package com.friendbook.social;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import com.friendbook.social.core.Fb;
import com.friendbook.social.core.Prefs;
import com.friendbook.social.core.Ui;

/** Application class: boots Firebase, wellbeing timer and shake-to-report detector. */
public class App extends Application implements SensorEventListener {

    public static App instance;
    public static boolean isForeground() { return instance != null && instance.resumedCount > 0; }
    private ShakeListener shakeListener;
    private long lastShake = 0;
    private float lastX, lastY, lastZ;
    private boolean hasLast;
    private boolean crashTraceDialogShown;

    private int startedCount = 0;
    private volatile int resumedCount = 0;
    private long backgroundSince = -5000L;
    private final Handler timeHandler = new Handler(Looper.getMainLooper());
    private static final java.util.concurrent.ExecutorService STARTUP_IO =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "friendbook-startup-io"));
    private final Runnable timeTick = new Runnable() {
        @Override
        public void run() {
            if (resumedCount > 0) {
                boolean hitLimit = Prefs.addForegroundSeconds(App.this, 30);
                if (hitLimit) {
                    Ui.toast(App.this, "⏰ Daily time reminder: you reached "
                            + Prefs.dailyLimitMinutes(App.this) + " min on friendbook today");
                }
                timeHandler.postDelayed(this, 30_000L);
            }
        }
    };

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
            com.friendbook.social.core.SoundEffects.release();
    }

    public interface ShakeListener { void onShake(); }

    @Override
    public void onCreate() {
        super.onCreate();
        if (com.friendbook.social.BuildConfig.DEBUG) {
            android.os.StrictMode.setThreadPolicy(new android.os.StrictMode.ThreadPolicy.Builder()
                    .detectAll()
                    .penaltyLog()
                    .build());
        }
        // Install before any SDK/cache initialization so even an Application startup
        // crash leaves a trace for the next launch in the diagnostic build.
        if (com.friendbook.social.BuildConfig.LOCAL_CRASH_TRACE_ENABLED) {
            installLocalCrashTraceHandler();
        }
        instance = this;
        // Retire legacy local loop-trace data off the startup/UI thread.
        STARTUP_IO.execute(() -> {
            try {
                if (!getSharedPreferences("local_loop_trace", MODE_PRIVATE).getAll().isEmpty())
                    deleteSharedPreferences("local_loop_trace");
            } catch (RuntimeException error) {
                android.util.Log.w("FriendBookStartup", "Legacy local trace cleanup skipped", error);
            }
        });
        com.friendbook.social.core.SoundEffects.warmUp(this);
        com.friendbook.social.core.FastCache.init(this);
        Fb.init(this);
        com.friendbook.social.push.PushManager.init(this);
        com.friendbook.social.core.ConsentManager.ensureInitialized(this);
        installCrashReporter();
        // A push or background worker can create the Application without an
        // Activity. Do not start profile listeners here;
        // the first started Activity below owns foreground startup.

        // Track real foreground time + apply friendbook zero-lag screen transitions
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(Activity a) {
                if (!crashTraceDialogShown) {
                    crashTraceDialogShown = true;
                    new Handler(Looper.getMainLooper()).post(() -> showPendingCrashTrace(a));
                }
                if (Prefs.instantTransitions(App.this)) {
                    a.overridePendingTransition(0, 0);
                }
                if (resumedCount == 0) {
                    Prefs.addForegroundSeconds(App.this, 5);
                    timeHandler.removeCallbacks(timeTick);
                    timeHandler.postDelayed(timeTick, 30_000L);
                }
                resumedCount++;
                if (resumedCount==1) {
                    // Resume lifecycle-owned reads and listeners even after a brief
                    // transition between activities, without polling in background.
                    try {
                        com.friendbook.social.d1.documents.ForegroundReadScope.resume();
                        com.friendbook.social.d1.documents.D1DocumentStore store =
                                com.friendbook.social.d1.documents.D1DocumentStore.getInstance();
                        store.resumeDeferredListeners();
                        if (android.os.SystemClock.elapsedRealtime() - backgroundSince >= 3000L)
                            store.refreshOnForeground();
                    } catch (RuntimeException error) {
                        // Foreground refresh is best-effort; a data refresh must never
                        // crash the Activity or send the user back to Home.
                        android.util.Log.e("FriendBookForeground", "Deferred foreground refresh failed", error);
                    }
                }
                com.friendbook.social.core.SoundEffects.warmUp(App.this);
            }
            @Override public void onActivityPaused(Activity a) {
                if (Prefs.instantTransitions(App.this)) {
                    a.overridePendingTransition(0, 0);
                }
                resumedCount = Math.max(0, resumedCount - 1);
                if (resumedCount == 0) {
                    backgroundSince=android.os.SystemClock.elapsedRealtime();
                    timeHandler.removeCallbacks(timeTick);
                    com.friendbook.social.core.SoundEffects.stopAll();
                }
            }
            @Override public void onActivityCreated(Activity a, Bundle b) {
                if (Prefs.instantTransitions(App.this)) {
                    a.overridePendingTransition(0, 0);
                }
            }
            @Override public void onActivityStarted(Activity a) {
                if (startedCount == 0 && Fb.uid() != null) {
                    Fb.ensureMeFresh();
                }
                startedCount++;
                com.friendbook.social.core.ActivityInsets.apply(a);
            }
            @Override public void onActivityStopped(Activity a) {
                startedCount = Math.max(0, startedCount - 1);
            }
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
            @Override public void onActivityDestroyed(Activity a) { }
        });

        // Secret feature: shake phone to send feedback (low-power SENSOR_DELAY_NORMAL for smooth UI).
        SensorManager sm = (SensorManager) getSystemService(SENSOR_SERVICE);
        if (sm != null) {
            Sensor acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if (acc != null) sm.registerListener(this, acc, SensorManager.SENSOR_DELAY_NORMAL);
        }
    }

    private void installLocalCrashTraceHandler() {
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try (java.io.FileOutputStream out = openFileOutput("last_crash.txt", MODE_PRIVATE);
                 java.io.OutputStreamWriter writer = new java.io.OutputStreamWriter(out, java.nio.charset.StandardCharsets.UTF_8);
                 java.io.PrintWriter printer = new java.io.PrintWriter(writer)) {
                printer.println("Thread: " + thread.getName());
                error.printStackTrace(printer);
                printer.flush();
            } catch (Throwable writeError) {
                android.util.Log.e("FriendBookCrash", "Could not save local crash trace", writeError);
            }
            if (previous != null) previous.uncaughtException(thread, error);
            else { android.os.Process.killProcess(android.os.Process.myPid()); System.exit(10); }
        });
    }

    private void showPendingCrashTrace(Activity activity) {
        java.io.File crashFile = new java.io.File(getFilesDir(), "last_crash.txt");
        if (!com.friendbook.social.BuildConfig.LOCAL_CRASH_TRACE_ENABLED || !crashFile.isFile()) return;
        try {
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            try (java.io.FileInputStream input = new java.io.FileInputStream(crashFile)) {
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) != -1) bytes.write(buffer, 0, count);
            }
            String trace = new String(bytes.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
            android.widget.TextView text = new android.widget.TextView(activity);
            text.setText(trace);
            text.setTextIsSelectable(true);
            text.setPadding(32, 24, 32, 24);
            text.setTextSize(12);
            android.widget.ScrollView scroll = new android.widget.ScrollView(activity);
            scroll.addView(text);
            new android.app.AlertDialog.Builder(activity)
                    .setTitle("Last crash trace")
                    .setView(scroll)
                    .setPositiveButton("Copy", (dialog, which) -> {
                        android.content.ClipboardManager clipboard = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        if (clipboard != null) clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Crash trace", trace));
                    })
                    .setNegativeButton("Close", null)
                    .show();
            crashFile.delete();
        } catch (Exception error) {
            android.util.Log.e("FriendBookCrash", "Could not display saved crash trace", error);
        }
    }

    private void installCrashReporter() {
        final Thread.UncaughtExceptionHandler sys =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, ex) -> {
            try {
                java.io.StringWriter sw = new java.io.StringWriter();
                ex.printStackTrace(new java.io.PrintWriter(sw));
                String stack = sw.toString();
                if (stack.length() > 7000) stack = stack.substring(0, 7000);
                java.util.Map<String, Object> c = new java.util.HashMap<>();
                c.put("stack", stack);
                c.put("thread", thread.getName());
                c.put("uid", Fb.uid());
                c.put("device", android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
                        + " · Android " + android.os.Build.VERSION.RELEASE);
                c.put("appVersion", com.friendbook.social.core.Ui.appVersionCode(this));
                c.put("appVersionName", com.friendbook.social.core.Ui.appVersionName(this));
                c.put("createdAt",
                        com.friendbook.social.d1.documents.FieldValue.serverTimestamp());
                Fb.db().collection("crashReports").add(c);
                Thread.sleep(500);
            } catch (Throwable ignored) { }
            if (sys != null) sys.uncaughtException(thread, ex);
            else { android.os.Process.killProcess(android.os.Process.myPid()); System.exit(10); }
        });
    }

    public void setShakeListener(ShakeListener l) { this.shakeListener = l; }

    @Override
    public void onSensorChanged(SensorEvent e) {
        if (!Prefs.shakeToReport(this)) return;
        float x = e.values[0], y = e.values[1], z = e.values[2];
        if (hasLast) {
            float delta = Math.abs(x + y + z - lastX - lastY - lastZ);
            long now = System.currentTimeMillis();
            if (delta > 26 && now - lastShake > 1500) {
                lastShake = now;
                if (shakeListener != null) shakeListener.onShake();
            }
        }
        lastX = x; lastY = y; lastZ = z; hasLast = true;
    }

    @Override public void onAccuracyChanged(Sensor s, int a) { }

    public static void openLockIfNeeded(Activity from) {
        if (from instanceof LockActivity) return;
        Intent i = new Intent(from, LockActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        from.startActivity(i);
    }
}
