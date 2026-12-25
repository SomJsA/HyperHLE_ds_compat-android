//! R7 automatic full-frame: host hand-off plus the narrow-aspect camera repair.
//!
//! # Why only the narrow case touches guest code
//!
//! Original Dead Space 1.3.34 (ARMv7 slice) derives the camera aspect from the
//! *displayed landscape* extent of `UIScreen.bounds`, and
//! `m3g::Camera::UpdateCachedProjectionTransform` (0x004da868) builds
//! `m00 = cot(fov/2)/aspect`, `m11 = cot(fov/2)`. At or wider than 3:2 that
//! already implements the accepted policy: the displayed vertical field of view
//! (`m11`) is unchanged and only the sides grow (`m00` shrinks). So a wide
//! display needs the guest to *see* the larger extent and nothing else - no
//! breakpoint, no patched instructions.
//!
//! Narrower than 3:2 the original would crop the sides. This module installs one
//! verified breakpoint in `m3g::Camera::SetPerspective` and replays the original
//! `stm sb,{r1,r2,r3}` with a widened fov
//! (`2*atan(tan(fov/2) * 1.5/aspect)`), which keeps the displayed horizontal
//! field of view and reveals world above and below.
//!
//! `CameraController::ScreenToWorldSpace` inverts the same cached projection and
//! `Frustum::Frustum` (0x001a13e4) is built from it, so culling, picking rays
//! and touch mapping follow the projection with no second set of parameters.
//!
//! # Arming rules
//!
//! * Host side ([`prepare`]): Android, `TOUCHHLE_DS_FULLFRAME` not `0`, the exact
//!   `com.ea.deadspace.bv` 1.3.34 bundle, and a real drawable extent. The derived
//!   guest frame replaces the 3:2 one for `Window::screen_size()` and
//!   `UIScreen.bounds` so both agree.
//! * Guest side ([`prime`]): the exported
//!   `__ZN3m3g6Camera14SetPerspectiveEffff` entry point and all ten original
//!   instruction words must match, and the four `CameraController` call sites
//!   must match, before anything is written. Any mismatch leaves the original
//!   path untouched.
//! * The breakpoint is installed **only** for a narrow display. Wide displays
//!   report "original projection already implements the policy" and are never
//!   patched.
#![cfg_attr(not(target_os = "android"), allow(dead_code))]

use crate::{
    cpu::Cpu,
    ds_display_frame::{self, Insets, DEAD_SPACE_BASE_ASPECT},
    mem::{ConstVoidPtr, MutPtr},
    Environment,
};

/// `m3g::Camera::SetPerspective(float,float,float,float)` in the 1.3.34 ARMv7
/// slice (same address as the accepted Windows R6 candidate).
const ENTRY: u32 = 0x004d_a734;
/// `stm sb, {r1, r2, r3}` - the moment fov/aspect/near reach the camera.
const SITE: u32 = 0x004d_a744;
const STORE: u32 = 0xe889_000e;
const BKPT: u32 = 0xe120_0070;

/// Complete original `SetPerspective`:
/// `vldr s0,[sp] ; add sb,r0,#0x16c ; mov ip,#0x32 ; vstr s0,[r0,#0x178] ;
///  stm sb,{r1,r2,r3} ; mov r2,#0 ; str ip,[r0,#0x168] ; strb r2,[r0,#0x1d0] ;
///  vorr d0,d0,d0 ; bx lr`.
const EXPECTED: &[u32] = &[
    0xed9d_0a00,
    0xe280_9f5b,
    0xe3a0_c032,
    0xed80_0a5e,
    STORE,
    0xe3a0_2000,
    0xe580_c168,
    0xe5c0_21d0,
    0xf220_0110,
    0xe12f_ff1e,
];

const SYMBOL: &str = "__ZN3m3g6Camera14SetPerspectiveEffff";

/// The app computes the aspect from integer display extents, so allow for the
/// one-pixel rounding of odd extents.
const ASPECT_TOLERANCE: f32 = 0.01;

/// Original `BL` instructions in `CameraController::ApplyPerspective`, `SetFOV`,
/// `SetAspect` and `SetClip` that call `m3g::Camera::SetPerspective`.
const CAMERA_CONTROLLER_CALLS: [(u32, u32); 4] = [
    (0x0007_a41c, 0xeb11_80c4),
    (0x0007_a458, 0xeb11_80b5),
    (0x0007_a494, 0xeb11_80a6),
    (0x0007_a4d0, 0xeb11_8097),
];

/// Environment switch for the automatic full-frame candidate.
///
/// Android defaults to on (the R7 candidate the user asked for); every other
/// host keeps the original behaviour unless the switch is explicit. `0` always
/// restores the original 3:2 letterboxed presentation.
pub(crate) fn enabled() -> bool {
    match std::env::var("TOUCHHLE_DS_FULLFRAME") {
        Ok(value) => value.trim() != "0",
        Err(_) => cfg!(target_os = "android"),
    }
}

/// What the platform layer measured, before the window exists.
#[derive(Copy, Clone, Debug, PartialEq, Eq)]
pub(crate) struct Frame {
    /// Guest frame in portrait logical points, as `UIScreen.bounds` reports it.
    pub points: (u32, u32),
    /// Real drawable extent in physical pixels, landscape order.
    pub drawable: (u32, u32),
    /// System-reported obstruction inside the drawable, in physical pixels.
    pub insets: Insets,
    /// True when `--screen-size` supplied the frame instead of the drawable.
    pub explicit_points: bool,
}

static FRAME: std::sync::Mutex<Option<Frame>> = std::sync::Mutex::new(None);

fn set_frame(frame: Option<Frame>) {
    if let Ok(mut slot) = FRAME.lock() {
        *slot = frame;
    }
}

/// The agreed guest frame, once [`prepare`] has validated one.
pub(crate) fn frame() -> Option<Frame> {
    FRAME.lock().ok().and_then(|slot| *slot)
}

/// Guest frame in portrait points, for `UIScreen.bounds` and
/// `Window::screen_size`.
pub(crate) fn guest_frame() -> Option<(u32, u32)> {
    frame().map(|frame| frame.points)
}

/// Physical drawable extent in landscape order, for the startup report.
pub(crate) fn drawable() -> Option<(u32, u32)> {
    frame().map(|frame| frame.drawable)
}

/// System-reported safe-area insets in physical pixels.
pub(crate) fn insets() -> Insets {
    frame().map(|frame| frame.insets).unwrap_or(Insets::ZERO)
}

/// Landscape aspect of the effective (safe-area) rectangle.
///
/// This is what host-drawn controls are laid out against. The rendered
/// background still covers the whole drawable, so a sensor cutout never turns
/// into an application-drawn black bar.
pub(crate) fn safe_aspect() -> Option<f32> {
    let frame = frame()?;
    let (_, _, width, height) = frame.insets.safe_rect(frame.drawable.0, frame.drawable.1);
    ds_display_frame::display_aspect(width, height)
}

fn parse_size(spec: &str) -> Option<(u32, u32)> {
    let (width, height) = spec.trim().split_once(['x', 'X'])?;
    let width = width.trim().parse::<u32>().ok()?;
    let height = height.trim().parse::<u32>().ok()?;
    (width > 0 && height > 0).then_some((width, height))
}

/// Validate the switch, the bundle and the measured drawable, then publish the
/// guest frame that the window and `UIScreen` will both report.
///
/// Called from `Environment::new` before `Window::new`, so the window's very
/// first `screen_size()`/`viewport()` already use the real aspect. On any
/// failure the original 3:2 frame is kept.
pub(crate) fn prepare(bundle: &crate::bundle::Bundle, options: &mut crate::options::Options) {
    set_frame(None);
    if !enabled() {
        log!("[DSfullframe] disabled by TOUCHHLE_DS_FULLFRAME=0; keeping the original 3:2 frame");
        return;
    }
    let identifier = bundle.bundle_identifier();
    let version = bundle.bundle_version();
    if identifier != "com.ea.deadspace.bv" || version != "1.3.34" {
        log!(
            "[DSfullframe] {} {} is not the exact original Dead Space 1.3.34; keeping the original 3:2 frame",
            identifier,
            version
        );
        return;
    }
    let drawable = std::env::var("TOUCHHLE_DS_FULLFRAME_DRAWABLE")
        .ok()
        .and_then(|spec| parse_size(&spec));
    let insets = std::env::var("TOUCHHLE_DS_SAFE_INSETS")
        .ok()
        .and_then(|spec| Insets::parse(&spec))
        .unwrap_or(Insets::ZERO);
    if drawable.is_none() && options.host_screen_size.is_none() {
        log!(
            "[DSfullframe] no TOUCHHLE_DS_FULLFRAME_DRAWABLE=WxH and no --screen-size; keeping the original 3:2 frame"
        );
        return;
    }
    let (points, explicit_points) = match options.host_screen_size {
        // An explicit --screen-size is the caller's decision; honour it verbatim.
        Some(size) => (size, true),
        None => {
            let Some(drawable) = drawable else {
                return;
            };
            let Some(points) = ds_display_frame::guest_points_for_drawable(drawable.0, drawable.1)
            else {
                log!(
                    "[DSfullframe] drawable {}x{} is degenerate; keeping the original 3:2 frame",
                    drawable.0,
                    drawable.1
                );
                return;
            };
            (points, false)
        }
    };
    let drawable = drawable.unwrap_or_else(|| {
        let scale = options.scale_hack.get();
        (points.1 * scale, points.0 * scale)
    });
    let guest_aspect = points.1 as f32 / points.0 as f32;
    let display_aspect =
        ds_display_frame::display_aspect(drawable.0, drawable.1).unwrap_or(DEAD_SPACE_BASE_ASPECT);
    options.host_screen_size = Some(points);
    let frame = Frame {
        points,
        drawable,
        insets: insets.clamped(drawable.0, drawable.1),
        explicit_points,
    };
    set_frame(Some(frame));
    let (safe_x, safe_y, safe_w, safe_h) = frame.insets.safe_rect(drawable.0, drawable.1);
    log!(
        "[DSfullframe] auto: drawable={}x{} px guest={}x{} points (portrait) display_aspect={:.4} guest_aspect={:.4} base={:.3} safe={}x{}+{}+{} mode={}",
        drawable.0,
        drawable.1,
        points.0,
        points.1,
        display_aspect,
        guest_aspect,
        DEAD_SPACE_BASE_ASPECT,
        safe_w,
        safe_h,
        safe_x,
        safe_y,
        if display_aspect + 0.0005 < DEAD_SPACE_BASE_ASPECT {
            "narrow (guest camera fov widened)"
        } else {
            "wide (original projection already keeps the vertical field of view)"
        }
    );
    log!(
        "[DSfullframe] insets=({},{},{},{}) px; background renders across the full drawable, host-drawn controls stay inside the safe rect",
        frame.insets.left,
        frame.insets.top,
        frame.insets.right,
        frame.insets.bottom
    );
}

#[derive(Default)]
pub(crate) struct State {
    armed: bool,
    site: u32,
    display_aspect: f32,
    guest_points: (u32, u32),
    corrected: u64,
    unchanged: u64,
}

fn word(env: &Environment, at: u32) -> Option<u32> {
    Some(u32::from_le_bytes(
        env.mem
            .get_bytes_fallible(ConstVoidPtr::from_bits(at), 4)?
            .try_into()
            .ok()?,
    ))
}

/// Pure fingerprint check, so the "every word is load bearing" property can be
/// tested without a guest memory image.
fn fingerprint(entry: Option<u32>, mut read: impl FnMut(u32) -> Option<u32>) -> bool {
    entry == Some(ENTRY)
        && EXPECTED
            .iter()
            .enumerate()
            .all(|(i, value)| read(ENTRY + i as u32 * 4) == Some(*value))
}

fn matches(env: &Environment, entry: Option<u32>) -> bool {
    fingerprint(entry, |at| word(env, at))
}

fn controller_matches(env: &Environment) -> bool {
    CAMERA_CONTROLLER_CALLS
        .iter()
        .all(|&(address, instruction)| word(env, address) == Some(instruction))
}

pub(crate) fn prime(env: &mut Environment) {
    let Some(frame) = frame() else {
        return;
    };
    if env.bundle.bundle_identifier() != "com.ea.deadspace.bv"
        || env.bundle.bundle_version() != "1.3.34"
    {
        echo!("[DSfullframe] unexpected bundle at prime; keeping the original projection");
        return;
    }
    let display_aspect = ds_display_frame::display_aspect(frame.drawable.0, frame.drawable.1)
        .unwrap_or(DEAD_SPACE_BASE_ASPECT);
    if display_aspect + 0.0005 >= DEAD_SPACE_BASE_ASPECT {
        // Nothing to patch: the original projection already preserves the
        // displayed vertical field of view and only adds to the sides.
        echo!(
            "[DSfullframe] display_aspect={:.4} >= base {:.3}; original projection kept (no guest code patched)",
            display_aspect,
            DEAD_SPACE_BASE_ASPECT
        );
        return;
    }
    let entry = env.bins[0].exported_symbols.get(SYMBOL).copied();
    if !matches(env, entry) {
        echo!(
            "[DSfullframe] unknown original SetPerspective; narrow display keeps the original projection"
        );
        return;
    }
    if !controller_matches(env) {
        echo!(
            "[DSfullframe] unknown original camera controller; narrow display keeps the original projection"
        );
        return;
    }
    env.mem.write(MutPtr::<u32>::from_bits(SITE), BKPT);
    env.cpu.invalidate_cache_range(SITE, 4);
    let state = &mut env.framework_state.opengles.ds_full_frame;
    state.armed = true;
    state.site = SITE;
    state.display_aspect = display_aspect;
    state.guest_points = frame.points;
    echo!(
        "[DSfullframe] narrow display armed: guest={}x{} points display_aspect={:.5} base={:.5}",
        frame.points.0,
        frame.points.1,
        display_aspect,
        DEAD_SPACE_BASE_ASPECT
    );
}

pub(crate) fn handle_breakpoint(env: &mut Environment) -> bool {
    let (site, display_aspect) = {
        let state = &env.framework_state.opengles.ds_full_frame;
        if !state.armed || env.cpu.regs()[Cpu::PC] != state.site {
            return false;
        }
        (state.site, state.display_aspect)
    };
    let regs = *env.cpu.regs();
    let original_fov_bits = regs[1];
    let aspect = f32::from_bits(regs[2]);
    let fov = f32::from_bits(original_fov_bits);

    // The original stores fov/aspect/near at [sb], [sb+4], [sb+8]. Never write
    // anything if that register/address relationship does not hold.
    let base = regs[9];
    let expected_base = regs[0].wrapping_add(0x16c);
    let mut stored_fov = original_fov_bits;
    let mut stored_aspect = regs[2];
    let mut corrected = false;
    if base == expected_base && aspect.is_finite() {
        // The controller orders its screen dimensions largest-first. Correct
        // that reciprocal only on the four verified gameplay camera call sites.
        let is_reciprocal = display_aspect < 1.0
            && CAMERA_CONTROLLER_CALLS
                .iter()
                .any(|&(address, _)| regs[Cpu::LR] == address + 4)
            && (aspect - display_aspect.recip()).abs() <= ASPECT_TOLERANCE;
        let effective_aspect = if is_reciprocal {
            display_aspect
        } else {
            aspect
        };
        if (effective_aspect - display_aspect).abs() <= ASPECT_TOLERANCE {
            if let Some(widened) = ds_display_frame::fov_degrees_for_display(
                fov,
                DEAD_SPACE_BASE_ASPECT,
                effective_aspect,
            ) {
                stored_fov = widened.to_bits();
                stored_aspect = effective_aspect.to_bits();
                corrected = true;
            }
        }
    }

    // Replay `stm sb,{r1,r2,r3}` with the corrected fov. r1/other registers keep
    // their original values, so the function's observable register state is
    // unchanged and the constant source object is never written.
    env.mem.write(MutPtr::<u32>::from_bits(base), stored_fov);
    env.mem
        .write(MutPtr::<u32>::from_bits(base + 4), stored_aspect);
    env.mem.write(MutPtr::<u32>::from_bits(base + 8), regs[3]);
    env.cpu.regs_mut()[Cpu::PC] = site + 4;

    let state = &mut env.framework_state.opengles.ds_full_frame;
    if corrected {
        state.corrected = state.corrected.saturating_add(1);
        if state.corrected == 1 || state.corrected % 2000 == 0 {
            echo!(
                "[DSfullframe] fov corrected #{}: {:.3}->{:.3} deg aspect={:.5}->{:.5} guest={}x{}",
                state.corrected,
                fov,
                f32::from_bits(stored_fov),
                aspect,
                f32::from_bits(stored_aspect),
                state.guest_points.0,
                state.guest_points.1
            );
        }
    } else {
        state.unchanged = state.unchanged.saturating_add(1);
        if state.unchanged <= 5 {
            echo!(
                "[DSfullframe] SetPerspective #{} kept: fov={:.4} aspect={:.5} expected={:.5}",
                state.unchanged,
                fov,
                aspect,
                display_aspect
            );
        }
    }
    true
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn exact_original_function_is_required_word_by_word() {
        let words: std::collections::BTreeMap<u32, u32> = EXPECTED
            .iter()
            .enumerate()
            .map(|(i, value)| (ENTRY + i as u32 * 4, *value))
            .collect();
        let read = |at: u32| words.get(&at).copied();
        assert!(fingerprint(Some(ENTRY), read));
        // Every single instruction word is load bearing ...
        for at in words.keys().copied() {
            assert!(
                !fingerprint(Some(ENTRY), |address| {
                    if address == at {
                        words.get(&address).map(|value| value ^ 1)
                    } else {
                        words.get(&address).copied()
                    }
                }),
                "word at {at:#010x} must be load bearing"
            );
        }
        // ... and an unknown, missing or shifted entry point never reads memory
        // and never arms.
        for entry in [None, Some(ENTRY + 1), Some(ENTRY + 4), Some(0)] {
            assert!(!fingerprint(entry, |_| panic!("must not read memory")));
        }
        // The breakpoint address really is the `stm sb,{r1,r2,r3}` store.
        assert_eq!(EXPECTED[((SITE - ENTRY) / 4) as usize], STORE);
        assert_eq!(EXPECTED.len(), 10);
        assert_eq!((ENTRY % 4, SITE % 4), (0, 0));
    }

    #[test]
    fn controller_sites_are_four_distinct_call_instructions() {
        let mut seen = std::collections::BTreeSet::new();
        for (address, instruction) in CAMERA_CONTROLLER_CALLS {
            assert_eq!(address % 4, 0);
            // Every one is a BL (cond=AL, 0xeb).
            assert_eq!(instruction >> 24, 0xeb);
            assert!(seen.insert(address));
        }
        assert_eq!(seen.len(), 4);
    }

    #[test]
    fn size_spec_parser_rejects_degenerate_extents() {
        assert_eq!(parse_size("2400x1080"), Some((2400, 1080)));
        assert_eq!(parse_size(" 1080X2400 "), Some((1080, 2400)));
        for bad in ["", "2400", "2400x", "x1080", "0x1080", "2400x0", "axb"] {
            assert_eq!(parse_size(bad), None, "{bad:?}");
        }
    }
}
