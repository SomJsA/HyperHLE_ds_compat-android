// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

//! Controller navigation for the original 1.3.34 StoreWindow.
use super::{
    named_map, native_rect, opcode_matches, outline, ptr, send_layout_button, send_named_button,
    valid, word, RECT,
};
use crate::abi::{CallFromHost, GuestFunction};
use crate::ds_android_nav::{self as nav, Action, Button};
use crate::mem::ConstVoidPtr;
use crate::Environment;
use std::sync::OnceLock;

const POPUP: u32 = 0x274;
const PANEL_CLASS: u32 = 0x00a8_8588;
const ROW_CLASS: u32 = 0x00a8_8538;
const WINDOW_RECT: u32 = 0x001d_f74c;
const SELECT_ROW: u32 = 0x0029_88ec;
const POPUP_ANIMATING: u32 = 0x002b_eb8c;

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub(crate) enum Surface {
    List(u32),
    Confirmation(u32),
}

#[derive(Clone, Copy, Default)]
pub(crate) struct Focus {
    pub(crate) offline: bool,
    pub(crate) active: bool,
    accept: bool,
    scroll_until: u64,
}

impl Focus {
    pub(crate) fn change_surface(&mut self) {
        self.offline = false;
        self.accept = false;
        self.scroll_until = 0;
    }
}

#[derive(Clone, Copy)]
pub(crate) struct Store {
    pub(crate) owner: u32,
    pub(crate) window: u32,
    pub(crate) tabs: u32,
}

pub(crate) fn surface(env: &mut Environment, store: Store, popup_mode: u32) -> Option<Surface> {
    if popup_mode != 0 {
        let bin = env.bins.first()?;
        if bin.exported_symbols.get("__ZNK5Popup11IsAnimatingEv") != Some(&POPUP_ANIMATING)
            || !opcode_matches(
                env,
                POPUP_ANIMATING,
                &[0xe92d_40b0, 0xe590_1090, 0xe1a0_4000, 0xe28d_7008],
            )
        {
            return None;
        }
        let animating: bool = GuestFunction::from_addr_and_thumb_flag(POPUP_ANIMATING, false)
            .call_from_host(env, (store.owner + POPUP,));
        return (!animating).then_some(Surface::Confirmation(popup_mode));
    }
    if let Some(animator) = ptr(env, store.owner + 0x314) {
        if byte(env, animator + 0x18) != Some(0) {
            return None;
        }
    }
    word(env, store.tabs + 0x70)
        .filter(|mode| *mode <= 1)
        .map(Surface::List)
}

fn byte(env: &Environment, address: u32) -> Option<u8> {
    env.mem
        .get_bytes_fallible(ConstVoidPtr::from_bits(address), 1)?
        .first()
        .copied()
}

fn row_profile(env: &Environment) -> bool {
    static VERIFIED: OnceLock<bool> = OnceLock::new();
    *VERIFIED.get_or_init(|| {
        let Some(bin) = env.bins.first() else {
            return false;
        };
        [
            (
                SELECT_ROW,
                "__ZN10StorePanel15SetSelectedItemEi",
                [0xe92d_40f0, 0xe1c0_26d8],
            ),
            (
                WINDOW_RECT,
                "__ZN15ScrollingWindow13GetWindowRectEv",
                [0xe92d_40f0, 0xe28d_700c],
            ),
            (
                RECT,
                "__ZN12LayoutButton13GetActiveRectEv",
                [0xe92d_40f0, 0xe28d_700c],
            ),
        ]
        .iter()
        .all(|(addr, symbol, ops)| {
            bin.exported_symbols.get(*symbol) == Some(addr) && opcode_matches(env, *addr, ops)
        })
    })
}

fn send_tab(env: &mut Environment, store: Store, mode: u32) {
    let (offset, id) = if mode == 0 {
        (0x58, "BTN_SHOP")
    } else {
        (0x60, "BTN_INVENTORY")
    };
    let Some(widget) = ptr(env, store.tabs + offset) else {
        return;
    };
    let Some(vtable) = ptr(env, widget) else {
        return;
    };
    let button = Button {
        id: id.into(),
        widget,
        vtable,
        ..Default::default()
    };
    let sent = send_layout_button(env, &button);
    echo!("[DSAndroidStore] tab={id} dispatched={sent}");
}

fn rows(env: &Environment, window: u32) -> Option<(u32, Vec<(u32, u32)>)> {
    let panel = [0x70, 0xa0].into_iter().find_map(|offset| {
        ptr(env, window + offset).filter(|&p| word(env, p) == Some(PANEL_CLASS))
    })?;
    let begin = word(env, panel + 0x68)?;
    let bytes = word(env, panel + 0x6c)?.checked_sub(begin)?;
    if bytes == 0 || bytes % 8 != 0 || bytes > 8 * 1024 {
        return None;
    }
    env.mem
        .get_bytes_fallible(ConstVoidPtr::from_bits(begin), bytes)?;
    let rows = (0..bytes / 8)
        .filter_map(|i| {
            let widget = ptr(env, begin + i * 8)?;
            (word(env, widget) == Some(ROW_CLASS) && byte(env, widget + 0x24) == Some(1))
                .then_some((i, widget))
        })
        .collect();
    Some((panel, rows))
}

fn reveal_row(env: &mut Environment, window: u32, rows: &[(u32, u32)], at: usize) -> bool {
    let Some(clip) = native_rect(env, WINDOW_RECT, window) else {
        return false;
    };
    if clip[2] <= 16. || clip[3] <= 24. {
        return false;
    }
    // GetActiveRect is local to each cell. Use the window origin, current
    // scroll and native row heights to find its position, as on desktop.
    let mut y = clip[1] + word(env, window + 0x90).unwrap_or(0) as i32 as f32;
    for (i, &(_, widget)) in rows.iter().take(at + 1).enumerate() {
        let Some(rect) = native_rect(env, RECT, widget) else {
            return false;
        };
        if i != at {
            y += rect[3];
            continue;
        }
        let top = y + rect[1];
        let bottom = top + rect[3];
        let end = clip[1] + clip[3];
        // The native scroller leaves up to four pixels of row border clipped.
        let delta = if top < clip[1] - 4. {
            clip[1] - top
        } else if bottom > end + 4. {
            end - bottom
        } else {
            return false;
        };
        let x = clip[0] + clip[2] / 2.;
        let y = clip[1] + clip[3] / 2.;
        let target = y + delta.clamp(-clip[3] * 0.65, clip[3] * 0.65);
        env.window_mut()
            .ds_queue_action(format!("swipe {x} {y} {x} {target}"));
        return true;
    }
    false
}

fn list_action(env: &mut Environment, store: Store, focus: &mut Focus, frame: u64, action: Action) {
    if frame < focus.scroll_until || !row_profile(env) {
        return;
    }
    let Some((panel, rows)) = rows(env, store.window) else {
        return;
    };
    if rows.is_empty() {
        return;
    }
    let selected = word(env, store.window + 0xbc);
    let at = rows
        .iter()
        .position(|(i, _)| Some(*i) == selected)
        .unwrap_or(0);
    let at = match action {
        Action::Up => at.saturating_sub(1),
        Action::Down => (at + 1).min(rows.len() - 1),
        _ => at,
    };
    let (index, _) = rows[at];
    if selected != Some(index) {
        let _: () = GuestFunction::from_addr_and_thumb_flag(SELECT_ROW, false)
            .call_from_host(env, (panel, index));
        echo!(
            "[DSAndroidStore] row={index} selected={:?}",
            word(env, store.window + 0xbc)
        );
    }
    if reveal_row(env, store.window, &rows, at) {
        focus.scroll_until = frame.saturating_add(12);
        return;
    }
    if action == Action::Confirm && word(env, store.window + 0xbc) == Some(index) {
        let sent = send_named_button(env, store.owner + 0x1e0, "BTN_PURCHASE");
        echo!("[DSAndroidStore] transaction row={index} dispatched={sent}");
    }
}

fn cancel_button(id: &str) -> bool {
    matches!(id, "BTN_NO" | "BTN_CANCEL" | "BTN_BACK")
}

fn popup(env: &mut Environment, store: Store, focus: &mut Focus, action: Option<Action>) {
    let mut buttons = named_map(env, store.owner + POPUP + 0x38, |id| {
        cancel_button(id) || matches!(id, "BTN_YES" | "BTN_OK")
    });
    buttons.retain(|b| valid(env, b));
    let cancel = buttons.iter().position(|b| cancel_button(&b.id));
    if action == Some(Action::Back) {
        if let Some(at) = cancel {
            let sent = send_layout_button(env, &buttons[at]);
            echo!(
                "[DSAndroidIap] native back store={:#x} button={} dispatched={sent}",
                store.owner,
                buttons[at].id
            );
        }
        return;
    }
    if !focus.active || !row_profile(env) {
        return;
    }
    let accept = buttons.iter().position(|b| !cancel_button(&b.id));
    let Some(at) = (if focus.accept {
        accept.or(cancel)
    } else {
        cancel.or(accept)
    }) else {
        return;
    };
    for button in &mut buttons {
        if let Some(rect) = native_rect(env, RECT, button.widget) {
            button.cancel_focus = true;
            button.rect = rect;
        }
    }
    let at = match action {
        Some(action @ (Action::Left | Action::Right | Action::Up | Action::Down)) => {
            nav::nearest(&buttons, at, action)
        }
        _ => at,
    };
    let button = &buttons[at];
    focus.accept = !cancel_button(&button.id);
    if button.rect[2] > 0. && button.rect[3] > 0. {
        outline(env, button.rect);
    }
    if action == Some(Action::Confirm) {
        let sent = send_layout_button(env, button);
        echo!(
            "[DSAndroidStore] confirmation={} dispatched={sent}",
            button.id
        );
    }
}

/// Returns whether the controller selected the host's offline content entry.
pub(crate) fn navigate(
    env: &mut Environment,
    store: Store,
    surface: Surface,
    focus: &mut Focus,
    frame: u64,
    action: Option<Action>,
) -> bool {
    focus.active |= action.is_some();
    let Surface::List(mode) = surface else {
        popup(env, store, focus, action);
        return false;
    };
    match action {
        Some(Action::Back) => {
            focus.offline = false;
            let sent = send_named_button(env, store.owner + 0x1e0, "BTN_BACK");
            echo!(
                "[DSAndroidIap] native back store={:#x} button=BTN_BACK dispatched={sent}",
                store.owner
            );
        }
        Some(Action::Left) if focus.offline => focus.offline = false,
        Some(Action::Left) if mode == 1 => send_tab(env, store, 0),
        Some(Action::Right) if mode == 0 => send_tab(env, store, 1),
        Some(Action::Right) if !focus.offline => {
            focus.offline = true;
            echo!("[DSAndroidStore] focus=offline");
        }
        Some(Action::Confirm) if focus.offline => return true,
        Some(action @ (Action::Confirm | Action::Up | Action::Down)) => {
            focus.offline = false;
            list_action(env, store, focus, frame, action);
        }
        _ => (),
    }
    false
}
