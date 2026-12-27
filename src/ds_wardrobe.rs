/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
//! Never write the character's purchased RIG level. The visual mesh selector
//! is a single load inside Player::ApplyRigLevel before the two quality paths.
use crate::abi::{CallFromHost, GuestFunction};
use crate::cpu::Cpu;
use crate::ds_chapter_overlay::{patch, word};
use crate::Environment;
use std::cell::Cell;

const PROFILE_READ: u32 = 0x0017_9e9c;
const PROFILE_SET: u32 = 0x0017_9ee0;
const EXIT_ANIMATION: u32 = 0x0009_3c88;
const ANIMATE: u32 = 0x0009_3740;
const LEVEL_UP: u32 = 0x0004_9184;
const HEAL: u32 = 0x0004_91bc;
const REBUILD: u32 = 0x0004_2b28;
const SELECT_MESH: u32 = 0x0004_3000;
const CHECK_ACHIEVEMENT: u32 = 0x0004_3e64;
const SIGNATURE: &[(u32, u32)] = &[
    (PROFILE_READ, 0xe1a0_0005),
    (PROFILE_READ + 4, 0xe247_d018),
    (PROFILE_SET - 4, 0xe58d_1034),
    (PROFILE_SET, 0xe1a0_400d),
    (PROFILE_SET + 4, 0xe590_1018),
    (EXIT_ANIMATION - 4, 0xebfe_5075),
    (ANIMATE, 0xe92d_40f0),
    (ANIMATE + 0x14, 0xe580_11d0),
    (0x93acc, 0xebfe_dd70),
    (0x93c88, 0xebfe_dcfc),
    (LEVEL_UP, 0xe595_0550),
    (LEVEL_UP + 4, 0xe280_0001),
    (LEVEL_UP + 8, 0xe585_0550),
    (LEVEL_UP + 12, 0xe1a0_0005),
    (LEVEL_UP + 16, 0xebff_e663),
    (HEAL, 0xe300_0554),
    (0x491f0, 0xebff_e154),
    (0x491f4, 0xea00_0084),
    (REBUILD, 0xe92d_40f0),
    (REBUILD + 4, 0xe28d_700c),
    (SELECT_MESH - 8, 0xe59d_106c),
    (SELECT_MESH - 4, 0xe350_0000),
    (SELECT_MESH, 0xe591_1550),
    (SELECT_MESH + 4, 0xe58d_1010),
    (SELECT_MESH + 8, 0x1a00_042c),
    (CHECK_ACHIEVEMENT, 0xe590_0550),
    (CHECK_ACHIEVEMENT + 4, 0xe350_0003),
    (CHECK_ACHIEVEMENT + 8, 0x1a00_002d),
];
const BKPT: u32 = 0xe120_0070;

const SITES: [u32; 7] = [
    PROFILE_READ,
    PROFILE_SET,
    EXIT_ANIMATION,
    LEVEL_UP,
    SELECT_MESH,
    CHECK_ACHIEVEMENT,
    HEAL,
];

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) struct Choice {
    pub(crate) owned: u32,
    pub(crate) applied: u32,
    pub(crate) selected: u32,
}
impl Choice {
    pub(crate) fn step(&mut self, forward: bool) {
        let count = self.owned + 1;
        self.selected = (self.selected + if forward { 1 } else { count - 1 }) % count;
    }
    pub(crate) fn changed(&self) -> bool {
        self.selected != self.applied
    }
}
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
struct Look {
    owned: u32,
    visual: u32,
}
impl Look {
    fn read(value: &str) -> Option<Self> {
        let mut parts = value.split_ascii_whitespace();
        if parts.next() != Some("DSRig1") {
            return None;
        }
        let owned = parts.next()?.parse::<u32>().ok()?.checked_sub(1)?;
        let visual = parts.next()?.parse::<u32>().ok()?.checked_sub(1)?;
        if parts.next().is_some() {
            return None;
        }
        mesh(owned, visual).map(|_| Self { owned, visual })
    }
    fn choose(self, owned: u32) -> Option<u32> {
        (self.owned == owned)
            .then_some(self.visual)
            .and_then(|v| mesh(owned, v))
    }
}

fn mesh(owned: u32, visual: u32) -> Option<u32> {
    (owned <= 3 && visual <= owned).then_some(visual)
}

fn file(slot: usize) -> std::path::PathBuf {
    crate::paths::user_data_base_path().join(format!("rig-appearance-v1-slot{}.txt", slot + 1))
}
fn load(slot: usize) -> Option<Look> {
    let path = file(slot);
    let meta = path.symlink_metadata().ok()?;
    if !meta.is_file() || meta.len() > 64 {
        return None;
    }
    Look::read(&std::fs::read_to_string(path).ok()?)
}
fn save(slot: usize, look: Look) -> std::io::Result<()> {
    use std::io::{Error, ErrorKind, Write};
    let path = file(slot);
    if let Ok(meta) = path.symlink_metadata() {
        if !meta.is_file() || meta.len() > 64 || load(slot).is_none() {
            return Err(Error::new(
                ErrorKind::InvalidData,
                "unrecognised RIG preference",
            ));
        }
    }
    let tmp = path.with_extension(format!("tmp-{}", std::process::id()));
    let mut out = std::fs::OpenOptions::new()
        .write(true)
        .create_new(true)
        .open(&tmp)?;
    let result = (|| {
        writeln!(out, "DSRig1 {} {}", look.owned + 1, look.visual + 1)?;
        out.flush()?;
        drop(out);
        std::fs::rename(&tmp, &path)
    })();
    if result.is_err() {
        let _ = std::fs::remove_file(tmp);
    }
    result
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Phase {
    Enter,
    Exit,
    Rebuild,
    Fitted,
}
#[derive(Clone, Copy, Debug)]
struct Change {
    owner: u32,
    player: u32,
    slot: usize,
    appearance: Look,
    phase: Phase,
}
thread_local! {
    static READY:Cell<bool>=const {Cell::new(false)};
    static PROFILE:Cell<Option<usize>>=const {Cell::new(None)};
    static PREFS:Cell<[Option<Look>;3]>=const {Cell::new([None;3])};
    static CHANGE:Cell<Option<Change>>=const {Cell::new(None)};
    static SAVE:Cell<Option<(usize,Look)>>=const {Cell::new(None)};
}
pub(crate) fn prime(env: &mut Environment) {
    READY.set(false);
    PROFILE.set(None);
    CHANGE.set(None);
    SAVE.set(None);
    PREFS.set([None; 3]);
    if std::env::var("TOUCHHLE_DS_RIG_SKINS").as_deref() == Ok("0")
        || env.bundle.bundle_identifier() != "com.ea.deadspace.bv"
        || env.bundle.bundle_version() != "1.3.34"
        || !SIGNATURE.iter().all(|&(pc, op)| word(env, pc) == Some(op))
    {
        return;
    }
    PREFS.set([load(0), load(1), load(2)]);
    for pc in SITES {
        patch(env, pc, BKPT);
    }
    READY.set(true);
    echo!("[DSwardrobe] native store animation available");
}
fn appearance(slot: usize, owned: u32) -> u32 {
    PREFS.get()[slot]
        .and_then(|choice| choice.choose(owned))
        .unwrap_or(owned)
}
fn change_profile(index: u32) {
    let slot = (index < 3).then_some(index as usize);
    if PROFILE.replace(slot) != slot {
        echo!("[DSwardrobe] archive index={index}");
    }
}
// Called only after the original store is usable again, including interrupted animations.
pub(crate) fn ready(env: &Environment, owner: u32, player: u32) {
    if CHANGE.get().is_some()
        && owner.checked_add(0x1d0).and_then(|p| word(env, p)) == Some(4)
        && matches!(
            player.checked_add(0x208).and_then(|p| word(env, p)),
            Some(19 | 20)
        )
    {
        CHANGE.set(None);
    }
    flush();
}
pub(crate) fn flush() {
    if let Some((slot, look)) = SAVE.take() {
        match save(slot, look) {
            Ok(()) => echo!(
                "[DSwardrobe] saved archive={} owned={} visual={}",
                slot + 1,
                look.owned + 1,
                look.visual + 1
            ),
            Err(error) => echo!("[DSwardrobe] session only: {}", error),
        }
    }
}
pub(crate) fn choice(env: &Environment, player: u32) -> Option<Choice> {
    if !READY.get() {
        return None;
    }
    let slot = PROFILE.get()?;
    let owned = word(env, player.checked_add(0x550)?)?;
    if !(1..=3).contains(&owned) {
        return None;
    }
    let applied = appearance(slot, owned);
    Some(Choice {
        owned,
        applied,
        selected: applied,
    })
}

fn branch(env: &mut Environment, pc: u32) {
    env.cpu
        .branch(GuestFunction::from_addr_and_thumb_flag(pc, false));
}

pub(crate) fn handle_breakpoint(env: &mut Environment) -> bool {
    let pc = env.cpu.regs()[Cpu::PC];
    if !READY.get() || !SITES.contains(&pc) {
        return false;
    }
    if pc == PROFILE_READ {
        let slot = env.cpu.regs()[5]; // mov r0, r5 (result of Settings::GetProfileIndex)
        change_profile(slot);
        env.cpu.regs_mut()[0] = slot;
    } else if pc == PROFILE_SET {
        change_profile(env.cpu.regs()[1]);
        let sp = env.cpu.regs()[Cpu::SP];
        env.cpu.regs_mut()[4] = sp; // mov r4, sp
    } else if pc == EXIT_ANIMATION {
        // Pin the exit to the very same store and actor. Purchases use the original flow.
        let player = env.cpu.regs()[0];
        let owner = env.cpu.regs()[4];
        if let Some(mut change) = CHANGE
            .get()
            .filter(|c| c.phase == Phase::Enter && c.owner == owner && c.player == player)
        {
            change.phase = Phase::Exit;
            CHANGE.set(Some(change));
        }
        env.cpu.regs_mut()[Cpu::LR] = pc + 4;
        branch(env, 0x4b080);
        return true;
    } else {
        let reg = match pc {
            SELECT_MESH => 1,
            CHECK_ACHIEVEMENT => 0,
            _ => 5,
        };
        let player = env.cpu.regs()[reg];
        let Some(owned) = player.checked_add(0x550).and_then(|a| word(env, a)) else {
            return false;
        };
        let transition = CHANGE.get().filter(|c| c.player == player);
        match pc {
            LEVEL_UP => {
                env.cpu.regs_mut()[0] = owned;
                if let Some(mut change) = transition.filter(|c| c.phase == Phase::Exit) {
                    // Cosmetic use of the native fitting animation skips the actual
                    // increment and store. A normal upgrade still executes both.
                    change.phase = Phase::Rebuild;
                    CHANGE.set(Some(change));
                    branch(env, LEVEL_UP + 12);
                    return true;
                }
            }
            SELECT_MESH => {
                let visual = if let Some(mut c) = transition.filter(|c| c.phase == Phase::Rebuild) {
                    let choice = c.appearance.choose(owned);
                    if choice.is_some() {
                        c.phase = Phase::Fitted;
                        CHANGE.set(Some(c));
                    }
                    choice.unwrap_or(owned)
                } else {
                    PROFILE.get().map_or(owned, |slot| appearance(slot, owned))
                };
                echo!("[DSwardrobe] actor={player:#x} archive={:?} owned={owned} visual={visual} quality={}",PROFILE.get(),env.cpu.regs()[0]);
                env.cpu.regs_mut()[1] = visual;
            }
            CHECK_ACHIEVEMENT => {
                // Cosmetic fitting must not grant an achievement. This compare
                // has no effect on the purchased level that the game reads.
                env.cpu.regs_mut()[0] = if transition
                    .is_some_and(|c| matches!(c.phase, Phase::Rebuild | Phase::Fitted))
                {
                    0
                } else {
                    owned
                };
            }
            HEAL => {
                if let Some(c) =
                    transition.filter(|c| matches!(c.phase, Phase::Rebuild | Phase::Fitted))
                {
                    CHANGE.set(None);
                    if c.phase == Phase::Fitted
                        && c.appearance.choose(owned).is_some()
                        && PROFILE.get() == Some(c.slot)
                    {
                        let mut prefs = PREFS.get();
                        prefs[c.slot] = Some(c.appearance);
                        PREFS.set(prefs);
                        SAVE.set(Some((c.slot, c.appearance)));
                        echo!(
                            "[DSwardrobe] fitted actor={player:#x} owned={owned} visual={}",
                            c.appearance.visual
                        );
                    }
                    // Skip SetHealth on a fitting, even on a mismatched mesh.
                    branch(env, 0x4940c);
                    return true;
                }
                env.cpu.regs_mut()[0] = 0x554; // original movw
            }
            _ => unreachable!(),
        }
    }
    branch(env, pc + 4);
    true
}
pub(crate) fn animate(env: &mut Environment, owner: u32, player: u32, draft: Choice) -> bool {
    let Some(slot) = PROFILE.get() else {
        return false;
    };
    if !draft.changed()
        || mesh(draft.owned, draft.selected).is_none()
        || choice(env, player)
            != Some(Choice {
                selected: draft.applied,
                ..draft
            })
        || CHANGE.get().is_some()
        || owner.checked_add(0x1d0).and_then(|p| word(env, p)) != Some(4)
        || !matches!(
            player.checked_add(0x208).and_then(|p| word(env, p)),
            Some(19 | 20)
        )
        || player < 0x1000
        || owner < 0x1000
        || !SITES.iter().all(|&pc| word(env, pc) == Some(BKPT))
    {
        return false;
    }
    let appearance = Look {
        owned: draft.owned,
        visual: draft.selected,
    };
    CHANGE.set(Some(Change {
        owner,
        player,
        slot,
        appearance,
        phase: Phase::Enter,
    }));
    echo!(
        "[DSwardrobe] fitting store={owner:#x} actor={player:#x} owned={} visual={}",
        draft.owned,
        draft.selected
    );
    let _: () = GuestFunction::from_addr_with_thumb_bit(ANIMATE).call_from_host(env, (owner, 7u32));
    let started = matches!(word(env, owner + 0x1d0), Some(7 | 8 | 9 | 10));
    if !started {
        CHANGE.set(None);
    }
    started
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn only_buyable_slots() {
        for owned in 0..=4 {
            for target in 0..=4 {
                assert_eq!(
                    mesh(owned, target),
                    (owned < 4 && target <= owned).then_some(target)
                );
            }
        }
        assert_eq!(mesh(u32::MAX, 1), None);
        assert_eq!(
            Look {
                owned: 2,
                visual: 1
            }
            .choose(3),
            None
        );
    }
    #[test]
    fn parse_and_cycle() {
        for bad in [
            "",
            "DSRig1 0 0",
            "DSRig1 1 2",
            "DSRig1 5 5",
            "DSRig1 2 0",
            "DSRig2 2 1",
            "DSRig1 4 2 garbage",
        ] {
            assert!(Look::read(bad).is_none());
        }
        assert_eq!(Look::read("DSRig1 4 2\n").unwrap().choose(3), Some(1));
        let mut c = Choice {
            owned: 3,
            selected: 3,
            applied: 3,
        };
        c.step(true);
        assert_eq!(c.selected, 0);
        c.step(false);
        assert!(!c.changed());
    }
}
