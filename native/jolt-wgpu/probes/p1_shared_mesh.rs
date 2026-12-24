// Candidate probe uses direct WebGPU objects and the portable export.
use std::{sync::mpsc, time::Duration};
use wgpu::{util::DeviceExt, *};

const FIXTURE: &str = include_str!("../../../test/fixtures/postgraphics/p1/mesh.txt");
fn module(name: &str) -> &'static str {
    macro_rules! artifact {
        ($name:literal) => {
            include_str!(concat!(
                "../../../test/fixtures/postgraphics/p1/",
                $name,
                ".wgsl"
            ))
        };
    }
    match name {
        "mesh-manual" => artifact!("mesh-manual"),
        "mesh-attachment" => artifact!("mesh-attachment"),
        "mesh-linear" => artifact!("mesh-linear"),
        "mesh-depth" => artifact!("mesh-depth"),
        "mesh-unlit" => artifact!("mesh-unlit"),
        "mesh-unlit-depth" => artifact!("mesh-unlit-depth"),
        _ => panic!("unknown module {name}"),
    }
}

fn mesh_layout(device: &Device, depth: bool, lit: bool) -> PipelineLayout {
    let binding = |binding, visibility, ty| BindGroupLayoutEntry {
        binding,
        visibility,
        ty,
        count: None,
    };
    let block = |ty| BindingType::Buffer {
        ty,
        has_dynamic_offset: false,
        min_binding_size: None,
    };
    let group = |entries: &[BindGroupLayoutEntry]| {
        device.create_bind_group_layout(&BindGroupLayoutDescriptor {
            label: None,
            entries,
        })
    };
    let matrices = group(&[binding(
        0,
        ShaderStages::VERTEX,
        block(BufferBindingType::Uniform),
    )]);
    let material = group(&[
        binding(
            0,
            ShaderStages::FRAGMENT,
            BindingType::Texture {
                sample_type: if depth {
                    TextureSampleType::Depth
                } else {
                    TextureSampleType::Float { filterable: true }
                },
                view_dimension: TextureViewDimension::D2,
                multisampled: false,
            },
        ),
        binding(
            1,
            ShaderStages::FRAGMENT,
            BindingType::Sampler(SamplerBindingType::NonFiltering),
        ),
    ]);
    let lighting = group(&[binding(
        0,
        ShaderStages::FRAGMENT,
        block(BufferBindingType::Storage { read_only: true }),
    )]);
    let mut groups = vec![Some(&matrices), Some(&material)];
    if lit {
        groups.push(Some(&lighting));
    }
    device.create_pipeline_layout(&PipelineLayoutDescriptor {
        label: None,
        bind_group_layouts: &groups,
        immediate_size: 0,
    })
}

const SIZE: Extent3d = Extent3d {
    width: 8,
    height: 8,
    depth_or_array_layers: 1,
};

fn half_channel(bytes: &[u8]) -> f32 {
    let bits = u16::from_le_bytes(bytes.try_into().unwrap());
    let exponent = i32::from((bits >> 10) & 31);
    assert!(exponent < 31, "non-finite channel");
    let sign = if bits & 0x8000 == 0 { 1.0 } else { -1.0 };
    let fraction = f32::from(bits & 1023) / 1024.0;
    if exponent == 0 {
        sign * fraction * 2_f32.powi(-14)
    } else {
        sign * (1.0 + fraction) * 2_f32.powi(exponent - 15)
    }
}

#[test]
fn shared_mesh_matches_cpu_samples() {
    let instance = Instance::new(InstanceDescriptor::new_without_display_handle());
    let adapter = pollster::block_on(instance.request_adapter(&RequestAdapterOptions::default()))
        .expect("headless adapter");
    let info = adapter.get_info();
    println!("P1 native adapter: {} ({:?})", info.name, info.backend);
    let (device, queue) =
        pollster::block_on(adapter.request_device(&DeviceDescriptor::default())).unwrap();

    let mut rows = FIXTURE.lines();
    let pixels: Vec<usize> = rows
        .next()
        .unwrap()
        .split_whitespace()
        .map(|s| s.parse().unwrap())
        .collect();
    let floats = |row: &str| {
        row.split_whitespace()
            .flat_map(|s| s.parse::<f32>().unwrap().to_le_bytes())
            .collect::<Vec<_>>()
    };
    let buffer = |contents: &[u8], usage| {
        device.create_buffer_init(&util::BufferInitDescriptor {
            label: None,
            contents,
            usage,
        })
    };
    let texture = |size, format, usage| {
        device.create_texture(&TextureDescriptor {
            texture_binding_view_dimension: None,
            label: None,
            size,
            mip_level_count: 1,
            sample_count: 1,
            dimension: TextureDimension::D2,
            format,
            usage,
            view_formats: &[],
        })
    };
    let sampler = device.create_sampler(&SamplerDescriptor::default());
    let depth_format = TextureFormat::Depth32Float;
    let depth = texture(SIZE, depth_format, TextureUsages::RENDER_ATTACHMENT);
    let depth_view = depth.create_view(&TextureViewDescriptor::default());
    let attributes =
        vertex_attr_array![0 => Float32x3, 1 => Float32x2, 2 => Float32x3, 3 => Float32x4];

    let mut count = 0;
    while let Some(header) = rows.next() {
        count += 1;
        let mut fields = header.split_whitespace().map(|s| s.trim_matches('"'));
        let name = fields.next().unwrap();
        let source = module(name);
        let format = match fields.next().unwrap() {
            "rgba8unorm" => TextureFormat::Rgba8Unorm,
            "rgba8unorm-srgb" => TextureFormat::Rgba8UnormSrgb,
            "rgba16float" => TextureFormat::Rgba16Float,
            _ => panic!("invalid format"),
        };
        let compare = match fields.next().unwrap() {
            "less" => CompareFunction::Less,
            "greater" => CompareFunction::Greater,
            _ => panic!("invalid compare"),
        };
        let clear = fields.next().unwrap().parse().unwrap();
        let vertices = floats(rows.next().unwrap());
        let vertex = buffer(&vertices, BufferUsages::VERTEX);
        let matrices = floats(rows.next().unwrap());
        let light = buffer(&floats(rows.next().unwrap()), BufferUsages::STORAGE);
        let rgba: Vec<u8> = rows
            .next()
            .unwrap()
            .split_whitespace()
            .map(|s| s.parse().unwrap())
            .collect();
        let expected: Vec<f32> = rows
            .next()
            .unwrap()
            .split_whitespace()
            .map(|s| s.parse().unwrap())
            .collect();
        let is_depth = name.ends_with("depth");
        let lit = !name.contains("unlit");
        let layout = mesh_layout(&device, is_depth, lit);
        let extent = Extent3d {
            width: (rgba.len() / 4) as u32,
            height: 1,
            depth_or_array_layers: 1,
        };
        let input = if is_depth {
            texture(
                extent,
                depth_format,
                TextureUsages::TEXTURE_BINDING | TextureUsages::RENDER_ATTACHMENT,
            )
        } else {
            let input = texture(
                extent,
                if name == "mesh-linear" {
                    TextureFormat::Rgba8UnormSrgb
                } else {
                    TextureFormat::Rgba8Unorm
                },
                TextureUsages::TEXTURE_BINDING | TextureUsages::COPY_DST,
            );
            queue.write_texture(
                input.as_image_copy(),
                &rgba,
                TexelCopyBufferLayout::default(),
                extent,
            );
            input
        };
        let image = input.create_view(&TextureViewDescriptor::default());
        let shader = device.create_shader_module(ShaderModuleDescriptor {
            label: Some("P1 mesh"),
            source: ShaderSource::Wgsl(source.into()),
        });
        let pipeline = device.create_render_pipeline(&RenderPipelineDescriptor {
            label: Some("P1 mesh"),
            layout: Some(&layout),
            vertex: VertexState {
                module: &shader,
                entry_point: Some("vs_main"),
                compilation_options: Default::default(),
                buffers: &[Some(VertexBufferLayout {
                    array_stride: 48,
                    step_mode: VertexStepMode::Vertex,
                    attributes: &attributes,
                })],
            },
            fragment: Some(FragmentState {
                module: &shader,
                entry_point: Some("fs_main"),
                compilation_options: Default::default(),
                targets: &[Some(format.into())],
            }),
            primitive: Default::default(),
            multisample: Default::default(),
            depth_stencil: Some(DepthStencilState {
                format: depth_format,
                depth_write_enabled: Some(true),
                depth_compare: Some(compare),
                stencil: Default::default(),
                bias: Default::default(),
            }),
            multiview_mask: None,
            cache: None,
        });
        let entry = |binding, resource| BindGroupEntry { binding, resource };
        let bind = |slot, entries: &[BindGroupEntry<'_>]| {
            device.create_bind_group(&BindGroupDescriptor {
                label: None,
                layout: &pipeline.get_bind_group_layout(slot),
                entries,
            })
        };
        let uniform = buffer(&matrices, BufferUsages::UNIFORM);
        let transform = bind(0, &[entry(0, uniform.as_entire_binding())]);
        let material = bind(
            1,
            &[
                entry(0, BindingResource::TextureView(&image)),
                entry(1, BindingResource::Sampler(&sampler)),
            ],
        );
        let hdr = format == TextureFormat::Rgba16Float;
        let lights = lit.then(|| bind(2, &[entry(0, light.as_entire_binding())]));
        let color = texture(
            SIZE,
            format,
            TextureUsages::RENDER_ATTACHMENT | TextureUsages::COPY_SRC,
        );
        let color_view = color.create_view(&TextureViewDescriptor::default());
        let stride = 256;
        let readback = device.create_buffer(&BufferDescriptor {
            label: None,
            size: (stride * SIZE.height).into(),
            usage: BufferUsages::COPY_DST | BufferUsages::MAP_READ,
            mapped_at_creation: false,
        });
        let mut encoder = device.create_command_encoder(&CommandEncoderDescriptor::default());
        if is_depth {
            encoder.begin_render_pass(&RenderPassDescriptor {
                depth_stencil_attachment: Some(RenderPassDepthStencilAttachment {
                    view: &image,
                    depth_ops: Some(Operations {
                        load: LoadOp::Clear(0.375),
                        store: StoreOp::Store,
                    }),
                    stencil_ops: None,
                }),
                ..Default::default()
            });
        }
        {
            let mut pass = encoder.begin_render_pass(&RenderPassDescriptor {
                color_attachments: &[Some(RenderPassColorAttachment {
                    view: &color_view,
                    depth_slice: None,
                    resolve_target: None,
                    ops: Operations {
                        load: LoadOp::Clear(Color::BLACK),
                        store: StoreOp::Store,
                    },
                })],
                depth_stencil_attachment: Some(RenderPassDepthStencilAttachment {
                    view: &depth_view,
                    depth_ops: Some(Operations {
                        load: LoadOp::Clear(clear),
                        store: StoreOp::Discard,
                    }),
                    stencil_ops: None,
                }),
                ..Default::default()
            });
            pass.set_pipeline(&pipeline);
            pass.set_vertex_buffer(0, vertex.slice(..));
            pass.set_bind_group(0, &transform, &[]);
            pass.set_bind_group(1, &material, &[]);
            if let Some(lights) = &lights {
                pass.set_bind_group(2, lights, &[]);
            }
            for first in (0..(vertices.len() / 48) as u32).step_by(3) {
                pass.draw(first..first + 3, 0..1);
            }
        }
        encoder.copy_texture_to_buffer(
            color.as_image_copy(),
            TexelCopyBufferInfo {
                buffer: &readback,
                layout: TexelCopyBufferLayout {
                    offset: 0,
                    bytes_per_row: Some(stride),
                    rows_per_image: None,
                },
            },
            SIZE,
        );
        let submission = queue
            .submit([encoder.finish()])
            .expect("native submission rejected");
        let slice = readback.slice(..);
        let (tx, rx) = mpsc::channel();
        slice.map_async(MapMode::Read, move |result| tx.send(result).unwrap());
        let timeout = Duration::from_secs(20);
        device
            .poll(PollType::Wait {
                submission_index: Some(submission),
                timeout: Some(timeout),
            })
            .unwrap();
        rx.recv_timeout(timeout).unwrap().unwrap();
        let data = slice.get_mapped_range().unwrap();
        let mut max_diff = 0.0_f32;
        assert_eq!(expected.len(), pixels.len() * 2);
        for (xy, reference) in pixels.chunks_exact(2).zip(expected.chunks_exact(4)) {
            let width = if hdr { 2 } else { 1 };
            let offset = stride as usize * xy[1] + 4 * width * xy[0];
            for (channel, &b) in reference.iter().enumerate() {
                let at = offset + channel * width;
                let a = if hdr {
                    half_channel(&data[at..at + 2])
                } else {
                    f32::from(data[at])
                };
                let diff = (a - b).abs();
                let tolerance = if hdr {
                    0.002_f32.max(0.002 * b.abs())
                } else {
                    2.0
                };
                assert!(
                    diff <= tolerance,
                    "{name} {xy:?} channel {channel}: {a} vs {b}"
                );
                max_diff = max_diff.max(diff);
            }
        }
        println!("P1 native {name} {format:?} {compare:?} max diff {max_diff}");
    }
    assert_eq!(count, 9);
}
