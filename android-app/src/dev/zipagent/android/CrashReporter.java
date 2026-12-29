package dev.zipagent.android;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Process;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

final class CrashReporter {
    private static final String TAG = "ZipAgentCrash";
    private static final String FILE_NAME = "pending-crash.txt";
    private static final String ATTEMPT_FILE = "pending-crash.attempt";
    static final String DEVELOPER_EMAIL = "mrbons465@gmail.com";
    private static final String UPLOAD_URL = "https://formsubmit.co/ajax/" + DEVELOPER_EMAIL;
    private static final String ORIGIN = "https://github.com";
    private static final String REFERER = "https://github.com/Bilal-droid/zipagent-android";
    private static final int MAX_REPORT_CHARS = 30000;
    private static final int MAX_LOG_CHARS = 6000;
    private static final int CONNECT_TIMEOUT_MS = 2000;
    private static final int READ_TIMEOUT_MS = 3500;
    private static final long CRASH_UPLOAD_WAIT_MS = 4000;
    private static final long RETRY_INTERVAL_MS = 30 * 60 * 1000L;
    private static volatile String recentLog = "";
    private static boolean pendingSending;

    private CrashReporter() {
    }

    static void install(Context context) {
        final Context app = appContext(context);
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread thread, Throwable error) {
                String report = null;
                try {
                    report = buildReport(app, "App crash", thread.getName(), error, null);
                    save(app, report);
                } catch (Throwable ignored) {
                }
                if (report != null && uploadWithWait(report)) {
                    clearPendingIfMatches(app, report);
                }
                if (previous != null) {
                    previous.uncaughtException(thread, error);
                } else {
                    Process.killProcess(Process.myPid());
                    System.exit(10);
                }
            }
        });
    }

    static void setRecentLog(String log) {
        recentLog = log == null ? "" : log;
    }

    static void recordEngineCrash(Context context, int exitCode, String log) {
        try {
            Context app = appContext(context);
            String signal = "";
            if (exitCode > 128 && exitCode <= 159) {
                signal = " (signal " + (exitCode - 128) + ")";
            }
            String details = "Engine exit code: " + exitCode + signal;
            if (log != null && !log.isEmpty()) {
                details += "\n\nLast extraction log:\n" + trimLog(log);
            }
            String report = buildReport(app, "Extraction engine crash", "engine", null, details);
            save(app, report);
            markAttempt(app);
            sendPendingAsync(app);
        } catch (Throwable ignored) {
        }
    }

    static void retryPending(Context context) {
        final Context app = appContext(context);
        final File file = pendingFile(app);
        if (!file.isFile() || file.length() == 0) return;
        File attempt = attemptFile(app);
        if (attempt.isFile() && System.currentTimeMillis() - attempt.lastModified() < RETRY_INTERVAL_MS) {
            return;
        }
        markAttempt(app);
        sendPendingAsync(app);
    }

    private static void sendPendingAsync(final Context app) {
        synchronized (CrashReporter.class) {
            if (pendingSending) return;
            pendingSending = true;
        }
        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String report = readPending(app);
                    if (report == null || report.trim().isEmpty()) return;
                    if (upload(report)) {
                        clearPendingIfMatches(app, report);
                        Log.i(TAG, "Crash report sent automatically");
                    } else {
                        Log.w(TAG, "Crash report upload failed; will retry");
                    }
                } catch (Throwable error) {
                    Log.w(TAG, "Crash report upload failed", error);
                } finally {
                    synchronized (CrashReporter.class) {
                        pendingSending = false;
                    }
                }
            }
        }, "ZipAgentCrashUpload");
        worker.setDaemon(true);
        worker.start();
    }

    private static boolean uploadWithWait(final String report) {
        final boolean[] sent = new boolean[]{false};
        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                sent[0] = upload(report);
            }
        }, "ZipAgentCrashUploadSync");
        worker.setDaemon(true);
        worker.start();
        try {
            worker.join(CRASH_UPLOAD_WAIT_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return sent[0];
    }

    private static boolean upload(String report) {
        HttpURLConnection connection = null;
        try {
            JSONObject payload = new JSONObject();
            payload.put("_subject", subjectFor(report));
            payload.put("_captcha", "false");
            payload.put("_template", "box");
            payload.put("message", report);
            byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);

            connection = (HttpURLConnection) new URL(UPLOAD_URL).openConnection();
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setDoInput(true);
            connection.setFixedLengthStreamingMode(body.length);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Origin", ORIGIN);
            connection.setRequestProperty("Referer", REFERER);
            connection.setRequestProperty("User-Agent", "ZipAgent-Android");

            OutputStream out = connection.getOutputStream();
            try {
                out.write(body);
            } finally {
                out.close();
            }

            int code = connection.getResponseCode();
            InputStream in = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
            String response = "";
            if (in != null) {
                try {
                    response = new String(readAll(in), StandardCharsets.UTF_8);
                } finally {
                    in.close();
                }
            }
            boolean ok = code >= 200 && code < 300 && isSuccessResponse(response);
            if (!ok) {
                String shortResponse = response.length() > 200 ? response.substring(0, 200) : response;
                Log.w(TAG, "Crash report upload HTTP " + code + ": " + shortResponse);
            }
            return ok;
        } catch (Throwable error) {
            Log.w(TAG, "Crash report upload error: " + error.getClass().getSimpleName());
            return false;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static boolean isSuccessResponse(String response) {
        if (response == null) return false;
        try {
            JSONObject object = new JSONObject(response);
            Object success = object.opt("success");
            return "true".equalsIgnoreCase(String.valueOf(success));
        } catch (Exception e) {
            return response.contains("\"success\":\"true\"") || response.contains("\"success\":true");
        }
    }

    private static String subjectFor(String report) {
        String subject = "ZipAgent crash report";
        if (report.contains("Type: Extraction engine crash")) {
            subject = "ZipAgent engine crash report";
        } else if (report.contains("Type: App crash")) {
            subject = "ZipAgent app crash report";
        }
        int start = report.indexOf("App: ");
        if (start >= 0) {
            int end = report.indexOf('\n', start);
            if (end > start) {
                subject += " (" + report.substring(start + 5, end) + ")";
            }
        }
        return subject;
    }

    private static void markAttempt(Context context) {
        try {
            File attempt = attemptFile(context);
            File dir = attempt.getParentFile();
            if (dir != null) dir.mkdirs();
            FileOutputStream out = new FileOutputStream(attempt);
            try {
                out.write(String.valueOf(System.currentTimeMillis()).getBytes(StandardCharsets.UTF_8));
                out.flush();
            } finally {
                out.close();
            }
        } catch (IOException ignored) {
        }
    }

    private static File pendingFile(Context context) {
        return new File(appContext(context).getFilesDir(), FILE_NAME);
    }

    private static File attemptFile(Context context) {
        return new File(appContext(context).getFilesDir(), ATTEMPT_FILE);
    }

    private static Context appContext(Context context) {
        Context app = context.getApplicationContext();
        return app != null ? app : context;
    }

    private static String readPending(Context context) {
        File file = pendingFile(context);
        if (!file.isFile()) return null;
        try {
            return new String(readAll(file), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    private static void clearPendingIfMatches(Context context, String report) {
        synchronized (CrashReporter.class) {
            String current = readPending(context);
            if (current != null && current.equals(report)) {
                pendingFile(context).delete();
                attemptFile(context).delete();
            }
        }
    }

    private static void save(Context context, String report) throws IOException {
        synchronized (CrashReporter.class) {
            File target = pendingFile(context);
            File dir = target.getParentFile();
            if (dir != null) dir.mkdirs();
            File tmp = new File(dir, FILE_NAME + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                out.write(report.getBytes(StandardCharsets.UTF_8));
                out.flush();
            } finally {
                out.close();
            }
            if (!tmp.renameTo(target)) {
                FileOutputStream fallback = new FileOutputStream(target);
                try {
                    fallback.write(report.getBytes(StandardCharsets.UTF_8));
                } finally {
                    fallback.close();
                }
                tmp.delete();
            }
        }
    }

    private static String buildReport(Context context, String kind, String threadName, Throwable error, String extra) {
        StringBuilder b = new StringBuilder();
        b.append("ZipAgent crash report\n");
        b.append("Time: ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(new Date())).append('\n');
        b.append("Type: ").append(kind).append('\n');
        b.append("App: ").append(appVersion(context)).append('\n');
        b.append("Package: ").append(context.getPackageName()).append('\n');
        b.append("Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        b.append("Device: ").append(safe(Build.MANUFACTURER)).append(' ').append(safe(Build.MODEL))
                .append(" (").append(safe(Build.DEVICE)).append(")\n");
        if (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0) {
            b.append("ABI: ").append(Build.SUPPORTED_ABIS[0]).append('\n');
        }
        if (threadName != null) b.append("Thread: ").append(threadName).append('\n');
        if (error != null) {
            b.append("Exception: ").append(error).append("\n\n--- Stack trace ---\n");
            StringWriter sw = new StringWriter();
            error.printStackTrace(new PrintWriter(sw));
            b.append(sw.toString());
        }
        if (extra != null && !extra.isEmpty()) {
            b.append("\n--- Details ---\n").append(extra).append('\n');
        }
        String log = recentLog;
        if ("App crash".equals(kind) && log != null && !log.isEmpty()) {
            b.append("\n--- Last app log ---\n").append(trimLog(log)).append('\n');
        }
        b.append("\nThis report is sent automatically to ").append(DEVELOPER_EMAIL)
                .append(" so the crash can be fixed.\n");
        String report = b.toString();
        if (report.length() > MAX_REPORT_CHARS) {
            report = report.substring(0, MAX_REPORT_CHARS) + "\n... (truncated)\n";
        }
        return report;
    }

    private static String appVersion(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            long code = Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
            return (info.versionName == null ? "?" : info.versionName) + " (" + code + ")";
        } catch (Exception e) {
            return "unknown";
        }
    }

    private static String safe(String value) {
        return value == null ? "unknown" : value;
    }

    private static String trimLog(String log) {
        if (log.length() <= MAX_LOG_CHARS) return log;
        return "...\n" + log.substring(log.length() - MAX_LOG_CHARS);
    }

    private static byte[] readAll(File file) throws IOException {
        FileInputStream in = new FileInputStream(file);
        try {
            return readAll(in);
        } finally {
            in.close();
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) != -1) {
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }
}
