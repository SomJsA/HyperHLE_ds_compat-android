//! Keep the original chapter-one HUD logo proportions on a wider drawable.
use crate::gles::{gles11_raw as es1, gles2_raw as gl, GLES};
use crate::mem::Mem;
use std::ffi::c_void;

// Original 1.3.34's HUD atlases contain the same sprite at different offsets.
const BASE_QUAD_ASPECT: f32 = 280.0 / 89.0;
type AtlasRegion = ([f32; 2], [f32; 2]);

fn logo_atlas_region(key: u32) -> Option<AtlasRegion> {
    match key {
        0x72f0_93c6 => Some((
            [2.0 / 1024.0, 407.0 / 1024.0],
            [139.0 / 512.0, 247.0 / 512.0],
        )),
        0x15cc_1142 => Some((
            [966.0 / 2048.0, 1776.0 / 2048.0],
            [2.0 / 2048.0, 218.0 / 2048.0],
        )),
        _ => None,
    }
}

/// RenderHUD flushes a single quad with these arguments. The version and
/// exact texture-region checks in the caller and `begin` scope the change.
pub(super) fn sprite_batch(lr: u32, mode: u32, count: i32, index_type: u32) -> bool {
    matches!(lr, 0x0054_aafc | 0x0056_1a64)
        && mode == gl::TRIANGLES
        && count == 6
        && index_type == gl::UNSIGNED_SHORT
}

struct ClientAttribute {
    data: *const u8,
    stride: usize,
    format: u32,
    normalized: bool,
}

impl ClientAttribute {
    unsafe fn binding(gles: &mut dyn GLES, index: i32, components: i32) -> Option<Self> {
        let index = u32::try_from(index).ok()?;
        let mut enabled = 0;
        let mut buffer = 0;
        let mut count = 0;
        let mut stride = 0;
        let mut format = 0;
        let mut normalized = 0;
        gles.GetVertexAttribiv(index, gl::VERTEX_ATTRIB_ARRAY_ENABLED, &mut enabled);
        gles.GetVertexAttribiv(index, gl::VERTEX_ATTRIB_ARRAY_BUFFER_BINDING, &mut buffer);
        gles.GetVertexAttribiv(index, gl::VERTEX_ATTRIB_ARRAY_SIZE, &mut count);
        if enabled == 0 || buffer != 0 || count < components {
            return None;
        }
        gles.GetVertexAttribiv(index, gl::VERTEX_ATTRIB_ARRAY_STRIDE, &mut stride);
        gles.GetVertexAttribiv(index, gl::VERTEX_ATTRIB_ARRAY_TYPE, &mut format);
        gles.GetVertexAttribiv(index, gl::VERTEX_ATTRIB_ARRAY_NORMALIZED, &mut normalized);
        let scalar_size = match format as u32 {
            gl::FLOAT => 4,
            gl::SHORT => 2,
            _ => return None,
        };
        let stride = usize::try_from(if stride == 0 {
            scalar_size * count
        } else {
            stride
        })
        .ok()?;
        let mut pointer = std::ptr::null_mut();
        gles.GetVertexAttribPointerv(index, gl::VERTEX_ATTRIB_ARRAY_POINTER, &mut pointer);
        Some(Self {
            data: pointer.cast(),
            stride,
            format: format as u32,
            normalized: normalized != 0,
        })
    }

    fn value(&self, mem: &Mem, vertex: usize, component: usize) -> Option<f32> {
        let size = if matches!(self.format, gl::FLOAT | es1::FIXED) {
            4
        } else {
            2
        };
        let address = (self.data as usize).checked_add(vertex * self.stride + component * size)?;
        let bytes = guest_bytes(mem, address, size)?;
        if self.format == es1::FIXED {
            Some(i32::from_le_bytes(bytes.try_into().ok()?) as f32 / 65536.0)
        } else if self.format == gl::FLOAT {
            Some(f32::from_le_bytes(bytes.try_into().ok()?))
        } else {
            let value = i16::from_le_bytes(bytes.try_into().ok()?) as f32;
            Some(if self.normalized {
                (value / 32767.0).max(-1.0)
            } else {
                value
            })
        }
    }
}

/// Fixed-function sprite arrays use the ordinary OpenGL ES client array state.
unsafe fn fixed_attribute(
    gles: &mut dyn GLES,
    state: [u32; 6],
    min_values: i32,
) -> Option<ClientAttribute> {
    let [enabled, binding, size, scalar, stride_query, address] = state;
    let mut buffer = 0;
    let mut count = 0;
    gles.GetIntegerv(binding, &mut buffer);
    gles.GetIntegerv(size, &mut count);
    if gles.IsEnabled(enabled) == 0 || buffer != 0 || count < min_values {
        return None;
    }
    let mut format = 0;
    let mut stride = 0;
    gles.GetIntegerv(scalar, &mut format);
    gles.GetIntegerv(stride_query, &mut stride);
    let scalar_size = match format as u32 {
        es1::SHORT => 2,
        es1::FLOAT | es1::FIXED => 4,
        _ => return None,
    };
    let stride = usize::try_from(if stride == 0 {
        scalar_size * count
    } else {
        stride
    })
    .ok()?;
    let mut pointer = std::ptr::null();
    gles.GetPointerv(address, &mut pointer);
    Some(ClientAttribute {
        data: pointer.cast(),
        stride,
        format: format as u32,
        normalized: false,
    })
}

fn guest_bytes(mem: &Mem, address: usize, length: usize) -> Option<&[u8]> {
    let last = address.checked_add(length.checked_sub(1)?)?;
    if !mem.is_host_ptr_in_guest_mem(address as *const c_void)
        || !mem.is_host_ptr_in_guest_mem(last as *const c_void)
    {
        return None;
    }
    let start = mem.host_ptr_to_guest_ptr(address as *const c_void);
    mem.bytes_at(start.cast::<u8>(), length.try_into().ok()?)
        .get(..length)
}

fn span(values: [f32; 6]) -> Option<[f32; 2]> {
    if values.iter().any(|value| !value.is_finite()) {
        return None;
    }
    Some([
        values.into_iter().fold(f32::INFINITY, f32::min),
        values.into_iter().fold(f32::NEG_INFINITY, f32::max),
    ])
}

fn same_span(observed: [f32; 2], expected: [f32; 2]) -> bool {
    (observed[0] - expected[0]).abs() <= 0.006 && (observed[1] - expected[1]).abs() <= 0.006
}

fn trace_once(bit: u32, arguments: std::fmt::Arguments<'_>) {
    use std::sync::atomic::{AtomicU32, Ordering};
    static TRACES: AtomicU32 = AtomicU32::new(0);
    if std::env::var_os("TOUCHHLE_DS_INTRO_LOGO_TRACE").is_some()
        && TRACES.fetch_or(bit, Ordering::Relaxed) & bit == 0
    {
        echo!("[DSintro-logo probe] {arguments}");
    }
}

pub(super) enum Saved {
    Shader {
        location: i32,
        matrix: [f32; 16],
    },
    Fixed {
        previous_mode: u32,
        projection: [f32; 16],
    },
}

pub(super) unsafe fn begin(
    gles: &mut dyn GLES,
    mem: &Mem,
    indices: *const c_void,
) -> Option<Saved> {
    let mut texture = 0;
    gles.GetIntegerv(gl::TEXTURE_BINDING_2D, &mut texture);
    let region = logo_atlas_region(crate::ds_texid::lookup(texture as u32)?.key)?;
    let mut elements = 0;
    gles.GetIntegerv(gl::ELEMENT_ARRAY_BUFFER_BINDING, &mut elements);
    if elements != 0 {
        return None;
    }
    let indices = guest_bytes(mem, indices as usize, 12)?;
    let mut order = [0; 6];
    for (vertex, bytes) in order.iter_mut().zip(indices.chunks_exact(2)) {
        *vertex = u16::from_le_bytes(bytes.try_into().ok()?) as usize;
    }
    if order.iter().any(|index| *index >= 4) {
        return None;
    }
    if !gles.is_es2() {
        return begin_fixed(gles, mem, order, region);
    }
    let mut program = 0;
    gles.GetIntegerv(gl::CURRENT_PROGRAM, &mut program);
    if program <= 0 {
        return None;
    }
    let program = program as u32;
    let uv_index = gles.GetAttribLocation(program, c"vs_TexCoord0".as_ptr().cast());
    let tex_coord = ClientAttribute::binding(gles, uv_index, 2);
    trace_once(
        2,
        format_args!("UV index={uv_index}, client={}", tex_coord.is_some()),
    );
    let tex_coord = tex_coord?;
    let mut uv_scale = 1.0;
    let mut uv_bias = [0.0; 2];
    let scale_location = gles.GetUniformLocation(program, c"g_TextureScale0".as_ptr().cast());
    let bias_location = gles.GetUniformLocation(program, c"g_TextureBias0".as_ptr().cast());
    if scale_location >= 0 {
        gles.GetUniformfv(program, scale_location, &mut uv_scale);
    }
    if bias_location >= 0 {
        gles.GetUniformfv(program, bias_location, uv_bias.as_mut_ptr());
    }
    let mut u = [0.0; 6];
    let mut v = [0.0; 6];
    for (corner, vertex) in order.into_iter().enumerate() {
        u[corner] = tex_coord.value(mem, vertex, 0)? * uv_scale + uv_bias[0];
        v[corner] = tex_coord.value(mem, vertex, 1)? * uv_scale + uv_bias[1];
    }
    if !logo_region(u, v, region) {
        return None;
    }

    let position_index = gles.GetAttribLocation(program, c"vs_Position".as_ptr().cast());
    let position = ClientAttribute::binding(gles, position_index, 3);
    trace_once(
        8,
        format_args!(
            "position index={position_index}, client={}",
            position.is_some()
        ),
    );
    let position = position?;
    let location = gles.GetUniformLocation(program, c"g_WorldViewProjection".as_ptr().cast());
    if location < 0 {
        return None;
    }
    let mut matrix = [0.0; 16];
    gles.GetUniformfv(program, location, matrix.as_mut_ptr());
    let mut viewport = [0; 4];
    gles.GetIntegerv(gl::VIEWPORT, viewport.as_mut_ptr());
    let (axis, center, factor) = fit(mem, position, order, u, v, matrix, viewport)?;
    let fitted = fitted_matrix(matrix, axis, center, factor);
    gles.UniformMatrix4fv(location, 1, 0, fitted.as_ptr());
    Some(Saved::Shader { location, matrix })
}

fn logo_region(u: [f32; 6], v: [f32; 6], region: AtlasRegion) -> bool {
    let Some(u_span) = span(u) else {
        return false;
    };
    let Some(v_span) = span(v) else {
        return false;
    };
    trace_once(4, format_args!("UV span={u_span:?} {v_span:?}"));
    let (expected_u, expected_v) = region;
    same_span(u_span, expected_u)
        && (same_span(v_span, expected_v)
            || same_span(v_span, [1.0 - expected_v[1], 1.0 - expected_v[0]]))
}

fn fit(
    mem: &Mem,
    position: ClientAttribute,
    order: [usize; 6],
    u: [f32; 6],
    v: [f32; 6],
    matrix: [f32; 16],
    viewport: [i32; 4],
) -> Option<(usize, f32, f32)> {
    let mut screen = [[0.0; 6]; 2];
    let mut horizontal = None;
    for (corner, vertex) in order.into_iter().enumerate() {
        let x = position.value(mem, vertex, 0)?;
        let y = position.value(mem, vertex, 1)?;
        let z = position.value(mem, vertex, 2)?;
        let project =
            |row| matrix[row] * x + matrix[4 + row] * y + matrix[8 + row] * z + matrix[12 + row];
        let w = project(3);
        if !w.is_finite() || w.abs() < 0.000_01 {
            return None;
        }
        screen[0][corner] = project(0) / w;
        screen[1][corner] = project(1) / w;
        if corner > 0 && (v[corner] - v[0]).abs() < 0.006 && (u[corner] - u[0]).abs() > 0.2 {
            let dx = (screen[0][corner] - screen[0][0]).abs() * viewport[2] as f32;
            let dy = (screen[1][corner] - screen[1][0]).abs() * viewport[3] as f32;
            if dx.max(dy) < 1.0 || dx.min(dy) > dx.max(dy) * 0.03 {
                return None;
            }
            horizontal = Some(usize::from(dy > dx));
        }
    }
    let horizontal = horizontal?;
    let vertical = 1 - horizontal;
    let range = span(screen[horizontal])?;
    let height_range = span(screen[vertical])?;
    let width = (range[1] - range[0]) * viewport[2 + horizontal] as f32;
    let height = (height_range[1] - height_range[0]) * viewport[2 + vertical] as f32;
    let factor = height * BASE_QUAD_ASPECT / width;
    if !factor.is_finite() || !(0.15..0.985).contains(&factor) {
        return None;
    }
    let center = (range[0] + range[1]) * 0.5;
    static REPORTED: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);
    if !REPORTED.swap(true, std::sync::atomic::Ordering::Relaxed) {
        echo!("[DSintro-logo] HUD atlas region fitted around its center: width={:.1} height={:.1} factor={:.4}", width * 0.5, height * 0.5, factor);
    }
    Some((horizontal, center, factor))
}

fn fitted_matrix(matrix: [f32; 16], axis: usize, center: f32, factor: f32) -> [f32; 16] {
    let mut fitted = matrix;
    for column in [0, 4, 8, 12] {
        fitted[column + axis] =
            matrix[column + axis] * factor + matrix[column + 3] * center * (1.0 - factor);
    }
    fitted
}

unsafe fn begin_fixed(
    gles: &mut dyn GLES,
    mem: &Mem,
    order: [usize; 6],
    region: AtlasRegion,
) -> Option<Saved> {
    let tex_coord = fixed_attribute(
        gles,
        [
            es1::TEXTURE_COORD_ARRAY,
            es1::TEXTURE_COORD_ARRAY_BUFFER_BINDING,
            es1::TEXTURE_COORD_ARRAY_SIZE,
            es1::TEXTURE_COORD_ARRAY_TYPE,
            es1::TEXTURE_COORD_ARRAY_STRIDE,
            es1::TEXTURE_COORD_ARRAY_POINTER,
        ],
        2,
    )?;
    let mut texture = [0.0; 16];
    gles.GetFloatv(es1::TEXTURE_MATRIX, texture.as_mut_ptr());
    let mut u = [0.0; 6];
    let mut v = [0.0; 6];
    for (corner, vertex) in order.into_iter().enumerate() {
        let x = tex_coord.value(mem, vertex, 0)?;
        let y = tex_coord.value(mem, vertex, 1)?;
        let w = texture[3] * x + texture[7] * y + texture[15];
        u[corner] = (texture[0] * x + texture[4] * y + texture[12]) / w;
        v[corner] = (texture[1] * x + texture[5] * y + texture[13]) / w;
    }
    if !logo_region(u, v, region) {
        return None;
    }
    let position = fixed_attribute(
        gles,
        [
            es1::VERTEX_ARRAY,
            es1::VERTEX_ARRAY_BUFFER_BINDING,
            es1::VERTEX_ARRAY_SIZE,
            es1::VERTEX_ARRAY_TYPE,
            es1::VERTEX_ARRAY_STRIDE,
            es1::VERTEX_ARRAY_POINTER,
        ],
        3,
    )?;
    let mut projection = [0.0; 16];
    let mut modelview = [0.0; 16];
    let mut viewport = [0; 4];
    gles.GetFloatv(es1::PROJECTION_MATRIX, projection.as_mut_ptr());
    gles.GetFloatv(es1::MODELVIEW_MATRIX, modelview.as_mut_ptr());
    gles.GetIntegerv(gl::VIEWPORT, viewport.as_mut_ptr());
    let matrix = std::array::from_fn(|i| {
        let (row, column) = (i % 4, i / 4 * 4);
        (0..4)
            .map(|k| projection[k * 4 + row] * modelview[column + k])
            .sum()
    });
    let (axis, center, factor) = fit(mem, position, order, u, v, matrix, viewport)?;
    let mut previous_mode = 0;
    gles.GetIntegerv(es1::MATRIX_MODE, &mut previous_mode);
    gles.MatrixMode(es1::PROJECTION);
    gles.LoadMatrixf(fitted_matrix(projection, axis, center, factor).as_ptr());
    gles.MatrixMode(previous_mode as u32);
    Some(Saved::Fixed {
        previous_mode: previous_mode as u32,
        projection,
    })
}

pub(super) unsafe fn end(gles: &mut dyn GLES, saved: Option<Saved>) {
    match saved {
        Some(Saved::Shader { location, matrix }) => {
            gles.UniformMatrix4fv(location, 1, 0, matrix.as_ptr())
        }
        Some(Saved::Fixed {
            previous_mode,
            projection,
        }) => {
            gles.MatrixMode(es1::PROJECTION);
            gles.LoadMatrixf(projection.as_ptr());
            gles.MatrixMode(previous_mode);
        }
        None => (),
    }
}
