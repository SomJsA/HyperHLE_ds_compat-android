//! R7 automatic full-frame display policy.
//!
//! This module is deliberately free of platform APIs and of any state, so the
//! same expressions can be exercised by a standalone `rustc --test` harness
//! without the emulator's native dependencies (see
//! `tools/tests/DsDisplayFrameTest.rs`).
//!
//! Contract (shared with the Windows R6 candidate, see
//! `dev-docs/PC-ARBITRARY-ASPECT.md` and `D:/DeadSpaceR6/report/r7-display-20261208/`):
//!
//! * The only geometric input is the **real** drawable / effective viewport in
//!   physical pixels. Device names, aspect buckets and logical point sizes never
//!   enter these functions; everything is a continuous function of the aspect.
//! * `DEAD_SPACE_BASE_ASPECT` (1.5) is the original 1.3.34 panel: 480x320
//!   landscape. The guest keeps that art, so:
//!   - at or wider than 1.5 the original projection already shows more to the
//!     sides (`m00 = cot(fov/2)/aspect` shrinks while `m11` stays put), so the
//!     displayed vertical field of view is preserved with no guest patch at all;
//!   - narrower than 1.5 the original would *crop* the sides, so the guest fov
//!     must be widened by `2*atan(tan(fov/2) * base/aspect)`, which keeps the
//!     displayed horizontal field of view and adds world above and below.
//! * Integer render scale only changes pixel density. It must not enter
//!   [`fov_degrees_for_display`] or [`guest_points_for_drawable`].
//!
//! What the platform layer owns:
//!
//! * the real SDL surface / drawable and its live recreation on rotation,
//!   resize, split view or fold;
//! * the safe-area insets reported by the system and the resulting effective
//!   rectangle;
//! * mapping window coordinates into the guest frame (`Window::viewport()`
//!   plus the existing rotation matrix);
//! * placing host-drawn controls inside the safe rectangle while the rendered
//!   background keeps reaching the physical edge.

/// Original Dead Space 1.3.34 displayed panel: 480x320 landscape = 3:2.
pub const DEAD_SPACE_BASE_ASPECT: f32 = 1.5;

/// Logical points across the *short* side of the original panel.
///
/// The guest frame keeps this extent so the absolute size of guest UI (menus,
/// HUD, tutorial text) stays exactly what the original 3:2 layout produced;
/// only the long side grows with the real display aspect.
pub const BASE_SHORT_SIDE_POINTS: u32 = 320;

/// Upper bound for a derived logical extent. A display far beyond 8:1 is not a
/// supported shape and is almost certainly a bogus reported size.
pub const MAX_LONG_SIDE_POINTS: u32 = BASE_SHORT_SIDE_POINTS * 8;

/// Aspect ratio of a rectangle. `None` for degenerate or non-finite extents, in
/// which case the caller must keep the original path.
pub fn display_aspect(width: u32, height: u32) -> Option<f32> {
    if width == 0 || height == 0 {
        return None;
    }
    let aspect = width as f32 / height as f32;
    aspect.is_finite().then_some(aspect)
}

/// The vertical field of view, in degrees, that the guest projection should use
/// for a displayed aspect ratio.
///
/// Returns `None` when the original fov must be kept, which is the case at or
/// wider than `base_aspect` (the original already widens horizontally) and for
/// every invalid input. Returns `Some(widened)` only for displays narrower than
/// `base_aspect`, where the original would otherwise crop the sides.
pub fn fov_degrees_for_display(
    original_fov_deg: f32,
    base_aspect: f32,
    display_aspect: f32,
) -> Option<f32> {
    if !original_fov_deg.is_finite()
        || original_fov_deg <= 0.0
        || !base_aspect.is_finite()
        || base_aspect <= 0.0
        || !display_aspect.is_finite()
        || display_aspect <= 0.0
    {
        return None;
    }
    if display_aspect >= base_aspect - 0.0005 {
        return None;
    }
    let tan_half = (original_fov_deg.to_radians() * 0.5).tan();
    if !tan_half.is_finite() || tan_half <= 0.0 {
        return None;
    }
    let widened = 2.0
        * (tan_half * (base_aspect / display_aspect))
            .atan()
            .to_degrees();
    if widened.is_finite() && widened > original_fov_deg && widened < 170.0 {
        Some(widened)
    } else {
        None
    }
}

/// Guest frame in logical points for a landscape drawable of `drawable_w` x
/// `drawable_h` physical pixels, as `(portrait_width, portrait_height)`.
///
/// `UIScreen.bounds` reports portrait points, and the displayed landscape frame
/// is that rectangle rotated by 90 degrees, so the returned pair is portrait
/// ordered and `height / width` is the displayed landscape aspect.
///
/// The short side is pinned to [`BASE_SHORT_SIDE_POINTS`]; the long side is
/// `round(short * aspect)`. That keeps every guest UI element at its original
/// physical size while extending the frame in the direction the aspect policy
/// preserves. `None` means "keep the original 3:2 frame".
pub fn guest_points_for_drawable(drawable_w: u32, drawable_h: u32) -> Option<(u32, u32)> {
    let aspect = display_aspect(drawable_w, drawable_h)?;
    let landscape_aspect = aspect.max(aspect.recip());
    if !landscape_aspect.is_finite() || landscape_aspect <= 0.0 {
        return None;
    }
    let long = (BASE_SHORT_SIDE_POINTS as f32 * landscape_aspect).round();
    if !long.is_finite() {
        return None;
    }
    let long = (long as u32).clamp(BASE_SHORT_SIDE_POINTS, MAX_LONG_SIDE_POINTS);
    Some((BASE_SHORT_SIDE_POINTS, long))
}

/// Fit the guest frame `app_w` x `app_h` into a `screen_w` x `screen_h`
/// drawable, returning `(x, y, width, height)`.
///
/// When the two aspects already agree this is the whole drawable at the origin,
/// which is the R7 full-frame case: no application-drawn bars, no stretch and no
/// crop. When they disagree (an unexpected window resize, split view or a
/// surface that came back with a different shape) the frame is scaled uniformly
/// and centred, which is the only non-distorting fallback.
pub fn fit_viewport(app_w: u32, app_h: u32, screen_w: u32, screen_h: u32) -> (u32, u32, u32, u32) {
    if app_w == 0 || app_h == 0 || screen_w == 0 || screen_h == 0 {
        return (0, 0, screen_w, screen_h);
    }
    let app_aspect = app_w as f32 / app_h as f32;
    let screen_aspect = screen_w as f32 / screen_h as f32;
    if !app_aspect.is_finite() || !screen_aspect.is_finite() {
        return (0, 0, screen_w, screen_h);
    }
    // The guest frame is an integer rounding of the real aspect (the long side
    // is `round(short * aspect)`), so the two can differ by well under a tenth of
    // a percent. Snapping that case to the whole drawable is what makes the
    // full-frame promise exact: no one-pixel application bar at an edge. A real
    // mismatch (a window resize, split view, or a surface that came back with a
    // different shape) is orders of magnitude larger and still letterboxes.
    const ASPECT_SNAP_TOLERANCE: f32 = 0.002;
    if (app_aspect - screen_aspect).abs() <= ASPECT_SNAP_TOLERANCE * screen_aspect.max(1.0) {
        return (0, 0, screen_w, screen_h);
    }
    let (scaled_width, scaled_height) = if app_aspect < screen_aspect {
        (
            ((screen_h as f32 * app_aspect).round() as u32).min(screen_w),
            screen_h,
        )
    } else {
        (
            screen_w,
            ((screen_w as f32 / app_aspect).round() as u32).min(screen_h),
        )
    };
    let scaled_width = scaled_width.max(1);
    let scaled_height = scaled_height.max(1);
    (
        screen_w.saturating_sub(scaled_width) / 2,
        screen_h.saturating_sub(scaled_height) / 2,
        scaled_width,
        scaled_height,
    )
}

/// System-reported obstruction around the drawable, in physical pixels.
///
/// Only the platform may produce these values: Android reports them through
/// `WindowInsets` (display cutout, bars, hinge, and on API 30+ the combined
/// system-bar/cutout type). Nothing here infers a notch from a device name.
#[derive(Copy, Clone, Debug, Default, PartialEq, Eq)]
pub struct Insets {
    pub left: u32,
    pub top: u32,
    pub right: u32,
    pub bottom: u32,
}

impl Insets {
    pub const ZERO: Insets = Insets {
        left: 0,
        top: 0,
        right: 0,
        bottom: 0,
    };

    /// Parse the compact `left,top,right,bottom` form used by the launcher's
    /// environment hand-off. Values are physical pixels; unknown or malformed
    /// input yields `None` so the caller keeps the un-obstructed drawable
    /// instead of guessing.
    pub fn parse(spec: &str) -> Option<Insets> {
        let mut values = [0u32; 4];
        let mut count = 0;
        for part in spec.split(',') {
            if count == 4 {
                return None;
            }
            values[count] = part.trim().parse::<u32>().ok()?;
            count += 1;
        }
        if count != 4 {
            return None;
        }
        Some(Insets {
            left: values[0],
            top: values[1],
            right: values[2],
            bottom: values[3],
        })
    }

    pub fn is_zero(self) -> bool {
        self == Insets::ZERO
    }

    /// Clamp the insets so the remaining safe rectangle keeps at least one
    /// pixel. A display that reports an obviously bogus inset (larger than the
    /// drawable, e.g. during a rotation hand-off) must never collapse the
    /// control region to nothing, and must never be turned into a black bar:
    /// the caller still renders the background across the whole drawable.
    pub fn clamped(self, width: u32, height: u32) -> Insets {
        if width == 0 || height == 0 {
            return Insets::ZERO;
        }
        let horizontal_budget = width.saturating_sub(1);
        let vertical_budget = height.saturating_sub(1);
        let mut left = self.left.min(horizontal_budget);
        let mut right = self.right.min(horizontal_budget.saturating_sub(left));
        if left + right >= width {
            left = horizontal_budget;
            right = 0;
        }
        let mut top = self.top.min(vertical_budget);
        let mut bottom = self.bottom.min(vertical_budget.saturating_sub(top));
        if top + bottom >= height {
            top = vertical_budget;
            bottom = 0;
        }
        Insets {
            left,
            top,
            right,
            bottom,
        }
    }

    /// The drawable rectangle that host-drawn controls must stay inside, as
    /// `(x, y, width, height)`. The rendered background is *not* limited to
    /// this rectangle.
    pub fn safe_rect(self, width: u32, height: u32) -> (u32, u32, u32, u32) {
        let clamped = self.clamped(width, height);
        (
            clamped.left,
            clamped.top,
            width
                .saturating_sub(clamped.left)
                .saturating_sub(clamped.right)
                .max(1),
            height
                .saturating_sub(clamped.top)
                .saturating_sub(clamped.bottom)
                .max(1),
        )
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn m00(fov_deg: f32, aspect: f32) -> f32 {
        (fov_deg.to_radians() * 0.5).tan().recip() / aspect
    }

    fn m11(fov_deg: f32) -> f32 {
        (fov_deg.to_radians() * 0.5).tan().recip()
    }

    #[test]
    fn wide_displays_keep_the_original_fov() {
        for aspect in [1.5, 1.5 + 1e-6, 1.6, 1.7778, 1.95, 2.0, 2.2222, 2.3333, 3.0] {
            assert!(
                fov_degrees_for_display(55.0, DEAD_SPACE_BASE_ASPECT, aspect).is_none(),
                "{aspect}"
            );
        }
    }

    #[test]
    fn narrow_displays_preserve_horizontal_fov_and_extend_vertically() {
        for aspect in [1.4549, 1.4, 4.0 / 3.0, 1.25, 1.0, 0.75, 0.5] {
            let widened = fov_degrees_for_display(55.0, DEAD_SPACE_BASE_ASPECT, aspect)
                .expect("narrow display must be corrected");
            assert!(widened > 55.0, "{aspect}: {widened}");
            // The displayed horizontal extent stays at its 3:2 value ...
            assert!(
                (m00(widened, aspect) - m00(55.0, DEAD_SPACE_BASE_ASPECT)).abs() < 1e-4,
                "{aspect}"
            );
            // ... and the displayed vertical extent grows by base/aspect, so
            // cot(fov/2) == m11 shrinks by aspect/base.
            assert!(
                (m11(widened) - m11(55.0) * aspect / DEAD_SPACE_BASE_ASPECT).abs() < 1e-4,
                "{aspect}"
            );
        }
    }

    #[test]
    fn policy_is_continuous_around_the_base_aspect() {
        let base = DEAD_SPACE_BASE_ASPECT;
        let mut previous = f32::INFINITY;
        for eps in [0.02f32, 0.01, 0.005, 0.002, 0.001] {
            let widened = fov_degrees_for_display(55.0, base, base - eps).unwrap();
            let delta = widened - 55.0;
            assert!(delta > 0.0, "eps={eps} delta={delta}");
            assert!(
                delta < previous,
                "eps={eps} delta={delta} previous={previous}"
            );
            let slope = delta / eps;
            assert!((25.0..40.0).contains(&slope), "eps={eps} slope={slope}");
            previous = delta;
        }
        assert!(fov_degrees_for_display(55.0, base, base).is_none());
        assert!(fov_degrees_for_display(55.0, base, base + 0.002).is_none());
    }

    #[test]
    fn degenerate_inputs_keep_the_original_projection() {
        assert_eq!(display_aspect(0, 640), None);
        assert_eq!(display_aspect(640, 0), None);
        assert_eq!(display_aspect(640, 640), Some(1.0));
        for (fov, aspect) in [
            (f32::NAN, 1.0),
            (f32::INFINITY, 1.0),
            (0.0, 1.0),
            (-1.0, 1.0),
            (55.0, 0.0),
            (55.0, f32::NAN),
            (55.0, -0.5),
        ] {
            assert!(fov_degrees_for_display(fov, DEAD_SPACE_BASE_ASPECT, aspect).is_none());
        }
    }

    #[test]
    fn guest_frame_keeps_the_short_side_and_follows_the_drawable_aspect() {
        // Exact original 3:2 panel: unchanged portrait logical size.
        assert_eq!(guest_points_for_drawable(960, 640), Some((320, 480)));
        // Common Android shapes.
        assert_eq!(guest_points_for_drawable(2400, 1080), Some((320, 711)));
        assert_eq!(guest_points_for_drawable(1920, 1080), Some((320, 569)));
        assert_eq!(guest_points_for_drawable(2560, 1600), Some((320, 512)));
        assert_eq!(guest_points_for_drawable(2048, 1536), Some((320, 427)));
        // Duo-class 2034x1398 folded/continuous area is narrower than 3:2.
        assert_eq!(guest_points_for_drawable(2034, 1398), Some((320, 466)));
        // A square display is the narrow extreme of the same rule.
        assert_eq!(guest_points_for_drawable(640, 640), Some((320, 320)));
        assert_eq!(guest_points_for_drawable(1080, 1080), Some((320, 320)));
        // Landscape and portrait pixel orders must agree.
        assert_eq!(
            guest_points_for_drawable(1080, 2400),
            guest_points_for_drawable(2400, 1080)
        );
        // Degenerate drawables keep the original frame.
        assert_eq!(guest_points_for_drawable(0, 1080), None);
        assert_eq!(guest_points_for_drawable(2400, 0), None);
        // Absurd extents are clamped, never multiplied into the frame.
        assert_eq!(
            guest_points_for_drawable(64_000, 720),
            Some((320, MAX_LONG_SIDE_POINTS))
        );
    }

    #[test]
    fn derived_guest_frame_matches_the_drawable_aspect_within_rounding() {
        for (w, h) in [
            (2400u32, 1080u32),
            (2340, 1080),
            (1920, 1080),
            (2048, 1536),
            (2560, 1600),
            (1088, 1080),
            (2034, 1398),
            (1024, 768),
        ] {
            let (pw, ph) = guest_points_for_drawable(w, h).unwrap();
            let guest_aspect = ph as f32 / pw as f32;
            let drawable_aspect = (w as f32 / h as f32).max(h as f32 / w as f32);
            assert!(
                (guest_aspect - drawable_aspect).abs() <= 0.002,
                "{w}x{h}: guest {pw}x{ph} -> {guest_aspect} vs {drawable_aspect}"
            );
            // The full-frame present must therefore fill the drawable with at
            // most a single rounding pixel of slack.
            let (x, y, vw, vh) = fit_viewport(ph * 4, pw * 4, w, h);
            assert_eq!((x, y), (0, 0), "{w}x{h}");
            assert!(vw + 1 >= w && vh + 1 >= h, "{w}x{h} viewport {vw}x{vh}");
            assert!(vw <= w && vh <= h, "{w}x{h} viewport {vw}x{vh}");
        }
    }

    #[test]
    fn fit_viewport_is_exact_when_the_aspects_agree() {
        for (w, h) in [
            (960u32, 640u32),
            (2400, 1080),
            (1920, 1080),
            (2048, 1536),
            (1398, 2034),
            (640, 640),
        ] {
            assert_eq!(fit_viewport(w, h, w, h), (0, 0, w, h), "{w}x{h}");
            // Same aspect, different pixel count: still the whole drawable.
            assert_eq!(fit_viewport(w * 2, h * 2, w, h), (0, 0, w, h), "{w}x{h}");
        }
    }

    #[test]
    fn fit_viewport_only_letterboxes_on_an_aspect_mismatch() {
        // 3:2 guest frame in a 20:9 drawable: pillarbox, centred, no stretch.
        let (x, y, w, h) = fit_viewport(960, 640, 2400, 1080);
        assert_eq!((y, h), (0, 1080));
        assert_eq!(w, 1620);
        assert_eq!(x, 390);
        // 3:2 guest frame in a 4:3 drawable: bands above and below, centred.
        let (x, y, w, h) = fit_viewport(960, 640, 1024, 768);
        assert_eq!(x, 0);
        assert_eq!(w, 1024);
        assert_eq!(h, 683);
        assert_eq!(y, 42);
        // An ultra-wide guest frame in a 4:3 drawable: same rule.
        let (x, y, w, h) = fit_viewport(2400, 1080, 1024, 768);
        assert_eq!((x, w), (0, 1024));
        assert_eq!(h, 461);
        assert_eq!(y, 153);
        // Reported aspect always matches the guest frame, so hit testing and the
        // presented image can never disagree.
        for (aw, ah, sw, sh) in [
            (960u32, 640u32, 2400u32, 1080u32),
            (960, 640, 1024, 768),
            (2400, 1080, 1024, 768),
            (1280, 960, 1000, 1000),
        ] {
            let (_, _, w, h) = fit_viewport(aw, ah, sw, sh);
            assert!(
                (w as f32 / h as f32 - aw as f32 / ah as f32).abs() < 0.005,
                "{aw}x{ah} in {sw}x{sh} -> {w}x{h}"
            );
        }
    }

    #[test]
    fn fit_viewport_snaps_rounding_to_the_whole_drawable() {
        // The derived guest frame is a rounded aspect; the presentation must
        // fill the drawable exactly rather than leave a one-pixel bar.
        for (w, h) in [
            (2400u32, 1080u32),
            (2048, 1536),
            (2560, 1600),
            (2034, 1398),
            (1024, 768),
            (2340, 1080),
        ] {
            let (pw, ph) = guest_points_for_drawable(w, h).unwrap();
            for scale in [1u32, 2, 3, 4, 6, 8] {
                assert_eq!(
                    fit_viewport(ph * scale, pw * scale, w, h),
                    (0, 0, w, h),
                    "{w}x{h} at {scale}x"
                );
            }
        }
        // A genuine mismatch is far outside the rounding tolerance.
        assert_eq!(fit_viewport(960, 640, 1024, 768), (0, 42, 1024, 683));
    }

    #[test]
    fn fit_viewport_never_leaves_the_drawable() {
        for (aw, ah) in [(960u32, 640u32), (1422, 640), (640, 640), (853, 640)] {
            for (sw, sh) in [(2400u32, 1080u32), (1080, 2400), (1000, 1000), (1, 1)] {
                let (x, y, w, h) = fit_viewport(aw, ah, sw, sh);
                assert!(x + w <= sw, "{aw}x{ah} in {sw}x{sh}");
                assert!(y + h <= sh, "{aw}x{ah} in {sw}x{sh}");
                assert!(w >= 1 && h >= 1, "{aw}x{ah} in {sw}x{sh}");
            }
        }
        // Degenerate input is passed through rather than panicking.
        assert_eq!(fit_viewport(0, 0, 2400, 1080), (0, 0, 2400, 1080));
        assert_eq!(fit_viewport(960, 640, 0, 0), (0, 0, 0, 0));
    }

    #[test]
    fn insets_parse_and_reject_malformed_input() {
        assert_eq!(
            Insets::parse("34,0,0,12"),
            Some(Insets {
                left: 34,
                top: 0,
                right: 0,
                bottom: 12
            })
        );
        assert_eq!(
            Insets::parse(" 1 , 2 , 3 , 4 ").map(|i| i.left + i.bottom),
            Some(5)
        );
        for bad in ["", "1,2,3", "1,2,3,4,5", "1,2,3,x", "-1,0,0,0", "1,2,3,4.5"] {
            assert_eq!(Insets::parse(bad), None, "{bad:?}");
        }
        assert!(Insets::ZERO.is_zero());
    }

    #[test]
    fn safe_rect_excludes_insets_but_never_collapses() {
        // Full drawable with no obstruction.
        assert_eq!(Insets::ZERO.safe_rect(2400, 1080), (0, 0, 2400, 1080));
        // Notch on the left short edge in landscape.
        assert_eq!(
            Insets {
                left: 96,
                ..Insets::ZERO
            }
            .safe_rect(2400, 1080),
            (96, 0, 2304, 1080)
        );
        // Bars on both short edges, as reported while bars are visible.
        assert_eq!(
            Insets {
                left: 40,
                right: 40,
                bottom: 24,
                ..Insets::ZERO
            }
            .safe_rect(2400, 1080),
            (40, 0, 2320, 1056)
        );
        // A bogus hand-off (insets larger than the drawable) must not produce a
        // zero-sized control region, and must not be treated as a bar.
        let bogus = Insets {
            left: 5000,
            right: 5000,
            top: 5000,
            bottom: 5000,
        };
        assert_eq!(
            bogus.clamped(2400, 1080),
            Insets {
                left: 2399,
                top: 1079,
                right: 0,
                bottom: 0
            }
        );
        assert_eq!(bogus.safe_rect(2400, 1080), (2399, 1079, 1, 1));
        assert_eq!(bogus.safe_rect(0, 0), (0, 0, 1, 1));
        // One-pixel drawables stay valid.
        assert_eq!(
            Insets {
                left: 4,
                right: 4,
                ..Insets::ZERO
            }
            .safe_rect(9, 1),
            (4, 0, 1, 1)
        );
    }
}
