package dev.zipagent.android;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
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
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.animation.ValueAnimator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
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
import java.util.ArrayDeque;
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
    private static final String DONATION_URL = "https://buymeacoffee.com/b1lal";
    private static final int MAX_SEARCH_RESULTS = 300;
    private static final int MAX_SEARCH_DIRS = 20000;
    private static final int MAX_INDEX_FILES = 100000;

    private ListView listView;
    private EntryAdapter adapter;
    private final ArrayList<Entry> entries = new ArrayList<>();
    private TextView pathText, statsText, emptyTitle, emptyHint, chipDownload, chipStorage;
    private EditText searchInput;
    private LinearLayout searchBar;
    private View searchAction, searchIcon;
    private LiquidGlassDrawable searchGlass;
    private ValueAnimator searchMorphAnimator;
    private float searchMorph;
    private boolean searchExpanded;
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
    private boolean searchMode;
    private String searchTitle = "";
    private String lastSearchQuery = "";
    private boolean searchTruncated;
    private final Object fileIndexLock = new Object();
    private final ArrayList<File> fileIndex = new ArrayList<>();
    private volatile boolean indexScanning;
    private volatile boolean indexTruncated;
    private volatile boolean searchIndexCancelled;
    private boolean indexStarted;
    private int searchGeneration;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable liveSearchRunnable = new Runnable() {
        @Override
        public void run() {
            String query = searchInput.getText().toString().trim();
            if (query.isEmpty()) {
                if (searchMode) navigateTo(currentDir);
                return;
            }
            if (!storageAllowed) return;
            filterAndShow(query, false);
        }
    };
    private final Runnable indexProgressRunnable = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) return;
            if (searchMode) {
                filterAndShow(lastSearchQuery, false);
            }
        }
    };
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
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LanguageManager.wrap(newBase));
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
        searchInput = (EditText) findViewById(R.id.searchInput);
        searchBar = (LinearLayout) findViewById(R.id.searchBar);
        searchAction = findViewById(R.id.searchAction);
        searchIcon = findViewById(R.id.searchIcon);
        searchGlass = new LiquidGlassDrawable(dp(23), dp(16), getResources().getDisplayMetrics().density);
        searchBar.setBackground(searchGlass);
        searchInput.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                animateSearchBar(hasFocus, true);
                if (hasFocus && storageAllowed) ensureSearchIndex();
            }
        });
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                ui.removeCallbacks(liveSearchRunnable);
                ui.postDelayed(liveSearchRunnable, 120);
            }
        });
        searchBar.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                focusSearchBar();
            }
        });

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
                } else if (searchMode && e.file.getParentFile() != null) {
                    navigateTo(e.file.getParentFile());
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
                if (searchMode) {
                    restartSearch();
                } else {
                    loadDir(currentDir);
                }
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
                else Toast.makeText(MainActivity.this, R.string.download_not_found, Toast.LENGTH_SHORT).show();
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
        searchInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEARCH
                        || (event != null && event.getAction() == KeyEvent.ACTION_DOWN && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                    triggerSearchFromBar();
                    return true;
                }
                return false;
            }
        });
        searchAction.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerSearchFromBar();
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
                    Toast.makeText(this, R.string.settings_permission_toast, Toast.LENGTH_LONG).show();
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
        } else if (searchMode) {
            if (!allowed) navigateTo(appFallbackDir());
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
        } else if (searchMode) {
            updatePathUi(true);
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
            Toast.makeText(this, R.string.folder_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }
        if (isAppDir(abs)) {
            browseRoot = appFallbackDir();
        } else {
            browseRoot = exteralRoot();
        }
        searchMode = false;
        searchTruncated = false;
        currentDir = abs;
        loadDir(abs);
    }

    private void navigateUp() {
        if (searchMode) {
            navigateTo(currentDir);
            return;
        }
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
        searchGeneration++;
        searchMode = false;
        searchTruncated = false;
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
        if (searchMode) {
            pathText.setText(searchTitle);
        } else if (currentDir == null) {
            pathText.setText("");
        } else if (browseRoot != null && isAppDir(currentDir)) {
            String rel = currentDir.getAbsolutePath().substring(browseRoot.getAbsolutePath().length());
            if (rel.startsWith("/")) rel = rel.substring(1);
            String appStorage = getString(R.string.app_storage);
            pathText.setText(rel.isEmpty() ? appStorage : appStorage + " / " + rel.replace("/", " / "));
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
        boolean canUp = searchMode || (currentDir != null && browseRoot != null
                && !currentDir.getAbsolutePath().equals(browseRoot.getAbsolutePath()));
        upButton.setEnabled(canUp);
        upButton.setAlpha(canUp ? 1f : 0.35f);

        int dirs = 0, archives = 0, others = 0;
        for (Entry e : entries) {
            if (e.dir) dirs++;
            else if (e.archive) archives++;
            else others++;
        }
        StringBuilder sb = new StringBuilder();
        if (searchMode) {
            if (indexScanning && entries.isEmpty()) {
                sb.append(getString(R.string.searching_inline));
            } else {
                sb.append(getString(entries.size() == 1 ? R.string.result_count : R.string.results_count, entries.size()));
                if (indexScanning) sb.append(" · ").append(getString(R.string.searching_more));
                if (searchTruncated && !indexScanning) sb.append(" · ").append(getString(R.string.showing_first, MAX_SEARCH_RESULTS));
            }
        } else if (!readable) {
            sb.append(getString(R.string.not_accessible));
        } else if (entries.isEmpty()) {
            sb.append("");
        } else {
            sb.append(getString(dirs == 1 ? R.string.folder_count : R.string.folders_count, dirs));
            sb.append(" · ").append(getString(archives == 1 ? R.string.archive_count : R.string.archives_count, archives));
            if (others > 0) sb.append(" · ").append(getString(others == 1 ? R.string.file_count : R.string.files_count, others));
        }
        statsText.setText(sb.toString());

        boolean empty = entries.isEmpty();
        emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (empty) {
            if (searchMode) {
                if (indexScanning) {
                    emptyTitle.setText(R.string.searching_title);
                    emptyHint.setText(R.string.searching_hint);
                } else if (lastSearchQuery.isEmpty()) {
                    emptyTitle.setText(R.string.no_archives_title);
                    emptyHint.setText(R.string.no_archives_hint);
                } else {
                    emptyTitle.setText(R.string.no_matches_title);
                    emptyHint.setText(R.string.no_matches_hint);
                }
            } else if (!readable) {
                emptyTitle.setText(R.string.folder_unreadable_title);
                emptyHint.setText(R.string.folder_unreadable_hint);
            } else {
                emptyTitle.setText(R.string.empty_folder);
                emptyHint.setText(R.string.empty_folder_hint);
            }
        }
    }

    private void showMoreMenu() {
        PopupMenu popup = new PopupMenu(this, moreButton);
        popup.getMenu().add(0, 1, 0, R.string.refresh);
        popup.getMenu().add(0, 4, 1, getString(R.string.menu_search_files));
        popup.getMenu().add(0, 5, 2, getString(R.string.language_title));
        popup.getMenu().add(0, 2, 3, getString(R.string.about_title));
        popup.getMenu().add(0, 3, 4, getString(R.string.menu_buy_coffee));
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
                } else if (item.getItemId() == 3) {
                    openDonationPage();
                    return true;
                } else if (item.getItemId() == 4) {
                    focusSearchBar();
                    return true;
                } else if (item.getItemId() == 5) {
                    showLanguageDialog();
                    return true;
                }
                return false;
            }
        });
        popup.show();
    }

    private void showLanguageDialog() {
        final String[] codes = LanguageManager.CODES;
        final String current = LanguageManager.getLanguage(this);
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle(R.string.language_title);
        builder.setSingleChoiceItems(LanguageManager.NAMES, LanguageManager.indexOf(current),
                new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        dialog.dismiss();
                        if (!codes[which].equals(LanguageManager.getLanguage(MainActivity.this))) {
                            LanguageManager.setLanguage(MainActivity.this, codes[which]);
                            recreate();
                        }
                    }
                });
        builder.setNegativeButton(R.string.cancel, null);
        builder.show();
    }

    private void openDonationPage() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(DONATION_URL)));
        } catch (Exception e) {
            Toast.makeText(this, R.string.donation_open_error, Toast.LENGTH_SHORT).show();
        }
    }

    private void focusSearchBar() {
        animateSearchBar(true, true);
        searchInput.requestFocus();
        searchInput.setSelection(searchInput.length());
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT);
    }

    private void triggerSearchFromBar() {
        String query = searchInput.getText().toString().trim();
        if (!ensureStorageAccess()) return;
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        searchInput.clearFocus();
        animateSearchBar(false, true);
        ui.removeCallbacks(liveSearchRunnable);
        filterAndShow(query, true);
    }

    private void animateSearchBar(final boolean expanded, boolean animate) {
        if (searchBar == null || searchGlass == null) return;
        float targetMorph = expanded ? 1f : 0f;
        if (searchExpanded == expanded && Math.abs(searchMorph - targetMorph) < 0.001f) return;
        searchExpanded = expanded;
        if (searchMorphAnimator != null) {
            searchMorphAnimator.cancel();
            searchMorphAnimator = null;
        }
        final ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) searchBar.getLayoutParams();
        final float startMorph = searchMorph;
        final int startHeight = lp.height;
        final int startLeft = lp.leftMargin;
        final int startRight = lp.rightMargin;
        final int endHeight = expanded ? dp(58) : dp(46);
        final int endLeft = expanded ? 0 : dp(12);
        final int endRight = expanded ? 0 : dp(12);
        if (!animate) {
            lp.height = endHeight;
            lp.leftMargin = endLeft;
            lp.rightMargin = endRight;
            searchBar.setLayoutParams(lp);
            applySearchMorph(targetMorph);
            return;
        }
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(280);
        animator.setInterpolator(new PathInterpolator(0.2f, 0.9f, 0.15f, 1f));
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                float t = (float) animation.getAnimatedValue();
                lp.height = Math.round(startHeight + (endHeight - startHeight) * t);
                lp.leftMargin = Math.round(startLeft + (endLeft - startLeft) * t);
                lp.rightMargin = Math.round(startRight + (endRight - startRight) * t);
                searchBar.setLayoutParams(lp);
                applySearchMorph(startMorph + (targetMorph - startMorph) * t);
            }
        });
        searchMorphAnimator = animator;
        animator.start();
    }

    private void applySearchMorph(float value) {
        searchMorph = Math.max(0f, Math.min(1f, value));
        searchGlass.setMorph(searchMorph);
        searchBar.invalidateOutline();
        searchBar.setElevation(dp(4) + dp(5) * searchMorph);
        searchAction.setScaleX(1f + 0.06f * searchMorph);
        searchAction.setScaleY(1f + 0.06f * searchMorph);
        searchIcon.setRotation(-8f * searchMorph);
        searchIcon.setScaleX(1f + 0.08f * searchMorph);
        searchIcon.setScaleY(1f + 0.08f * searchMorph);
    }

    private void ensureSearchIndex() {
        synchronized (fileIndexLock) {
            if (indexStarted || searchIndexCancelled || indexScanning) return;
            indexStarted = true;
            indexScanning = true;
            indexTruncated = false;
            fileIndex.clear();
        }
        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                buildSearchIndex();
            }
        }, "ZipAgentSearchIndex");
        worker.setDaemon(true);
        worker.start();
    }

    private void appendIndex(ArrayList<File> batch) {
        if (batch == null || batch.isEmpty()) return;
        synchronized (fileIndexLock) {
            fileIndex.addAll(batch);
        }
    }

    private void buildSearchIndex() {
        final File root = exteralRoot();
        if (root == null || !root.isDirectory() || !root.canRead()) {
            synchronized (fileIndexLock) {
                indexStarted = false;
                indexScanning = false;
            }
            runOnUiThread(indexProgressRunnable);
            return;
        }
        final String skipData = new File(root, "Android/data").getAbsolutePath();
        final String skipObb = new File(root, "Android/obb").getAbsolutePath();
        final ArrayDeque<File> stack = new ArrayDeque<>();
        stack.push(root);
        final ArrayList<File> batch = new ArrayList<>();
        boolean truncated = false;
        boolean stop = false;
        int dirs = 0;
        int totalFiles = 0;
        long lastUiPost = 0;
        while (!stack.isEmpty() && !searchIndexCancelled && !stop) {
            File dir = stack.pop();
            dirs++;
            if (dirs > MAX_SEARCH_DIRS) {
                truncated = true;
                break;
            }
            File[] children;
            try {
                children = dir.listFiles();
            } catch (Exception e) {
                children = null;
            }
            if (children == null) continue;
            ArrayList<File> subdirs = null;
            File download = null;
            for (File f : children) {
                if (searchIndexCancelled) break;
                String name = f.getName();
                if (name.startsWith(".")) continue;
                if (f.isDirectory()) {
                    String path = f.getAbsolutePath();
                    if (path.equals(skipData) || path.equals(skipObb)) continue;
                    if (name.equalsIgnoreCase("Download")) {
                        download = f;
                    } else {
                        if (subdirs == null) subdirs = new ArrayList<>();
                        subdirs.add(f);
                    }
                } else {
                    if (totalFiles >= MAX_INDEX_FILES) {
                        truncated = true;
                        stop = true;
                        break;
                    }
                    batch.add(f);
                    totalFiles++;
                    if (batch.size() >= 500) {
                        appendIndex(batch);
                        batch.clear();
                        long now = SystemClock.elapsedRealtime();
                        if (now - lastUiPost >= 400) {
                            lastUiPost = now;
                            runOnUiThread(indexProgressRunnable);
                        }
                    }
                }
            }
            if (stop) break;
            if (subdirs != null) {
                for (int i = subdirs.size() - 1; i >= 0; i--) {
                    stack.push(subdirs.get(i));
                }
            }
            if (download != null) stack.push(download);
        }
        appendIndex(batch);
        if (!stack.isEmpty() && !searchIndexCancelled && !truncated) truncated = true;
        synchronized (fileIndexLock) {
            indexScanning = false;
            if (truncated) indexTruncated = true;
        }
        runOnUiThread(indexProgressRunnable);
    }

    private void restartSearch() {
        if (!ensureStorageAccess()) return;
        synchronized (fileIndexLock) {
            if (indexScanning) {
                filterAndShow(lastSearchQuery, true);
                return;
            }
            fileIndex.clear();
            indexStarted = false;
            indexTruncated = false;
        }
        ensureSearchIndex();
        filterAndShow(lastSearchQuery, true);
    }

    private void filterAndShow(final String rawQuery, final boolean manual) {
        if (!storageAllowed) return;
        final String query = rawQuery == null ? "" : rawQuery.trim();
        final String needle = query.toLowerCase(Locale.US);
        final boolean archivesOnly = needle.isEmpty();
        lastSearchQuery = query;
        if (manual || !archivesOnly) ensureSearchIndex();
        final int generation = ++searchGeneration;
        final ArrayList<File> snapshot;
        synchronized (fileIndexLock) {
            snapshot = new ArrayList<>(fileIndex);
        }
        if (snapshot.isEmpty()) {
            showSearchResults(new ArrayList<File>(), query, indexTruncated, generation);
            return;
        }
        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                final ArrayList<File> archives = new ArrayList<>();
                final ArrayList<File> others = new ArrayList<>();
                boolean truncated = false;
                for (File f : snapshot) {
                    String name = f.getName();
                    boolean archive = isArchiveName(name);
                    if (archivesOnly && !archive) continue;
                    if (!needle.isEmpty() && !name.toLowerCase(Locale.US).contains(needle)) continue;
                    if (archive) {
                        if (archives.size() < MAX_SEARCH_RESULTS) {
                            archives.add(f);
                        } else {
                            truncated = true;
                            if (archivesOnly) break;
                        }
                    } else {
                        if (others.size() < MAX_SEARCH_RESULTS) {
                            others.add(f);
                        } else {
                            truncated = true;
                        }
                    }
                    if (!archivesOnly && archives.size() >= MAX_SEARCH_RESULTS && others.size() >= MAX_SEARCH_RESULTS) {
                        truncated = true;
                        break;
                    }
                }
                sortFilesByName(archives);
                sortFilesByName(others);
                final ArrayList<File> result = new ArrayList<>();
                for (File f : archives) {
                    if (result.size() >= MAX_SEARCH_RESULTS) break;
                    result.add(f);
                }
                for (File f : others) {
                    if (result.size() >= MAX_SEARCH_RESULTS) {
                        truncated = true;
                        break;
                    }
                    result.add(f);
                }
                final boolean wasTruncated = truncated || indexTruncated;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (generation != searchGeneration) return;
                        showSearchResults(result, query, wasTruncated, generation);
                    }
                });
            }
        }, "ZipAgentSearchFilter");
        worker.setDaemon(true);
        worker.start();
    }

    private static void sortFilesByName(ArrayList<File> files) {
        Collections.sort(files, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                int c = a.getName().compareToIgnoreCase(b.getName());
                if (c != 0) return c;
                return a.getAbsolutePath().compareToIgnoreCase(b.getAbsolutePath());
            }
        });
    }

    private void showSearchResults(ArrayList<File> files, String query, boolean truncated, int generation) {
        if (generation != searchGeneration || isFinishing() || isDestroyed()) return;
        searchMode = true;
        searchTruncated = truncated;
        searchTitle = query.isEmpty() ? getString(R.string.search_all_archives) : getString(R.string.search_prefix, query);
        entries.clear();
        for (File f : files) {
            String name = f.getName();
            Entry e = new Entry();
            e.file = f;
            e.name = name;
            e.dir = false;
            e.archive = isArchiveName(name);
            e.size = f.length();
            e.modified = f.lastModified();
            e.journal = new File(f.getParentFile(), name + ".zipagent").exists();
            e.typeLabel = archiveTypeLabel(name);
            entries.add(e);
        }
        adapter.notifyDataSetChanged();
        updatePathUi(true);
    }

    @Override
    protected void onDestroy() {
        searchIndexCancelled = true;
        searchGeneration++;
        ui.removeCallbacks(liveSearchRunnable);
        ui.removeCallbacks(indexProgressRunnable);
        super.onDestroy();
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
        if (s.endsWith(".exe")) return getString(R.string.self_extracting_zip);
        if (s.endsWith(".gz")) return "GZIP";
        if (s.endsWith(".bz2")) return "BZIP2";
        if (s.endsWith(".xz")) return "XZ";
        if (s.endsWith(".zst")) return "ZST";
        if (s.endsWith(".001")) return getString(R.string.split_archive);
        return getString(R.string.archive);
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
        String base;
        if (e.dir) {
            base = getString(R.string.folder);
        } else {
            String date = dateFormat.format(new Date(e.modified));
            if (e.archive) {
                base = e.typeLabel + " · " + humanSize(e.size) + " · " + date;
                if (e.journal) base += " · " + getString(R.string.resume_available);
            } else {
                base = getString(R.string.file) + " · " + humanSize(e.size) + " · " + date;
            }
        }
        if (searchMode && e.file != null) {
            File parent = e.file.getParentFile();
            if (parent != null) {
                String path = parent.getAbsolutePath();
                String root = exteralRoot().getAbsolutePath();
                if (path.startsWith(root)) path = path.substring(root.length());
                if (path.startsWith("/")) path = path.substring(1);
                if (path.isEmpty()) path = "/";
                return path + " · " + base;
            }
        }
        return base;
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
                    .setTitle(R.string.engine_missing_title)
                    .setMessage(R.string.engine_missing_message)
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
        builder.setTitle(R.string.extraction_options_title);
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
                    error.setText(R.string.free_space_empty_error);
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
                    error.setText(R.string.free_space_range_error);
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
        elapsedText.setText(R.string.elapsed_zero);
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
            showResult("error", getString(R.string.failed), getString(R.string.engine_start_error, e.getMessage()));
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
            elapsedText.setText(getString(R.string.elapsed_label, formatDuration(ms)));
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
                successResult(getString(R.string.archive_restored_title), restoreDetail(elapsed));
            } else {
                successResult(getString(R.string.completed), successDetail(elapsed));
            }
            return;
        }
        if (stoppedRequested) {
            String detail = getString(job != null && job.restore
                    ? R.string.restore_interrupted_detail : R.string.progress_saved_detail);
            showResult("paused", getString(R.string.stopped), detail, elapsed);
            return;
        }
        if (code == 5) {
            askPassword(false);
            return;
        }
        if (code == 130) {
            String detail = getString(job != null && job.restore
                    ? R.string.restore_interrupted_detail : R.string.progress_saved_detail);
            showResult("paused", getString(R.string.stopped), detail, elapsed);
            return;
        }
        if (code == 6) {
            showResult("warning", getString(R.string.completed_damaged_title),
                    getString(R.string.completed_damaged_detail), elapsed);
            return;
        }
        if (code == 3) {
            showResult("error", getString(R.string.not_enough_space_title),
                    getString(R.string.not_enough_space_detail), elapsed);
            return;
        }
        if (code == 4) {
            showResult("error", getString(R.string.archive_damaged_title),
                    getString(R.string.archive_damaged_detail), elapsed);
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
            appendLog(getString(R.string.auto_keep_log));
            startJob(retry);
            return;
        }
        if (code != 1) {
            CrashReporter.recordEngineCrash(this, code, logBuffer.toString());
            showResult("error", getString(R.string.failed),
                    getString(R.string.engine_stopped_error, code), elapsed);
            return;
        }
        if (job != null && job.restore) {
            showResult("error", getString(R.string.restore_failed_title),
                    getString(R.string.restore_failed_detail), elapsed);
        } else {
            showResult("error", getString(R.string.failed), getString(R.string.extraction_failed_detail), elapsed);
        }
    }

    private String successDetail(long elapsed) {
        String out = findOutputDir();
        StringBuilder sb = new StringBuilder();
        if (out != null && !out.isEmpty()) {
            sb.append(getString(R.string.files_are_in, out));
        } else {
            sb.append(getString(R.string.files_next_to_archive));
        }
        if (logBuffer.indexOf("The archive was kept.") >= 0) {
            sb.append("\n").append(getString(R.string.archive_kept));
        } else if (logBuffer.indexOf("The archive was removed.") >= 0) {
            sb.append("\n").append(getString(R.string.archive_removed));
        }
        sb.append("\n").append(getString(R.string.finished_in, formatDuration(elapsed)));
        return sb.toString();
    }

    private String restoreDetail(long elapsed) {
        String out = findPhraseAfter("Extracted files remain in ", ".");
        if (out == null) out = findPhraseAfter("Files are in ", ".");
        StringBuilder sb = new StringBuilder();
        sb.append(getString(R.string.archive_standard_again));
        if (out != null && !out.isEmpty()) {
            sb.append("\n").append(getString(R.string.extracted_files_remain_in, out));
        }
        sb.append("\n").append(getString(R.string.finished_in, formatDuration(elapsed)));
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
            elapsedText.setText(getString("success".equals(kind)
                    ? R.string.finished_in_label : R.string.stopped_after_label, formatDuration(elapsed)));
        } else {
            long ms = SystemClock.elapsedRealtime() - startElapsed;
            elapsedText.setText(getString(R.string.finished_in_label, formatDuration(ms)));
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
        b.setTitle(wrong ? R.string.wrong_password_title : R.string.password_required_title);
        b.setMessage(wrong
                ? R.string.wrong_password_message
                : R.string.password_required_message);
        b.setView(wrap);
        b.setCancelable(false);
        b.setNegativeButton(R.string.cancel, (d, which) -> showResult("error",
                getString(R.string.password_required_title), getString(R.string.password_required_detail)));
        b.setPositiveButton(R.string.ok, null);
        final AlertDialog dialog = b.create();
        dialog.setOnShowListener(d -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String pw = input.getText().toString();
                if (pw.isEmpty()) {
                    input.setError(getString(R.string.enter_password_error));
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
        String msg = getString(R.string.files_exist_message);
        if (hadSkip) {
            msg += "\n\n" + getString(R.string.files_exist_message_skip);
        }
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle(R.string.files_exist_title);
        b.setMessage(msg);
        b.setCancelable(false);
        b.setPositiveButton(R.string.replace_button, (d, which) -> {
            Job retry = job.copy();
            retry.replace = true;
            retry.skipExisting = false;
            if (hadSkip) retry.skipDamaged = false;
            startJob(retry);
        });
        b.setNeutralButton(R.string.skip_existing_button, (d, which) -> {
            Job retry = job.copy();
            retry.skipExisting = true;
            retry.replace = false;
            if (hadSkip) retry.skipDamaged = false;
            startJob(retry);
        });
        b.setNegativeButton(R.string.cancel, (d, which) -> showResult("error",
                getString(R.string.extraction_cancelled_title), getString(R.string.extraction_cancelled_detail)));
        b.show();
    }

    private void onStopOrDone() {
        if (running) {
            if (stoppedRequested) return;
            new AlertDialog.Builder(this)
                    .setTitle(R.string.stop_extraction_title)
                    .setMessage(R.string.stop_extraction_message)
                    .setNegativeButton(R.string.keep_extracting_button, null)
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
        if (searchMode) {
            navigateTo(currentDir);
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
