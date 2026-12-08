//! Standalone unit-test harness for `src/ds_display_frame.rs`.
//!
//! The module under test is deliberately dependency-free (plain `f32`/`u32`
//! arithmetic, no crate imports), so the *real* source file can be compiled and
//! its own `#[cfg(test)] mod tests` executed without the emulator's native
//! dependencies (`vendor/dynarmic`, `vendor/SDL`, the NDK toolchain), which are
//! not checked out in every worktree. This runs the same expressions the
//! Android and Windows builds use; it is not a reimplementation.
//!
//! Run from the repository root:
//!
//! ```text
//! rustc --edition 2021 --test tools/tests/DsDisplayFrameTest.rs -o target/ds_display_frame_test.exe
//! target/ds_display_frame_test.exe --test-threads=1
//! ```

#[path = "../../src/ds_display_frame.rs"]
mod ds_display_frame;
