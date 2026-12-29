package dev.zipagent.android;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Process;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

final class CrashReporter {
    private static final String FILE_NAME = "pending-crash.txt";
    static final String DEVELOPER_EMAIL = "mrbons465@gmail.com";
    private static final int MAX_REPORT_CHARS = 30000;
    private static final int MAX_LOG_CHARS = 6000;
    private static volatile String recentLog = "";

    private CrashReporter() {
    }

    static void install(Context context) {
        final Context app = context;
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread thread, Throwable error) {
                try {
                    save(app, buildReport(app, "App crash", thread.getName(), error, null));
                } catch (Throwable ignored) {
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
            String signal = "";
            if (exitCode > 128 && exitCode <= 159) {
                signal = " (signal " + (exitCode - 128) + ")";
            }
            String details = "Engine exit code: " + exitCode + signal;
            if (log != null && !log.isEmpty()) {
                details += "\n\nLast extraction log:\n" + trimLog(log);
            }
            save(context, buildReport(context, "Extraction engine crash", "engine", null, details));
        } catch (Throwable ignored) {
        }
    }

    static boolean hasPending(Context context) {
        File file = pendingFile(context);
        return file.isFile() && file.length() > 0;
    }

    static String readPending(Context context) {
        File file = pendingFile(context);
        if (!file.isFile()) return null;
        try {
            return new String(readAll(file), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    static void clearPending(Context context) {
        File file = pendingFile(context);
        if (file.exists()) file.delete();
    }

    static boolean email(Context context, String report) {
        Intent mail = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"));
        mail.putExtra(Intent.EXTRA_EMAIL, new String[]{DEVELOPER_EMAIL});
        mail.putExtra(Intent.EXTRA_SUBJECT, "ZipAgent crash report");
        mail.putExtra(Intent.EXTRA_TEXT, report);
        try {
            if (!(context instanceof Activity)) {
                mail.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            context.startActivity(mail);
            return true;
        } catch (ActivityNotFoundException e) {
            return share(context, report);
        }
    }

    static boolean share(Context context, String report) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_EMAIL, new String[]{DEVELOPER_EMAIL});
        send.putExtra(Intent.EXTRA_SUBJECT, "ZipAgent crash report");
        send.putExtra(Intent.EXTRA_TEXT, report);
        Intent chooser = Intent.createChooser(send, "Send crash report");
        if (!(context instanceof Activity)) {
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        try {
            context.startActivity(chooser);
            return true;
        } catch (ActivityNotFoundException e) {
            return false;
        }
    }

    static void copy(Context context, String report) {
        ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("ZipAgent crash report", report));
            Toast.makeText(context, "Crash report copied", Toast.LENGTH_SHORT).show();
        }
    }

    private static File pendingFile(Context context) {
        Context app = context.getApplicationContext();
        if (app == null) app = context;
        return new File(app.getFilesDir(), FILE_NAME);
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
        b.append("\nThis report is stored only on this phone until you share or dismiss it. Review it before sending.\n");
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
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) {
                out.write(buffer, 0, n);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }
}
