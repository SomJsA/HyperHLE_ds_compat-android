// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.
//! Local module settings for the verified 1.3.34 station. JNI carries input
//! only; all original engine calls run on the guest thread at present.

use crate::abi::{CallFromHost, GuestFunction};
use crate::ds_android_menu::store::{self, Focus, Store, Surface};
use crate::ds_android_nav::Action;
use crate::mem::{ConstVoidPtr, MutPtr};
use crate::Environment;
use sdl2::controller::Button;
use std::ffi::c_void;
use std::sync::{LazyLock, Mutex, OnceLock};

const HUD: u32 = 0x30474;
const SETTINGS: u32 = 0x17e078;
const READ: u32 = 0x176a44;
const WRITE: u32 = 0x17a8d4;
const REFRESH: u32 = 0x49a8c;
const ENABLE: u32 = 0x1cd994;
const MODULES: [(u32, &str); 3] = [(0x8ebd80, "attack"), (0x8ebd9c, "defense"), (0x8ebdbc, "loot")];
const STORE_READY_FRAMES: u8 = 3;
const STORE_READY_TIMEOUT_FRAMES: u16 = 180;

#[derive(Default)]
struct Station {
    owner: u32,
    token: u32,
    open: bool,
    loading: bool,
    applied: bool,
    failed: bool,
    focus: u8,
    modules: u8,
    queued: Option<u8>,
    rig: Option<crate::ds_wardrobe::Choice>,
    native_surface: Option<Surface>,
    native_focus: Focus,
    native_action: Option<Action>,
    stick_active: bool,
    ready_streak: u8,
    ready_wait_frames: u16,
    route_disabled: bool,
    last_store_state: Option<u32>,
    last_confirmation: bool,
}

static STATE: LazyLock<Mutex<Station>> = LazyLock::new(|| Mutex::new(Station::default()));
static VERIFIED: OnceLock<bool> = OnceLock::new();

impl Station {
    fn observe(&mut self, owner: u32) {
        if self.owner == owner { return; }
        let token = self.token.wrapping_add(1);
        *self = Self { owner, token, ..Self::default() };
    }

    fn observe_surface(&mut self, surface: Option<Surface>) {
        if self.native_surface != surface {
            self.native_surface = surface;
            self.native_focus.change_surface();
            self.native_action = None;
        }
    }

    fn request_native(&mut self, action: Action) {
        if self.native_surface.is_some() && (action == Action::Back || self.native_action.is_none()) {
            self.native_action = Some(action);
        }
    }

    fn snapshot(&self) -> i64 {
        if self.owner == 0 || (!self.open && self.last_confirmation) { return 0; }
        let flags = 1 | (u32::from(self.open) << 1) | (u32::from(self.loading) << 2)
            | (u32::from(self.applied) << 3) | (u32::from(self.failed) << 4)
            | (u32::from(self.modules) << 5) | (u32::from(self.focus & 3) << 8)
            | (u32::from(self.native_focus.offline) << 10);
        // Bit 10 stays the native tab highlight. Cosmetic focus is independent.
        let flags = flags | self.rig.filter(|_| self.open).map_or(0, |choice| {
            (1 << 11) | (u32::from(self.focus == 4) << 12)
                | (choice.selected << 13) | (choice.owned << 15)
        });
        ((u64::from(self.token) << 32) | u64::from(flags)) as i64
    }

    fn action(&mut self, token: u32, action: i32) {
        if self.owner == 0 || token != self.token { return; }
        if action == 0 && !self.open && matches!(self.native_surface, Some(Surface::List(_))) {
            self.native_action = None;
            self.rig = None;
            self.open = true;
            self.loading = true;
            self.applied = false;
            self.failed = false;
            self.focus = 0;
            echo!("[DSAndroidIap] opened store={:#x}", self.owner);
        } else if action == 1 {
            self.native_action = None;
            self.rig = None;
            self.open = false;
            self.loading = false;
            self.queued = None;
            self.ready_streak = 0;
            self.ready_wait_frames = 0;
            self.route_disabled = false;
            self.token = self.token.wrapping_add(1);
            echo!("[DSAndroidIap] closed store={:#x}", self.owner);
        } else if self.open && !self.loading && !self.failed && self.queued.is_none() {
            match action {
                2..=4 => { self.focus = (action - 2) as u8; self.activate(); }
                5 => { self.focus = 3; self.activate(); }
                6 if self.focus == 4 => self.focus = 2,
                9 if self.focus == 3 && self.rig.is_some() => self.focus = 4,
                9 | 10 if self.focus == 4 => self.select_appearance(action == 10),
                11 | 12 => self.select_appearance(action == 12),
                6 => self.focus = self.focus.saturating_sub(1),
                7 => self.focus = (self.focus + 1).min(3),
                8 => self.activate(),
                9 | 10 if self.focus < 3 => {
                    self.modules &= !(1 << self.focus);
                    self.modules |= u8::from(action == 10) << self.focus;
                    self.applied = false;
                }
                _ => {}
            }
        }
    }

    fn select_appearance(&mut self, forward: bool) {
        if let Some(choice) = &mut self.rig {
            choice.step(forward);
            self.focus = 4;
            self.applied = false;
            echo!("[DSwardrobe] preview {}/{}", choice.selected + 1, choice.owned + 1);
        }
    }

    fn activate(&mut self) {
        if self.focus == 4 { self.select_appearance(true); }
        else if self.focus == 3 { self.queued = Some(self.modules); }
        else { self.modules ^= 1 << self.focus; self.applied = false; }
    }
}

#[no_mangle]
pub extern "system" fn Java_org_touchhle_android_OfflineIapView_nativeState(_: *mut c_void, _: *mut c_void) -> i64 {
    STATE.lock().unwrap().snapshot()
}

#[no_mangle]
pub extern "system" fn Java_org_touchhle_android_OfflineIapView_nativeAction(_: *mut c_void, _: *mut c_void, token: i32, action: i32) {
    STATE.lock().unwrap().action(token as u32, action);
}

pub(crate) fn in_store() -> bool { STATE.lock().unwrap().owner != 0 }

pub(crate) fn pad(button: Button, down: bool, fresh_confirm: bool) -> bool {
    let mut state = STATE.lock().unwrap();
    if state.owner == 0 { return false; }
    if !down || !fresh_confirm { return true; }
    if button == Button::Back {
        if state.open { state.input(Action::Back); }
        return true;
    }
    let action = match button {
        Button::A => Action::Confirm,
        Button::B => Action::Back,
        Button::DPadUp => Action::Up,
        Button::DPadDown => Action::Down,
        Button::DPadLeft => Action::Left,
        Button::DPadRight => Action::Right,
        _ => return true,
    };
    state.input(action);
    true
}

impl Station {
    fn input(&mut self, action: Action) {
        if !self.open {
            self.request_native(action);
            return;
        }
        let command = match action {
            Action::Back => 1,
            Action::Up => 6,
            Action::Down => 7,
            Action::Confirm => 8,
            Action::Left => 9,
            Action::Right => 10,
        };
        self.action(self.token, command);
    }
}

pub(crate) fn stick(x: f32, y: f32) {
    let mut state = STATE.lock().unwrap();
    if state.owner == 0 { return; }
    let extent = x.abs().max(y.abs());
    if extent < 0.30 { state.stick_active = false; }
    if extent < 0.56 || state.stick_active { return; }
    state.stick_active = true;
    let action = if y.abs() >= x.abs() {
        if y < 0. { Action::Up } else { Action::Down }
    } else if x < 0. { Action::Left } else { Action::Right };
    state.input(action);
}

fn word(env: &Environment, address: u32) -> Option<u32> {
    Some(u32::from_le_bytes(env.mem.get_bytes_fallible(ConstVoidPtr::from_bits(address), 4)?.try_into().ok()?))
}

fn ptr(env: &Environment, address: u32) -> Option<u32> {
    word(env, address).filter(|p| (0x1000..=0xffffe000).contains(p) && p & 3 == 0)
}

fn verified(env: &Environment) -> bool {
    if env.bundle.bundle_identifier() != "com.ea.deadspace.bv" || env.bundle.bundle_version() != "1.3.34" { return false; }
    let Some(bin) = env.bins.first() else { return false; };
    let functions = [(HUD, "__ZN10GameObject6GetHudEv", 0xe92d4080),
        (SETTINGS, "__ZN8Settings11GetInstanceEv", 0xe92d40b0),
        (READ, "__ZN8Settings16IsModuleUnlockedERKN5eastl12basic_stringIwN2im20StringEASTLAllocatorEEE", 0xe92d40f0),
        (WRITE, "__ZN8Settings12UnlockModuleERKN5eastl12basic_stringIwN2im20StringEASTLAllocatorEEEb", 0xe92d40f0),
        (REFRESH, "__ZN18GameObjectPlayable15CheckDLCModulesEv", 0xe92d40f0),
        (ENABLE, "__ZN12LayoutWidget10SetEnabledEb", 0xe92d4080)];
    functions.iter().all(|&(pc, symbol, first)| bin.exported_symbols.get(symbol) == Some(&pc) && word(env, pc) == Some(first))
        && MODULES.iter().all(|&(address, name)| {
            name.chars().chain(['\0']).enumerate().all(|(i, c)| word(env, address + i as u32 * 4) == Some(c as u32))
        })
}

fn active_station(env: &mut Environment) -> Option<(Store, u32, u32, u32, u32)> {
    let hud: u32 = GuestFunction::from_addr_with_thumb_bit(HUD).call_from_host(env, ());
    let world = ptr(env, hud.checked_add(4)?)?;
    let player = ptr(env, world + 0xe0).filter(|&p| word(env, p) == Some(0xa7a4f8))?;
    if !matches!(word(env, player + 0x208), Some(19 | 20)) { return None; }
    let store = ptr(env, player + 0x528).filter(|&p| word(env, p) == Some(0xa7b648))?;
    let window = ptr(env, store + 0x264).filter(|&p| word(env, p) == Some(0xa88468))?;
    let tabs = ptr(env, window + 0xa4).filter(|&p| word(env, p) == Some(0xa884a8))?;
    let widget = ptr(env, tabs + 0x68)?;
    let widget_class = ptr(env, widget)?;
    if word(env, widget_class + 0x2c) != Some(0x1d0b80) { return None; }
    let popup = store + 0x274;
    let popup_mode = if word(env, popup) == Some(0xa89128) {
        word(env, popup + 0x84)?
    } else {
        0
    };
    let store_state = word(env, store + 0x1d0)?;
    Some((Store { owner: store, window, tabs }, player, widget, store_state, popup_mode))
}

fn settings(env: &mut Environment, player: u32, requested: Option<u8>) -> Option<u8> {
    echo!("[DSAndroidIap] settings begin requested={requested:?} player={player:#x}");
    let settings: u32 = GuestFunction::from_addr_with_thumb_bit(SETTINGS).call_from_host(env, ());
    ptr(env, settings.checked_add(0x18)?)?;
    let read = GuestFunction::from_addr_with_thumb_bit(READ);
    let write = GuestFunction::from_addr_with_thumb_bit(WRITE);
    let (mut before, mut after) = (0, 0);
    for (i, (start, name)) in MODULES.into_iter().enumerate() {
        let end = start + name.len() as u32 * 4;
        let string = env.mem.alloc(20);
        for (j, word) in [start, end, end + 4, 0, 0].into_iter().enumerate() {
            env.mem.write(MutPtr::from_bits(string.to_bits() + j as u32 * 4), word);
        }
        let original: bool = read.call_from_host(env, (settings, string.to_bits()));
        before |= u8::from(original) << i;
        if let Some(value) = requested.map(|mask| mask & (1 << i) != 0).filter(|&value| value != original) {
            let _: () = write.call_from_host(env, (settings, string.to_bits(), value));
        }
        let actual: bool = read.call_from_host(env, (settings, string.to_bits()));
        after |= u8::from(actual) << i;
        env.mem.free(string);
    }
    if before != after {
        let _: () = GuestFunction::from_addr_with_thumb_bit(REFRESH).call_from_host(env, (player,));
        echo!("[DSAndroidIap] live modules {before:03b} -> {after:03b} player={player:#x}");
    }
    echo!("[DSAndroidIap] settings end before={before:03b} after={after:03b}");
    Some(after)
}

pub(crate) fn present(env: &mut Environment, frame: u64) {
    crate::ds_wardrobe::flush();
    if !*VERIFIED.get_or_init(|| verified(env)) { return; }
    if frame % 4 != 0 && !in_store() { return; }
    let Some((store, player, widget, store_state, popup_mode)) = active_station(env) else {
        STATE.lock().unwrap().observe(0);
        return;
    };
    let owner = store.owner;
    let confirmation = popup_mode != 0;
    let ready = store_state == 4 && !confirmation;
    let surface = if store_state == 4 && word(env, player + 0x208) == Some(20) {
        store::surface(env, store, popup_mode)
    } else {
        None
    };
    crate::ds_wardrobe::ready(env, owner, player);
    let (token, command, draft, disable_route) = {
        let mut state = STATE.lock().unwrap();
        state.observe(owner);
        state.observe_surface(surface);
        if state.last_store_state != Some(store_state) || state.last_confirmation != confirmation {
            echo!("[DSAndroidIap] station state owner={owner:#x} state={store_state} confirmation={confirmation}");
            state.last_store_state = Some(store_state);
            state.last_confirmation = confirmation;
        }
        if !state.open {
            if !env.window().android_menu_allowed() {
                state.native_action = None;
                state.native_focus.active = false;
                return;
            }
            let action = state.native_action.take();
            let mut focus = state.native_focus;
            let token = state.token;
            drop(state);
            if let Some(surface) = surface {
                if action.is_some() || (focus.active && matches!(surface, Surface::Confirmation(_))) {
                    let open = store::navigate(env, store, surface, &mut focus, frame, action);
                    let mut state = STATE.lock().unwrap();
                    if state.owner == owner && state.token == token && !state.open {
                        state.native_focus = focus;
                        if open { state.action(token, 0); }
                    }
                }
            }
            return;
        }
        if !state.loading && state.queued.is_none() { return; }
        if ready {
            state.ready_streak = state.ready_streak.saturating_add(1);
            state.ready_wait_frames = 0;
        } else {
            state.ready_streak = 0;
            state.ready_wait_frames = state.ready_wait_frames.saturating_add(1);
            if state.ready_wait_frames >= STORE_READY_TIMEOUT_FRAMES {
                state.loading = false;
                state.failed = true;
                echo!("[DSAndroidIap] store readiness timeout owner={owner:#x} state={store_state} confirmation={confirmation}");
            }
            return;
        }
        if state.ready_streak < STORE_READY_FRAMES { return; }
        let disable_route = !state.route_disabled
            && env.mem.get_bytes_fallible(ConstVoidPtr::from_bits(widget + 0x24), 1) == Some(&[1][..]);
        if disable_route { state.route_disabled = true; }
        let command = state.queued.take();
        state.loading = true;
        (state.token, command, state.rig.filter(|c| c.changed()), disable_route)
    };
    if disable_route {
        let _: () = GuestFunction::from_addr_with_thumb_bit(ENABLE).call_from_host(env, (widget, false));
        echo!("[DSAndroidIap] disabled original network route owner={owner:#x}");
    }
    let actual = settings(env, player, command);
    // Guest callbacks may re-enter the host. Never hold STATE while doing this.
    let rig = crate::ds_wardrobe::choice(env, player);
    let fitted = draft.map(|selection| command.is_some() && command == actual
        && crate::ds_wardrobe::animate(env, owner, player, selection));
    let mut state = STATE.lock().unwrap();
    if state.owner != owner || state.token != token { return; }
    state.loading = false;
    if fitted == Some(true) {
        state.observe(0);
        return;
    }
    state.rig = rig;
    if let Some(actual) = actual { state.modules = actual; }
    state.applied = command.is_some() && command == actual;
    state.failed = fitted == Some(false) || actual.is_none() || (command.is_some() && command != actual);
}

#[cfg(test)]
mod appearance_tests {
    use super::*;

    #[test]
    fn appearance_draft_does_not_set_module_or_tab_bits() {
        let mut station = Station { owner: 1, open: true, ..Station::default() };
        station.rig = Some(crate::ds_wardrobe::Choice { owned: 3, applied: 3, selected: 3 });
        for action in [7, 7, 7, 9, 9, 9] { station.action(0, action); }
        let bits = station.snapshot() as u32;
        assert_eq!((bits >> 10) & 7, 6);
        assert_eq!((bits >> 13) & 3, 1);
        assert_eq!((bits >> 15) & 3, 3);
        assert_eq!(station.modules, 0);
        assert_eq!(station.queued, None);
        station.action(0, 7);
        station.action(0, 8);
        assert_eq!(station.queued, Some(0));
        station.action(0, 1);
        assert_eq!(station.queued, None);
        assert_eq!(station.rig, None);
        assert_eq!(station.snapshot() as u32 & (1 << 11), 0);
    }
}
