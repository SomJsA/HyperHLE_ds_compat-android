/* This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0. */
//! Install the visual and input clip together with the matching native page stride.
use super::ds_settings_language::checksum;
use super::{EmbeddedFile, FileLocation, FsNode};
use crate::ds_chapter_paging::{self, Page};
use sha2::{Digest, Sha256};
use std::io::Read;
const MEMBER: &str = "published/layoutdata/layouts.xml.sb";
const ORIGINAL_SHA: &str = "11a7e8d5f82071a0132baf0675fffcf113d0711c52fb0a45aa8eeddef9a0b0b9";
const DATA: std::ops::Range<usize> = 0x2a18..0x26944;
const CHECKSUM: std::ops::Range<usize> = DATA.start - 4..DATA.start;

fn write_chapter_page(bytes: &mut [u8], width: u32, page: Page) {
    let left = page.left as f32;
    let right = left + page.stride() as f32;
    let top = page.top as f32;
    let title_left = (left - 52.).max(8.);
    let title_right = (right + 52.).min(width as f32 - 8.);
    // SCROLL_WINDOW is read while Init constructs the input receiver. Draw and
    // OnEvent both use GetWindowRect, so they must see this same rectangle.
    write_vertices(
        bytes,
        &[
            (0x2437c, [left, top, 0., 0., right, top + 157., 0., 0.]),
            (
                0x2432c,
                [
                    title_left,
                    top - 38.,
                    0.,
                    0.,
                    title_right,
                    top + 184.,
                    0.,
                    0.,
                ],
            ),
            (0x244f8, [-1., top - 85., 0., 0., 1., top + 237., 1., 0.]),
            (0x245e8, [17., top + 38., 0., 0., 52., top + 63., 0., 0.]),
            (0x24610, [-52., top + 38., 1., 0., -17., top + 63., 1., 0.]),
        ],
    );
}

fn write_vertices(bytes: &mut [u8], replacements: &[(usize, [f32; 8])]) {
    for (offset, vertices) in replacements {
        for (index, coordinate) in vertices.iter().enumerate() {
            let at = offset + index * 4;
            bytes[at..at + 4].copy_from_slice(&coordinate.to_le_bytes());
        }
    }
}

pub(crate) fn prime(env: &mut crate::Environment) {
    let Some((a, b)) = crate::ds_full_frame::guest_frame() else {
        return;
    };
    let points = (a.max(b), a.min(b));
    let Some(page) = ds_chapter_paging::verified_page(env, points) else {
        return;
    };
    let Some((FsNode::Directory { children, .. }, name)) =
        env.fs.lookup_parent_node(env.bundle.bundle_path())
    else {
        return;
    };
    let Some(mut node) = children.get_mut(&name) else {
        return;
    };
    for part in MEMBER.split('/') {
        let FsNode::Directory { children, .. } = node else {
            return;
        };
        let Some(child) = children.get_mut(part) else {
            return;
        };
        node = child;
    }
    let FsNode::File {
        location,
        writeable: false,
    } = node
    else {
        return;
    };
    let mut bytes = Vec::new();
    let limit = 1024 * 1024;
    let result = match location {
        FileLocation::Path(path) => {
            std::fs::File::open(path).and_then(|f| f.take(limit).read_to_end(&mut bytes))
        }
        FileLocation::IpaFileRef(file) => file.open().take(limit).read_to_end(&mut bytes),
        _ => return,
    };
    if result.is_err() || format!("{:x}", Sha256::digest(&bytes)) != ORIGINAL_SHA {
        log!("[DSchapter-page] unknown layout; keeping native layout and stride");
        return;
    }
    write_chapter_page(&mut bytes, points.0, page);
    let hash = checksum(&bytes[DATA]);
    bytes[CHECKSUM].copy_from_slice(&hash.to_le_bytes());
    *location = FileLocation::EmbeddedFile(EmbeddedFile::Owned(bytes.into()));
    ds_chapter_paging::arm(env, page);
}
