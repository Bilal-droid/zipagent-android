//! Android. The kernel is Linux, so everything not here comes from
//! `linux.rs`; what is here is what bionic or Android's storage does
//! differently.

use std::fs::File;
use std::io;
use std::os::fd::AsRawFd;
use std::path::Path;
use std::time::SystemTime;

pub use super::linux::*;

/// Opens the archive for writing and makes sure no other ZipAgent run has it.
/// The lock is advisory, so it never gets in the way of our own readers.
/// The standard library's `File::try_lock` is unsupported on Android, so
/// this asks for the same `flock` itself.
pub fn open_exclusive(path: &Path) -> io::Result<File> {
    let file = std::fs::OpenOptions::new()
        .read(true)
        .write(true)
        .open(path)?;
    // SAFETY: the descriptor is open for as long as `file` is.
    if unsafe { libc::flock(file.as_raw_fd(), libc::LOCK_EX | libc::LOCK_NB) } == 0 {
        return Ok(file);
    }
    let e = io::Error::last_os_error();
    match e.raw_os_error() {
        Some(libc::EWOULDBLOCK) => Err(io::ErrorKind::WouldBlock.into()),
        // Android's shared storage (FUSE) does not implement flock at all
        // on some devices, returning ENOSYS. The lock is advisory, so a
        // filesystem that cannot hold one still gets the writable file.
        Some(libc::ENOSYS | libc::EOPNOTSUPP | libc::ENOLCK) => Ok(file),
        _ => Err(e),
    }
}

pub use super::unix::android_name_problem as name_problem;

/// Shared storage is a FUSE file system that refuses symbolic links, and
/// they are made last, after the archive is gone, so an archive holding one
/// is refused up front instead.
pub const SYMLINKS: bool = false;

/// The Android app passes a private, writable folder for the extraction
/// records ZipAgent keeps so it can tell its own resume from a planted
/// journal. Without it there is no safe place to keep them.
pub fn state_dir() -> Option<std::path::PathBuf> {
    std::env::var_os("ZIPAGENT_STATE_DIR")
        .filter(|v| !v.is_empty())
        .map(std::path::PathBuf::from)
}

/// Android's shared storage (FUSE) refuses to set a folder's modified time
/// with EACCES/EPERM, and its stored timestamps are not reliable anyway.
/// Extraction has already finished successfully, so keep going without it.
pub fn set_folder_modified(dir: &File, t: SystemTime) -> io::Result<()> {
    match dir.set_modified(t) {
        Ok(()) => Ok(()),
        Err(e)
            if matches!(
                e.raw_os_error(),
                Some(
                    libc::EACCES
                        | libc::EPERM
                        | libc::EOPNOTSUPP
                        | libc::ENOSYS
                        | libc::EINVAL
                        | libc::EROFS
                )
            ) =>
        {
            Ok(())
        }
        Err(e) => Err(e),
    }
}

/// Shared storage is a FUSE file system, where `syncfs` does not reach the
/// disk, so each file is flushed on its own.
pub const SYNC_EACH_FILE: bool = true;

pub fn sync_batch(_output: &Path) -> io::Result<()> {
    Ok(())
}

/// Frees `len` bytes at `offset` without changing the file's length. Returns
/// `Ok(false)` when the filesystem can't, as Android 11's shared storage
/// can't. The kernel zeroes partial blocks at either end and frees the
/// whole ones in between, so the range needs no alignment.
///
/// `fallocate64` rather than `fallocate`, whose `off_t` is 32 bits on 32-bit
/// Android and would stop at 2 GiB.
pub fn punch_hole(file: &File, offset: u64, len: u64) -> io::Result<bool> {
    if len == 0 {
        return Ok(true);
    }
    let (Ok(off), Ok(len)) = (i64::try_from(offset), i64::try_from(len)) else {
        return Err(io::ErrorKind::InvalidInput.into());
    };
    loop {
        let mode = libc::FALLOC_FL_PUNCH_HOLE | libc::FALLOC_FL_KEEP_SIZE;
        // SAFETY: the descriptor is open for as long as `file` is.
        #[cfg(target_os = "android")]
        let r = unsafe { libc::fallocate64(file.as_raw_fd(), mode, off, len) };
        // musl's libc has no fallocate64 wrapper; off_t is 64-bit on the
        // 64-bit targets this build is used for.
        #[cfg(not(target_os = "android"))]
        let r = unsafe { libc::fallocate(file.as_raw_fd(), mode, off, len) };
        if r == 0 {
            return Ok(true);
        }
        let e = io::Error::last_os_error();
        match e.raw_os_error() {
            Some(libc::EINTR) => continue,
            Some(libc::EOPNOTSUPP | libc::ENOSYS | libc::EINVAL) => return Ok(false),
            _ => return Err(e),
        }
    }
}
