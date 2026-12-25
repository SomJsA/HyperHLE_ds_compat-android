// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

//! Android adapter for the original 1.3.34 BenchPanel and BenchGrid.
//! Reuses the verified PC widget layout and native selection and purchase calls.
use super::{
    clear_outline, named_map, native_rect, opcode_matches, outline, ptr, valid, visible_rect, word,
    Scene, RECT, SEND,
};
use crate::abi::{CallFromHost, GuestFunction};
use crate::ds_android_nav::{self as nav, Action, Button};
use crate::mem::ConstVoidPtr;
use crate::window::DS_FRAME_COUNTER;
use crate::Environment;
use std::sync::{atomic::Ordering::Relaxed, OnceLock};

const BENCH: u32 = 0x00a7_b828;
const BENCH_WINDOW: u32 = 0x00a6_5908;
const BENCH_PANEL: u32 = 0x00a8_85d8;
const BENCH_ROW: u32 = 0x00a8_8628;
const BENCH_GRID: u32 = 0x00a8_8678;
const BENCH_NODE: u32 = 0x00a8_86b8;
const POPUP: u32 = 0x00a8_9128;
const WINDOW_RECT: u32 = 0x001d_f74c;
const ROW_WIDTH: u32 = 0x002a_5394;
const SELECT_ROW: u32 = 0x002a_5ce8;
const SET_SELECTED: u32 = 0x001c_da9c;
const IS_SELECTED: u32 = 0x001c_d9f4;
const PRE_INTERACT: u32 = 0x002a_0ab0;
const POPUP_ANIMATING: u32 = 0x002b_eb8c;
const POPUP_OFFSET: u32 = 0x220;

static PROFILE: OnceLock<bool> = OnceLock::new();

fn verified(env: &Environment) -> bool {
    *PROFILE.get_or_init(|| {
        if env.bundle.bundle_identifier() != "com.ea.deadspace.bv"
            || env.bundle.bundle_version() != "1.3.34"
        {
            return false;
        }
        let Some(bin) = env.bins.first() else { return false; };
        [
            (WINDOW_RECT, "__ZN15ScrollingWindow13GetWindowRectEv", [0xe92d40f0, 0xe28d700c]),
            (ROW_WIDTH, "__ZN9BenchItem8GetWidthEv", [0xe92d40f0, 0xe28d700c]),
            (SELECT_ROW, "__ZN10BenchPanel15SetSelectedItemEi", [0xe92d4080, 0xe5903060]),
            (SET_SELECTED, "__ZN12LayoutButton11SetSelectedEb", [0xe92d4080, 0xe1a0700d]),
            (IS_SELECTED, "__ZNK12LayoutButton10IsSelectedEv", [0xe5d01068, 0xe3510000]),
            (PRE_INTERACT, "__ZN15BenchGridButton11PreInteractEN12LayoutButton15InteractionTypeE", [0xe92d40f0, 0xe28d700c]),
            (POPUP_ANIMATING, "__ZNK5Popup11IsAnimatingEv", [0xe92d40b0, 0xe5901090]),
        ]
        .iter()
        .all(|(addr, symbol, ops)| {
            bin.exported_symbols.get(*symbol) == Some(addr) && opcode_matches(env, *addr, ops)
        })
    })
}

fn byte(env: &Environment, address: u32) -> Option<u8> {
    env.mem.get_bytes_fallible(ConstVoidPtr::from_bits(address), 1)?.first().copied()
}

fn active(env: &Environment) -> Option<(u32, u32)> {
    let (_, world) = env.window().android_menu.world_hud?;
    let player = ptr(env, world + 0xe0)?;
    if word(env, player) != Some(0x00a7_a4f8) {
        return None;
    }
    let phase = word(env, player + 0x208)?;
    if !(19..=21).contains(&phase) {
        return None;
    }
    let bench = ptr(env, player + 0x524)?;
    (word(env, bench) == Some(BENCH) && word(env, bench + 0x10) == Some(world) && verified(env))
        .then_some((bench, phase))
}

fn root(env: &Environment, bench: u32) -> Option<u32> {
    word(env, bench + 0x2d8).filter(|&p| p == bench + 0x2dc || p == bench + 0x360)
}

pub(super) fn observe_draw(env: &mut Environment, owner: u32) -> bool {
    let Some((bench, _)) = active(env) else { return false; };
    let popup = owner == bench + POPUP_OFFSET && word(env, owner) == Some(POPUP);
    let root = root(env, bench) == Some(owner);
    let state = &mut env.window_mut().android_menu;
    if popup {
        state.bench_popup_drawn = Some(owner);
    } else if root {
        state.bench_root_drawn = Some(owner);
    }
    popup || root
}

pub(super) fn observe_frame(env: &mut Environment) {
    let (drawn, popup_drawn) = {
        let state = &mut env.window_mut().android_menu;
        (state.bench_root_drawn.take(), state.bench_popup_drawn.take())
    };
    let Some((bench, phase)) = active(env) else { return; };
    let popup = bench + POPUP_OFFSET;
    let popup_open = word(env, popup) == Some(POPUP) && word(env, popup + 0x84).is_some_and(|mode| mode != 0);
    let page = if popup_open && popup_drawn == Some(popup) {
        nav::BENCH_POPUP
    } else if phase == 20 && !popup_open && popup_drawn != Some(popup)
        && drawn.is_some() && drawn == root(env, bench)
    {
        match word(env, bench + 0x214) {
            Some(6) => nav::BENCH_LIST,
            Some(7) => nav::BENCH_GRID,
            _ => nav::BENCH_TRANSITION,
        }
    } else {
        nav::BENCH_TRANSITION
    };
    let scene = Some((bench, page, false));
    if env.window().android_menu.scene != scene {
        clear_outline();
        echo!("[DSAndroidBench] frame={} phase={phase} mode={:?} page={page}",
            DS_FRAME_COUNTER.load(Relaxed), word(env, bench + 0x214));
    }
    env.window_mut().android_menu.observe(scene);
}

fn entity_visible(env: &Environment, widget: u32) -> bool {
    byte(env, widget + 0x24) == Some(1)
        && ptr(env, widget + 0x3c).and_then(|entity| byte(env, entity + 0x54)).is_some_and(|n| n != 0)
}

struct Rows {
    window: u32,
    panel: u32,
    clip: [f32; 4],
    items: Vec<(u32, Button)>,
}

fn rows(env: &mut Environment, widgets: &[Button]) -> Option<Rows> {
    let window = widgets.iter().find(|b| b.vtable == BENCH_WINDOW)?.widget;
    let panel = [0x70, 0xa0].into_iter()
        .filter_map(|offset| ptr(env, window + offset))
        .find(|&object| word(env, object) == Some(BENCH_PANEL))?;
    let begin = ptr(env, panel + 0x60)?;
    let bytes = word(env, panel + 0x64)?.checked_sub(begin)?;
    if bytes == 0 || bytes % 8 != 0 || bytes > 8 * 128 {
        return None;
    }
    let clip = native_rect(env, WINDOW_RECT, window)?;
    let scroll_x = word(env, window + 0x8c)? as i32 as f32;
    let scroll_y = word(env, window + 0x90)? as i32 as f32;
    let mut offset = 0.;
    let mut items = Vec::new();
    for index in 0..bytes / 8 {
        let Some(widget) = ptr(env, begin + index * 8) else { continue; };
        if word(env, widget) != Some(BENCH_ROW) || byte(env, widget + 0x24) != Some(1) {
            continue;
        }
        let width: i32 = GuestFunction::from_addr_and_thumb_flag(ROW_WIDTH, false)
            .call_from_host(env, (widget,));
        if let Some(mut rect) = native_rect(env, RECT, widget) {
            rect[0] += clip[0] + scroll_x + offset;
            rect[1] += clip[1] + scroll_y;
            items.push((index, Button { id: format!("BTN_ROW_{index}"), widget, vtable: BENCH_ROW, rect, cancel_focus: false }));
        }
        offset += width.max(1) as f32;
    }
    Some(Rows { window, panel, clip, items })
}

fn send(env: &mut Environment, widgets: &[Button], id: &str) {
    if let Some(button) = widgets.iter().find(|b| b.id == id && valid(env, b)) {
        let _: () = GuestFunction::from_addr_and_thumb_flag(SEND, false)
            .call_from_host(env, (button.widget,));
        echo!("[DSAndroidBench] action={id} frame={}", DS_FRAME_COUNTER.load(Relaxed));
    }
}

fn show_row(env: &mut Environment, row: &[f32; 4], clip: [f32; 4], reveal: bool) {
    let x = row[0].max(clip[0]);
    let y = row[1].max(clip[1]);
    let visible = [x, y, (row[0] + row[2]).min(clip[0] + clip[2]) - x,
        (row[1] + row[3]).min(clip[1] + clip[3]) - y];
    if visible_rect(visible) {
        outline(env, visible);
    } else {
        clear_outline();
    }
    let delta = if row[0] < clip[0] - 4. {
        clip[0] - row[0]
    } else if row[0] + row[2] > clip[0] + clip[2] + 4. {
        clip[0] + clip[2] - row[0] - row[2]
    } else {
        return;
    };
    if reveal && clip[2] > 16. && clip[3] > 24. {
        let [x, y] = [clip[0] + clip[2] / 2., clip[1] + clip[3] / 2.];
        let end = x + delta.clamp(-clip[2] * 0.65, clip[2] * 0.65);
        env.window_mut().ds_queue_action(format!("swipe {x} {y} {end} {y}"));
        let state = &mut env.window_mut().android_menu;
        state.bench_scroll_until = DS_FRAME_COUNTER.load(Relaxed).saturating_add(12);
        state.refresh = true;
    }
}

fn list(env: &mut Environment, widgets: &[Button], command: Option<Action>) {
    let Some(rows) = rows(env, widgets) else { clear_outline(); return; };
    let selected = word(env, rows.window + 0xa8);
    let Some(at) = rows.items.iter().position(|(index, _)| Some(*index) == selected)
        .or_else(|| (!rows.items.is_empty()).then_some(0))
    else { clear_outline(); return; };
    let next = match command {
        Some(Action::Left) => at.saturating_sub(1),
        Some(Action::Right) => (at + 1).min(rows.items.len() - 1),
        _ => at,
    };
    let (index, row) = &rows.items[next];
    if Some(*index) != selected {
        for (candidate, item) in &rows.items {
            if word(env, item.widget) == Some(BENCH_ROW) {
                let _: () = GuestFunction::from_addr_and_thumb_flag(SET_SELECTED, false)
                    .call_from_host(env, (item.widget, candidate == index));
            }
        }
        let _: () = GuestFunction::from_addr_and_thumb_flag(SELECT_ROW, false)
            .call_from_host(env, (rows.panel, *index));
        echo!("[DSAndroidBench] row={index} frame={}", DS_FRAME_COUNTER.load(Relaxed));
    }
    show_row(env, &row.rect, rows.clip, command.is_some());
    if command == Some(Action::Confirm) && word(env, rows.window + 0xa8) == Some(*index) {
        send(env, widgets, "BTN_UPGRADE");
    }
}

fn grid(env: &mut Environment, bench: u32, widgets: &[Button], command: Option<Action>) {
    let Some(kind) = word(env, bench + 0x1d0) else { return; };
    let mut nodes = Vec::new();
    for grid in widgets {
        if grid.vtable != BENCH_GRID || !entity_visible(env, grid.widget)
            || word(env, grid.widget + 0x58) != Some(bench)
            || word(env, grid.widget + 0x5c) != Some(kind)
        {
            continue;
        }
        for mut node in named_map(env, grid.widget + 0x78, nav::navigable_id) {
            if node.vtable == BENCH_NODE && entity_visible(env, node.widget) {
                if let Some(rect) = native_rect(env, RECT, node.widget) {
                    node.rect = rect;
                    nodes.push(node);
                }
            }
        }
    }
    nodes.sort_by(|a, b| a.rect[1].total_cmp(&b.rect[1]).then(a.rect[0].total_cmp(&b.rect[0])).then(a.id.cmp(&b.id)));
    let state = &env.window().android_menu;
    let prior = state.bench_focus.as_ref()
        .filter(|(owner, page, upgrade, _)| (*owner, *page, *upgrade) == (bench, nav::BENCH_GRID, kind))
        .map_or("", |(_, _, _, id)| id.as_str());
    let Some(at) = nav::initial(&nodes, prior) else { clear_outline(); return; };
    let next = command.map_or(at, |action| nav::nearest(&nodes, at, action));
    let node = &nodes[next];
    env.window_mut().android_menu.bench_focus = Some((bench, nav::BENCH_GRID, kind, node.id.clone()));
    outline(env, node.rect);
    echo!("[DSAndroidBench] node={} frame={}", node.id, DS_FRAME_COUNTER.load(Relaxed));
    if command != Some(Action::Confirm) || word(env, node.widget) != Some(BENCH_NODE)
        || !entity_visible(env, node.widget)
    {
        return;
    }
    let selected: bool = GuestFunction::from_addr_and_thumb_flag(IS_SELECTED, false)
        .call_from_host(env, (node.widget,));
    if !selected {
        let accepted: bool = GuestFunction::from_addr_and_thumb_flag(PRE_INTERACT, false)
            .call_from_host(env, (node.widget, 0u32));
        if !accepted { return; }
        let _: () = GuestFunction::from_addr_and_thumb_flag(SET_SELECTED, false)
            .call_from_host(env, (node.widget, true));
    }
    send(env, widgets, "BTN_PURCHASE");
}

fn popup(env: &mut Environment, owner: u32, mut controls: Vec<Button>, command: Option<Action>) {
    if word(env, owner) != Some(POPUP) || word(env, owner + 0x84).unwrap_or(0) == 0 {
        return;
    }
    let animating: bool = GuestFunction::from_addr_and_thumb_flag(POPUP_ANIMATING, false)
        .call_from_host(env, (owner,));
    if animating {
        let state = &mut env.window_mut().android_menu;
        state.commands.clear();
        state.refresh = true;
        clear_outline();
        return;
    }
    if command == Some(Action::Back) {
        send(env, &controls, "BTN_NO");
        return;
    }
    controls.retain(|button| valid(env, button) && matches!(button.id.as_str(), "BTN_OK" | "BTN_YES" | "BTN_NO"));
    for button in &mut controls {
        button.cancel_focus = true;
        if let Some(rect) = native_rect(env, RECT, button.widget) {
            button.rect = rect;
        }
    }
    let prior = env.window().android_menu.prior.as_str();
    let at = controls.iter().position(|b| b.id == prior && b.selectable())
        .or_else(|| controls.iter().position(|b| matches!(b.id.as_str(), "BTN_OK" | "BTN_YES") && b.selectable()));
    let Some(at) = at else { clear_outline(); return; };
    let next = command.map_or(at, |action| nav::nearest(&controls, at, action));
    let button = &controls[next];
    env.window_mut().android_menu.prior.clone_from(&button.id);
    outline(env, button.rect);
    if command == Some(Action::Confirm) {
        send(env, &controls, &button.id);
    }
}

pub(super) fn present(env: &mut Environment, (bench, page, _): Scene) {
    let state = &mut env.window_mut().android_menu;
    if page == nav::BENCH_TRANSITION {
        state.commands.clear();
        return;
    }
    if !state.visible || (!state.refresh && state.commands.is_empty()) {
        return;
    }
    // Back wins over a same-frame confirmation. Never replay an action
    // collected during an animation or pending scroll.
    let back = state.commands.contains(&Action::Back);
    if !back && DS_FRAME_COUNTER.load(Relaxed) < state.bench_scroll_until {
        state.commands.clear();
        return;
    }
    let command = if back { Some(Action::Back) } else { state.commands.pop_front() };
    if matches!(command, Some(Action::Back | Action::Confirm)) {
        state.commands.clear();
    }
    state.refresh = false;

    if page == nav::BENCH_POPUP {
        let owner = bench + POPUP_OFFSET;
        let controls = named_map(env, owner + 0x38, nav::navigable_id);
        popup(env, owner, controls, command);
    } else if let Some(handler) = root(env, bench) {
        let controls = named_map(env, handler + 0x38, |_| true);
        if command == Some(Action::Back) {
            send(env, &controls, "BTN_BACK");
        } else if page == nav::BENCH_LIST {
            list(env, &controls, command);
        } else {
            grid(env, bench, &controls, command);
        }
    }
}
