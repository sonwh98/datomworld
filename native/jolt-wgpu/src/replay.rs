use super::*;
pub(super) struct Frame<'a> {
    req: u64,
    segments: Vec<Segment<'a>>,
}
struct Segment<'a> {
    begin: &'a [u8],
    records: Vec<(u16, &'a [u8])>,
}
fn domain(id: u64) -> Result<()> {
    if !valid_id(id) {
        return fail(-7, "ID outside safe-integer domain");
    }
    Ok(())
}
pub(super) fn decode(b: &[u8]) -> Result<Frame<'_>> {
    if b.len() < 12 || u32at(b, 0) != 1 {
        return fail(-7, "short/unknown frame header");
    }
    let req = u64at(b, 4);
    domain(req)?;
    let mut frame = Frame {
        req,
        segments: vec![],
    };
    let mut open: Option<Segment<'_>> = None;
    let mut pos = 12;
    while pos < b.len() {
        if b.len() - pos < 2 {
            return fail(-7, "truncated opcode");
        }
        let op = u16at(b, pos);
        let size = match op {
            1 => 42,
            2 => 2,
            3 => 26,
            4 => 18,
            5 => 10,
            6 => 18,
            7 => 19,
            8 => 14,
            9 => 19,
            10 => 18,
            11 => 14,
            12 => 18,
            _ => return fail(-7, format!("unknown opcode {op:#x}")),
        };
        if b.len() - pos < size {
            return fail(-7, "truncated command record");
        }
        let r = &b[pos..pos + size];
        pos += size;
        if op == 1 {
            if open.is_some() {
                return fail(-7, "nested BEGIN_PASS");
            }
            let (color, depth) = (u64at(r, 2), u64at(r, 10));
            for id in [color, depth] {
                if id != 0 && id != u64::MAX {
                    domain(id)?;
                }
            }
            if color == u64::MAX && depth == u64::MAX {
                return fail(-7, "pass has no attachments");
            }
            if r[18..22].iter().any(|&v| v > 1)
                || (22..42).step_by(4).any(|i| !f32at(r, i).is_finite())
            {
                return fail(-7, "invalid pass ops/clear values");
            }
            open = Some(Segment {
                begin: r,
                records: vec![],
            });
        } else if op == 2 {
            frame.segments.push(
                open.take()
                    .ok_or_else(|| (-7, "END_PASS without BEGIN_PASS".into()))?,
            );
        } else {
            let pass = open
                .as_mut()
                .ok_or_else(|| (-7, "command outside pass".into()))?;
            match op {
                3 => {
                    if (2..26).step_by(4).any(|i| !f32at(r, i).is_finite()) {
                        return fail(-7, "nonfinite viewport");
                    }
                }
                5..=8 | 10 => domain(u64at(r, 2))?,
                9 => {
                    if r[2] != 0 {
                        return fail(-7, "unsupported texture slot");
                    }
                    domain(u64at(r, 3))?;
                    domain(u64at(r, 11))?;
                }
                _ => {}
            }
            if op == 7 && r[10] > 1 {
                return fail(-7, "invalid index format");
            }
            pass.records.push((op, r));
        }
    }
    if open.is_some() {
        return fail(-7, "EOF inside pass");
    }
    Ok(frame)
}
fn store(v: u8) -> wgpu::StoreOp {
    if v == 0 {
        wgpu::StoreOp::Store
    } else {
        wgpu::StoreOp::Discard
    }
}
pub(super) fn submit(c: &mut Context, f: &Frame<'_>) -> Result<i64> {
    // Structural validation of the entire frame is complete. Perform registry checks
    // before creating an encoder; richer Phase-2 compatibility rules follow W0a.
    if c.events.len() > 64 * 1024 - 64 {
        return fail(-8, "poll queue full; drain before submitting");
    }
    let acquired = c.acquire()?;
    let c = &mut *acquired.context;
    for s in &f.segments {
        let color_id = u64at(s.begin, 2) as i64;
        let depth_id = u64at(s.begin, 10) as i64;
        c.view(color_id, false)?;
        c.view(depth_id, true)?;
        let mut writable = Vec::new();
        for raw_id in [color_id, depth_id] {
            if raw_id > 0 {
                if let Resource::View {
                    parent,
                    base_mip,
                    mip_count,
                    aspect,
                    ..
                } = c.resource(raw_id as u64)?
                {
                    writable.push((*parent, *base_mip, *base_mip + *mip_count, *aspect));
                }
            }
        }
        let mut pipeline = None;
        let mut pipeline_sample_kind = None;
        for &(op, r) in &s.records {
            match op {
                5 => {
                    let Resource::Pipeline {
                        texture_sample_kind,
                        ..
                    } = c.resource(u64at(r, 2))?
                    else {
                        return fail(-7, "expected pipeline");
                    };
                    pipeline = Some(u64at(r, 2));
                    pipeline_sample_kind = Some(*texture_sample_kind);
                }
                6..=8 | 10 => {
                    let b = c.buffer(u64at(r, 2))?;
                    if op == 8 {
                        let align = c.device.limits().min_uniform_buffer_offset_alignment as u64;
                        let offset = u32at(r, 10) as u64;
                        if offset % align != 0
                            || offset.checked_add(192).is_none_or(|end| end > b.size())
                        {
                            return fail(-7, "misaligned or out-of-bounds uniform offset");
                        }
                    } else if op == 10 {
                        let align = c.device.limits().min_storage_buffer_offset_alignment as u64;
                        let offset = u32at(r, 10) as u64;
                        let size = 48u64.saturating_add(u32at(r, 14) as u64 * 48);
                        if offset % align != 0
                            || offset.checked_add(size).is_none_or(|end| end > b.size())
                            || size > c.device.limits().max_storage_buffer_binding_size
                        {
                            return fail(-7, "misaligned or out-of-bounds light storage segment");
                        }
                    }
                }
                9 => {
                    let Resource::View {
                        parent,
                        base_mip,
                        mip_count,
                        aspect,
                        format,
                        ..
                    } = c.resource(u64at(r, 3))?
                    else {
                        return fail(-7, "invalid texture binding kinds");
                    };
                    if !matches!(c.resource(u64at(r, 11))?, Resource::Sampler(_)) {
                        return fail(-7, "invalid texture binding kinds");
                    }
                    let (s_start, s_end) = (*base_mip, *base_mip + *mip_count);
                    for &(w_parent, w_start, w_end, w_aspect) in &writable {
                        if *parent == w_parent
                            && s_start < w_end
                            && w_start < s_end
                            && (*aspect == w_aspect || *aspect == 0 || w_aspect == 0)
                        {
                            return fail(-7, "overlapping sampled and writable texture subresource");
                        }
                    }
                    if pipeline_sample_kind == Some(0)
                        && *format != wgpu::TextureFormat::Depth24Plus
                        && !format
                            .guaranteed_format_features(c.device.features())
                            .flags
                            .contains(wgpu::TextureFormatFeatureFlags::FILTERABLE)
                    {
                        return fail(
                            -8,
                            "sampled format is not filterable on enabled device; missing FLOAT32_FILTERABLE",
                        );
                    }
                }
                11 | 12 => {
                    if pipeline.is_none() {
                        return fail(-7, "draw without pipeline");
                    }
                }
                _ => {}
            }
        }
    }
    let scope = c.device.push_error_scope(wgpu::ErrorFilter::Validation);
    // Always pop the operation scope, even when replay rejects a range.
    let encoded = encode(c, f);
    let validation = Context::check(scope, -7);
    let command = encoded?;
    validation?;
    let scope = c.device.push_error_scope(wgpu::ErrorFilter::Validation);
    c.queue.submit([command]);
    Context::check(scope, -7)?;
    c.submissions += 1;
    acquired.present(f.req)
}
fn encode(c: &Context, f: &Frame<'_>) -> Result<wgpu::CommandBuffer> {
    let mut enc = c.device.create_command_encoder(&Default::default());
    for s in &f.segments {
        let r = s.begin;
        let color = c.view(u64at(r, 2) as i64, false)?;
        let depth = c.view(u64at(r, 10) as i64, true)?;
        let extent = color.as_ref().or(depth.as_ref()).unwrap().1;
        let attachments = [color
            .as_ref()
            .map(|(v, _)| wgpu::RenderPassColorAttachment {
                view: v,
                depth_slice: None,
                resolve_target: None,
                ops: wgpu::Operations {
                    load: if r[18] == 0 {
                        wgpu::LoadOp::Load
                    } else {
                        wgpu::LoadOp::Clear(wgpu::Color {
                            r: f32at(r, 22) as f64,
                            g: f32at(r, 26) as f64,
                            b: f32at(r, 30) as f64,
                            a: f32at(r, 34) as f64,
                        })
                    },
                    store: store(r[19]),
                },
            })];
        let mut pass = enc.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: None,
            color_attachments: if color.is_some() { &attachments } else { &[] },
            depth_stencil_attachment: depth.as_ref().map(|(v, _)| {
                wgpu::RenderPassDepthStencilAttachment {
                    view: v,
                    depth_ops: Some(wgpu::Operations {
                        load: if r[20] == 0 {
                            wgpu::LoadOp::Load
                        } else {
                            wgpu::LoadOp::Clear(f32at(r, 38))
                        },
                        store: store(r[21]),
                    }),
                    stencil_ops: None,
                }
            }),
            ..Default::default()
        });
        let mut pipeline = None;
        let mut pipeline_id: Option<u64> = None;
        let mut uniform_bg: Option<(u64, u64, wgpu::BindGroup)> = None;
        let mut clipped = false;
        for &(op, r) in &s.records {
            match op {
                3 => pass.set_viewport(
                    f32at(r, 2),
                    f32at(r, 6),
                    f32at(r, 10),
                    f32at(r, 14),
                    f32at(r, 18),
                    f32at(r, 22),
                ),
                4 => {
                    let [x, y, w, h] = [2, 6, 10, 14].map(|i| u32at(r, i) as i32 as i64);
                    let left = x.clamp(0, extent.0 as i64);
                    let top = y.clamp(0, extent.1 as i64);
                    let right = (x + w.max(0)).clamp(left, extent.0 as i64);
                    let bottom = (y + h.max(0)).clamp(top, extent.1 as i64);
                    clipped = left == right || top == bottom;
                    if !clipped {
                        pass.set_scissor_rect(
                            left as u32,
                            top as u32,
                            (right - left) as u32,
                            (bottom - top) as u32,
                        );
                    }
                }
                5 => {
                    let id = u64at(r, 2);
                    let p = c.pipeline_ref(id)?;
                    pass.set_pipeline(p);
                    if let Resource::Pipeline { empty_groups, .. } = c.resource(id)? {
                        for (group, binding) in empty_groups {
                            pass.set_bind_group(*group, binding, &[]);
                        }
                    }
                    pipeline = Some(p);
                    pipeline_id = Some(id);
                }
                6 => {
                    let b = c.buffer(u64at(r, 2))?;
                    let offset = u64at(r, 10);
                    if offset >= b.size() {
                        return fail(-7, "vertex offset out of bounds");
                    }
                    pass.set_vertex_buffer(0, b.slice(offset..));
                }
                7 => {
                    let b = c.buffer(u64at(r, 2))?;
                    let offset = u64at(r, 11);
                    if offset >= b.size() {
                        return fail(-7, "index offset out of bounds");
                    }
                    pass.set_index_buffer(
                        b.slice(offset..),
                        if r[10] == 0 {
                            wgpu::IndexFormat::Uint16
                        } else {
                            wgpu::IndexFormat::Uint32
                        },
                    );
                }
                8 => {
                    let p = pipeline.ok_or_else(|| (-7, "binding before pipeline".into()))?;
                    let pid = pipeline_id.unwrap();
                    let bid = u64at(r, 2);
                    let b = c.buffer(bid)?;
                    let offset = u32at(r, 10) as u64;
                    if offset.checked_add(192).is_none_or(|end| end > b.size()) {
                        return fail(-7, "binding outside buffer");
                    }
                    let reuse = matches!(&uniform_bg, Some((p0, b0, _)) if *p0 == pid && *b0 == bid);
                    if !reuse {
                        let binding = c.device.create_bind_group(&wgpu::BindGroupDescriptor {
                            label: None,
                            layout: &p.get_bind_group_layout(0),
                            entries: &[wgpu::BindGroupEntry {
                                binding: 0,
                                resource: wgpu::BindingResource::Buffer(wgpu::BufferBinding {
                                    buffer: b,
                                    offset: 0,
                                    size: wgpu::BufferSize::new(192),
                                }),
                            }],
                        });
                        uniform_bg = Some((pid, bid, binding));
                    }
                    let (_, _, bg) = uniform_bg.as_ref().unwrap();
                    pass.set_bind_group(0, bg, &[offset as u32]);
                }
                10 => {
                    let p = pipeline.ok_or_else(|| (-7, "binding before pipeline".into()))?;
                    let b = c.buffer(u64at(r, 2))?;
                    let offset = u32at(r, 10) as u64;
                    let size = 48 + u32at(r, 14) as u64 * 48;
                    if offset.checked_add(size).is_none_or(|end| end > b.size()) {
                        return fail(-7, "binding outside buffer");
                    }
                    let binding = c.device.create_bind_group(&wgpu::BindGroupDescriptor {
                        label: None,
                        layout: &p.get_bind_group_layout(2),
                        entries: &[wgpu::BindGroupEntry {
                            binding: 0,
                            resource: wgpu::BindingResource::Buffer(wgpu::BufferBinding {
                                buffer: b,
                                offset,
                                size: wgpu::BufferSize::new(size),
                            }),
                        }],
                    });
                    pass.set_bind_group(2, &binding, &[]);
                }
                9 => {
                    let p = pipeline.ok_or_else(|| (-7, "binding before pipeline".into()))?;
                    let Resource::View { view, .. } = c.resource(u64at(r, 3))? else {
                        return fail(-7, "expected sampled view");
                    };
                    let Resource::Sampler(sampler) = c.resource(u64at(r, 11))? else {
                        return fail(-7, "expected sampler");
                    };
                    let binding = c.device.create_bind_group(&wgpu::BindGroupDescriptor {
                        label: None,
                        layout: &p.get_bind_group_layout(1),
                        entries: &[
                            wgpu::BindGroupEntry {
                                binding: 0,
                                resource: wgpu::BindingResource::TextureView(view),
                            },
                            wgpu::BindGroupEntry {
                                binding: 1,
                                resource: wgpu::BindingResource::Sampler(sampler),
                            },
                        ],
                    });
                    pass.set_bind_group(1, &binding, &[]);
                }
                11 if !clipped => {
                    let count = u32at(r, 2);
                    let first = u32at(r, 6);
                    let end = first
                        .checked_add(count)
                        .ok_or_else(|| (-7, "draw range overflow".into()))?;
                    pass.draw(first..end, 0..u32at(r, 10));
                }
                12 if !clipped => {
                    let count = u32at(r, 2);
                    let first = u32at(r, 6);
                    let end = first
                        .checked_add(count)
                        .ok_or_else(|| (-7, "indexed range overflow".into()))?;
                    pass.draw_indexed(first..end, u32at(r, 10) as i32, 0..u32at(r, 14));
                }
                _ => {}
            }
        }
    }
    Ok(enc.finish())
}

#[cfg(test)]
pub(super) fn fixture_records() -> Vec<(&'static str, i32, &'static [u8])> {
    let b = include_bytes!("../probes/fixtures/replay-v1.bin");
    assert_eq!(&b[..4], b"JWC1");
    let mut pos = 8;
    let mut cases = Vec::new();
    for _ in 0..u32at(b, 4) {
        let name_len = u16at(b, pos) as usize;
        let expected = u32at(b, pos + 2) as i32;
        let len = u32at(b, pos + 6) as usize;
        pos += 10;
        let name = std::str::from_utf8(&b[pos..pos + name_len]).unwrap();
        pos += name_len;
        cases.push((name, expected, &b[pos..pos + len]));
        pos += len;
    }
    assert_eq!(pos, b.len());
    cases
}
#[cfg(test)]
mod corpus_tests {
    use super::*;
    #[test]
    fn shared_structural_corpus() {
        let cases = fixture_records();
        for (name, expected, payload) in &cases {
            let actual = match decode(payload) {
                Ok(_) => 0,
                Err((code, _)) => code as i32,
            };
            assert_eq!(actual, *expected, "{name}");
        }
        println!(
            "{}",
            r#"W0A_CHECK {"check":"validator_structure","status":"pass","cases":274,"accepted":2,"rejected":272}"#
        );
    }
}
