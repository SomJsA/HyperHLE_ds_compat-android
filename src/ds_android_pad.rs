// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at https://mozilla.org/MPL/2.0/.

//! Android controller policy. Direction is a level, firing is an edge.
//! The window owns physical state. The game thread owns the selected weapon.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Mode {
    Primary,
    Secondary,
}

#[derive(Default, Debug, Clone, Copy)]
pub struct Input {
    pub stick: (f32, f32),
    pub aim: bool,
    pub raise: bool,
    pub melee: bool,
    pub fire: Option<Mode>,
    pub press: Option<Mode>,
}

impl Input {
    pub fn idle(self) -> bool {
        self.stick == (0., 0.) && !self.aim && !self.melee
    }
    pub fn take_frame(&mut self) -> Self {
        let input = *self;
        self.raise = false;
        self.melee = false;
        self.press = None;
        input
    }
    pub fn set_aim(&mut self, down: bool) {
        self.raise |= down && !self.aim;
        self.aim = down;
        if !down {
            self.raise = false;
            self.fire = None;
            self.press = None;
        }
    }
    pub fn button(&mut self, mode: Mode, down: bool) {
        if down && self.aim && self.fire != Some(mode) {
            self.fire = Some(mode);
            self.press = Some(mode);
        } else if !down && self.fire == Some(mode) {
            self.fire = None;
        }
    }
    pub fn direction(&mut self, stick: (f32, f32), dpad: [bool; 4]) {
        let [left, right, up, down] = dpad;
        self.stick = if left || right || up || down {
            (
                (right as i8 - left as i8) as f32,
                (down as i8 - up as i8) as f32,
            )
        } else {
            stick
        };
    }
}

// Shared behaviour with desktop ds_pc_input. The Android port has one
// verified armv7 profile and intentionally keeps touch and look independent.
pub fn station_owns_input(state: u32) -> bool {
    (19..=24).contains(&state)
}
pub const DEFAULT_AIM_WALK_LIMIT: f32 = 1.0;
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Movement {
    pub x: f32,
    pub y: f32,
    pub sprint: bool,
    pub limited: bool,
}
pub fn movement(x: f32, y: f32, aiming: bool, limit: f32) -> Movement {
    if !x.is_finite() || !y.is_finite() {
        return Movement {
            x: 0.0,
            y: 0.0,
            sprint: false,
            limited: false,
        };
    }
    let length = x.hypot(y);
    let scale = 1.0 / length.max(1.0);
    let (mut x, mut y) = (x * scale, y * scale);
    let limited = aiming && y < 0.0;
    // Native TouchDPad normalizes a below-sprint drag to length 1 and sends
    // a separate sprint flag. Length 1 with sprint=false is maximum walking,
    // not sprinting. Retain small analogue input and allow a slower user cap.
    if limited {
        let cap = if limit.is_finite() {
            limit.clamp(0.05, 1.0)
        } else {
            DEFAULT_AIM_WALK_LIMIT
        };
        let norm = x.hypot(y);
        if norm > cap {
            x *= cap / norm;
            y *= cap / norm;
        }
    }
    Movement {
        x,
        y,
        sprint: !limited && y < -0.7,
        limited,
    }
}
pub fn vector_event(kind: u32, x: f32, y: f32, sprint: bool) -> [u32; 6] {
    [
        0x00a62e18,
        1006,
        kind,
        x.to_bits(),
        y.to_bits(),
        sprint as u32,
    ]
}

// The PC fire controller waits for the native OnTilt animation and keeps
// ownership of held fire tied to both player and weapon. Android uses its
// split primary/secondary bindings, with no desktop keyboard mode toggles.
#[derive(Clone, Copy, Debug)]
pub struct Weapon {
    pub id: u32,
    pub alt: bool,
    pub has_mode: bool,
    pub ready: bool,
    pub settled: bool,
}
#[derive(Debug, Default, PartialEq, Eq)]
pub struct Effects {
    pub stop: bool,
    pub tilt: bool,
    pub fire: bool,
    pub tap: bool,
}

#[derive(Default)]
pub struct Firing {
    weapon: Option<u32>,
    held: Option<Mode>,
    pending: bool,
    tilted: bool,
    fired: bool,
}
impl Firing {
    pub fn active(&self) -> bool {
        self.held.is_some()
    }
    pub fn update(&mut self, w: Weapon, input: Input) -> Effects {
        if self.weapon != Some(w.id) {
            *self = Self {
                weapon: Some(w.id),
                ..Self::default()
            };
        }
        let mut effect = Effects::default();
        if self.held.is_some() && (self.held != input.fire || input.press.is_some() || !input.aim) {
            effect.stop = self.fired;
            self.held = None;
            self.pending = false;
            self.fired = false;
            self.tilted = false;
        }
        if let Some(mode) = input.press.filter(|_| input.aim) {
            self.held = Some(mode);
            self.pending = true;
            self.tilted = false;
        }
        let Some(mode) = self.held else { return effect };
        let tap = input.fire != Some(mode);
        if self.pending && w.ready {
            if w.has_mode && w.alt != (mode == Mode::Secondary) {
                if !self.tilted && !tap {
                    effect.tilt = true;
                    self.tilted = true;
                }
            } else if w.settled {
                effect.fire = true;
                effect.tap = tap;
                self.pending = false;
                self.fired = true;
            }
        }
        // A very short tap may fire immediately. It must never be replayed
        // later if it ended while raising, rotating or reloading.
        if tap {
            *self = Self::default();
        }
        effect
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use Mode::*;
    fn gun() -> Weapon {
        Weapon {
            id: 10,
            alt: false,
            has_mode: true,
            ready: true,
            settled: true,
        }
    }
    fn aimed() -> Input {
        let mut a = Input::default();
        a.set_aim(true);
        a
    }
    #[test]
    fn full_stick_stays_active_without_events() {
        let mut i = Input::default();
        i.direction((0., -1.), [false; 4]);
        for _ in 0..60 {
            assert_eq!(i.take_frame().stick, (0., -1.));
        }
        i.direction((0., 0.), [false; 4]);
        assert!(i.idle());
    }
    #[test]
    fn dpad_overrides_then_returns_to_stick() {
        let mut i = Input::default();
        i.direction((0.4, 0.1), [true, false, true, false]);
        assert_eq!(i.stick, (-1., -1.));
        i.direction((0.4, 0.1), [false; 4]);
        assert_eq!(i.stick, (0.4, 0.1));
    }
    #[test]
    fn sprint_walk_diagonals_and_neutral() {
        let v = movement(1., -1., false, 1.);
        assert!(v.sprint && (v.x.hypot(v.y) - 1.).abs() < 0.001);
        let v = movement(0., -1., true, 1.);
        assert!(v.limited && !v.sprint);
        assert_eq!(
            vector_event(1, v.x, v.y, v.sprint),
            [0xa62e18, 1006, 1, 0, (-1f32).to_bits(), 0]
        );
        assert_eq!(movement(0.2, -0.4, false, 1.).x, 0.2);
        assert_eq!(movement(f32::NAN, 0., false, 1.).x, 0.);
        assert!((19..=24).all(station_owns_input));
        assert!(!station_owns_input(3));
    }
    #[test]
    fn aim_then_one_shot_and_release() {
        let mut i = Input::default();
        let mut f = Firing::default();
        i.button(Primary, true);
        assert!(!f.update(gun(), i.take_frame()).fire);
        i.set_aim(true);
        assert!(i.take_frame().raise);
        assert!(!i.raise);
        i.button(Primary, true);
        assert!(f.update(gun(), i.take_frame()).fire);
        for _ in 0..60 {
            assert_eq!(f.update(gun(), i.take_frame()), Effects::default());
        }
        i.button(Secondary, false);
        assert!(!f.update(gun(), i.take_frame()).stop);
        i.button(Primary, false);
        assert!(f.update(gun(), i.take_frame()).stop);
        assert!(!f.active());
    }
    #[test]
    fn secondary_waits_for_native_tilt_and_settle() {
        let mut i = aimed();
        let mut f = Firing::default();
        let mut w = gun();
        i.button(Secondary, true);
        assert!(f.update(w, i.take_frame()).tilt);
        assert_eq!(f.update(w, i.take_frame()), Effects::default());
        w.alt = true;
        w.settled = false;
        assert!(!f.update(w, i.take_frame()).fire);
        w.settled = true;
        assert!(f.update(w, i.take_frame()).fire);
        i.set_aim(false);
        assert!(f.update(w, i.take_frame()).stop);
    }
    #[test]
    fn rotation_release_never_fires_late() {
        let mut i = aimed();
        let mut f = Firing::default();
        i.button(Secondary, true);
        assert!(f.update(gun(), i.take_frame()).tilt);
        i.button(Secondary, false);
        assert_eq!(
            f.update(Weapon { alt: true, ..gun() }, i.take_frame()),
            Effects::default()
        );
    }
    #[test]
    fn held_fire_does_not_transfer_to_a_new_weapon() {
        let mut i = aimed();
        let mut f = Firing::default();
        i.button(Primary, true);
        assert!(f.update(gun(), i.take_frame()).fire);
        assert_eq!(
            f.update(Weapon { id: 20, ..gun() }, i.take_frame()),
            Effects::default()
        );
        assert!(!f.active());
    }
    #[test]
    fn short_tap_when_ready_and_never_when_busy() {
        let mut i = aimed();
        let mut f = Firing::default();
        for ready in [true, false] {
            i.button(Primary, true);
            i.button(Primary, false);
            let e = f.update(Weapon { ready, ..gun() }, i.take_frame());
            assert_eq!((e.fire, e.tap), (ready, ready));
            assert!(!f.active());
        }
    }
    #[test]
    fn aim_and_fire_same_frame_waits_for_ready() {
        let mut i = aimed();
        let mut f = Firing::default();
        i.button(Primary, true);
        assert!(
            !f.update(
                Weapon {
                    ready: false,
                    ..gun()
                },
                i.take_frame()
            )
            .fire
        );
        assert!(f.update(gun(), i.take_frame()).fire);
        let e = f.update(gun(), Input::default());
        assert!(e.stop && !e.fire);
    }
    #[test]
    fn mode_less_weapon_and_release_while_switching() {
        let mut i = aimed();
        let mut f = Firing::default();
        i.button(Secondary, true);
        assert!(
            f.update(
                Weapon {
                    has_mode: false,
                    ..gun()
                },
                i.take_frame()
            )
            .fire
        );
        i.set_aim(false);
        assert!(f.update(gun(), i.take_frame()).stop);
        i.set_aim(true);
        assert!(!f.update(gun(), i.take_frame()).fire);
    }
}
