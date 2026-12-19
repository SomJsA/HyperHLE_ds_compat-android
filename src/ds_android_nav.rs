// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at https://mozilla.org/MPL/2.0/.

//! Android front-end policy. Follow the PC 1.3.34 widget selection model.
//! The game owns the buttons and performs activation. No fixed screen taps.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Action {
    Left,
    Right,
    Up,
    Down,
    Confirm,
    Back,
}

#[derive(Debug, Clone, Default)]
pub struct Button {
    pub id: String,
    pub widget: u32,
    pub vtable: u32,
    pub rect: [f32; 4],
}

impl Button {
    pub fn selectable(&self) -> bool {
        let [_, _, w, h] = self.rect;
        self.rect.iter().all(|v| v.is_finite())
            && w > 0.
            && h > 0.
            && navigable_id(&self.id)
            && !matches!(
                self.id.as_str(),
                // Generic confirmation controls are real focus targets.  The
                // old list excluded BTN_OK, which made a hand-held-only
                // Continue/Confirm page impossible to activate.  Destructive
                // confirmation buttons remain excluded below.
                "BTN_BACK"
                    | "BTN_NO"
                    | "BTN_YES"
                    | "BTN_PURCHASE"
                    | "BTN_UPGRADE"
                    | "BTN_CANCEL"
                    | "BTN_DELETE"
                    | "BTN_HOME"
                    | "BTN_PLAY_PAUSE"
                    | "BTN_ARROW_LEFT"
                    | "BTN_ARROW_RIGHT"
            )
    }
    pub fn center(&self) -> (f32, f32) {
        let [x, y, w, h] = self.rect;
        (x + w * 0.5, y + h * 0.5)
    }
}

/// The original chapter carousel uses `CHAPTER_01` style IDs for the cards,
/// while the surrounding buttons use `BTN_*`. Keep the whitelist narrow so
/// descriptive text such as `CHAPTER_01_DESC` never becomes a focus target.
pub fn navigable_id(id: &str) -> bool {
    if id.starts_with("BTN_") {
        // Keep every native button in the scan list. Button::selectable
        // decides which controls receive focus, while the chapter pager can
        // still invoke the native arrows at a row edge.
        return true;
    }
    let Some(number) = id.strip_prefix("CHAPTER_") else {
        return false;
    };
    number.len() == 2
        && number.as_bytes().iter().all(u8::is_ascii_digit)
        && number.parse::<u8>().is_ok_and(|n| (1..=12).contains(&n))
}

// Side effects are applied by the guest thread only after validating both
// the menu and the current widget. Never confirm a different profile/mode.
pub fn selection(page: u32, id: &str) -> Option<(u32, u32, Option<u32>)> {
    Some(match (page, id) {
        (6, "BTN_PROFILE1") => (0x1a8, 0, None),
        (6, "BTN_PROFILE2") => (0x1a8, 1, None),
        (6, "BTN_PROFILE3") => (0x1a8, 2, None),
        (9, "BTN_STORY") => (0x350, 2, None),
        (9, "BTN_CHAPTER") => (0x350, 3, None),
        (9, "BTN_ENDLESS") => (0x350, 1, Some(1)),
        (9, "BTN_TIMED") => (0x350, 1, Some(2)),
        _ => return None,
    })
}
pub fn difficulty(id: &str) -> Option<u32> {
    match id {
        "BTN_NORMAL" => Some(0),
        "BTN_HARD" => Some(1),
        "BTN_EASY" => Some(2),
        "BTN_NIGHTMARE" => Some(3),
        _ => None,
    }
}
pub fn initial(list: &[Button], prior: &str) -> Option<usize> {
    list.iter()
        .position(|b| b.id == prior && b.selectable())
        .or_else(|| {
            list.iter().position(|b| {
                b.selectable()
                    && matches!(
                        b.id.as_str(),
                        "BTN_PLAY" | "BTN_NORMAL" | "BTN_STORY" | "BTN_PROFILE1"
                    )
            })
        })
        .or_else(|| list.iter().position(Button::selectable))
}
pub fn nearest(list: &[Button], focus: usize, action: Action) -> usize {
    let at = list[focus].center();
    list.iter()
        .enumerate()
        .filter(|(_, b)| b.selectable())
        .filter_map(|(i, b)| {
            let (x, y) = b.center();
            let (dx, dy) = (x - at.0, y - at.1);
            let (along, across) = match action {
                Action::Up => (-dy, dx.abs()),
                Action::Down => (dy, dx.abs()),
                Action::Left => (-dx, dy.abs()),
                Action::Right => (dx, dy.abs()),
                _ => return None,
            };
            (along > 4. && along >= across * 0.5).then_some((i, along + across * 2.))
        })
        .min_by(|a, b| a.1.total_cmp(&b.1))
        .map(|(i, _)| i)
        .unwrap_or(focus)
}

#[derive(Default)]
pub struct Navigation {
    pub scene: Option<(u32, u32, bool)>,
    pub seen: bool,
    pub prior: String,
    pub visible: bool,
    pub commands: std::collections::VecDeque<Action>,
    pub refresh: bool,
    pub wait_neutral: bool,
    latch: bool,
}
impl Navigation {
    pub fn observe(&mut self, scene: Option<(u32, u32, bool)>) {
        self.seen = scene.is_some();
        if scene == self.scene {
            return;
        }
        self.wait_neutral = self.scene.is_some() && self.latch;
        self.scene = scene;
        self.prior.clear();
        self.commands.clear();
        self.refresh = scene.is_some() && self.visible;
        if scene.is_none() {
            self.hide()
        }
    }
    pub fn hide(&mut self) {
        self.visible = false;
        self.refresh = false;
        self.commands.clear();
        self.prior.clear();
        self.latch = false;
    }
    pub fn push(&mut self, cmd: Action) {
        if self.scene.is_some() && self.commands.len() < 4 {
            self.commands.push_back(cmd);
            self.visible = true;
        }
    }
    pub fn sample(&mut self, x: f32, y: f32) {
        let distance = x.abs().max(y.abs());
        if distance < 0.32 {
            self.latch = false;
            self.wait_neutral = false;
        }
        if !self.latch && distance > 0.64 && self.scene.is_some() {
            self.latch = true;
            self.push(if x.abs() > y.abs() {
                if x < 0. {
                    Action::Left
                } else {
                    Action::Right
                }
            } else if y < 0. {
                Action::Up
            } else {
                Action::Down
            });
        }
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    fn b(id: &str, x: f32, y: f32) -> Button {
        Button {
            id: id.into(),
            rect: [x, y, 40., 20.],
            ..Button::default()
        }
    }
    #[test]
    fn native_focus_and_navigation_exclude_destructive_actions() {
        let bs = [
            b("BTN_DELETE", 100., 35.),
            b("BTN_BACK", 0., 70.),
            b("BTN_PLAY", 100., 0.),
            b("BTN_OPTIONS", 100., 80.),
            b("BTN_INFO", 160., 0.),
        ];
        assert_eq!(initial(&bs, ""), Some(2));
        assert_eq!(nearest(&bs, 2, Action::Down), 3);
        assert_eq!(nearest(&bs, 2, Action::Right), 4);
        assert_eq!(nearest(&bs, 2, Action::Left), 2);
        assert_eq!(initial(&bs[..2], ""), None);
        assert_eq!(initial(&bs, "BTN_OPTIONS"), Some(3));
    }
    #[test]
    fn stick_one_step_until_return_and_no_confirm_leaks() {
        let mut nav = Navigation::default();
        nav.observe(Some((20, 5, false)));
        for _ in 0..120 {
            nav.sample(0.9, 0.3);
        }
        nav.sample(0.48, 0.);
        nav.sample(0.76, 0.);
        assert_eq!(nav.commands.len(), 1);
        nav.sample(0.21, 0.);
        nav.sample(0., -1.);
        assert_eq!(nav.commands.back(), Some(&Action::Up));
        nav.push(Action::Confirm);
        nav.observe(Some((20, 6, false)));
        assert!(nav.commands.is_empty());
        nav.observe(None);
        nav.push(Action::Confirm);
        assert!(!nav.visible && nav.commands.is_empty() && nav.wait_neutral);
        nav.sample(0., 0.);
        assert!(!nav.wait_neutral);
    }
    #[test]
    fn selectors_are_page_scoped() {
        assert_eq!(selection(6, "BTN_PROFILE3"), Some((0x1a8, 2, None)));
        assert_eq!(selection(9, "BTN_PROFILE3"), None);
        assert_eq!(selection(9, "BTN_TIMED"), Some((0x350, 1, Some(2))));
        assert_eq!(difficulty("BTN_NORMAL"), Some(0));
        assert_eq!(difficulty("BTN_EASY"), Some(2));
    }

    #[test]
    fn chapter_cards_are_focusable_but_their_descriptions_are_not() {
        assert!(navigable_id("CHAPTER_01"));
        assert!(navigable_id("CHAPTER_12"));
        assert!(b("BTN_OK", 0., 0.).selectable());
        assert!(b("BTN_CONTINUE", 0., 0.).selectable());
        assert!(!b("BTN_ARROW_LEFT", 0., 0.).selectable());
        assert!(!b("BTN_ARROW_RIGHT", 0., 0.).selectable());
        assert!(!navigable_id("CHAPTER_01_DESC"));
        assert!(!navigable_id("CHAPTER_13"));
        assert!(!navigable_id("PROFILE1_NAME"));
    }
}
