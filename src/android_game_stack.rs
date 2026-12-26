//! Android's Java thread request is a hint. Some ARM translation layers
//! supply an independent, much smaller native stack to JNI callers.

use std::io;
use std::thread;

pub(crate) const GAME_STACK_BYTES: usize = 16 * 1024 * 1024;

#[cfg(target_os = "android")]
pub(crate) fn current_bytes() -> Option<usize> {
    use ::libc as host_libc;
    let mut attr = std::mem::MaybeUninit::<host_libc::pthread_attr_t>::uninit();
    let mut bytes = 0;
    // SAFETY: query only the calling pthread. On successful initialization,
    // destroy the attributes exactly once, including on a size query error.
    unsafe {
        if host_libc::pthread_getattr_np(host_libc::pthread_self(), attr.as_mut_ptr()) != 0 {
            return None;
        }
        let status = host_libc::pthread_attr_getstacksize(attr.as_ptr(), &mut bytes);
        host_libc::pthread_attr_destroy(attr.as_mut_ptr());
        (status == 0 && bytes != 0).then_some(bytes)
    }
}

/// SDLActivity waits for SDL_main to return before releasing argv and the
/// native library. Keep the call synchronous. Only owned Rust data may move
/// to the worker, which initializes and tears down the entire game itself.
pub(crate) fn run(
    entry_bytes: Option<usize>,
    start: impl FnOnce() -> i32 + Send + 'static,
) -> io::Result<i32> {
    // A failed measurement alone must not move an otherwise working app.
    if !entry_bytes.is_some_and(|bytes| bytes < GAME_STACK_BYTES) {
        return Ok(start());
    }
    let game = thread::Builder::new()
        .name("SDLGame".to_owned())
        .stack_size(GAME_STACK_BYTES)
        .spawn(start)?;
    // Never re-enter the game after an initialization error or panic.
    game.join()
        .map_err(|_| io::Error::other("Android game thread panicked"))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::sync::Arc;

    #[test]
    fn sufficient_or_unknown_keeps_caller() {
        let caller = thread::current().id();
        for n in [None, Some(GAME_STACK_BYTES), Some(GAME_STACK_BYTES + 4096)] {
            assert_eq!(
                run(n, move || {
                    assert_eq!(caller, thread::current().id());
                    17
                })
                .unwrap(),
                17
            );
        }
    }

    #[test]
    fn undersized_native_stack_enters_once_and_joins() {
        for n in [1_055_728, GAME_STACK_BYTES - 1] {
            let caller = thread::current().id();
            let count = Arc::new(AtomicUsize::new(0));
            let guest = count.clone();
            let result = run(Some(n), move || {
                assert_ne!(caller, thread::current().id());
                assert_eq!(thread::current().name(), Some("SDLGame"));
                guest.fetch_add(1, Ordering::SeqCst);
                23
            });
            assert_eq!(result.unwrap(), 23);
            assert_eq!(count.load(Ordering::SeqCst), 1);
        }
    }

    #[test]
    fn worker_failure_never_retries_guest_entry() {
        let count = Arc::new(AtomicUsize::new(0));
        let guest = count.clone();
        assert!(run(Some(1_055_728), move || {
            guest.fetch_add(1, Ordering::SeqCst);
            panic!("deliberate test panic");
        })
        .is_err());
        assert_eq!(count.load(Ordering::SeqCst), 1);
    }
}
