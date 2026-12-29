# ZipAgent for Android

A native Android wrapper for **[ZipAgent 0.1.16](https://github.com/Manan-Khanna05/zipagent)** — an open-source tool that extracts archives *in place*, deleting finished archive data as it goes so large archives do not need double the free space.

> I've got Zip Agent working on Android thanks to AI that let us do it. This app is still in its first version, please wait for updates.

## What's new in 0.1.23

- **10 languages, including Kurdish Sorani:** open **More → Language** and choose English, کوردیی سۆرانی, Kurdî (Kurmancî), العربية, فارسی, Türkçe, Deutsch, Français, Español, or Русский. The whole interface switches immediately — menus, buttons, dialogs, status messages, extraction results and errors — and the app remembers your choice.
- **Built with AI for big archives:** this app was built with AI. It extracts archives *in place* and deletes finished archive data part by part while it works, so unzipping a big ZIP does **not** need twice the free space — only room for the files it keeps.
- **Live search while typing:** matched files appear as you type in the glass search bar, with no popup or waiting; results stream from a cached background index.
- **Automatic crash reports:** crashes and unexpected extraction-engine exits are saved and sent automatically to `mrbons465@gmail.com` through FormSubmit (`formsubmit.co`); failed sends are retried on a later launch. FormSubmit requires a one-time activation click by the recipient before automatic delivery starts.

This repository contains:

| Path | What it is |
| --- | --- |
| `dist/zipagent-android-0.1.23.apk` | **Ready-to-install APK** (arm64-v8a, 13.3 MB) |
| `android-app/` | Source of the Android wrapper (Java, layouts, resources, build scripts, debug keystore) |
| `patches/zipagent-android-support.patch` | Exact diff of the changes made to ZipAgent 0.1.16 for Android |
| Everything else | The patched ZipAgent 0.1.16 Rust source tree (same MIT / Apache-2.0 / UnRAR licenses as upstream) |
| `UPSTREAM_README.md` | The original ZipAgent README before the Android changes |
| `LICENSE.md` | Plain-language summary of the open-source licenses for the wrapper and upstream code |

## Source code and license

**All of the source code is public and free for anyone to use, modify, and improve.**

- `android-app/` has the complete Android wrapper: Java source, layouts, drawables, resources, build scripts, and the debug keystore.
- The rest of the repository has the full patched Rust engine source; `patches/zipagent-android-support.patch` is the exact Android diff on top of upstream ZipAgent 0.1.16.
- Build instructions are in [Building from source](#building-from-source).

The wrapper and all modifications are released under **MIT OR Apache-2.0**, the same licenses as upstream. Optional UnRAR code is under the **UnRAR License**. See [LICENSE.md](LICENSE.md), [LICENSE-MIT](LICENSE-MIT), [LICENSE-APACHE](LICENSE-APACHE), and [LICENSE-UNRAR](LICENSE-UNRAR). Fork it, change it, ship your own version, or open a pull request — improvements are welcome.

---

## Download and install

1. Download the APK: **[`dist/zipagent-android-0.1.23.apk`](dist/zipagent-android-0.1.23.apk)**  
   (or use the [latest release](https://github.com/Bilal-droid/zipagent-android/releases/latest)).
2. SHA-256: `8ab907c6536ed793282e4c5eb8a10d7213cb72254141e0fea38e3085f7d781b1`
3. Open the APK on an Android 8.0+ (API 26+) **arm64** phone and allow installation from unknown sources when Android asks.
4. Open **ZipAgent**, tap **Allow access** and grant **All files access** (Android 11+). The app needs this to read archives and extract next to them.
5. Browse to an archive (starting folder is `Download`), tap it, choose options, tap **Extract**.

The APK is signed with the Android debug key (`android-app/keystore/debug.keystore`), which is fine for sideloading but not for Play Store publishing.

### What the app can do

- **Language menu:** **More → Language** switches the entire UI between 10 languages (English, Kurdish Sorani, Kurdish Kurmanji, Arabic, Persian, Turkish, German, French, Spanish, Russian); the choice is saved and restored on the next launch.
- Browse internal storage; supported archives are detected automatically.
- **Search files:** use the liquid-glass search bar in the header. Type any file name and results update live while you write; leave it empty and tap **Find** to list every supported archive; results show where each file is stored.
- Extract **ZIP, 7z, TAR, gzip, bzip2, xz, zstd and split archives** in place, with a live percentage, byte counter and log.
- Options before extraction:
  - **Password** for encrypted archives (prompted automatically when needed; wrong passwords are reported and retried).
  - **Keep archive** for standard extraction instead of deleting it.
  - **Verify archive before extracting**.
  - **Skip damaged entries** (partial files are saved with a `.damaged` suffix).
  - **Reserved free space** in GB.
  - **Restore partial archive** when an interrupted extraction left a journal.
- **Existing-file conflicts**: if files already exist, the app offers **Replace** (old files are moved to a numbered backup), **Skip existing**, or **Cancel**.
- **Formats that cannot be extracted in place** (for example some `tar.xz` streams) are retried automatically with **Keep archive**.
- **Stop** pauses an extraction after saving progress; running the same extraction again resumes it.
- Result screen shows completion status, output folder, whether the archive was removed or kept, and the full log.
- **Crash reports:** Java crashes and unexpected extraction-engine exits are saved and sent automatically to `mrbons465@gmail.com` (via FormSubmit) with the app version, Android version, device model, stack trace or exit code, and the last extraction log. No dialog or user action is needed; failed sends are retried on a later launch. Requires the Internet permission.

---

## What was changed to make it work on Android

The Android app runs a static Rust-built `zipagent` engine as a native process and talks to it through its normal CLI. The upstream code assumes a desktop filesystem, so these changes were needed:

### 1. Android storage rules for a Linux-musl binary (`android-storage` feature)

| File | Change |
| --- | --- |
| `crates/core/Cargo.toml`, `crates/cli/Cargo.toml` | Added the `android-storage` feature and forwarded it from the `zipagent` binary crate. |
| `crates/core/src/platform/mod.rs` | With `android-storage`, compile the Android platform backend (`android.rs`) instead of the regular Linux one, even though the Rust target is a Linux musl build. |
| `crates/core/src/platform/linux.rs` | Hide the normal Linux `open_exclusive`, `SYMLINKS` and `name_problem` when `android-storage` is active. |
| `crates/core/src/platform/unix.rs` | Hide `SYMLINKS` / `name_problem` under `android-storage`; add `set_folder_modified`. |
| `crates/core/src/platform/android.rs` | Android shared-storage (FUSE) behaviour: treat `flock` returning `ENOSYS` / `EOPNOTSUPP` / `ENOLCK` as OK; tolerate `EINVAL` from hole punching; tolerate folder-mtime failures (`EACCES`, `EPERM`, `EOPNOTSUPP`, `ENOSYS`, `EINVAL`, `EROFS`). `fallocate64` is used on real Android targets and `fallocate` on the musl build. |
| `crates/core/src/platform/android.rs` | **`state_dir()` now reads `ZIPAGENT_STATE_DIR`** instead of always returning `None`, so the app can give the engine a private writable state folder for extraction journals. |
| `crates/core/src/folders.rs`, `unix.rs`, `macos.rs`, `windows.rs` | Folder modification time now goes through `platform::set_folder_modified()` so Android can ignore FUSE permission errors without failing an extraction. |

### 2. Progress reporting and pause handling in the CLI

| File | Change |
| --- | --- |
| `crates/cli/src/main.rs` | Added `PlainProgress`: when `ZIPAGENT_PLAIN_PROGRESS` is set, emits machine-readable lines `\x1eZIPAGENT-PROGRESS <done> <total> <prefix>` on stderr. It reports the starting byte count, throttled updates while extracting, and a **final 100% line on success** (`finish()`), which the app needs to fill its progress overlay. Fixed a borrow/move issue by cloning the progress object. |
| `crates/cli/Cargo.toml` | Enabled the `termination` feature on `ctrlc` so the engine turns `SIGTERM` (from the app's **Stop** button) into the normal pause path and exits with code 130 after saving progress. |

### 3. Android app fixes (`android-app/src/dev/zipagent/android/`)

- **Automatic crash reporting (new in 0.1.19):** `ZipAgentApp` installs `CrashReporter` globally in `attachBaseContext` and calls `retryPending()` on launch. Uncaught Java exceptions are written to `files/pending-crash.txt`; the handler then attempts an HTTPS POST to the FormSubmit AJAX endpoint (`https://formsubmit.co/ajax/mrbons465@gmail.com`) on a worker thread and waits up to 4 seconds before the normal crash handler ends the process. Unexpected engine exit codes are saved with the last extraction log and uploaded asynchronously. Uploads use the new `android.permission.INTERNET` permission and include `Origin`/`Referer` headers required by FormSubmit. `pending-crash.txt` is deleted only after a success response; failed uploads are retried on a later launch with a 30-minute attempt throttle. There is no crash dialog and no email-app intent. FormSubmit requires a one-time activation click by the recipient before it delivers submissions.
- **Language support (new in 0.1.23):** the **More → Language** dialog uses `LanguageManager` with 10 BCP-47 language tags (`en`, `ckb`, `kmr`, `ar`, `fa`, `tr`, `de`, `fr`, `es`, `ru`), single-choice native language names, and a saved preference in SharedPreferences. `MainActivity.attachBaseContext()` wraps the base context with a `LocaleList`-configured context so Android loads the matching `values-*/strings.xml` resources; selecting a language calls `recreate()` to apply it immediately.
- **Live search while typing (new in 0.1.21):** the search bar has a `TextWatcher` with a 120 ms debounce. Focusing the bar starts a background file index (`ZipAgentSearchIndex`); the scanner prioritizes the `Download` folder, skips hidden entries and `Android/data` / `Android/obb`, and appends files in batches of 500 so partial results stream into the list. Matching runs on a snapshot of the cached index in a background thread with a generation counter that discards stale results; archives are listed first, capped at 300 results, 100,000 indexed files, and 20,000 folders. There is no `ProgressDialog` or blocking popup: inline status reads `Searching…` and updates live as files are found. Clearing the query returns to the folder; Refresh rebuilds the index, Back/Up exits search mode, and **More -> Search files** focuses the bar.
- **Search and glass bar (new in 0.1.20):** the header has a frosted `searchBar` drawn by `LiquidGlassDrawable` (translucent gradient, gloss, sheen, animated accent border, rounded elevation outline). Focusing the `searchInput` runs a `ValueAnimator` that grows the bar from 46dp to 58dp, removes its 12dp side margins, changes the corner radius from 23dp to 16dp, shifts the border from white to purple, and scales the Find button. Results show the parent folder path. Tapping an archive opens the extraction dialog; tapping another file opens its folder. An empty query with **Find** lists all archives; a non-empty query matches any file name and sorts archives first.
- **Startup crash fixed:** `extractOverlay` was declared as `FrameLayout` while the layout is a `LinearLayout`, causing a `ClassCastException` at `onCreate()`. The field and cast are now `LinearLayout`.
- **State directory:** sets `ZIPAGENT_STATE_DIR` to the app's private `files/state` folder.
- **Auto keep-archive retry:** if extraction fails with exit code 1 and the log contains `Run the command again with --keep-archive` (e.g. `tar.xz`), the app retries once with `--keep-archive` and tells the user in the log.
- **Conflict dialog:** watches stderr for `already exist`, then shows **Replace / Skip existing / Cancel** and reruns with `--replace` or `--skip-existing`.
- **Password retry:** exit code 5 opens the password dialog (`Password required` first, then `Wrong password`), rerunning the job with `ZIPAGENT_PASSWORD`.
- **100% result:** `successResult()` always sets the progress bar and label to 100% after a successful extraction.
- **Progress parsing:** reads the `ZIPAGENT-PROGRESS` protocol lines and updates the overlay without blocking the UI.
- **Pause/resume/restore:** exit codes 130 and `Stop` show the "paused, run again to continue" screen; existing `.zipagent` journals enable the **Restore partial archive** checkbox.

### 4. Build fixes

| File | Change |
| --- | --- |
| `android-app/build.sh` | Uses environment-overridable paths (source tree, Android SDK, build tools, Java, keystore, optional `QEMU`/`LD_PRELOAD_FIX` for an arm64-hosted build rig). |
| `android-app/build.sh` | **`zipalign` fix:** must be `zipalign -f -P 16 4 in.apk out.apk`; the original script passed incompatible flags, so the aligned APK was rejected by `apksigner`. |
| `android-app/package.py` | Custom packaging step: takes the `aapt2` APK, adds `classes.dex` and stores the engine as `lib/arm64-v8a/libzipagent.so` uncompressed with mode 755, so Android extracts and executes it as a native library. |

### Build note: hardlinked cargo binary on proot

On the proot-on-phone build rig used for this release, the final `target/release/zipagent` was a hard link (`nlink > 1`) that could not be opened through the FUSE bind mount (`ENOENT`). The final `rustc` command from `cargo build -v` was rerun with `--out-dir /root/work/engine-out` to produce a regular (`nlink = 1`) binary, and that binary was passed to `build.sh` as `ENGINE=...`. This is a build-environment quirk, not a source change; a normal desktop build produces a working binary directly.

The exact source changes are also available as a patch: [`patches/zipagent-android-support.patch`](patches/zipagent-android-support.patch).

---

## Building from source

Requirements:

- Rust stable with the `aarch64-unknown-linux-musl` target (or a Linux environment capable of producing a static arm64 binary).
- Android SDK with build-tools (contains `aapt2`, `zipalign`, `d8.jar`, `apksigner.jar`) and platform `android-36` (`android.jar`).
- JDK 17+ (`javac`, `java`) and Python 3.
- On an arm64 Linux host using x86 Android build-tools, set `QEMU="qemu-x86_64 -L /path/to/x86root"`.
- On musl-based hosts running x86 JDK tools, set `LD_PRELOAD_FIX=/path/to/fixexec.so`.

```sh
# 1. Build the patched engine (android-storage feature required)
cargo build --release -p zipagent --features android-storage

# 2. Build the APK
cd android-app
ANDROID_SDK=/path/to/Android/Sdk ./build.sh app
```

Useful overrides: `ZIPAGENT_SRC`, `BUILD_TOOLS`, `ANDROID_JAR`, `JAVA`, `JAVAC`, `ENGINE`, `KEYSTORE`, `QEMU`, `LD_PRELOAD_FIX`, `VERSION_CODE`, `VERSION_NAME`. See the header of `android-app/build.sh`.

---

## Credits and license

- **ZipAgent** by Manan Khanna — <https://github.com/Manan-Khanna05/zipagent> (version 0.1.16), licensed under **MIT OR Apache-2.0**; optional UnRAR code under the **UnRAR license**. The original license files (`LICENSE-MIT`, `LICENSE-APACHE`, `LICENSE-UNRAR`) are kept in this repository.
- This repository is a community Android port/wrapper. It is **not** affiliated with or endorsed by the upstream author.
- All modifications in this repository remain under the same upstream licenses.
