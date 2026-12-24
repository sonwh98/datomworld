use super::{context, lock, Native};
use std::sync::mpsc;
use std::time::Duration;
use wgpu::*;

#[test]
fn adapter_capabilities_and_integer_compute() {
    let mut native = Native::open([0, 0]);
    let held = context(native.ctx).unwrap();
    let context = lock(&held);
    let adapter = &context.gpu.adapter;
    println!("P3U4_ADAPTER {:?}", adapter.get_info());
    println!("P3U4_FEATURES {:?}", adapter.features());
    println!("P3U4_LIMITS {:?}", adapter.limits());
    println!("P3U4_DOWNLEVEL {:?}", adapter.get_downlevel_capabilities());
    for format in [
        TextureFormat::R16Uint,
        TextureFormat::R32Uint,
        TextureFormat::R32Float,
        TextureFormat::Rgba16Float,
        TextureFormat::Bgra8Unorm,
        TextureFormat::R8Unorm,
        TextureFormat::Rg8Unorm,
        TextureFormat::NV12,
        TextureFormat::P010,
        TextureFormat::Depth32Float,
    ] {
        println!(
            "P3U4_FORMAT {format:?} {:?}",
            adapter.get_texture_format_features(format)
        );
    }
    if adapter.get_info().backend == Backend::Dx12 {
        dx12_capabilities(&context.device);
    }

    integer_compute(&context.device, &context.queue);
    drop(context);
    drop(held);
    native.close("integer-compute");
}

fn dx12_capabilities(device: &Device) {
    use windows::core::Interface;
    use windows::Win32::Graphics::{Direct3D::*, Direct3D12::*};

    // The HAL guard keeps the borrowed DX12 device alive for the read-only queries.
    let hal = unsafe { device.as_hal::<wgpu::hal::api::Dx12>() }.unwrap();
    let raw = hal.raw_device();
    println!(
        "P3U4_DX12_DEBUG_LAYER {:?}",
        raw.cast::<ID3D12InfoQueue>().map(|_| ())
    );

    macro_rules! query {
        ($kind:ident, $data:expr) => {{
            let mut data = $data;
            // Each query pairs the D3D12 discriminator with its documented struct.
            let result = unsafe {
                raw.CheckFeatureSupport(
                    $kind,
                    std::ptr::from_mut(&mut data).cast(),
                    std::mem::size_of_val(&data) as u32,
                )
            };
            println!(
                "P3U4_DX12 {} {:?}",
                stringify!($kind),
                result.map(|()| data)
            );
        }};
    }
    let levels = [
        D3D_FEATURE_LEVEL_12_2,
        D3D_FEATURE_LEVEL_12_1,
        D3D_FEATURE_LEVEL_12_0,
        D3D_FEATURE_LEVEL_11_1,
        D3D_FEATURE_LEVEL_11_0,
    ];
    query!(
        D3D12_FEATURE_FEATURE_LEVELS,
        D3D12_FEATURE_DATA_FEATURE_LEVELS {
            NumFeatureLevels: levels.len() as u32,
            pFeatureLevelsRequested: levels.as_ptr(),
            ..Default::default()
        }
    );
    query!(
        D3D12_FEATURE_SHADER_MODEL,
        D3D12_FEATURE_DATA_SHADER_MODEL {
            HighestShaderModel: D3D_SHADER_MODEL_6_9,
        }
    );
    query!(
        D3D12_FEATURE_D3D12_OPTIONS,
        D3D12_FEATURE_DATA_D3D12_OPTIONS::default()
    );
    query!(
        D3D12_FEATURE_D3D12_OPTIONS4,
        D3D12_FEATURE_DATA_D3D12_OPTIONS4::default()
    );
    query!(
        D3D12_FEATURE_D3D12_OPTIONS7,
        D3D12_FEATURE_DATA_D3D12_OPTIONS7::default()
    );
}

fn integer_compute(device: &Device, queue: &Queue) {
    let size = Extent3d {
        width: 4,
        height: 1,
        depth_or_array_layers: 1,
    };
    let texture = |format, usage| {
        device.create_texture(&TextureDescriptor {
            texture_binding_view_dimension: None,
            label: Some("U4 integer compute"),
            size,
            mip_level_count: 1,
            sample_count: 1,
            dimension: TextureDimension::D2,
            format,
            usage,
            view_formats: &[],
        })
    };
    let input_usage = TextureUsages::COPY_DST | TextureUsages::TEXTURE_BINDING;
    let r16 = texture(TextureFormat::R16Uint, input_usage);
    let r32 = texture(TextureFormat::R32Uint, input_usage);
    let output = texture(
        TextureFormat::R32Uint,
        TextureUsages::STORAGE_BINDING | TextureUsages::COPY_SRC,
    );
    let low = [0u16, 0x8001, 0xffff, 0x03ff];
    let high = [0u32, 0x1234_abcd, 0xffff_ffff, 0x8000_0001];
    let expected = std::array::from_fn::<_, 4, _>(|i| {
        high[i].rotate_left(7) ^ u32::from(low[i]).wrapping_mul(65_537)
    });
    let upload = |texture: &Texture, bytes: &[u8]| {
        queue.write_texture(texture.as_image_copy(), bytes, Default::default(), size);
    };
    upload(&r16, low.map(u16::to_le_bytes).as_flattened());
    upload(&r32, high.map(u32::to_le_bytes).as_flattened());

    let shader = device.create_shader_module(ShaderModuleDescriptor {
        label: Some("U4 integer oracle"),
        source: ShaderSource::Wgsl(
            r"
@group(0) @binding(0) var low: texture_2d<u32>;
@group(0) @binding(1) var high: texture_2d<u32>;
@group(0) @binding(2) var output: texture_storage_2d<r32uint, write>;

@compute @workgroup_size(4)
fn main(@builtin(global_invocation_id) id: vec3<u32>) {
    let p = vec2<i32>(i32(id.x), 0);
    let lo = textureLoad(low, p, 0).x;
    let hi = textureLoad(high, p, 0).x;
    let encoded = ((hi << 7u) | (hi >> 25u)) ^ (lo * 65537u);
    textureStore(output, p, vec4<u32>(encoded, 0u, 0u, 0u));
}
"
            .into(),
        ),
    });
    let pipeline = device.create_compute_pipeline(&ComputePipelineDescriptor {
        label: Some("U4 integer oracle"),
        layout: None,
        module: &shader,
        entry_point: Some("main"),
        compilation_options: Default::default(),
        cache: None,
    });
    let views = [&r16, &r32, &output].map(|tex| tex.create_view(&Default::default()));
    let entries = std::array::from_fn::<_, 3, _>(|i| BindGroupEntry {
        binding: i as u32,
        resource: BindingResource::TextureView(&views[i]),
    });
    let bind = device.create_bind_group(&BindGroupDescriptor {
        label: None,
        layout: &pipeline.get_bind_group_layout(0),
        entries: &entries,
    });
    let staging = device.create_buffer(&BufferDescriptor {
        label: None,
        size: 16,
        usage: BufferUsages::COPY_DST | BufferUsages::MAP_READ,
        mapped_at_creation: false,
    });
    let mut encoder = device.create_command_encoder(&Default::default());
    {
        let mut pass = encoder.begin_compute_pass(&Default::default());
        pass.set_pipeline(&pipeline);
        pass.set_bind_group(0, &bind, &[]);
        pass.dispatch_workgroups(1, 1, 1);
    }
    // One write-only dispatch followed by a COPY_SRC transition and readback.
    encoder.copy_texture_to_buffer(
        output.as_image_copy(),
        TexelCopyBufferInfo {
            buffer: &staging,
            layout: Default::default(),
        },
        size,
    );
    let submission_index = queue
        .submit([encoder.finish()])
        .expect("native submission rejected");
    let slice = staging.slice(..);
    let (sender, receiver) = mpsc::channel();
    slice.map_async(MapMode::Read, move |result| sender.send(result).unwrap());
    let timeout = Duration::from_secs(30);
    device
        .poll(PollType::Wait {
            submission_index: Some(submission_index),
            timeout: Some(timeout),
        })
        .unwrap();
    receiver.recv_timeout(timeout).unwrap().unwrap();
    {
        let bytes = slice.get_mapped_range().unwrap();
        assert_eq!(&*bytes, expected.map(u32::to_le_bytes).as_flattened());
    }
    staging.unmap();
    println!("P3U4_INTEGER R16Uint/R32Uint {expected:08x?}");
}

#[test]
#[ignore = "driven by tools/kraken-d3d12-validation.ps1 in a fresh WARP process"]
fn replay_batch() {
    use super::*;
    use windows::core::Interface;
    use windows::Win32::Graphics::Direct3D12::ID3D12InfoQueue;

    assert_eq!(std::env::var("JOLT_WGPU_EXPECT_WARP").as_deref(), Ok("1"));
    let batch = std::fs::read(std::env::var_os("P3_WARP_BATCH").unwrap()).unwrap();
    let output = std::env::var_os("P3_WARP_READBACK").unwrap();
    let mut native = Native::open([0, 0]);
    assert_eq!(native.epoch, 1);

    let validation = std::env::var("WGPU_VALIDATION").as_deref() == Ok("1");
    let info_queue = validation.then(|| {
        let held = context(native.ctx).unwrap();
        let context = lock(&held);
        let hal = unsafe { context.device.as_hal::<wgpu::hal::api::Dx12>() }.unwrap();
        hal.raw_device()
            .cast::<ID3D12InfoQueue>()
            .expect("The replay device must expose ID3D12InfoQueue with validation enabled")
    });

    let submitted = native.submit(batch);
    let is_terminal = |f: &Output| {
        matches!(
            f.kind,
            FACT_READBACK_READY
                | FACT_ACCEPTANCE_UNKNOWN
                | FACT_READBACK_FAILED
                | FACT_REFUSED
                | FACT_DIAGNOSTIC
                | FACT_LOST
        )
    };
    let mut facts = if submitted == OK {
        native.until(1 << 20, |facts| facts.iter().any(is_terminal))
    } else {
        let error = error_text();
        native.close("warp replay");
        if let Some(queue) = &info_queue {
            report_info_queue(queue);
        }
        panic!("WARP batch submission failed: {error}");
    };
    facts.extend(native.close("warp replay"));
    if let Some(queue) = &info_queue {
        report_info_queue(queue);
    } else {
        println!(r#"P3_WARP_INFOQUEUE {{"state":"DISABLED"}}"#);
    }

    let terminal: Vec<_> = facts.iter().filter(|f| is_terminal(f)).collect();
    for fact in &terminal {
        assert_eq!(
            fact.kind,
            FACT_READBACK_READY,
            "ABI fact {} for request {}: {:?}",
            fact.kind,
            fact.request,
            String::from_utf8_lossy(&fact.bytes)
        );
    }
    assert_eq!(terminal.len(), 1);
    let readback = terminal[0];
    let submitted: Vec<_> = facts
        .iter()
        .filter(|f| f.kind == FACT_SUBMITTED)
        .map(|f| f.request)
        .collect();
    assert!(submitted.into_iter().eq(1..=readback.request));

    let mut record = readback.request.to_le_bytes().to_vec();
    record.extend_from_slice(&readback.bytes);
    std::fs::write(output, record).unwrap();
}

fn report_info_queue(queue: &windows::Win32::Graphics::Direct3D12::ID3D12InfoQueue) {
    use std::mem::{size_of, MaybeUninit};
    use windows::Win32::Graphics::Direct3D12::*;

    // Keep the COM interface through ABI close so the count includes messages
    // from releasing the replay's resources, queue and wgpu device.
    let stored = unsafe { queue.GetNumStoredMessages() };
    let discarded = unsafe { queue.GetNumMessagesDiscardedByMessageCountLimit() };
    let retrievable = unsafe { queue.GetNumStoredMessagesAllowedByRetrievalFilter() };
    let mut severity = [0u64; 5];
    for index in 0..retrievable {
        let mut size = 0;
        unsafe { queue.GetMessage(index, None, &mut size) }.unwrap();
        assert!(size >= size_of::<D3D12_MESSAGE>());
        let mut storage = Vec::<MaybeUninit<D3D12_MESSAGE>>::with_capacity(
            size.div_ceil(size_of::<D3D12_MESSAGE>()),
        );
        let message = storage.as_mut_ptr().cast::<D3D12_MESSAGE>();
        unsafe { queue.GetMessage(index, Some(message), &mut size) }.unwrap();
        let message = unsafe { &*message };
        severity[message.Severity.0 as usize] += 1;
        if matches!(
            message.Severity,
            D3D12_MESSAGE_SEVERITY_CORRUPTION | D3D12_MESSAGE_SEVERITY_ERROR
        ) {
            let description = if message.pDescription.is_null() {
                &[]
            } else {
                unsafe {
                    std::slice::from_raw_parts(message.pDescription, message.DescriptionByteLength)
                }
            };
            eprintln!(
                "D3D12 {:?} {:?}: {}",
                message.Severity,
                message.ID,
                String::from_utf8_lossy(description)
            );
        }
    }
    let [corruption, error, warning, info, message] = severity;
    println!(
        "P3_WARP_INFOQUEUE {{\"state\":\"ACTIVE\",\"stored\":{stored},\"discarded\":{discarded},\"corruption\":{corruption},\"error\":{error},\"warning\":{warning},\"info\":{info},\"message\":{message}}}"
    );
    assert_eq!(stored, retrievable, "InfoQueue retrieval filtered messages");
    assert_eq!((discarded, corruption, error), (0, 0, 0));
}
