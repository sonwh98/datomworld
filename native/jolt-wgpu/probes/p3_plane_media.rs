// Direct wgpu peer for the portable plane uploads and shared WGSL.
use std::{collections::BTreeMap, fs, path::Path, sync::mpsc, time::Duration};
use wgpu::*;

fn texture(
    device: &Device,
    size: Extent3d,
    format: TextureFormat,
    usage: TextureUsages,
) -> Texture {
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
}

fn upload_planes(device: &Device, queue: &Queue, dir: &Path) -> Vec<Texture> {
    fs::read_to_string(dir.join("planes.txt"))
        .unwrap()
        .lines()
        .enumerate()
        .map(|(slot, line)| {
            let columns: Vec<_> = line.split_whitespace().collect();
            let format = match columns[0] {
                "r8unorm" => TextureFormat::R8Unorm,
                "rg8unorm" => TextureFormat::Rg8Unorm,
                "r16uint" => TextureFormat::R16Uint,
                other => panic!("Unexpected plane format {other}"),
            };
            let size = Extent3d {
                width: columns[1].parse().unwrap(),
                height: columns[2].parse().unwrap(),
                depth_or_array_layers: 1,
            };
            let plane = texture(
                device,
                size,
                format,
                TextureUsages::TEXTURE_BINDING | TextureUsages::COPY_DST,
            );
            queue.write_texture(
                plane.as_image_copy(),
                &fs::read(dir.join(format!("{slot}.bin"))).unwrap(),
                TexelCopyBufferLayout {
                    offset: 0,
                    bytes_per_row: Some(columns[3].parse().unwrap()),
                    rows_per_image: Some(size.height),
                },
                size,
            );
            plane
        })
        .collect()
}

fn convert(
    device: &Device,
    queue: &Queue,
    planes: &[Texture],
    shader: &ShaderModule,
    compute: bool,
) -> Vec<u8> {
    let size = planes[0].size();
    let format = TextureFormat::Rgba8Unorm;
    let stage = if compute {
        ShaderStages::COMPUTE
    } else {
        ShaderStages::FRAGMENT
    };
    let output_usage = if compute {
        TextureUsages::STORAGE_BINDING
    } else {
        TextureUsages::RENDER_ATTACHMENT
    };
    let output = texture(device, size, format, output_usage | TextureUsages::COPY_SRC);
    let output_view = output.create_view(&TextureViewDescriptor::default());
    let views: Vec<_> = planes
        .iter()
        .map(|p| p.create_view(&TextureViewDescriptor::default()))
        .collect();

    let mut declarations: Vec<_> = planes
        .iter()
        .enumerate()
        .map(|(slot, plane)| BindGroupLayoutEntry {
            binding: slot as u32,
            visibility: stage,
            ty: BindingType::Texture {
                sample_type: if plane.format() == TextureFormat::R16Uint {
                    TextureSampleType::Uint
                } else {
                    TextureSampleType::Float { filterable: true }
                },
                view_dimension: TextureViewDimension::D2,
                multisampled: false,
            },
            count: None,
        })
        .collect();
    let mut entries: Vec<_> = views
        .iter()
        .enumerate()
        .map(|(slot, view)| BindGroupEntry {
            binding: slot as u32,
            resource: BindingResource::TextureView(view),
        })
        .collect();
    if compute {
        declarations.push(BindGroupLayoutEntry {
            binding: 3,
            visibility: stage,
            ty: BindingType::StorageTexture {
                access: StorageTextureAccess::WriteOnly,
                format,
                view_dimension: TextureViewDimension::D2,
            },
            count: None,
        });
        entries.push(BindGroupEntry {
            binding: 3,
            resource: BindingResource::TextureView(&output_view),
        });
    }
    let group_layout = device.create_bind_group_layout(&BindGroupLayoutDescriptor {
        label: None,
        entries: &declarations,
    });
    let layout = device.create_pipeline_layout(&PipelineLayoutDescriptor {
        label: None,
        bind_group_layouts: &[Some(&group_layout)],
        immediate_size: 0,
    });
    let group = device.create_bind_group(&BindGroupDescriptor {
        label: None,
        layout: &group_layout,
        entries: &entries,
    });

    let mut encoder = device.create_command_encoder(&CommandEncoderDescriptor::default());
    if compute {
        let pipeline = device.create_compute_pipeline(&ComputePipelineDescriptor {
            label: None,
            layout: Some(&layout),
            module: shader,
            entry_point: Some("compute_main"),
            compilation_options: Default::default(),
            cache: None,
        });
        let mut pass = encoder.begin_compute_pass(&ComputePassDescriptor::default());
        pass.set_pipeline(&pipeline);
        pass.set_bind_group(0, &group, &[]);
        pass.dispatch_workgroups(size.width.div_ceil(8), size.height.div_ceil(8), 1);
    } else {
        let pipeline = device.create_render_pipeline(&RenderPipelineDescriptor {
            label: None,
            layout: Some(&layout),
            vertex: VertexState {
                module: shader,
                entry_point: Some("fullscreen"),
                compilation_options: Default::default(),
                buffers: &[],
            },
            fragment: Some(FragmentState {
                module: shader,
                entry_point: Some("fragment_main"),
                compilation_options: Default::default(),
                targets: &[Some(format.into())],
            }),
            primitive: Default::default(),
            depth_stencil: None,
            multisample: Default::default(),
            multiview_mask: None,
            cache: None,
        });
        let mut pass = encoder.begin_render_pass(&RenderPassDescriptor {
            color_attachments: &[Some(RenderPassColorAttachment {
                view: &output_view,
                depth_slice: None,
                resolve_target: None,
                ops: Operations {
                    load: LoadOp::Clear(Color::TRANSPARENT),
                    store: StoreOp::Store,
                },
            })],
            ..Default::default()
        });
        pass.set_pipeline(&pipeline);
        pass.set_bind_group(0, &group, &[]);
        pass.draw(0..3, 0..1);
    }

    let row = size.width * 4;
    let stride = row.div_ceil(COPY_BYTES_PER_ROW_ALIGNMENT) * COPY_BYTES_PER_ROW_ALIGNMENT;
    let buffer = device.create_buffer(&BufferDescriptor {
        label: None,
        size: u64::from(stride) * u64::from(size.height),
        usage: BufferUsages::COPY_DST | BufferUsages::MAP_READ,
        mapped_at_creation: false,
    });
    encoder.copy_texture_to_buffer(
        output.as_image_copy(),
        TexelCopyBufferInfo {
            buffer: &buffer,
            layout: TexelCopyBufferLayout {
                offset: 0,
                bytes_per_row: Some(stride),
                rows_per_image: None,
            },
        },
        size,
    );
    let index = queue
        .submit([encoder.finish()])
        .expect("native submission rejected");
    let (tx, rx) = mpsc::channel();
    let readback = buffer.slice(..);
    readback.map_async(MapMode::Read, move |result| tx.send(result).unwrap());
    let timeout = Duration::from_secs(20);
    device
        .poll(PollType::Wait {
            submission_index: Some(index),
            timeout: Some(timeout),
        })
        .unwrap();
    rx.recv_timeout(timeout).unwrap().unwrap();
    let rgba = readback
        .get_mapped_range()
        .unwrap()
        .chunks_exact(stride as usize)
        .flat_map(|padded| padded[..row as usize].iter().copied())
        .collect();
    buffer.unmap();
    rgba
}

fn delta(actual: &[u8], oracle: &[u8]) -> [u8; 4] {
    assert_eq!(actual.len(), oracle.len());
    let mut max = [0; 4];
    for (index, (&got, &expected)) in actual.iter().zip(oracle).enumerate() {
        max[index % 4] = max[index % 4].max(got.abs_diff(expected));
    }
    max
}

#[test]
fn sdr_planes_against_cpu_oracle() {
    let root = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/p3-plane-media");
    let frames = fs::read_to_string(root.join("frames.txt"))
        .expect("Run clojure -M test/dao/postgraphics/p3_plane_probe.clj from the repo root");
    let mut descriptor = InstanceDescriptor::new_without_display_handle_from_env();
    descriptor
        .flags
        .remove(InstanceFlags::STRICT_WEBGPU_COMPLIANCE);
    let instance = Instance::new(descriptor);
    let adapter = pollster::block_on(instance.request_adapter(&RequestAdapterOptions::default()))
        .expect("A GPU adapter is required for the plane test");
    let info = adapter.get_info();
    println!(
        "Media capabilities: {:?}",
        adapter.features()
            & (Features::TEXTURE_FORMAT_NV12
                | Features::TEXTURE_FORMAT_P010
                | Features::EXTERNAL_TEXTURE
                | Features::UNRESTRICTED_BYTES_PER_ROW)
    );
    let warp = std::env::var("JOLT_WGPU_EXPECT_WARP").as_deref() == Ok("1");
    if warp {
        assert_eq!(
            (info.backend, info.device_type, info.vendor, info.device),
            (Backend::Dx12, DeviceType::Cpu, 0x1414, 0x008c)
        );
    } else {
        assert_ne!(info.device_type, DeviceType::Cpu);
    }
    let tolerance = if warp { 1 } else { 2 };
    println!(
        "Adapter: {} / {:?} / {} {}",
        info.name, info.backend, info.driver, info.driver_info
    );
    let (device, queue) =
        pollster::block_on(adapter.request_device(&DeviceDescriptor::default())).unwrap();
    let mut totals = BTreeMap::<_, (usize, [u8; 4])>::new();

    for frame in frames.lines() {
        let (group, _) = frame.split_once('/').unwrap();
        let dir = root.join(frame);
        let planes = upload_planes(&device, &queue, &dir);
        let oracle = fs::read(dir.join("oracle.rgba")).unwrap();
        let external_file = dir.join("external.rgba");
        let external = (planes.len() == 2).then(|| fs::read(external_file).unwrap());
        let shader = device.create_shader_module(ShaderModuleDescriptor {
            label: Some(frame),
            source: ShaderSource::Wgsl(fs::read_to_string(dir.join("shader.wgsl")).unwrap().into()),
        });
        for (stage, compute) in [("fragment", false), ("compute", true)] {
            let actual = convert(&device, &queue, &planes, &shader, compute);
            let worst = delta(&actual, &oracle);
            let external_delta = external.as_ref().map(|bytes| delta(&actual, bytes));
            println!("{frame:<32} {stage:<8} CPU {worst:?} external {external_delta:?}");
            assert!(
                worst.into_iter().all(|d| d <= tolerance),
                "{frame} {stage} CPU delta {worst:?}"
            );
            if let Some(worst) = external_delta {
                assert!(
                    worst.into_iter().all(|d| d <= tolerance),
                    "{frame} {stage} external delta {worst:?}"
                );
            }
            let (count, max) = totals.entry((group, stage)).or_default();
            *count += 1;
            for (max, worst) in max.iter_mut().zip(worst) {
                *max = (*max).max(worst);
            }
        }
    }
    assert_eq!(frames.lines().count(), 13);
    println!("Fixture set / stage / frames / max RGBA (1/255):");
    for ((set, stage), (count, max)) in totals {
        println!("{set:<26} {stage:<8} {count} {max:?}");
    }
}
