// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at https://mozilla.org/MPL/2.0/.

//! Android 1.3.34 only. Run on the guest thread at present, including
//! frames without a colour clear. Leave the touch and camera paths alone.
use super::gles_guest::{
    ds_press_live_interact, ds_refresh_action_forwarders, ds_try_current_prompt_gesture, ekey_fwds,
};
use crate::abi::{CallFromHost, GuestFunction};
use crate::ds_android_pad::{self as pad, Firing, Input, Weapon, ZeroGButton};
use crate::ds_chapter_overlay::word;
use crate::mem::{ConstVoidPtr, MutPtr};
use crate::Environment;

struct PendingRelease {
    player: u32,
    weapon: Option<u32>,
    lower: bool,
    since: std::time::Instant,
}

struct PendingStoreEntry {
    world: u32,
    player: u32,
    actor: u32,
    reset_id: u64,
    since: std::time::Instant,
}

#[derive(Default)]
pub(super) struct State {
    supported: Option<bool>,
    owner: Option<u32>,
    zero_g_owner: Option<u32>,
    moving: bool,
    aim_owned: bool,
    // Compare only with a freshly resolved player. Never dereference a cached owner.
    pending_release: Option<PendingRelease>,
    pending_store_entry: Option<PendingStoreEntry>,
    raise_wait: u8,
    lease: Option<(u32, u32)>,
    firing: Firing,
    forwarder: Option<u32>,
}

fn supported(env: &Environment) -> bool {
    if env.bundle.bundle_identifier() != "com.ea.deadspace.bv" {
        return false;
    }
    let Some(bin) = env.bins.first() else {
        return false;
    };
    [
        ("__ZN10GameObject6GetHudEv", 0x30474, 0xe92d4080),
        (
            "__ZN18GameObjectPlayable7OnEventERKN2im5EventE",
            0x53dc8,
            0xe92d40f0,
        ),
        ("__ZN18GameObjectPlayable9SetAimingEb", 0x3f884, 0xe92d40f0),
        (
            "__ZN25InputForwarderTapToAction10SendActionEv",
            0xe55cc,
            0xe92d4080,
        ),
        (
            "__ZN18GameObjectPlayable10StartSlashEv",
            0x4fa4c,
            0xe92d40f0,
        ),
        (
            "__ZN18GameObjectPlayable10StartStompEv",
            0x4fc64,
            0xe92d40f0,
        ),
    ]
    .iter()
    .all(|&(sym, addr, op)| {
        bin.exported_symbols.get(sym) == Some(&addr) && word(env, addr) == Some(op)
    }) && word(env, 0xa62e14) == Some(0xa61e98)
        && word(env, 0xa7a500) == Some(0x53dc8)
        && word(env, 0x5d520) == Some(0xe5900030)
        && word(env, 0x5d660) == Some(0xed902a0b)
}

fn byte(env: &Environment, base: u32, at: u32) -> Option<u8> {
    env.mem
        .get_bytes_fallible(ConstVoidPtr::from_bits(base.checked_add(at)?), 1)?
        .first()
        .copied()
}
fn field(env: &Environment, base: u32, at: u32) -> Option<u32> {
    word(env, base.checked_add(at)?)
}
fn ptr(env: &Environment, base: u32, at: u32) -> Option<u32> {
    field(env, base, at).filter(|p| (0x1000..=0xffff_e000).contains(p) && p & 3 == 0)
}
fn hud_player(env: &mut Environment) -> Option<(u32, u32)> {
    let hud: u32 = GuestFunction::from_addr_and_thumb_flag(0x30474, false).call_from_host(env, ());
    if hud < 0x1000 {
        return None;
    }
    let world = ptr(env, hud, 4)?;
    let p = ptr(env, world, 0xe0)?;
    (word(env, p) == Some(0xa7a4f8)).then_some((hud, p))
}

fn in_zero_g(env: &mut Environment, player: u32) -> bool {
    const ADDRESS: u32 = 0x2c74c;
    const NAME: &str = "__ZNK10GameObject20IsInZeroGEnvironmentEv";
    let expected = [0xe92d40f0, 0xe28d700c, 0xe92d0d00, 0xe24dd018];
    if env.bins.first().and_then(|bin| bin.exported_symbols.get(NAME)) != Some(&ADDRESS)
        || !expected.into_iter().enumerate().all(|(i, op)| {
            word(env, ADDRESS + 4 * i as u32) == Some(op)
        })
    {
        return false;
    }
    let result: u32 =
        GuestFunction::from_addr_and_thumb_flag(ADDRESS, false).call_from_host(env, (player,));
    result != 0
}

fn melee_prompt(env: &Environment, hud: u32) -> Option<pad::Melee> {
    let stomp = byte(env, hud, 0x1cd)? != 0;
    let saw = byte(env, hud, 0x1ce)? != 0;
    let select_stomp = byte(env, hud, 0x1cc)? != 0;
    pad::shown_melee(stomp, saw, select_stomp)
}

fn play_melee(env: &mut Environment, hud: u32, player: u32, action: pad::Melee, source: &str) {
    // From idle, StateTransition records previous state 0. The stock
    // reload/weapon substates have additional native weapon dereferences.
    if field(env, hud, 0x234) != Some(0) || field(env, player, 0x208) != Some(0)
        || !byte(env, hud, 0x1c4).is_some_and(|flags| flags & 1 == 0)
        || !byte(env, player, 0x1a4).is_some_and(|flags| flags & 2 == 0)
        || (action == pad::Melee::Saw && !byte(env, player, 0x519).is_some_and(|learned| learned != 0))
    {
        return;
    }
    let Some(world) = ptr(env, hud, 4).filter(|world| ptr(env, player, 0x10) == Some(*world)) else {
        return;
    };
    let model_root = ptr(env, player, 0x44).and_then(|model| ptr(env, model, 8));
    let body = ptr(env, player, 0x4c);
    if model_root.and_then(|root| field(env, root, 0x150)).is_none()
        || body.and_then(|body| field(env, body, 0x18c)).is_none()
        || (byte(env, player, 0x1e0) == Some(1) && ptr(env, world, 0x1c).is_none())
        || (byte(env, player, 0x1e1) == Some(1) && weapon(env, player).is_none())
    {
        return;
    }
    let shown = melee_prompt(env, hud);
    let addr = match action {
        pad::Melee::Saw => 0x0004_fa4c,
        pad::Melee::Stomp => 0x0004_fc64,
    };
    let _: () =
        GuestFunction::from_addr_and_thumb_flag(addr, false).call_from_host(env, (player,));
    log!("[DSandroidPad] melee={action:?} source={source} prompt={shown:?} state={:?}",
        field(env, player, 0x208));
}

/// Try the visible prompts first. Returning false leaves a fresh edge for a
/// holstered saw in the regular combat path.
fn claim_context_shoulder(env: &mut Environment, input: Input) -> bool {
    if !env.window().android_menu_allowed() || env.window().android_menu.scene.is_some()
        || crate::ds_android_iap::in_store()
    {
        return true;
    }
    let Some((hud, player)) = hud_player(env) else {
        return true;
    };
    let state = field(env, player, 0x208);
    if matches!(state, Some(9 | 10)) {
        if let Some(message) = ds_try_current_prompt_gesture(env, false) {
            echo!("[DSandroidPad] context=QTE");
            echo!("{}", message);
        }
        return true;
    }
    if field(env, hud, 0x234) != Some(0) || state.is_none_or(pad::station_owns_input) {
        return true;
    }
    if state == Some(0) && byte(env, hud, 0x1c4).is_some_and(|flags| flags & 1 == 0) {
        if let Some(action) = melee_prompt(env, hud) {
            // A prompted LB can act even with the weapon already raised,
            // but it must not consume a simultaneous fire or raise request.
            if !input.raise && !input.rt_pressed && !input.toggle
                && input.press.is_none() && input.fire.is_none()
                && input.weapon.is_none() && input.zero_g.is_none()
            {
                play_melee(env, hud, player, action, "context-prompt");
            }
            return true;
        }
    }
    if !matches!(state, Some(0 | 3 | 6)) {
        return true;
    }
    if try_station_entry(env) || ds_press_live_interact(env) {
        log!("[DSandroidPad] context=interact");
        return true;
    }
    false
}

// Original SendDPadEvent layout, identical to the PC 1.3.34 profile.
fn direction(env: &mut Environment, p: u32, (x, y): (f32, f32), aim: bool, sprint: Option<bool>) {
    let v = pad::movement(x, y, aim, pad::DEFAULT_AIM_WALK_LIMIT, sprint);
    let buf = env.mem.alloc(24);
    for (i, bits) in pad::vector_event(1, v.x, v.y, v.sprint)
        .into_iter()
        .enumerate()
    {
        env.mem
            .write(MutPtr::<u32>::from_bits(buf.to_bits() + 4 * i as u32), bits);
    }
    let _: u32 = GuestFunction::from_addr_and_thumb_flag(0x53dc8, false)
        .call_from_host(env, (p, buf.to_bits()));
    env.mem.free(buf);
}

const BENCH_VTABLE: u32 = 0x00a7_b828;
const STORE_VTABLE: u32 = 0x00a7_b648;
const BENCH_CAN_INTERACT: u32 = 0x000b_5b84;
const BENCH_INTERACT: u32 = 0x000b_58fc;
const STORE_CAN_INTERACT: u32 = 0x0009_165c;
const STORE_INTERACT: u32 = 0x0009_2f84;

fn bench_entry_supported(env: &Environment) -> bool {
    if env.bundle.bundle_version() != "1.3.34" || !supported(env) {
        return false;
    }
    let Some(bin) = env.bins.first() else {
        return false;
    };
    [
        (
            "__ZN9GameWorld14GetFirstObjectEN10GameObject4TypeE",
            0xdb8c,
            [0xe92d_40b0, 0xe1c1_44d4],
        ),
        (
            "__ZN5Bench11CanInteractERK11btTransform",
            BENCH_CAN_INTERACT,
            [0xe92d_4090, 0xe590_1214],
        ),
        (
            "__ZN5Bench10OnInteractEv",
            BENCH_INTERACT,
            [0xe92d_40f0, 0xe28d_700c],
        ),
        (
            "__ZN5Store11CanInteractERK11btTransform",
            STORE_CAN_INTERACT,
            [0xe92d_40f0, 0xe28d_700c],
        ),
    ]
    .iter()
    .all(|&(name, addr, [first, second])| {
        bin.exported_symbols.get(name) == Some(&addr)
            && word(env, addr) == Some(first)
            && word(env, addr + 4) == Some(second)
    })
        && word(env, 0xdd3c) == Some(0xe596_0044)
        && word(env, 0xdd40) == Some(0xe790_8185)
}

fn station_position(env: &Environment, transform: u32) -> Option<[f32; 3]> {
    let position = transform.checked_add(0x40)?;
    let coordinates = [
        word(env, position)?,
        word(env, position + 4)?,
        word(env, position + 8)?,
    ]
    .map(f32::from_bits);
    coordinates
        .iter()
        .all(|value| value.is_finite())
        .then_some(coordinates)
}

struct StationCandidate {
    actor: u32,
    transform: u32,
    vtable: u32,
    distance: f32,
}

fn station_candidates(env: &Environment, world: u32, player: u32) -> Option<Vec<StationCandidate>> {
    let player_position = station_position(env, ptr(env, player, 0x4c)?)?;
    // GetFirstObject and AreEnemiesActive both walk this live vector. Each
    // eight-byte shared-pointer entry starts with the original actor pointer.
    // Read a bounded snapshot on interaction, with no heap scan or stale cache.
    let begin = ptr(env, world, 0x44)?;
    let len = field(env, world, 0x48)?.checked_sub(begin)?;
    if len == 0 || len > 8 * 4096 || len % 8 != 0 {
        return None;
    }
    let items = env.mem.get_bytes_fallible(ConstVoidPtr::from_bits(begin), len)?;
    let mut stations = Vec::new();
    for item in items.chunks_exact(8) {
        let actor = u32::from_le_bytes(item[..4].try_into().unwrap());
        let Some(vtable @ (BENCH_VTABLE | STORE_VTABLE)) = word(env, actor) else {
            continue;
        };
        if field(env, actor, 0x10) != Some(world) || byte(env, actor, 0x164) != Some(1) {
            continue;
        }
        let Some(transform) = ptr(env, actor, 0x4c) else {
            continue;
        };
        let Some(position) = station_position(env, transform) else {
            continue;
        };
        let distance = position
            .into_iter()
            .zip(player_position)
            .map(|(a, b)| (a - b) * (a - b))
            .sum::<f32>();
        if distance.is_finite() {
            stations.push(StationCandidate {
                actor,
                transform,
                vtable,
                distance,
            });
        }
    }
    stations.sort_by(|a, b| a.distance.total_cmp(&b.distance));
    Some(stations)
}

/// Try the closest eligible station using the game's own interaction gates.
pub(super) fn try_station_entry(env: &mut Environment) -> bool {
    if !bench_entry_supported(env) {
        return false;
    }
    let Some((hud, player)) = hud_player(env) else {
        return false;
    };
    let Some(world) = ptr(env, hud, 4) else {
        return false;
    };
    let phase = field(env, player, 0x208);
    if phase.is_some_and(pad::station_owns_input)
        && ptr(env, player, 0x528).is_some_and(|store| {
            word(env, store) == Some(STORE_VTABLE) && field(env, store, 0x10) == Some(world)
        })
    {
        // The Store already owns this player's interaction. In particular,
        // a second press while its UI is opening must never reach a world object.
        return true;
    }
    let reload = store_waits_for_reload(phase);
    if field(env, hud, 0x234) != Some(0) || (!reload && !matches!(phase, Some(0 | 3))) {
        return false;
    }
    let Some(stations) = station_candidates(env, world, player) else {
        return false;
    };
    let can_interact = |env: &mut Environment, site: &StationCandidate, predicate| {
        let accepted: bool = GuestFunction::from_addr_and_thumb_flag(predicate, false)
            .call_from_host(env, (site.actor, site.transform));
        accepted
    };
    let Some((station, interact)) = stations.iter().find_map(|site| {
        let (predicate, interact) = match site.vtable {
            BENCH_VTABLE => (BENCH_CAN_INTERACT, BENCH_INTERACT),
            STORE_VTABLE => (STORE_CAN_INTERACT, STORE_INTERACT),
            _ => return None,
        };
        can_interact(env, site, predicate).then_some((site, interact))
    }) else {
        return false;
    };
    // On an unfamiliar Store body keep the original generic path.
    if interact == STORE_INTERACT {
        if !store_entry_supported(env) { return false; }
        if reload && store_reload_profile_supported(env) {
            defer_store(env, world, player, station.actor);
            return true;
        }
    }
    if !matches!(phase, Some(0 | 3)) { return false; }
    enter_station(env, player, station.actor, interact)
}

fn store_entry_supported(env: &Environment) -> bool {
    env.bins.first().is_some_and(|bin| {
        bin.exported_symbols.get("__ZN5Store10OnInteractEv") == Some(&STORE_INTERACT)
            && word(env, STORE_INTERACT) == Some(0xe92d_40f0)
            && word(env, STORE_INTERACT + 4) == Some(0xe28d_700c)
            && word(env, STORE_INTERACT + 8) == Some(0xe92d_0500)
            && word(env, STORE_INTERACT + 12) == Some(0xe24d_d024)
    })
}

fn store_reload_profile_supported(env: &Environment) -> bool {
    env.bins.first().is_some_and(|bin| {
        bin.exported_symbols.get("__ZN18GameObjectPlayable9TryReloadEb") == Some(&0x0005_054c)
            && word(env, 0x0005_0644) == Some(0xe3a0_1006)
            && word(env, 0x0005_064c) == Some(0xebff_dfdd)
    })
}

fn store_waits_for_reload(phase: Option<u32>) -> bool {
    // TryReload transitions to state 6. A and X can also be in the same
    // event batch, before the pending reload is dispatched by the GL hook.
    pad::store_reload_busy(phase, crate::window::DS_RKEY_RELOAD.load(std::sync::atomic::Ordering::Relaxed))
}

fn defer_store(env: &mut Environment, world: u32, player: u32, actor: u32) {
    let reset_id = env.window().android_input_reset_id;
    let slot = &mut env.framework_state.opengles.android_pad.pending_store_entry;
    if slot.as_ref().is_some_and(|p| (p.world, p.player, p.actor, p.reset_id) == (world, player, actor, reset_id)) {
        return;
    }
    *slot = Some(PendingStoreEntry { world, player, actor, reset_id, since: std::time::Instant::now() });
    echo!("[DSAndroidIap] deferred native entry store={actor:#x} reason=reload t_ms={}", pad::ms());
}

pub(super) fn defer_store_forwarder_during_reload(env: &mut Environment, actor: u32) -> bool {
    if word(env, actor) != Some(STORE_VTABLE) || !bench_entry_supported(env)
        || !store_entry_supported(env) || !store_reload_profile_supported(env)
    {
        return false;
    }
    let Some((hud, player)) = hud_player(env) else { return false; };
    let Some(world) = ptr(env, hud, 4) else { return false; };
    if field(env, actor, 0x10) != Some(world) || !store_waits_for_reload(field(env, player, 0x208))
    {
        return false;
    }
    if field(env, hud, 0x234) == Some(0) {
        defer_store(env, world, player, actor);
    }
    true
}

pub(super) fn has_deferred_store(env: &Environment) -> bool {
    env.framework_state.opengles.android_pad.pending_store_entry.is_some()
}

pub(super) fn store_owns_player(env: &mut Environment) -> bool {
    if !bench_entry_supported(env) { return false; }
    let Some((hud, player)) = hud_player(env) else { return false; };
    let Some(world) = ptr(env, hud, 4) else { return false; };
    field(env, player, 0x208).is_some_and(pad::station_owns_input)
        && ptr(env, player, 0x528).is_some_and(|store| {
            word(env, store) == Some(STORE_VTABLE) && field(env, store, 0x10) == Some(world)
        })
}

fn resume_deferred_store(env: &mut Environment) {
    let Some(pending) = env.framework_state.opengles.android_pad.pending_store_entry.take() else { return; };
    if pending.since.elapsed() >= std::time::Duration::from_secs(4)
        || !env.window().android_menu_allowed()
        || env.window().android_input_reset_id != pending.reset_id
        || env.window().android_menu.scene.is_some()
    {
        echo!("[DSAndroidIap] deferred entry cancelled store={:#x}", pending.actor);
        return;
    }
    let Some((hud, player)) = hud_player(env) else { return; };
    if player != pending.player || ptr(env, hud, 4) != Some(pending.world)
        || field(env, hud, 0x234) != Some(0)
        || word(env, pending.actor) != Some(STORE_VTABLE)
        || field(env, pending.actor, 0x10) != Some(pending.world)
        || byte(env, pending.actor, 0x164) != Some(1)
        || field(env, pending.actor, 0x1d0) != Some(0)
    {
        return;
    }
    let phase = field(env, player, 0x208);
    if store_waits_for_reload(phase) {
        env.framework_state.opengles.android_pad.pending_store_entry = Some(pending);
        return;
    }
    if !matches!(phase, Some(0 | 3)) || !store_entry_supported(env) { return; }
    let Some(transform) = ptr(env, pending.actor, 0x4c) else { return; };
    let eligible: bool = GuestFunction::from_addr_and_thumb_flag(STORE_CAN_INTERACT, false)
        .call_from_host(env, (pending.actor, transform));
    if eligible {
        echo!("[DSAndroidIap] resuming deferred native entry store={:#x} phase={phase:?} t_ms={}", pending.actor, pad::ms());
        enter_station(env, player, pending.actor, STORE_INTERACT);
    }
}

fn enter_station(env: &mut Environment, player: u32, actor: u32, interact: u32) -> bool {
    env.window_mut().android_station_release_input();
    let mut state = std::mem::take(&mut env.framework_state.opengles.android_pad);
    state.pending_store_entry = None;
    if state.owner == Some(player) && state.moving {
        direction(env, player, (0., 0.), false, None);
    }
    state.end(env, Some(player));
    env.framework_state.opengles.android_pad = state;
    let entered: u32 = GuestFunction::from_addr_and_thumb_flag(interact, false)
        .call_from_host(env, (actor,));
    let entered = entered != 0;
    if interact == STORE_INTERACT {
        let phase = field(env, player, 0x208);
        let state = field(env, actor, 0x1d0);
        let owns_store = field(env, player, 0x528) == Some(actor);
        echo!(
            "[DSAndroidIap] native entry store={actor:#x} accepted={entered} \
             phase={phase:?} state={state:?} owns_store={owns_store}"
        );
        // This edge already reached the original Store handler. Never forward
        // the same press to a pickup or door after an attempted opening.
        return true;
    }
    if entered {
        crate::ds_android_menu::claim_bench_entry(env, actor);
    }
    echo!("[DSAndroidBench] entry actor={actor:#x} accepted={entered}");
    entered
}

fn forwarder(env: &Environment, f: u32, p: u32) -> bool {
    word(env, f) == Some(0xa7d1e8) && field(env, f, 8) == Some(p) && field(env, f, 0x1c) == Some(6)
}
fn action(env: &mut Environment, s: &mut State, p: u32) -> bool {
    // Match the currently owned player, never another action-6 target. Do
    // not hold a lock over guest execution or re-scan the heap on each shot.
    fn find(env: &Environment, p: u32) -> Option<u32> {
        ekey_fwds()
            .lock()
            .ok()?
            .iter()
            .copied()
            .find(|&f| forwarder(env, f, p) && byte(env, f, 4).is_some_and(|v| v != 0))
    }
    let mut f = s
        .forwarder
        .filter(|&f| forwarder(env, f, p) && byte(env, f, 4).is_some_and(|v| v != 0))
        .or_else(|| find(env, p));
    if f.is_none() && ds_refresh_action_forwarders(env, 30) {
        f = find(env, p);
    }
    s.forwarder = f;
    let Some(f) = f else {
        return false;
    };
    let _: () = GuestFunction::from_addr_and_thumb_flag(0xe55cc, false).call_from_host(env, (f,));
    true
}

// PC persistent aim temporarily changes only the original idle timeout.
// Restore it when the input or owner ends, including pause and disconnect.
const HELD: u32 = 0x7fff_ffff;
fn hold(env: &mut Environment, s: &mut State, yes: bool) {
    if !yes {
        if let Some((addr, old)) = s.lease.take() {
            if word(env, addr) == Some(HELD) {
                env.mem.write(MutPtr::<u32>::from_bits(addr), old);
            }
        }
    } else if s.lease.is_none()
        && word(env, 0x55514) == Some(0xeb00a3cb)
        && word(env, 0x55518) == Some(0xe59001bc)
        && word(env, 0x7e448) == Some(0xe92d40f0)
    {
        let tweaks: u32 =
            GuestFunction::from_addr_and_thumb_flag(0x7e448, false).call_from_host(env, ());
        let Some(addr) = tweaks.checked_add(0x1bc).filter(|_| tweaks >= 0x1000) else {
            return;
        };
        if let Some(old) = word(env, addr).filter(|v| (1..=600000).contains(v)) {
            env.mem.write(MutPtr::<u32>::from_bits(addr), HELD);
            s.lease = Some((addr, old));
        }
    }
}

// PC STANDARD_WEAPON_ABI, with the four slots checked against the bundled
// game's actual vtables. They are OnTilt, OnAbort, IsHolding and IsAlt.
fn weapon(env: &Environment, p: u32) -> Option<(u32, u32, [u32; 4])> {
    let index = field(env, p, 0x2ec).filter(|&v| v <= 5)?;
    let w = ptr(env, p, 0x2d4 + 4 * index)?;
    let vt = word(env, w)?;
    let calls = match vt {
        0xa7ace8 => [0x739f4, 0x72904, 0x72238, 0x72940],
        0xa7b9f8 => [0xba034, 0xb9da0, 0xb78b0, 0xbb230],
        0xa7c1c8 => [0xd06a0, 0xd0654, 0xcece4, 0xcef2c],
        0xa7dea8 => [0x124c5c, 0x1241a4, 0x72238, 0x1243c0],
        0xa8a498 => [0x307788, 0x3096d8, 0x30778c, 0x3079d0],
        _ => return None,
    };
    [0x180, 0x188, 0x190, 0x19c]
        .into_iter()
        .zip(calls)
        .all(|(offset, entry)| field(env, vt, offset) == Some(entry))
        .then_some((w, vt, calls))
}

fn abort(env: &mut Environment, w: u32, calls: [u32; 4]) {
    let held: u32 = GuestFunction::from_addr_with_thumb_bit(calls[2]).call_from_host(env, (w,));
    if held != 0 {
        let _: () = GuestFunction::from_addr_with_thumb_bit(calls[1]).call_from_host(env, (w,));
    }
}

// Only a button-down we actually dispatched owns a stop. Check the live
// player weapon and its native hold state before touching that weapon.
fn stop_owned_fire(env: &mut Environment, p: u32, owned: Option<u32>) {
    if let Some(id) = owned {
        if let Some((w, _, calls)) = weapon(env, p).filter(|item| item.0 == id) {
            abort(env, w, calls);
        }
    }
}

fn shoot(env: &mut Environment, s: &mut State, p: u32, input: Input, aiming: bool) {
    if !input.toggle && input.press.is_none() && !s.firing.active() {
        return;
    }
    let Some((w, vt, calls)) = weapon(env, p) else {
        s.firing = Firing::default();
        return;
    };
    let alt: u32 = GuestFunction::from_addr_with_thumb_bit(calls[3]).call_from_host(env, (w,));
    let ready = aiming
        && (!matches!(vt, 0xa7b9f8 | 0xa7c1c8 | 0xa7dea8) || field(env, w, 0x23c) == Some(0));
    let settled = if vt == 0xa7ace8 && ready {
        let target: u32 = GuestFunction::from_addr_and_thumb_flag(0x5d520, false)
            .call_from_host(env, (w + 0x244,));
        let actual: u32 = GuestFunction::from_addr_and_thumb_flag(0x5d660, false)
            .call_from_host(env, (w + 0x244,));
        (f32::from_bits(target) - f32::from_bits(actual)).abs() <= 0.5
    } else {
        true
    };
    let effects = s.firing.update(
        Weapon {
            id: w,
            alt: alt != 0,
            has_mode: vt != 0xa8a498,
            ready,
            settled,
        },
        input,
    );
    if effects.stop {
        abort(env, w, calls);
    }
    if effects.tilt {
        let _: () = GuestFunction::from_addr_with_thumb_bit(calls[0]).call_from_host(env, (w,));
    }
    if effects.fire {
        if !weapon(env, p).is_some_and(|v| v.0 == w) || byte(env, p, 0x1e1) != Some(1) {
            s.firing = Firing::default();
            return;
        }
        let before = field(env, w, 0x168);
        let sent = action(env, s, p);
        if !sent && !effects.tap {
            s.firing.missed();
        }
        log!(
            "[DSandroidPad] shot dispatched={} alt={} ammo={:?}->{:?}",
            sent,
            alt,
            before,
            field(env, w, 0x168)
        );
        if effects.tap && sent {
            abort(env, w, calls);
        }
    }
}

// The PC 1.3.34 HUD reads a synchronous borrowed wchar32 view, never a
// host-owned string. Only close the RIG opened for this request.
fn select_weapon(env: &mut Environment, hud: u32, index: usize) {
    const BUTTONS: [(&str, u32); 5] = [
        ("BTN_PLASMA", 0x8ee68c),
        ("BTN_RIPPER", 0x8ee6b8),
        ("BTN_LINEGUN", 0x8ee6e4),
        ("BTN_CORER", 0x8ee714),
        ("BTN_BURST", 0x8ee73c),
    ];
    const RIG: (&str, u32) = ("BTN_RIG", 0x8ee380);
    let Some(&button) = BUTTONS.get(index) else {
        return;
    };
    let matches = |(name, addr): (&str, u32)| {
        name.bytes()
            .enumerate()
            .all(|(i, b)| word(env, addr + 4 * i as u32) == Some(b as u32))
    };
    if !matches(RIG)
        || !matches(button)
        || ![0xe92d40f0, 0xe28d700c, 0xe92d0d00, 0xe24ddf42]
            .into_iter()
            .enumerate()
            .all(|(i, v)| word(env, 0x194158 + 4 * i as u32) == Some(v))
        || word(env, 0x18b9ec) != Some(0xe92d4090)
    {
        return;
    }
    let allowed: u32 =
        GuestFunction::from_addr_and_thumb_flag(0x18b9ec, false).call_from_host(env, (hud,));
    if allowed == 0 || field(env, hud, 0x234) != Some(0) {
        return;
    }
    let send = |env: &mut Environment, (name, start): (&str, u32)| {
        let end = start + name.len() as u32 * 4;
        let buf = env.mem.alloc(24);
        for (i, v) in [0, 0, start, end, end, 0].into_iter().enumerate() {
            env.mem
                .write(MutPtr::<u32>::from_bits(buf.to_bits() + 4 * i as u32), v);
        }
        let result: u32 = GuestFunction::from_addr_and_thumb_flag(0x194158, false)
            .call_from_host(env, (hud, buf.to_bits()));
        env.mem.free(buf);
        result
    };
    send(env, RIG);
    if field(env, hud, 0x234) == Some(1) {
        let result = send(env, button);
        if field(env, hud, 0x234) == Some(1) {
            send(env, RIG);
        }
        log!("[DSandroidPad] weapon={} native={}", button.0, result);
    }
}
fn shortcut(env: &mut Environment, hud: u32, p: u32, state: u32, turn: bool) {
    if ![
        (0x3ae60, 0xe59001a4),
        (0x3aee8, 0xe5d011a4),
        (0x4af1c, 0xe92d40f0),
        (0x2f7e64, 0xe92d4080),
    ]
    .into_iter()
    .all(|(a, v)| word(env, a) == Some(v))
    {
        return;
    }
    if turn && state == 0 {
        let allowed: u32 =
            GuestFunction::from_addr_and_thumb_flag(0x3aee8, false).call_from_host(env, (p,));
        if allowed == 0 {
            return;
        }
        for refresh in [false, true] {
            if refresh {
                ds_refresh_action_forwarders(env, 0);
            }
            let found = ekey_fwds().lock().ok().and_then(|items| {
                items.iter().copied().find(|&f| {
                    word(env, f) == Some(0xa7d1e8)
                        && field(env, f, 8) == Some(p)
                        && field(env, f, 0x1c) == Some(8)
                        && byte(env, f, 4).is_some_and(|v| v != 0)
                })
            });
            if let Some(f) = found {
                let _: () = GuestFunction::from_addr_and_thumb_flag(0xe55cc, false)
                    .call_from_host(env, (f,));
                log!("[DSandroidPad] quick turn requested");
                break;
            }
        }
    } else if !turn && matches!(state, 0 | 18) {
        let allowed: u32 =
            GuestFunction::from_addr_and_thumb_flag(0x3ae60, false).call_from_host(env, (p,));
        let accepted: u32 = if allowed == 0 {
            0
        } else {
            GuestFunction::from_addr_and_thumb_flag(0x4af1c, false).call_from_host(env, (p, 0u32))
        };
        if (allowed == 0 || accepted != 0) && field(env, hud, 0xf08).is_some() {
            let _: () = GuestFunction::from_addr_and_thumb_flag(0x2f7e64, false)
                .call_from_host(env, (hud + 0xf08,));
        }
        log!(
            "[DSandroidPad] locator allowed={} result={}",
            allowed,
            accepted
        );
    }
}

impl State {
    fn request_release(&mut self) {
        let weapon = self.firing.take_held_weapon();
        if self.aim_owned || weapon.is_some() {
            log!("[DSandroidPad] t_ms={} release=request lower={} stop={}",
                pad::ms(), self.aim_owned, weapon.is_some());
            self.pending_release = self.owner.map(|player| PendingRelease {
                player,
                weapon,
                lower: self.aim_owned,
                since: std::time::Instant::now(),
            });
        }
        self.aim_owned = false;
    }

    fn release_if_live(&mut self, env: &mut Environment, live: Option<u32>, raising: bool) {
        let Some(mut pending) = self.pending_release.take() else {
            return;
        };
        // HUD transitions can hide the player at LT-up. Revalidate identity
        // before every call and bound retries across loading screens.
        if pending.since.elapsed() >= std::time::Duration::from_secs(3) {
            log!("[DSandroidPad] t_ms={} release=timeout", pad::ms());
            return;
        }
        let Some(p) = live else {
            self.pending_release = Some(pending);
            return;
        };
        if pending.player != p {
            log!("[DSandroidPad] t_ms={} release=owner_changed", pad::ms());
            return;
        }
        stop_owned_fire(env, p, pending.weapon.take());
        if !pending.lower || raising {
            log!("[DSandroidPad] t_ms={} release=no_lower raising={}", pad::ms(), raising);
            return;
        }
        let mut aim = byte(env, p, 0x1e1);
        if aim == Some(1) {
            let _: () = GuestFunction::from_addr_and_thumb_flag(0x3f884, false)
                .call_from_host(env, (p, 0u32));
            aim = byte(env, p, 0x1e1);
            if aim == Some(1) {
                self.pending_release = Some(pending);
                return;
            }
        }
        log!("[DSandroidPad] t_ms={} release=complete native_aim={:?}", pad::ms(), aim);
    }

    fn end(&mut self, env: &mut Environment, live: Option<u32>) {
        self.stop_zero_g(env);
        hold(env, self, false);
        self.request_release();
        self.release_if_live(env, live, false);
        *self = Self {
            supported: self.supported,
            pending_release: self.pending_release.take(),
            pending_store_entry: self.pending_store_entry.take(),
            ..Self::default()
        };
    }
    fn apply(&mut self, env: &mut Environment, mut input: Input) {
        if !*self.supported.get_or_insert_with(|| supported(env)) {
            return;
        }
        let Some((hud, p)) = hud_player(env) else {
            if input.zero_g == Some(ZeroGButton::DpadUp) {
                env.window_mut().cancel_android_dpad_up();
            }
            self.end(env, None);
            return;
        };
        let state = field(env, p, 0x208).unwrap_or(u32::MAX);
        let was_aiming = byte(env, p, 0x1e1) != Some(0);
        if field(env, hud, 0x234) != Some(0)
            || pad::station_owns_input(state)
            || matches!(state, 9 | 10 | 29 | u32::MAX)
        {
            if input.zero_g == Some(ZeroGButton::DpadUp) {
                env.window_mut().cancel_android_dpad_up();
            }
            self.end(env, Some(p));
            return;
        }
        if self.owner != Some(p) {
            self.end(env, None);
            self.owner = Some(p);
        }
        if let Some(owner) = self.zero_g_owner {
            if owner != p || !env.window().android_zero_g_shaking() {
                self.stop_zero_g(env);
            } else if state == 11 {
                self.stop_zero_g(env);
                log!("[DSjump] Android native zero-G jump began: state={state}");
            } else if state != 0 {
                self.stop_zero_g(env);
            }
        }
        if let Some(button) = input.zero_g {
            if in_zero_g(env, p) {
                if button == ZeroGButton::DpadUp {
                    env.window_mut().cancel_android_dpad_up();
                }
                // The HUD byte is the game's own valid-target preview.
                // Only inject sensor data. The guest still decides the jump.
                let valid_target = byte(env, hud, 0x1a0) == Some(1);
                if state == 0 && valid_target && self.zero_g_owner.is_none() {
                    env.window_mut().start_android_zero_g_shake();
                    self.zero_g_owner = Some(p);
                    log!("[DSjump] Android {button:?}: armed zero-G sensor pulse");
                } else {
                    log!("[DSjump] Android {button:?}: ignored state={state} valid_target={valid_target}");
                }
            } else if button == ZeroGButton::RightStick {
                input.locate = true;
            }
            if button == ZeroGButton::DpadUp {
                input.weapon = env.window_mut().poll_android_weapon().or(input.weapon);
            }
        }
        // A fresh LT supersedes an earlier release. Release also takes
        // precedence over a shortcut that would otherwise return early.
        if !input.aim && (self.aim_owned || self.firing.active()) {
            hold(env, self, false);
            self.request_release();
        }
        self.release_if_live(env, Some(p), input.raise);
        // RT-up can arrive on the same frame as a grab or weapon switch.
        // End the old shot before the shortcut can consume that frame.
        if state == 0x12 || input.weapon.is_some() {
            stop_owned_fire(env, p, self.firing.take_held_weapon());
        }
        if let Some(index) = input.weapon {
            select_weapon(env, hud, index);
            return;
        }
        if input.turn || input.locate {
            shortcut(env, hud, p, state, input.turn);
            return;
        }
        let moving = input.stick != (0., 0.);
        let mut aiming = byte(env, p, 0x1e1) == Some(1);
        if moving || self.moving {
            direction(env, p, input.stick, aiming || input.aim,
                crate::window::ds_android_gamepad::manual_sprint().then_some(input.sprint_latched));
            if self.moving != moving {
                log!("[DSandroidPad] movement={:?}", input.stick);
            }
            self.moving = moving;
        }
        if input.raise {
            // A deliberate LT press takes ownership of an already raised gun.
            // Sending another action 6 while raised would fire it instead.
            self.aim_owned = aiming;
            self.raise_wait = if aiming { 0 } else { 12 };
        }
        if !input.aim {
            self.raise_wait = 0;
        }
        if self.raise_wait != 0 {
            if aiming {
                self.aim_owned = true;
                self.raise_wait = 0;
            } else if matches!(state, 0 | 3) && action(env, self, p) {
                self.aim_owned = true;
                self.raise_wait = 0;
                aiming = byte(env, p, 0x1e1) == Some(1);
            } else {
                self.raise_wait -= 1;
            }
        }
        if input.raise || input.press.is_some() {
            log!("[DSandroidPad] t_ms={} raise={} press={:?} native_aim={} owned={} state={}",
                pad::ms(), input.raise, input.press, aiming, self.aim_owned, state);
        }
        hold(env, self, input.aim && self.aim_owned && aiming);
        // Match the B/F held-object action in gles_guest. A player can
        // already hold an object when LT is pressed, with no weapon aim.
        // Consume only a fresh RT edge, before filtering weapon presses.
        if state == 0x12 {
            self.raise_wait = 0;
            if input.rt_pressed {
                // A guest call above may have already ended kinesis. Do not
                // reinterpret this edge as a weapon shot in the new state.
                let sent = field(env, p, 0x208) == Some(0x12) && action(env, self, p);
                log!(
                    "[DSandroidPad] kinesis dispatched={} state={:#x} next_state={:?} t_ms={}",
                    sent,
                    state,
                    field(env, p, 0x208),
                    pad::ms()
                );
            }
            if input.idle() {
                self.owner = None;
                self.forwarder = None;
            }
            return;
        }
        if state == 0 {
            if let Some((melee, source)) = input.melee_request(was_aiming || aiming) {
                play_melee(env, hud, p, melee, source);
                return;
            }
        }
        if !aiming && self.raise_wait == 0 && !self.aim_owned {
            input.press = None;
        }
        shoot(env, self, p, input, aiming);
        if input.idle() && self.zero_g_owner.is_none() {
            self.owner = None;
            self.forwarder = None;
        }
    }

    fn stop_zero_g(&mut self, env: &mut Environment) {
        if self.zero_g_owner.take().is_some() {
            env.window_mut().stop_android_zero_g_shake();
        }
    }
}

pub(super) fn present(env: &mut Environment) {
    resume_deferred_store(env);
    let mut input = env.window_mut().android_pad.take_frame();
    if input.context_shoulder {
        let compatible = env.framework_state.opengles.android_pad.supported
            .unwrap_or_else(|| supported(env));
        env.framework_state.opengles.android_pad.supported = Some(compatible);
        // Interaction can update the deferred store and release state in
        // env.framework_state, so resolve it before temporarily taking State.
        input.context_shoulder = compatible && !claim_context_shoulder(env, input);
    }
    let pad = &env.framework_state.opengles.android_pad;
    if input.idle() && pad.owner.is_none() && pad.pending_release.is_none() && pad.zero_g_owner.is_none() {
        return;
    }
    let mut state = std::mem::take(&mut env.framework_state.opengles.android_pad);
    state.apply(env, input);
    env.framework_state.opengles.android_pad = state;
}
