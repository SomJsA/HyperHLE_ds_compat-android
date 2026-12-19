// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at https://mozilla.org/MPL/2.0/.

//! 1.3.34 LayoutButton adapter from the PC front end. Only inspect the game
//! on the guest thread, and only in response to navigation. No raw user taps.
use crate::ds_android_nav::{self as nav, Action, Button};
use crate::{
    abi::{CallFromHost, GuestFunction},
    mem::{ConstVoidPtr, MutPtr},
    Environment,
};
use std::sync::atomic::{AtomicU64, Ordering::Relaxed};

const DIFFICULTY: u32 = 0x002fe080;
const SELECT: u32 = 0x002fc298;
const RECT: u32 = 0x001e0488;
const SEND: u32 = 0x001d0b80;
static OUTLINE: AtomicU64 = AtomicU64::new(0);
#[no_mangle]
pub extern "system" fn Java_org_touchhle_android_MainActivity_nativeMenuFocus(
    _: *mut std::ffi::c_void,
    _: *mut std::ffi::c_void,
) -> i64 {
    OUTLINE.load(Relaxed) as i64
}

fn word(env: &Environment, at: u32) -> Option<u32> {
    Some(u32::from_le_bytes(
        env.mem
            .get_bytes_fallible(ConstVoidPtr::from_bits(at), 4)?
            .try_into()
            .ok()?,
    ))
}
fn ptr(env: &Environment, at: u32) -> Option<u32> {
    word(env, at).filter(|v| (0x1000..=0xffffe000).contains(v) && v & 3 == 0)
}
pub fn install(env: &mut Environment) -> bool {
    if env.bundle.bundle_version() != "1.3.34" {
        return false;
    }
    let Some(bin) = env.bins.first() else {
        return false;
    };
    if ![
        (
            DIFFICULTY,
            "__ZN15LayerDifficulty8OnUpdateERKN2im11UpdateEventE",
            0xe92d40b0,
        ),
        (
            SELECT,
            "__ZN15LayerDifficulty13SetDifficultyEN8SaveGame10DifficultyE",
            0xe92d40f0,
        ),
        (RECT, "__ZN12LayoutButton13GetActiveRectEv", 0xe92d40f0),
        (SEND, "__ZN12LayoutButton10SendActionEv", 0xe92d40f0),
    ]
    .iter()
    .all(|&(addr, name, op)| {
        bin.exported_symbols.get(name) == Some(&addr) && word(env, addr) == Some(op)
    }) {
        return false;
    }
    env.mem
        .write(MutPtr::<u32>::from_bits(DIFFICULTY), 0xe1200070);
    env.cpu.invalidate_cache_range(DIFFICULTY, 4);
    echo!("[DSandroidMenu] 1.3.34 widget navigation armed");
    true
}
pub fn observe(env: &mut Environment, difficulty: bool) {
    let owner = env.cpu.regs()[0];
    if !(0x1000..=0xffffe000).contains(&owner) || owner & 3 != 0 {
        return;
    }
    let page = if difficulty {
        7
    } else {
        word(env, owner + 0x50).unwrap_or(0)
    };
    let scene = Some((owner, page, difficulty));
    let n = &mut env.window_mut().android_menu;
    if n.scene != scene {
        clear_outline();
    }
    n.observe(scene);
}
pub fn difficulty_break(env: &mut Environment, pc: u32) -> bool {
    if pc != DIFFICULTY {
        return false;
    }
    observe(env, true);
    // PUSH {r4,r5,r7,lr}, not the larger menu-draw prologue.
    use crate::cpu::Cpu;
    let r = *env.cpu.regs();
    let sp = r[Cpu::SP].wrapping_sub(16);
    for (i, reg) in [4, 5, 7, Cpu::LR].into_iter().enumerate() {
        env.mem.write(
            MutPtr::<u32>::from_bits(sp.wrapping_add(4 * i as u32)),
            r[reg],
        );
    }
    env.cpu.regs_mut()[Cpu::SP] = sp;
    env.cpu.regs_mut()[Cpu::PC] = pc + 4;
    true
}
pub fn clear_outline() {
    OUTLINE.store(0, Relaxed)
}
type Scene = (u32, u32, bool);
fn ready(env: &Environment, (owner, page, difficulty): Scene) -> bool {
    if difficulty {
        word(env, owner + 0x48) == Some(0)
    } else {
        word(env, owner + 0x50) == Some(page) && word(env, owner + 0x140) == Some(2)
    }
}
fn valid(env: &Environment, b: &Button) -> bool {
    ptr(env, b.widget) == Some(b.vtable)
        && word(env, b.vtable + 0x2c) == Some(SEND)
        && env
            .mem
            .get_bytes_fallible(ConstVoidPtr::from_bits(b.widget + 0x24), 1)
            == Some(&[1][..])
}
fn name(env: &Environment, node: u32) -> Option<String> {
    let start = word(env, node)?;
    let len = word(env, node + 4)?.checked_sub(start)?;
    if !(20..=160).contains(&len) || len % 4 != 0 {
        return None;
    }
    let raw = env
        .mem
        .get_bytes_fallible(ConstVoidPtr::from_bits(start), len)?;
    let s: String = raw
        .chunks_exact(4)
        .map(|v| char::from_u32(u32::from_le_bytes(v.try_into().ok()?)))
        .collect::<Option<_>>()?;
    nav::navigable_id(&s).then_some(s)
}
fn scan(env: &mut Environment, scene: Scene) -> Vec<Button> {
    let (owner, _, difficulty) = scene;
    let map = owner + if difficulty { 0x50 } else { 0xb8 } + 0x38;
    let mut list = Vec::new();
    let Some(table) = ptr(env, map) else {
        return list;
    };
    let Some(n) = word(env, map + 4).filter(|v| (1..=1024).contains(v)) else {
        return list;
    };
    let sentinel = word(env, table + 4 * n).unwrap_or(0);
    let mut visited = std::collections::HashSet::new();
    for i in 0..n {
        let mut next = ptr(env, table + 4 * i);
        while let Some(node) = next {
            if node == sentinel || !visited.insert(node) {
                break;
            }
            if visited.len() > 1024 || list.len() > 96 {
                return Vec::new();
            }
            next = ptr(env, node + 0x1c);
            let Some(widget) = ptr(env, node + 0x14) else {
                continue;
            };
            let Some(vtable) = ptr(env, widget) else {
                continue;
            };
            let Some(id) = name(env, node) else { continue };
            let b = Button {
                widget,
                vtable,
                id,
                rect: [0.; 4],
            };
            if valid(env, &b) {
                list.push(b);
            }
        }
    }
    if !list.is_empty() {
        let buf = env.mem.alloc(16);
        let get = GuestFunction::from_addr_and_thumb_flag(RECT, false);
        for b in &mut list {
            if !ready(env, scene) || !valid(env, b) {
                continue;
            }
            let _: () = get.call_from_host(env, (buf.to_bits(), b.widget));
            for i in 0..4 {
                b.rect[i] = f32::from_bits(word(env, buf.to_bits() + 4 * i as u32).unwrap_or(0));
            }
        }
        env.mem.free(buf);
    }
    list.sort_by(|a, b| {
        a.rect[1]
            .total_cmp(&b.rect[1])
            .then(a.rect[0].total_cmp(&b.rect[0]))
            .then(a.id.cmp(&b.id))
    });
    list
}
fn send(env: &mut Environment, scene: Scene, b: &Button) {
    if !ready(env, scene)
        || !valid(env, b)
        || matches!(
            b.id.as_str(),
            "BTN_DELETE" | "BTN_PURCHASE" | "BTN_UPGRADE" | "BTN_YES"
        )
    {
        return;
    }
    echo!("[DSandroidMenu] page={} action={}", scene.1, b.id);
    let _: () =
        GuestFunction::from_addr_and_thumb_flag(SEND, false).call_from_host(env, (b.widget,));
}
fn selected(env: &Environment, (owner, page, _): Scene, id: &str) -> bool {
    nav::selection(page, id).is_some_and(|(offset, value, sub)| {
        word(env, owner + offset) == Some(value)
            && sub.is_none_or(|s| word(env, owner + offset + 4) == Some(s))
    })
}
fn outline(env: &Environment, [x, y, w, h]: [f32; 4]) {
    let (a, b) = crate::ds_full_frame::guest_frame().unwrap_or((480, 320));
    let (cw, ch) = (a.max(b) as f32, a.min(b) as f32);
    let (vx, vy, vw, vh) = env.window().viewport();
    let (sw, sh) = env.window().android_drawable();
    if sw == 0 || sh == 0 || cw == 0. || ch == 0. {
        clear_outline();
        return;
    }
    let norm = |p: f32, d: u32| ((65535. * p / d as f32).round().clamp(0., 65535.)) as u64;
    let horizontal = |r: f32| norm(vx as f32 + vw as f32 * r / cw, sw);
    let vertical = |r: f32| norm(sh as f32 - vy as f32 - vh as f32 + vh as f32 * r / ch, sh);
    OUTLINE.store(
        horizontal(x) | (vertical(y) << 16) | (horizontal(x + w) << 32) | (vertical(y + h) << 48),
        Relaxed,
    );
}
pub fn present(env: &mut Environment) {
    let enabled = env.window().android_menu_allowed();
    let n = &mut env.window_mut().android_menu;
    if !n.seen {
        n.observe(None);
        clear_outline();
        return;
    }
    n.seen = false;
    if !enabled {
        n.hide();
        clear_outline();
        return;
    }
    let Some(scene) = n.scene else { return };
    if !n.visible || (!n.refresh && n.commands.is_empty()) {
        return;
    }
    if !ready(env, scene) {
        // A during the transition must never become a click on the next page.
        env.window_mut().android_menu.commands.clear();
        clear_outline();
        return;
    }
    let list = scan(env, scene);
    let (owner, page, difficulty) = scene;
    let n = &mut env.window_mut().android_menu;
    if n.scene != Some(scene) {
        return;
    }
    let cmd = n.commands.pop_front();
    n.refresh = false;
    if cmd == Some(Action::Back) {
        n.commands.clear();
        if let Some(back) = list
            .iter()
            .find(|b| matches!(b.id.as_str(), "BTN_BACK" | "BTN_CANCEL" | "BTN_NO"))
        {
            send(env, scene, back);
        }
        return;
    }
    let prior = n.prior.clone();
    let focus = if prior.is_empty() {
        list.iter()
            .position(|b| b.selectable() && selected(env, scene, &b.id))
    } else {
        None
    }
    .or_else(|| nav::initial(&list, &prior));
    let Some(i) = focus else {
        clear_outline();
        return;
    };
    let next = cmd.map(|c| nav::nearest(&list, i, c)).unwrap_or(i);
    // The phone UI owns the page arrows. For a controller, crossing the edge
    // of a chapter-card row turns the page automatically, matching the PC
    // behavior without exposing the two stock page-turn controls as focusable
    // choices. The native arrow still performs the real page transition.
    if let Some(action @ (Action::Left | Action::Right)) = cmd {
        if next == i && list.iter().any(|b| b.id.starts_with("CHAPTER_")) {
            let arrow = match action {
                Action::Left => "BTN_ARROW_LEFT",
                Action::Right => "BTN_ARROW_RIGHT",
                _ => unreachable!(),
            };
            if let Some(button) = list.iter().find(|b| b.id == arrow) {
                send(env, scene, button);
                let n = &mut env.window_mut().android_menu;
                n.prior.clear();
                n.refresh = true;
                clear_outline();
                return;
            }
        }
    }
    let i = next;
    let b = &list[i];
    let n = &mut env.window_mut().android_menu;
    n.prior = b.id.clone();
    if cmd == Some(Action::Confirm) {
        n.commands.clear();
    }
    outline(env, b.rect);
    if !ready(env, scene) || !valid(env, b) {
        return;
    }
    echo!(
        "[DSandroidMenu] page={} focus={} rect={:?}",
        page,
        b.id,
        b.rect
    );
    let selector = nav::selection(page, &b.id).is_some();
    let diff = nav::difficulty(&b.id).filter(|_| difficulty);
    if selector && !selected(env, scene, &b.id) {
        send(env, scene, b);
        return;
    }
    if let Some(value) = diff {
        if prior != b.id {
            let _: () = GuestFunction::from_addr_and_thumb_flag(SELECT, false)
                .call_from_host(env, (owner, value));
        }
    }
    if cmd == Some(Action::Confirm) {
        if selector || diff.is_some() {
            if let Some(ok) = list.iter().find(|v| v.id == "BTN_OK") {
                send(env, scene, ok)
            }
        } else {
            send(env, scene, b)
        }
    }
}
