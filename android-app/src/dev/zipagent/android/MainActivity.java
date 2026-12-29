package dev.zipagent.android;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends Activity {
    private static final int REQ_STORAGE = 4101;
    private static final int MAX_LOG_CHARS = 60000;
    private static final String PROGRESS_PREFIX = "\u001eZIPAGENT-PROGRESS ";

    private ListView listView;
    private EntryAdapter adapter;
    private final ArrayList<Entry> entries = new ArrayList<>();
    private TextView pathText, statsText, emptyTitle, emptyHint, chipDownload, chipStorage;
    private View emptyView, permissionBanner;
    private ImageButton upButton, refreshButton, moreButton;
    private LinearLayout extractOverlay;
    private TextView extractArchiveName, resultTitle, resultDetail, progressPercent, progressBytes, elapsedText, logText;
    private ImageView resultIcon;
    private ProgressBar progressBar;
    private TextView stopButton;
    private ScrollView logScroll;

    private File currentDir;
    private File browseRoot;
    private boolean storageAllowed;
    private String enginePath;
    private SharedPreferences prefs;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final StringBuilder logBuffer = new StringBuilder();
    private final SimpleDateFormat dateFormat = new SimpleDateFormat("MMM d, HH:mm", Locale.getDefault());

    private volatile boolean running;
    private volatile boolean stoppedRequested;
    private volatile boolean conflictDetected;
    private boolean autoKeepTried;
    private Process proc;
    private Job job;
    private long startElapsed;
    private boolean overlayVisible;
    private boolean crashDialogVisible;
    private int runSeq;

    private static class Job {
        File archive;
        boolean restore;
        boolean keepArchive;
        boolean verifyFirst;
        boolean skipDamaged;
        boolean replace;
        boolean skipExisting;
        String password;
        String keepFree;

        Job copy() {
            Job j = new Job();
            j.archive = archive;
            j.restore = restore;
            j.keepArchive = keepArchive;
            j.verifyFirst = verifyFirst;
            j.skipDamaged = skipDamaged;
            j.replace = replace;
            j.skipExisting = skipExisting;
            j.password = password;
            j.keepFree = keepFree;
            return j;
        }
    }

    private static class Entry {
        File file;
        String name;
        boolean dir;
        boolean archive;
        boolean journal;
        String typeLabel;
        long size;
        long modified;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        prefs = getSharedPreferences("zipagent", MODE_PRIVATE);

        File nativeDir = new File(getApplicationInfo().nativeLibraryDir);
        File engine = new File(nativeDir, "libzipagent.so");
        enginePath = engine.isFile() ? engine.getAbsolutePath() : null;

        listView = (ListView) findViewById(R.id.listView);
        pathText = (TextView) findViewById(R.id.pathText);
        statsText = (TextView) findViewById(R.id.browserStats);
        emptyView = findViewById(R.id.emptyView);
        emptyTitle = (TextView) findViewById(R.id.emptyTitle);
        emptyHint = (TextView) findViewById(R.id.emptyHint);
        permissionBanner = findViewById(R.id.permissionBanner);
        chipDownload = (TextView) findViewById(R.id.chipDownload);
        chipStorage = (TextView) findViewById(R.id.chipStorage);
        upButton = (ImageButton) findViewById(R.id.upButton);
        refreshButton = (ImageButton) findViewById(R.id.refreshButton);
        moreButton = (ImageButton) findViewById(R.id.moreButton);

        extractOverlay = (LinearLayout) findViewById(R.id.extractOverlay);
        extractArchiveName = (TextView) findViewById(R.id.extractArchiveName);
        resultTitle = (TextView) findViewById(R.id.resultTitle);
        resultDetail = (TextView) findViewById(R.id.resultDetail);
        resultIcon = (ImageView) findViewById(R.id.resultIcon);
        progressBar = (ProgressBar) findViewById(R.id.progressBar);
        progressPercent = (TextView) findViewById(R.id.progressPercent);
        progressBytes = (TextView) findViewById(R.id.progressBytes);
        elapsedText = (TextView) findViewById(R.id.elapsedText);
        logText = (TextView) findViewById(R.id.logText);
        logScroll = (ScrollView) findViewById(R.id.logScroll);
        stopButton = (TextView) findViewById(R.id.stopButton);

        adapter = new EntryAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= entries.size()) return;
                Entry e = entries.get(position);
                if (e.dir) {
                    navigateTo(e.file);
                } else if (e.archive) {
                    showExtractDialog(e.file);
                } else {
                    Toast.makeText(MainActivity.this, R.string.not_archive, Toast.LENGTH_SHORT).show();
                }
            }
        });
        listView.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= entries.size()) return false;
                Entry e = entries.get(position);
                if (e.archive) {
                    showExtractDialog(e.file);
                    return true;
                }
                return false;
            }
        });

        upButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                navigateUp();
            }
        });
        refreshButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadDir(currentDir);
            }
        });
        findViewById(R.id.grantButton).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestStorageAccess();
            }
        });
        chipDownload.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!ensureStorageAccess()) return;
                File dir = new File(Environment.getExternalStorageDirectory(), "Download");
                if (dir.isDirectory()) navigateTo(dir);
                else Toast.makeText(MainActivity.this, "Download folder not found", Toast.LENGTH_SHORT).show();
            }
        });
        chipStorage.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!ensureStorageAccess()) return;
                navigateTo(Environment.getExternalStorageDirectory());
            }
        });
        moreButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showMoreMenu();
            }
        });
        stopButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onStopOrDone();
            }
        });

        storageAllowed = hasStorageAccess();
        updatePermissionUi();
        navigateTo(storageAllowed ? defaultStartDir() : appFallbackDir());
        showPendingCrashReport();
    }

    private boolean ensureStorageAccess() {
        if (hasStorageAccess()) return true;
        requestStorageAccess();
        return false;
    }

    private boolean hasStorageAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            return Environment.isExternalStorageManager();
        }
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestStorageAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivityForResult(intent, REQ_STORAGE);
            } catch (Exception e) {
                try {
                    startActivityForResult(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION), REQ_STORAGE);
                } catch (Exception e2) {
                    Toast.makeText(this, "Open Settings > Apps > ZipAgent > Permissions to allow file access", Toast.LENGTH_LONG).show();
                }
            }
        } else {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_STORAGE) {
            refreshPermissionState();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_STORAGE) {
            refreshPermissionState();
        }
    }

    private void refreshPermissionState() {
        boolean allowed = hasStorageAccess();
        boolean changed = allowed != storageAllowed;
        storageAllowed = allowed;
        updatePermissionUi();
        if (changed) {
            if (allowed) {
                navigateTo(defaultStartDir());
            } else {
                navigateTo(appFallbackDir());
            }
        } else {
            loadDir(currentDir);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean allowed = hasStorageAccess();
        boolean changed = allowed != storageAllowed;
        storageAllowed = allowed;
        updatePermissionUi();
        if (changed) {
            navigateTo(storageAllowed ? defaultStartDir() : appFallbackDir());
        } else if (currentDir != null) {
            loadDir(currentDir);
        } else {
            navigateTo(storageAllowed ? defaultStartDir() : appFallbackDir());
        }
    }

    private void updatePermissionUi() {
        permissionBanner.setVisibility(storageAllowed ? View.GONE : View.VISIBLE);
    }

    private File exteralRoot() {
        return Environment.getExternalStorageDirectory();
    }

    private File appFallbackDir() {
        File dir = getExternalFilesDir(null);
        if (dir == null) dir = getFilesDir();
        if (dir != null && !dir.exists()) dir.mkdirs();
        return dir;
    }

    private File defaultStartDir() {
        File root = exteralRoot();
        File download = new File(root, "Download");
        if (download.isDirectory() && download.canRead()) return download;
        if (root.isDirectory() && root.canRead()) return root;
        return appFallbackDir();
    }

    private boolean isAppDir(File dir) {
        if (dir == null) return false;
        String p = dir.getAbsolutePath();
        File ext = getExternalFilesDir(null);
        if (ext != null && p.startsWith(ext.getAbsolutePath())) return true;
        File files = getFilesDir();
        return p.startsWith(files.getAbsolutePath());
    }

    private void navigateTo(File dir) {
        if (dir == null) return;
        File abs = dir.getAbsoluteFile();
        if (!abs.exists() || !abs.isDirectory()) {
            Toast.makeText(this, "Folder not available", Toast.LENGTH_SHORT).show();
            return;
        }
        if (isAppDir(abs)) {
            browseRoot = appFallbackDir();
        } else {
            browseRoot = exteralRoot();
        }
        currentDir = abs;
        loadDir(abs);
    }

    private void navigateUp() {
        if (currentDir == null) return;
        if (browseRoot != null && currentDir.getAbsolutePath().equals(browseRoot.getAbsolutePath())) {
            return;
        }
        File parent = currentDir.getParentFile();
        if (parent == null) return;
        if (browseRoot != null && !parent.getAbsolutePath().startsWith(browseRoot.getAbsolutePath())) {
            navigateTo(browseRoot);
        } else {
            navigateTo(parent);
        }
    }

    private void loadDir(File dir) {
        if (dir == null) return;
        if (browseRoot == null) {
            browseRoot = isAppDir(dir) ? appFallbackDir() : exteralRoot();
        }
        currentDir = dir.getAbsoluteFile();
        entries.clear();
        File[] files = currentDir.listFiles();
        boolean readable = files != null;
        if (files != null) {
            for (File f : files) {
                String name = f.getName();
                if (name.startsWith(".")) continue;
                Entry e = new Entry();
                e.file = f;
                e.name = name;
                e.dir = f.isDirectory();
                e.archive = !e.dir && isArchiveName(name);
                e.size = f.length();
                e.modified = f.lastModified();
                e.journal = !e.dir && new File(f.getParentFile(), name + ".zipagent").exists();
                e.typeLabel = archiveTypeLabel(name);
                entries.add(e);
            }
            Collections.sort(entries, new Comparator<Entry>() {
                @Override
                public int compare(Entry a, Entry b) {
                    if (a.dir != b.dir) return a.dir ? -1 : 1;
                    if (a.archive != b.archive) return a.archive ? -1 : 1;
                    return a.name.compareToIgnoreCase(b.name);
                }
            });
        }
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                adapter.notifyDataSetChanged();
                updatePathUi(readable);
            }
        });
    }

    private void updatePathUi(boolean readable) {
        File root = exteralRoot();
        if (currentDir == null) {
            pathText.setText("");
        } else if (browseRoot != null && isAppDir(currentDir)) {
            String rel = currentDir.getAbsolutePath().substring(browseRoot.getAbsolutePath().length());
            if (rel.startsWith("/")) rel = rel.substring(1);
            pathText.setText(rel.isEmpty() ? "App storage" : "App storage / " + rel.replace("/", " / "));
        } else {
            String p = currentDir.getAbsolutePath();
            String r = root.getAbsolutePath();
            if (p.equals(r)) {
                pathText.setText(R.string.storage_root);
            } else if (p.startsWith(r + "/")) {
                pathText.setText(getString(R.string.storage_root) + " / " + p.substring(r.length() + 1).replace("/", " / "));
            } else {
                pathText.setText(p);
            }
        }
        boolean canUp = currentDir != null && browseRoot != null
                && !currentDir.getAbsolutePath().equals(browseRoot.getAbsolutePath());
        upButton.setEnabled(canUp);
        upButton.setAlpha(canUp ? 1f : 0.35f);

        int dirs = 0, archives = 0, others = 0;
        for (Entry e : entries) {
            if (e.dir) dirs++;
            else if (e.archive) archives++;
            else others++;
        }
        StringBuilder sb = new StringBuilder();
        if (!readable) {
            sb.append("Not accessible");
        } else if (entries.isEmpty()) {
            sb.append("");
        } else {
            sb.append(dirs).append(dirs == 1 ? " folder" : " folders");
            sb.append(" · ").append(archives).append(archives == 1 ? " archive" : " archives");
            if (others > 0) sb.append(" · ").append(others).append(others == 1 ? " file" : " files");
        }
        statsText.setText(sb.toString());

        boolean empty = entries.isEmpty();
        emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (empty) {
            if (!readable) {
                emptyTitle.setText("Can't open this folder");
                emptyHint.setText("Android does not allow reading this folder.");
            } else {
                emptyTitle.setText(R.string.empty_folder);
                emptyHint.setText(R.string.empty_folder_hint);
            }
        }
    }

    private void showMoreMenu() {
        PopupMenu popup = new PopupMenu(this, moreButton);
        popup.getMenu().add(0, 1, 0, R.string.refresh);
        popup.getMenu().add(0, 2, 1, getString(R.string.about_title));
        popup.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override
            public boolean onMenuItemClick(MenuItem item) {
                if (item.getItemId() == 1) {
                    loadDir(currentDir);
                    return true;
                } else if (item.getItemId() == 2) {
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle(R.string.about_title)
                            .setMessage(R.string.about_text)
                            .setPositiveButton(R.string.ok, null)
                            .show();
                    return true;
                }
                return false;
            }
        });
        popup.show();
    }

    private boolean isArchiveName(String name) {
        String s = name.toLowerCase(Locale.US);
        if (s.endsWith(".001") && s.length() > 4) return true;
        if (s.matches(".*\\.part\\d+\\.rar")) return true;
        String[] exts = {".zip", ".7z", ".rar", ".tar", ".tar.gz", ".tgz", ".tar.bz2", ".tbz2", ".tbz",
                ".tar.xz", ".txz", ".tar.zst", ".tzst", ".gz", ".bz2", ".xz", ".zst", ".exe"};
        for (String ext : exts) {
            if (s.endsWith(ext)) return true;
        }
        return false;
    }

    private String archiveTypeLabel(String name) {
        String s = name.toLowerCase(Locale.US);
        if (s.endsWith(".tar.gz") || s.endsWith(".tgz")) return "TAR.GZ";
        if (s.endsWith(".tar.bz2") || s.endsWith(".tbz2") || s.endsWith(".tbz")) return "TAR.BZ2";
        if (s.endsWith(".tar.xz") || s.endsWith(".txz")) return "TAR.XZ";
        if (s.endsWith(".tar.zst") || s.endsWith(".tzst")) return "TAR.ZST";
        if (s.endsWith(".tar")) return "TAR";
        if (s.endsWith(".zip")) return "ZIP";
        if (s.endsWith(".7z")) return "7z";
        if (s.endsWith(".rar") || s.matches(".*\\.part\\d+\\.rar")) return "RAR";
        if (s.endsWith(".exe")) return "Self-extracting ZIP";
        if (s.endsWith(".gz")) return "GZIP";
        if (s.endsWith(".bz2")) return "BZIP2";
        if (s.endsWith(".xz")) return "XZ";
        if (s.endsWith(".zst")) return "ZST";
        if (s.endsWith(".001")) return "Split archive";
        return "Archive";
    }

    private static String humanSize(long bytes) {
        if (bytes < 1000) return bytes + " B";
        double v = bytes / 1000.0;
        String[] units = {"KB", "MB", "GB", "TB"};
        int i = 0;
        while (v >= 1000.0 && i < units.length - 1) {
            v /= 1000.0;
            i++;
        }
        return String.format(Locale.US, v >= 100 ? "%.0f %s" : (v >= 10 ? "%.1f %s" : "%.2f %s"), v, units[i]);
    }

    private static String formatDuration(long ms) {
        long total = Math.max(0, ms / 1000);
        long h = total / 3600;
        long m = (total % 3600) / 60;
        long s = total % 60;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    private String detailFor(Entry e) {
        if (e.dir) return "Folder";
        String date = dateFormat.format(new Date(e.modified));
        if (e.archive) {
            String s = e.typeLabel + " · " + humanSize(e.size) + " · " + date;
            if (e.journal) s += " · Resume available";
            return s;
        }
        return "File · " + humanSize(e.size) + " · " + date;
    }

    private class EntryAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return entries.size();
        }

        @Override
        public Object getItem(int position) {
            return entries.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View v = convertView;
            if (v == null) {
                v = LayoutInflater.from(MainActivity.this).inflate(R.layout.item_entry, parent, false);
            }
            ImageView icon = (ImageView) v.findViewById(R.id.itemIcon);
            TextView name = (TextView) v.findViewById(R.id.itemName);
            TextView detail = (TextView) v.findViewById(R.id.itemDetail);
            Entry e = entries.get(position);
            name.setText(e.name);
            detail.setText(detailFor(e));
            if (e.dir) {
                icon.setImageResource(R.drawable.ic_folder);
                icon.setImageTintList(ColorStateList.valueOf(getColor(R.color.icon_folder)));
            } else if (e.archive) {
                icon.setImageResource(R.drawable.ic_archive);
                icon.setImageTintList(ColorStateList.valueOf(getColor(R.color.icon_archive)));
            } else {
                icon.setImageResource(R.drawable.ic_file);
                icon.setImageTintList(ColorStateList.valueOf(getColor(R.color.icon_file)));
            }
            return v;
        }
    }

    private void showExtractDialog(final File archive) {
        autoKeepTried = false;
        if (enginePath == null) {
            new AlertDialog.Builder(this)
                    .setTitle("Engine missing")
                    .setMessage("The extraction engine is missing from this installation. Reinstall ZipAgent.")
                    .setPositiveButton(R.string.ok, null)
                    .show();
            return;
        }
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_extract, null);
        final TextView info = (TextView) view.findViewById(R.id.dialogArchiveName);
        info.setText(archive.getName());
        TextView sub = (TextView) view.findViewById(R.id.dialogArchiveInfo);
        sub.setText(archiveTypeLabel(archive.getName()) + " · " + humanSize(archive.length()) + "\n" + archive.getAbsolutePath());

        final EditText passwordInput = (EditText) view.findViewById(R.id.passwordInput);
        final CheckBox keepCheck = (CheckBox) view.findViewById(R.id.keepArchiveCheck);
        final CheckBox verifyCheck = (CheckBox) view.findViewById(R.id.verifyFirstCheck);
        final CheckBox skipCheck = (CheckBox) view.findViewById(R.id.skipDamagedCheck);
        final CheckBox restoreCheck = (CheckBox) view.findViewById(R.id.restorePartialCheck);
        final EditText freeInput = (EditText) view.findViewById(R.id.keepFreeInput);
        final TextView error = (TextView) view.findViewById(R.id.dialogError);

        final boolean hasJournal = new File(archive.getParentFile(), archive.getName() + ".zipagent").exists();
        restoreCheck.setVisibility(hasJournal ? View.VISIBLE : View.GONE);
        restoreCheck.setOnCheckedChangeListener((buttonView, isChecked) -> {
            keepCheck.setEnabled(!isChecked);
            verifyCheck.setEnabled(!isChecked);
            skipCheck.setEnabled(!isChecked);
            passwordInput.setEnabled(!isChecked);
            freeInput.setEnabled(!isChecked);
            if (isChecked) {
                error.setVisibility(View.GONE);
            }
        });

        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("Extraction options");
        builder.setView(view);
        builder.setNegativeButton(R.string.cancel, null);
        builder.setPositiveButton(R.string.extract, null);
        final AlertDialog dialog = builder.create();
        dialog.setOnShowListener(d -> {
            Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            positive.setOnClickListener(v -> {
                error.setVisibility(View.GONE);
                if (restoreCheck.isChecked()) {
                    dialog.dismiss();
                    Job j = new Job();
                    j.archive = archive;
                    j.restore = true;
                    j.keepFree = "2GB";
                    startJob(j);
                    return;
                }
                String freeText = freeInput.getText().toString().trim().replace(',', '.');
                if (freeText.isEmpty()) {
                    error.setText("Enter the free space to keep, such as 2 or 0.5");
                    error.setVisibility(View.VISIBLE);
                    return;
                }
                double gb;
                try {
                    gb = Double.parseDouble(freeText);
                } catch (NumberFormatException ex) {
                    gb = -1;
                }
                if (Double.isNaN(gb) || Double.isInfinite(gb) || gb < 0 || gb > 9000) {
                    error.setText("Reserved free space must be between 0 and 9000 GB");
                    error.setVisibility(View.VISIBLE);
                    return;
                }
                String keepFree = (gb == Math.floor(gb) ? String.valueOf((long) gb) : freeText) + "GB";
                String password = passwordInput.getText().toString();
                dialog.dismiss();
                Job j = new Job();
                j.archive = archive;
                j.keepArchive = keepCheck.isChecked();
                j.verifyFirst = verifyCheck.isChecked();
                j.skipDamaged = skipCheck.isChecked();
                j.password = password.isEmpty() ? null : password;
                j.keepFree = keepFree;
                startJob(j);
            });
        });
        dialog.show();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }

    private void startJob(Job j) {
        if (running) return;
        job = j;
        if (!overlayVisible) {
            overlayVisible = true;
            extractOverlay.setVisibility(View.VISIBLE);
        }
        runSeq++;
        final int myRun = runSeq;
        stoppedRequested = false;
        conflictDetected = false;
        running = true;
        startElapsed = SystemClock.elapsedRealtime();
        logBuffer.setLength(0);
        CrashReporter.setRecentLog("");
        logText.setText("");
        resultTitle.setText(R.string.preparing);
        resultTitle.setTextColor(getColor(R.color.text_primary));
        resultDetail.setVisibility(View.GONE);
        resultIcon.setVisibility(View.GONE);
        progressBar.setVisibility(View.VISIBLE);
        progressBar.setIndeterminate(true);
        progressPercent.setText("");
        progressBytes.setText("");
        elapsedText.setText("Elapsed 00:00");
        extractArchiveName.setText(j.archive.getName());
        stopButton.setText(R.string.stop);
        stopButton.setBackgroundResource(R.drawable.bg_button_stop);
        stopButton.setTextColor(getColor(R.color.error));
        stopButton.setEnabled(true);
        ui.removeCallbacks(elapsedTicker);
        ui.post(elapsedTicker);

        List<String> cmd = new ArrayList<>();
        cmd.add(enginePath);
        if (j.restore) {
            cmd.add("restore");
            cmd.add(j.archive.getAbsolutePath());
        } else {
            cmd.add("extract");
            cmd.add(j.archive.getAbsolutePath());
            cmd.add("--yes");
            if (j.keepArchive) cmd.add("--keep-archive");
            if (j.verifyFirst) cmd.add("--verify-first");
            if (j.skipDamaged) cmd.add("--skip-damaged");
            if (j.replace) cmd.add("--replace");
            if (j.skipExisting) cmd.add("--skip-existing");
            cmd.add("--keep-free");
            cmd.add(j.keepFree);
        }

        ProcessBuilder pb = new ProcessBuilder(cmd);
        File parent = j.archive.getParentFile();
        if (parent != null) pb.directory(parent);
        Map<String, String> env = pb.environment();
        env.put("ZIPAGENT_PLAIN_PROGRESS", "1");
        env.put("NO_COLOR", "1");
        env.put("TMPDIR", getCacheDir().getAbsolutePath());
        env.put("ZIPAGENT_STATE_DIR", new File(getFilesDir(), "state").getAbsolutePath());
        if (!j.restore && j.password != null && !j.password.isEmpty()) {
            env.put("ZIPAGENT_PASSWORD", j.password);
        } else {
            env.remove("ZIPAGENT_PASSWORD");
        }

        final Process p;
        try {
            p = pb.start();
        } catch (IOException e) {
            running = false;
            showResult("error", getString(R.string.failed), "Could not start the engine: " + e.getMessage());
            return;
        }
        proc = p;
        try {
            p.getOutputStream().close();
        } catch (IOException ignored) {
        }

        final StringBuilder stderrBuf = new StringBuilder();
        Thread errReader = new Thread(new Runnable() {
            @Override
            public void run() {
                readStream(p.getErrorStream(), true, myRun, stderrBuf);
            }
        }, "zipagent-stderr");
        Thread outReader = new Thread(new Runnable() {
            @Override
            public void run() {
                readStream(p.getInputStream(), false, myRun, null);
            }
        }, "zipagent-stdout");
        errReader.start();
        outReader.start();

        Thread waiter = new Thread(new Runnable() {
            @Override
            public void run() {
                int exit;
                try {
                    exit = p.waitFor();
                } catch (InterruptedException e) {
                    p.destroyForcibly();
                    exit = -1;
                }
                try {
                    outReader.join();
                } catch (InterruptedException ignored) {
                }
                try {
                    errReader.join();
                } catch (InterruptedException ignored) {
                }
                final int code = exit;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (myRun != runSeq) return;
                        onProcessExit(code, p);
                    }
                });
            }
        }, "zipagent-waiter");
        waiter.start();
    }

    private void readStream(InputStream in, boolean isErr, int myRun, StringBuilder unused) {
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8), 8192);
        try {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith(PROGRESS_PREFIX)) {
                    handleProgressLine(line, myRun);
                } else {
                    final String cleaned = cleanLine(line);
                    if (cleaned.isEmpty()) continue;
                    if (cleaned.toLowerCase(Locale.US).contains("already exist")) {
                        conflictDetected = true;
                    }
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            if (myRun != runSeq) return;
                            appendLog(cleaned);
                        }
                    });
                }
            }
        } catch (IOException ignored) {
        } finally {
            try {
                reader.close();
            } catch (IOException ignored) {
            }
        }
    }

    private String cleanLine(String line) {
        String s = line.replace("\r", "");
        s = s.replaceAll("\u001B\\[[0-9;?]*[ -/]*[@-~]", "");
        s = s.replace("\u001B", "");
        return s;
    }

    private void handleProgressLine(String line, final int myRun) {
        String rest = line.substring(PROGRESS_PREFIX.length());
        String[] parts = rest.split(" ", 3);
        if (parts.length < 3) return;
        long done, total;
        try {
            done = Long.parseLong(parts[0]);
            total = Long.parseLong(parts[1]);
        } catch (NumberFormatException e) {
            return;
        }
        final String prefix = parts[2];
        ui.post(new Runnable() {
            @Override
            public void run() {
                if (myRun != runSeq || !running) return;
                updateProgress(done, total, prefix);
            }
        });
    }

    private void updateProgress(long done, long total, String prefix) {
        if (prefix != null && !prefix.isEmpty()) {
            resultTitle.setText(prefix + "…");
            resultTitle.setTextColor(getColor(R.color.text_primary));
        }
        resultIcon.setVisibility(View.GONE);
        resultDetail.setVisibility(View.GONE);
        if (total > 0) {
            int permille = (int) Math.round(Math.min(1.0, (double) done / (double) total) * 1000.0);
            progressBar.setIndeterminate(false);
            progressBar.setProgress(permille);
            int pct = (int) Math.round(Math.min(100.0, done * 100.0 / total));
            progressPercent.setText(done >= total ? "100%" : pct + "%");
            progressBytes.setText(humanSize(done) + " / " + humanSize(total));
        } else {
            progressBar.setIndeterminate(true);
            progressPercent.setText("");
            progressBytes.setText(humanSize(done));
        }
    }

    private void appendLog(String line) {
        if (logBuffer.length() > 0) logBuffer.append('\n');
        logBuffer.append(line);
        if (logBuffer.length() > MAX_LOG_CHARS) {
            int cut = logBuffer.length() - MAX_LOG_CHARS;
            int nl = logBuffer.indexOf("\n", cut);
            if (nl >= 0) logBuffer.delete(0, nl + 1);
            else logBuffer.delete(0, cut);
        }
        CrashReporter.setRecentLog(logBuffer.toString());
        logText.setText(logBuffer.toString());
        logScroll.post(new Runnable() {
            @Override
            public void run() {
                logScroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    private final Runnable elapsedTicker = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            long ms = SystemClock.elapsedRealtime() - startElapsed;
            elapsedText.setText("Elapsed " + formatDuration(ms));
            ui.postDelayed(this, 1000);
        }
    };

    private void onProcessExit(int code, Process p) {
        if (p != proc) return;
        running = false;
        proc = null;
        ui.removeCallbacks(elapsedTicker);
        long elapsed = SystemClock.elapsedRealtime() - startElapsed;

        if (code == 0) {
            if (job != null && job.restore) {
                successResult("Archive restored", restoreDetail(elapsed));
            } else {
                successResult(getString(R.string.completed), successDetail(elapsed));
            }
            return;
        }
        if (stoppedRequested) {
            String detail = job != null && job.restore
                    ? "Restore was interrupted. Run it again to finish restoring the archive."
                    : "Progress is saved. Run the same extraction again to continue where it left off.";
            showResult("paused", getString(R.string.stopped), detail, elapsed);
            return;
        }
        if (code == 5) {
            askPassword(false);
            return;
        }
        if (code == 130) {
            String detail = job != null && job.restore
                    ? "Restore was interrupted. Run it again to finish restoring the archive."
                    : "Progress is saved. Run the same extraction again to continue where it left off.";
            showResult("paused", getString(R.string.stopped), detail, elapsed);
            return;
        }
        if (code == 6) {
            showResult("warning", "Completed with damaged entries",
                    "Some damaged entries were skipped and saved with a .damaged suffix where anything could be recovered. See the log for the full list.", elapsed);
            return;
        }
        if (code == 3) {
            showResult("error", "Not enough free space",
                    "Free up space on the phone, then run the same extraction again. Progress is saved and it will continue.", elapsed);
            return;
        }
        if (code == 4) {
            showResult("error", "Archive is damaged",
                    "The archive could not be read safely and no files were removed. Check the log for details. You can retry with 'Skip damaged entries' enabled.", elapsed);
            return;
        }
        if (code == 1 && conflictDetected) {
            askConflict();
            return;
        }
        if (code == 1 && job != null && !job.restore && !job.keepArchive && !autoKeepTried
                && logBuffer.indexOf("Run the command again with --keep-archive") >= 0) {
            autoKeepTried = true;
            Job retry = job.copy();
            retry.keepArchive = true;
            appendLog("This archive format cannot be extracted in place. Retrying and keeping the original archive.");
            startJob(retry);
            return;
        }
        if (code != 1) {
            CrashReporter.recordEngineCrash(this, code, logBuffer.toString());
            showResult("error", getString(R.string.failed),
                    "The extraction engine stopped unexpectedly (exit code " + code + "). You can send a crash report to help fix this.", elapsed);
            showPendingCrashReport();
            return;
        }
        if (job != null && job.restore) {
            showResult("error", "Restore failed", "The archive was not changed. See the log for details.", elapsed);
        } else {
            showResult("error", getString(R.string.failed), "The archive was left as safe as the engine could manage. See the log for details. Run the same extraction again to continue or retry.", elapsed);
        }
    }

    private void showPendingCrashReport() {
        if (crashDialogVisible) return;
        final String report = CrashReporter.readPending(this);
        if (report == null || report.trim().isEmpty()) return;
        crashDialogVisible = true;

        final EditText input = new EditText(this);
        input.setText(report);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        input.setTypeface(Typeface.MONOSPACE);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setSingleLine(false);
        input.setHorizontallyScrolling(false);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setTextColor(getColor(R.color.text_primary));
        input.setBackgroundResource(R.drawable.bg_input);
        int pad = dp(12);
        input.setPadding(pad, pad, pad, pad);
        FrameLayout wrap = new FrameLayout(this);
        int outer = dp(20);
        wrap.setPadding(outer, dp(8), outer, dp(4));
        wrap.addView(input, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(320)));
        wrap.setFocusableInTouchMode(true);
        wrap.requestFocus();

        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle("Send crash report?");
        b.setMessage("ZipAgent saved a crash report. You can edit it below. Tap Email report to send it to " + CrashReporter.DEVELOPER_EMAIL + ".");
        b.setView(wrap);
        b.setPositiveButton("Email report", null);
        b.setNeutralButton("Copy", null);
        b.setNegativeButton("Dismiss", (d, w) -> CrashReporter.clearPending(this));
        final AlertDialog dialog = b.create();
        dialog.setOnShowListener(d -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String text = input.getText().toString().trim();
                if (text.isEmpty()) {
                    Toast.makeText(MainActivity.this, "Crash report is empty", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (CrashReporter.email(MainActivity.this, text)) {
                    CrashReporter.clearPending(MainActivity.this);
                    dialog.dismiss();
                } else {
                    Toast.makeText(MainActivity.this, "No email or share app found", Toast.LENGTH_SHORT).show();
                }
            });
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                CrashReporter.copy(MainActivity.this, input.getText().toString());
                CrashReporter.clearPending(MainActivity.this);
                dialog.dismiss();
            });
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        });
        dialog.setOnDismissListener(d -> crashDialogVisible = false);
        dialog.show();
    }

    private String successDetail(long elapsed) {
        String out = findOutputDir();
        StringBuilder sb = new StringBuilder();
        if (out != null && !out.isEmpty()) {
            sb.append("Files are in:\n").append(out);
        } else {
            sb.append("Files are next to the archive.");
        }
        if (logBuffer.indexOf("The archive was kept.") >= 0) {
            sb.append("\nThe archive was kept.");
        } else if (logBuffer.indexOf("The archive was removed.") >= 0) {
            sb.append("\nThe archive was removed as its files were extracted.");
        }
        sb.append("\nFinished in ").append(formatDuration(elapsed)).append('.');
        return sb.toString();
    }

    private String restoreDetail(long elapsed) {
        String out = findPhraseAfter("Extracted files remain in ", ".");
        if (out == null) out = findPhraseAfter("Files are in ", ".");
        StringBuilder sb = new StringBuilder();
        sb.append("The archive is a standard archive again.");
        if (out != null && !out.isEmpty()) {
            sb.append("\nExtracted files remain in:\n").append(out);
        }
        sb.append("\nFinished in ").append(formatDuration(elapsed)).append('.');
        return sb.toString();
    }

    private String findOutputDir() {
        String s = findPhraseAfter("Files are in ", ".");
        if (s != null) return s;
        s = findPhraseAfter("the others are in ", ".");
        if (s != null) return s;
        String text = logBuffer.toString();
        String marker = "Extraction complete:";
        int idx = text.lastIndexOf(marker);
        if (idx >= 0) {
            int lineEnd = text.indexOf('\n', idx);
            String line = lineEnd >= 0 ? text.substring(idx, lineEnd) : text.substring(idx);
            int in = line.indexOf(" in ");
            if (in >= 0) {
                String rest = line.substring(in + 4);
                int end = rest.indexOf(". The archive was");
                if (end >= 0) rest = rest.substring(0, end);
                if (rest.endsWith(".")) rest = rest.substring(0, rest.length() - 1);
                if (!rest.isEmpty()) return rest;
            }
        }
        marker = "Extraction complete except for the damaged entries:";
        idx = text.lastIndexOf(marker);
        if (idx >= 0) {
            int lineEnd = text.indexOf('\n', idx);
            String line = lineEnd >= 0 ? text.substring(idx, lineEnd) : text.substring(idx);
            int in = line.indexOf(" in ");
            if (in >= 0) {
                String rest = line.substring(in + 4);
                int end = rest.indexOf(".");
                if (end >= 0) rest = rest.substring(0, end);
                if (!rest.isEmpty()) return rest;
            }
        }
        s = findPhraseAfter(" into ", ".");
        return s;
    }

    private String findPhraseAfter(String prefix, String terminator) {
        String text = logBuffer.toString();
        int idx = text.lastIndexOf(prefix);
        if (idx < 0) return null;
        int start = idx + prefix.length();
        int end = text.indexOf('\n', start);
        String rest = end >= 0 ? text.substring(start, end) : text.substring(start);
        if (terminator != null && rest.endsWith(terminator)) {
            rest = rest.substring(0, rest.length() - terminator.length());
        }
        rest = rest.trim();
        return rest.isEmpty() ? null : rest;
    }

    private void successResult(String title, String detail) {
        progressBar.setIndeterminate(false);
        progressBar.setProgress(1000);
        progressPercent.setText("100%");
        progressBar.setVisibility(View.GONE);
        showResult("success", title, detail, -1);
    }

    private void showResult(String kind, String title, String detail) {
        long elapsed = startElapsed > 0 ? SystemClock.elapsedRealtime() - startElapsed : 0;
        showResult(kind, title, detail, elapsed);
    }

    private void showResult(String kind, String title, String detail, long elapsed) {
        running = false;
        ui.removeCallbacks(elapsedTicker);
        resultIcon.setVisibility(View.VISIBLE);
        resultDetail.setVisibility(View.VISIBLE);
        resultDetail.setText(detail);
        resultTitle.setText(title);
        if ("success".equals(kind)) {
            resultIcon.setImageResource(R.drawable.ic_check_circle);
            resultIcon.setImageTintList(ColorStateList.valueOf(getColor(R.color.success)));
            resultTitle.setTextColor(getColor(R.color.success));
        } else if ("paused".equals(kind)) {
            resultIcon.setImageResource(R.drawable.ic_refresh);
            resultIcon.setImageTintList(ColorStateList.valueOf(getColor(R.color.accent)));
            resultTitle.setTextColor(getColor(R.color.accent_text));
        } else if ("warning".equals(kind)) {
            resultIcon.setImageResource(R.drawable.ic_error);
            resultIcon.setImageTintList(ColorStateList.valueOf(getColor(R.color.warning_text)));
            resultTitle.setTextColor(getColor(R.color.warning_text));
        } else {
            resultIcon.setImageResource(R.drawable.ic_error);
            resultIcon.setImageTintList(ColorStateList.valueOf(getColor(R.color.error)));
            resultTitle.setTextColor(getColor(R.color.error));
        }
        if (elapsed >= 0) {
            elapsedText.setText(("success".equals(kind) ? "Finished in " : "Stopped after ") + formatDuration(elapsed));
        } else {
            long ms = SystemClock.elapsedRealtime() - startElapsed;
            elapsedText.setText("Finished in " + formatDuration(ms));
        }
        progressBar.setIndeterminate(false);
        stopButton.setText(R.string.done);
        stopButton.setBackgroundResource(R.drawable.bg_button_primary);
        stopButton.setTextColor(getColor(R.color.white));
        stopButton.setEnabled(true);
    }

    private void askPassword(final boolean wrong) {
        final EditText input = new EditText(this);
        input.setBackgroundResource(R.drawable.bg_input);
        input.setHint(R.string.password_hint);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setSingleLine(true);
        input.setTextColor(getColor(R.color.text_primary));
        input.setHintTextColor(getColor(R.color.text_secondary));
        int pad = dp(14);
        input.setPadding(pad, dp(12), pad, dp(12));
        FrameLayout wrap = new FrameLayout(this);
        int outer = dp(24);
        wrap.setPadding(outer, dp(8), outer, dp(4));
        wrap.addView(input, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle(wrong ? "Wrong password" : "Password required");
        b.setMessage(wrong
                ? "That password did not open the archive. Try again."
                : "This archive is encrypted. Enter its password to extract it.");
        b.setView(wrap);
        b.setCancelable(false);
        b.setNegativeButton(R.string.cancel, (d, which) -> showResult("error", "Password required",
                "The archive was not changed. Extract it again and enter the password."));
        b.setPositiveButton(R.string.ok, null);
        final AlertDialog dialog = b.create();
        dialog.setOnShowListener(d -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String pw = input.getText().toString();
                if (pw.isEmpty()) {
                    input.setError("Enter the password");
                    return;
                }
                dialog.dismiss();
                Job retry = job.copy();
                retry.password = pw;
                startJob(retry);
            });
        });
        dialog.show();
    }

    private void askConflict() {
        final boolean hadSkip = job != null && job.skipDamaged;
        String msg = "Some files in the destination already exist.\n\n"
                + "Replace: move the existing files to a backup folder and extract the archive's copies instead.\n\n"
                + "Skip existing: keep the files already there; the archive's copies are discarded.";
        if (hadSkip) {
            msg += "\n\nSkipping damaged entries cannot be combined with replacing or skipping existing files, so it will be turned off for this extraction.";
        }
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle("Files already exist");
        b.setMessage(msg);
        b.setCancelable(false);
        b.setPositiveButton("Replace", (d, which) -> {
            Job retry = job.copy();
            retry.replace = true;
            retry.skipExisting = false;
            if (hadSkip) retry.skipDamaged = false;
            startJob(retry);
        });
        b.setNeutralButton("Skip existing", (d, which) -> {
            Job retry = job.copy();
            retry.skipExisting = true;
            retry.replace = false;
            if (hadSkip) retry.skipDamaged = false;
            startJob(retry);
        });
        b.setNegativeButton(R.string.cancel, (d, which) -> showResult("error", "Extraction cancelled",
                "Existing files were left untouched and the archive was not changed."));
        b.show();
    }

    private void onStopOrDone() {
        if (running) {
            if (stoppedRequested) return;
            new AlertDialog.Builder(this)
                    .setTitle("Stop extraction?")
                    .setMessage("Progress is saved. Run the same extraction again to continue where it left off.")
                    .setNegativeButton("Keep extracting", null)
                    .setPositiveButton(R.string.stop, (d, which) -> stopProcess())
                    .show();
            return;
        }
        closeOverlay();
    }

    private void stopProcess() {
        if (!running || proc == null) return;
        stoppedRequested = true;
        stopButton.setEnabled(false);
        resultTitle.setText(R.string.stopping);
        resultTitle.setTextColor(getColor(R.color.text_primary));
        final Process p = proc;
        p.destroy();
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (proc == p && p.isAlive()) {
                    p.destroyForcibly();
                }
            }
        }, 10000);
    }

    private void closeOverlay() {
        overlayVisible = false;
        extractOverlay.setVisibility(View.GONE);
        running = false;
        stoppedRequested = false;
        job = null;
        if (currentDir != null) loadDir(currentDir);
    }

    @Override
    public void onBackPressed() {
        if (overlayVisible) {
            if (running) {
                onStopOrDone();
            } else {
                closeOverlay();
            }
            return;
        }
        if (currentDir != null && browseRoot != null
                && !currentDir.getAbsolutePath().equals(browseRoot.getAbsolutePath())) {
            navigateUp();
            return;
        }
        super.onBackPressed();
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }
}
