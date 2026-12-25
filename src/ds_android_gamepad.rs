// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at https://mozilla.org/MPL/2.0/.

//! Digital Android gamepad actions, using the same names as the PC launcher.

const ACTIONS: [&str; 10] = [
    "interact",
    "kinesis",
    "reload",
    "stasis",
    "melee",
    "primary",
    "cursor",
    "pause",
    "locator",
    "quick_turn",
];
pub const BUTTONS: [&str; 10] = ["A", "B", "X", "Y", "LB", "RB", "START", "BACK", "LS", "RS"];
const DEFAULTS: [usize; ACTIONS.len()] = [0, 1, 2, 3, 4, 5, 7, 6, 9, 8];
// R8.5.3 briefly assigned START to the obsolete cursor mode and BACK to pause.
// Keep this only for migrating the exact stock profile. User custom bindings remain intact.
const LEGACY_DEFAULTS: [usize; ACTIONS.len()] = [0, 1, 2, 3, 4, 5, 6, 7, 9, 8];

pub struct Bindings([usize; ACTIONS.len()]);

impl Bindings {
    pub fn parse(text: &str) -> Option<Self> {
        let mut buttons = DEFAULTS;
        let mut actions_seen = [false; ACTIONS.len()];
        for line in text.lines().map(str::trim) {
            if line.is_empty() || line.starts_with('#') {
                continue;
            }
            let (action, button) = line.split_once('=')?;
            let action = ACTIONS.iter().position(|&name| name == action.trim())?;
            if actions_seen[action] {
                return None;
            }
            actions_seen[action] = true;
            buttons[action] = BUTTONS
                .iter()
                .position(|name| name.eq_ignore_ascii_case(button.trim()))?;
        }
        // A partial legacy file may assign START to another action while
        // omitting pause. Move the new default pause slot to BACK so the
        // existing duplicate validation remains deterministic.
        if !actions_seen[7]
            && actions_seen
                .iter()
                .enumerate()
                .any(|(i, seen)| *seen && i != 7 && buttons[i] == buttons[7])
            && buttons[7] == 6
            && buttons
                .iter()
                .enumerate()
                .all(|(i, button)| i == 7 || *button != 7)
        {
            buttons[7] = 7;
        }
        // Android has no cursor mode. Migrate the exact serialized stock profile
        // so an existing installation gets START for pause without touching custom maps.
        if actions_seen.iter().all(|seen| *seen) && buttons == LEGACY_DEFAULTS {
            buttons = DEFAULTS;
        }
        let mut buttons_seen = [false; BUTTONS.len()];
        // Keep existing b12 bindings, even if L3/R3 were used.
        for i in 0..buttons.len() {
            if i >= 8 && !actions_seen[i] && buttons_seen[buttons[i]] {
                buttons[i] = (0..10)
                    .find(|&b| !buttons_seen[b] && !((i + 1)..10).any(|j| buttons[j] == b))?;
            }
            let button = buttons[i];
            if buttons_seen[button] {
                return None;
            }
            buttons_seen[button] = true;
        }
        Some(Self(buttons))
    }

    pub fn action_for(&self, button: usize) -> Option<usize> {
        self.0.iter().position(|&mapped| mapped == button)
    }

    pub fn primary_button(&self) -> usize {
        self.0[5]
    }

    pub fn interact_button(&self) -> usize {
        self.0[0]
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn swaps_and_unassigned_buttons() {
        let map = Bindings::parse("interact=START\ncursor=A\nreload=LS").unwrap();
        assert_eq!(map.action_for(6), Some(0));
        assert_eq!(map.action_for(0), Some(6));
        assert_eq!(map.action_for(8), Some(2));
        assert_eq!(map.action_for(2), Some(9));
        assert_eq!(map.interact_button(), 6);
    }

    #[test]
    fn conflicts_and_unknown_tokens_are_invalid() {
        for invalid in [
            "reload=A",
            "reload=RT",
            "reload=X\nreload=LS",
            "locator=A",
            "reload",
        ] {
            assert!(Bindings::parse(invalid).is_none(), "{invalid}");
        }
    }

    #[test]
    fn primary_release_tracks_the_remapped_physical_button() {
        let map = Bindings::parse("primary=X\nreload=RB").unwrap();
        assert_eq!(map.primary_button(), 2);
        assert_eq!(map.action_for(2), Some(5));
        assert_eq!(map.action_for(5), Some(2));
    }

    #[test]
    fn default_matches_launcher() {
        let defaults = Bindings::parse("").unwrap();
        for action in 0..6 {
            assert_eq!(defaults.action_for(action), Some(action));
        }
        assert_eq!(defaults.action_for(7), Some(6)); // BACK is the disabled cursor slot
        assert_eq!(defaults.action_for(6), Some(7)); // START pauses/resumes
        assert_eq!(defaults.action_for(9), Some(8));
        assert_eq!(defaults.action_for(8), Some(9));
    }

    #[test]
    fn legacy_stock_profile_migrates_to_start_pause() {
        let legacy = "interact=A\nkinesis=B\nreload=X\nstasis=Y\nmelee=LB\nprimary=RB\ncursor=START\npause=BACK\nlocator=RS\nquick_turn=LS\n";
        let map = Bindings::parse(legacy).unwrap();
        assert_eq!(map.action_for(7), Some(6));
        assert_eq!(map.action_for(6), Some(7));
    }
}

#[derive(Debug)]
pub struct Settings {
    pub toggle_aim: bool,
    pub toggle_fire: bool,
    pub look: (f32, f32),
    pub look_deadzone: f32,
    pub move_deadzone: f32,
}

pub fn manual_sprint() -> bool {
    static ENABLED: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    *ENABLED.get_or_init(|| std::env::var("TOUCHHLE_DS_ANDROID_MANUAL_SPRINT").as_deref() == Ok("1"))
}
impl Settings {
    pub fn parse(s: &str) -> Self {
        let mut v = s.split(',');
        let mut read = |max, default| {
            v.next()
                .and_then(|t| t.parse::<u32>().ok())
                .filter(|x| *x <= max)
                .unwrap_or(default)
        };
        let toggle_aim = read(1, 0) == 1;
        let toggle_fire = read(1, 1) == 1;
        let gain = read(500, 100).max(5) as f32 / 100.;
        let look_deadzone = read(50, 14) as f32 / 100.;
        let x = if read(1, 0) == 1 { -gain } else { gain };
        let y = if read(1, 0) == 1 { -gain } else { gain };
        let move_deadzone = read(50, 10) as f32 / 100.;
        Self {
            toggle_aim,
            toggle_fire,
            look: (x, y),
            look_deadzone,
            move_deadzone,
        }
    }
}
pub fn settings() -> &'static Settings {
    static CFG: std::sync::OnceLock<Settings> = std::sync::OnceLock::new();
    CFG.get_or_init(|| {
        Settings::parse(&std::env::var("TOUCHHLE_DS_ANDROID_STICKS").unwrap_or_default())
    })
}
#[cfg(test)]
#[test]
fn windows_modes_and_ranges() {
    let d = Settings::parse("");
    assert!(!d.toggle_aim && d.toggle_fire && d.look == (1., 1.) && d.look_deadzone == 0.14);
    let m = Settings::parse("1,0,250,20,1,0,33");
    assert!(m.toggle_aim && !m.toggle_fire && m.look == (-2.5, 2.5));
    assert_eq!((m.look_deadzone, m.move_deadzone), (0.2, 0.33));
    assert_eq!(Settings::parse("x,x,999,99,-1,0,-1").look, (1., 1.));
}
