#[cfg(not(target_os = "macos"))]
fn main() {
    eprintln!("The P1 Metal demo requires macOS.");
    std::process::exit(1);
}

#[cfg(target_os = "macos")]
fn main() -> Result<(), String> {
    mac::run()
}

#[cfg(target_os = "macos")]
mod mac {
    use std::{
        env,
        ffi::{c_char, c_void, CStr, CString},
        fs,
        path::PathBuf,
        ptr,
        time::{Duration, Instant},
    };
    use wgpu::{util::DeviceExt, *};

    type Handle = *mut c_void;
    extern "C" {
        fn dlopen(path: *const c_char, flags: i32) -> Handle;
        fn dlsym(handle: Handle, name: *const c_char) -> Handle;
        fn dlclose(handle: Handle) -> i32;
    }

    struct Library(Handle);
    impl Drop for Library {
        fn drop(&mut self) {
            unsafe {
                dlclose(self.0);
            }
        }
    }

    // Signatures match SDL3's C ABI. The library outlives every function pointer.
    macro_rules! sdl_api {
    ($($field:ident: $symbol:literal => $ty:ty),+ $(,)?) => {
        struct Sdl { $($field:$ty,)+ _library:Library }
        impl Sdl {
            fn open()->Result<Self,String>{
                let path=env::var("SDL3_LIBRARY").or_else(|_|env::var("JOLT_SDL3_LIBRARY"))
                    .unwrap_or_else(|_|"/opt/homebrew/lib/libSDL3.dylib".into());
                let filename=CString::new(path.as_str()).map_err(|e|e.to_string())?;
                unsafe {
                    let handle=dlopen(filename.as_ptr(),2);
                    if handle.is_null(){return Err(format!("Could not load {path}. Set SDL3_LIBRARY to libSDL3.dylib"));}
                    let library=Library(handle);
                    $(let $field={
                        let address=dlsym(handle,concat!($symbol,"\0").as_ptr().cast());
                        if address.is_null(){return Err(format!("Missing SDL symbol {}",$symbol));}
                        std::mem::transmute::<Handle,$ty>(address)
                    };)+
                    Ok(Self{$($field,)+_library:library})
                }
            }
        }
    };
}
    sdl_api! {
        init:"SDL_Init"=>unsafe extern "C" fn(u32)->bool,
        error:"SDL_GetError"=>unsafe extern "C" fn()->*const c_char,
        create:"SDL_CreateWindow"=>unsafe extern "C" fn(*const c_char,i32,i32,u64)->Handle,
        title:"SDL_SetWindowTitle"=>unsafe extern "C" fn(Handle,*const c_char)->bool,
        raise:"SDL_RaiseWindow"=>unsafe extern "C" fn(Handle)->bool,
        size:"SDL_GetWindowSizeInPixels"=>unsafe extern "C" fn(Handle,*mut i32,*mut i32)->bool,
        flags:"SDL_GetWindowFlags"=>unsafe extern "C" fn(Handle)->u64,
        view:"SDL_Metal_CreateView"=>unsafe extern "C" fn(Handle)->Handle,
        layer:"SDL_Metal_GetLayer"=>unsafe extern "C" fn(Handle)->Handle,
        poll:"SDL_PollEvent"=>unsafe extern "C" fn(*mut Event)->bool,
        destroy_view:"SDL_Metal_DestroyView"=>unsafe extern "C" fn(Handle),
        destroy:"SDL_DestroyWindow"=>unsafe extern "C" fn(Handle),
        quit:"SDL_Quit"=>unsafe extern "C" fn(),
    }

    // SDL_Event is a 128-byte union. Read only type and SDL_KeyboardEvent fields.
    #[repr(C, align(8))]
    struct Event {
        kind: u32,
        reserved: u32,
        time: u64,
        window: u32,
        keyboard: u32,
        scan: u32,
        key: u32,
        modifiers: u16,
        raw: u16,
        down: u8,
        repeat: u8,
        padding: [u8; 90],
    }

    struct Window {
        sdl: Sdl,
        window: Handle,
        view: Handle,
    }
    impl Drop for Window {
        fn drop(&mut self) {
            unsafe {
                if !self.view.is_null() {
                    (self.sdl.destroy_view)(self.view);
                }
                if !self.window.is_null() {
                    (self.sdl.destroy)(self.window);
                }
                (self.sdl.quit)();
            }
        }
    }
    impl Window {
        fn new() -> Result<Self, String> {
            let sdl = Sdl::open()?;
            unsafe {
                if !(sdl.init)(0x20) {
                    return Err(CStr::from_ptr((sdl.error)()).to_string_lossy().into_owned());
                }
                let mut w = Self {
                    sdl,
                    window: ptr::null_mut(),
                    view: ptr::null_mut(),
                };
                w.window = (w.sdl.create)(c"P1 Metal".as_ptr(), 960, 600, 0x20000000 | 0x20);
                if w.window.is_null() {
                    return Err(w.error());
                }
                w.view = (w.sdl.view)(w.window);
                if w.view.is_null() {
                    return Err(w.error());
                }
                (w.sdl.raise)(w.window);
                Ok(w)
            }
        }
        fn error(&self) -> String {
            unsafe {
                CStr::from_ptr((self.sdl.error)())
                    .to_string_lossy()
                    .into_owned()
            }
        }
        fn surface(&self, instance: &Instance) -> Result<Surface<'_>, String> {
            // Main thread only. The surface borrows the window so SDL cannot
            // release the view or its CAMetalLayer until after surface teardown.
            unsafe {
                let layer = (self.sdl.layer)(self.view);
                if layer.is_null() {
                    return Err(self.error());
                }
                instance
                    .create_surface_unsafe(SurfaceTargetUnsafe::CoreAnimationLayer(layer))
                    .map_err(|e| e.to_string())
            }
        }
        fn extent(&self) -> Result<(u32, u32), String> {
            let (mut w, mut h) = (0, 0);
            unsafe {
                if !(self.sdl.size)(self.window, &mut w, &mut h) {
                    return Err(self.error());
                }
                if (self.sdl.flags)(self.window) & (0x4 | 0x8 | 0x40) != 0 {
                    return Ok((0, 0));
                }
            }
            Ok((w.max(0) as u32, h.max(0) as u32))
        }
    }

    type Matrix = [f32; 16];
    fn multiply(a: &Matrix, b: &Matrix) -> Matrix {
        std::array::from_fn(|i| (0..4).map(|k| a[4 * k + i % 4] * b[i / 4 * 4 + k]).sum())
    }
    fn transforms(projection: &Matrix, angle: f32) -> [f32; 48] {
        let (s, c) = angle.sin_cos();
        let (st, ct) = 0.42_f32.sin_cos();
        let model = [
            c,
            st * s,
            -ct * s,
            0.,
            0.,
            ct,
            st,
            0.,
            s,
            -st * c,
            ct * c,
            0.,
            0.,
            0.,
            -10.,
            1.,
        ];
        let mut inv = std::array::from_fn::<_, 16, _>(|i| model[(i % 4) * 4 + i / 4]);
        inv[11] = 0.;
        for i in 0..3 {
            inv[12 + i] = 10. * inv[8 + i];
        }
        let mut data = [0.; 48];
        data[..16].copy_from_slice(&multiply(projection, &model));
        data[16..32].copy_from_slice(&model);
        data[32..].copy_from_slice(&inv);
        data
    }
    fn bytes(values: &[f32]) -> Vec<u8> {
        values.iter().flat_map(|v| v.to_le_bytes()).collect()
    }
    struct Camera {
        projection: Matrix,
        inverse: Matrix,
        compare: CompareFunction,
        clear: f32,
    }
    impl Camera {
        fn parse(line: &str) -> Self {
            let mut fields = line.split_whitespace();
            let compare = match fields.next() {
                Some("greater") => CompareFunction::Greater,
                Some("less") => CompareFunction::Less,
                _ => panic!("Invalid depth convention"),
            };
            let mut number = || fields.next().unwrap().parse().unwrap();
            Self {
                compare,
                clear: number(),
                projection: std::array::from_fn(|_| number()),
                inverse: std::array::from_fn(|_| number()),
            }
        }
    }

    const SIZE: Extent3d = Extent3d {
        width: 960,
        height: 600,
        depth_or_array_layers: 1,
    };
    const SDR: TextureFormat = TextureFormat::Bgra8Unorm;
    const SRGB: TextureFormat = TextureFormat::Bgra8UnormSrgb;
    const HDR: TextureFormat = TextureFormat::Rgba16Float;
    const DEPTH: TextureFormat = TextureFormat::Depth32Float;
    const FORMATS: [TextureFormat; 3] = [SDR, SRGB, HDR];

    struct Draw {
        pipeline: RenderPipeline,
        groups: Vec<BindGroup>,
    }
    impl Draw {
        fn new(
            device: &Device,
            module: &ShaderModule,
            entry: &str,
            format: TextureFormat,
            compare: Option<CompareFunction>,
            groups: &[&[(u32, BindingResource<'_>)]],
        ) -> Self {
            let attributes =
                vertex_attr_array![0=>Float32x3,1=>Float32x2,2=>Float32x3,3=>Float32x4];
            let layout = [Some(VertexBufferLayout {
                array_stride: 48,
                step_mode: VertexStepMode::Vertex,
                attributes: &attributes,
            })];
            let pipeline = device.create_render_pipeline(&RenderPipelineDescriptor {
                label: Some(entry),
                layout: None,
                vertex: VertexState {
                    module,
                    entry_point: Some("vs_main"),
                    buffers: if compare.is_some() { &layout } else { &[] },
                    compilation_options: Default::default(),
                },
                fragment: Some(FragmentState {
                    module,
                    entry_point: Some(entry),
                    targets: &[Some(format.into())],
                    compilation_options: Default::default(),
                }),
                depth_stencil: compare.map(|op| DepthStencilState {
                    format: DEPTH,
                    depth_write_enabled: Some(true),
                    depth_compare: Some(op),
                    stencil: Default::default(),
                    bias: Default::default(),
                }),
                primitive: Default::default(),
                multisample: Default::default(),
                multiview_mask: None,
                cache: None,
            });
            let groups = groups
                .iter()
                .enumerate()
                .map(|(slot, bindings)| {
                    let entries: Vec<_> = bindings
                        .iter()
                        .map(|(binding, resource)| BindGroupEntry {
                            binding: *binding,
                            resource: resource.clone(),
                        })
                        .collect();
                    device.create_bind_group(&BindGroupDescriptor {
                        label: Some(entry),
                        layout: &pipeline.get_bind_group_layout(slot as u32),
                        entries: &entries,
                    })
                })
                .collect();
            Self { pipeline, groups }
        }
        fn encode(
            &self,
            encoder: &mut CommandEncoder,
            target: &TextureView,
            mesh: Option<(&Buffer, &TextureView, f32)>,
            viewport: Option<[f32; 4]>,
            load: LoadOp<Color>,
        ) {
            let mut pass = encoder.begin_render_pass(&RenderPassDescriptor {
                label: None,
                color_attachments: &[Some(RenderPassColorAttachment {
                    view: target,
                    depth_slice: None,
                    resolve_target: None,
                    ops: Operations {
                        load,
                        store: StoreOp::Store,
                    },
                })],
                depth_stencil_attachment: mesh.map(|(_, view, clear)| {
                    RenderPassDepthStencilAttachment {
                        view,
                        depth_ops: Some(Operations {
                            load: LoadOp::Clear(clear),
                            store: StoreOp::Store,
                        }),
                        stencil_ops: None,
                    }
                }),
                ..Default::default()
            });
            pass.set_pipeline(&self.pipeline);
            for (slot, group) in self.groups.iter().enumerate() {
                pass.set_bind_group(slot as u32, group, &[]);
            }
            if let Some([x, y, w, h]) = viewport {
                pass.set_viewport(x, y, w, h, 0., 1.);
            }
            if let Some((vertex, _, _)) = mesh {
                pass.set_vertex_buffer(0, vertex.slice(..));
                pass.draw(0..(vertex.size() / 48) as u32, 0..1);
            } else {
                pass.draw(0..3, 0..1);
            }
        }
    }

    fn verify(device: &Device, buffer: &Buffer) -> Result<usize, String> {
        let slice = buffer.slice(..);
        let (tx, rx) = std::sync::mpsc::channel();
        slice.map_async(MapMode::Read, move |r| {
            let _ = tx.send(r);
        });
        let timeout = Duration::from_secs(15);
        device
            .poll(PollType::Wait {
                submission_index: None,
                timeout: Some(timeout),
            })
            .map_err(|e| e.to_string())?;
        rx.recv_timeout(timeout)
            .map_err(|e| e.to_string())?
            .map_err(|e| e.to_string())?;
        // Exclude the AO inset and dark clear color.
        let count = slice
            .get_mapped_range()
            .unwrap()
            .chunks_exact(3840)
            .take(440)
            .flat_map(|row| row.chunks_exact(4))
            .filter(|p| p[..3].iter().any(|&c| c > 90))
            .count();
        buffer.unmap();
        if count < 1000 {
            return Err(format!("Knot readback failed ({count} bright pixels)"));
        }
        Ok(count)
    }

    pub fn run() -> Result<(), String> {
        let mut limit = None;
        let mut allow = false;
        let mut args = env::args().skip(1);
        while let Some(arg) = args.next() {
            match arg.as_str() {
                "--allow-occluded" => allow = true,
                "--frames" => {
                    limit = Some(
                        args.next()
                            .and_then(|v| v.parse::<u64>().ok())
                            .filter(|n| *n > 0)
                            .ok_or("--frames needs a positive integer")?,
                    )
                }
                _ => return Err(format!("Unknown argument {arg}")),
            }
        }
        let root = PathBuf::from(env::var("P1_BUNDLE").map_err(|_| "Use bb demo:p1-shaders-mac")?);
        let cameras: Vec<_> = fs::read_to_string(root.join("camera.txt"))
            .unwrap()
            .lines()
            .map(Camera::parse)
            .collect();
        let instance = Instance::new(InstanceDescriptor::new_without_display_handle());
        let window = Window::new()?;
        let mut surface = window.surface(&instance)?;
        let adapter = pollster::block_on(instance.request_adapter(&RequestAdapterOptions {
            compatible_surface: Some(&surface),
            ..Default::default()
        }))
        .map_err(|e| e.to_string())?;
        let info = adapter.get_info();
        eprintln!(
            "P1 • {} {:?} • lower left: SSAO visibility",
            info.name, info.backend
        );
        let (device, queue) =
            pollster::block_on(adapter.request_device(&DeviceDescriptor::default()))
                .map_err(|e| e.to_string())?;
        let mut config = surface
            .get_default_config(&adapter, 960, 600)
            .ok_or("No compatible surface")?;
        config.format = SDR;
        config.present_mode = PresentMode::AutoVsync;

        let texture = |size, format, usage, view_formats: &[TextureFormat]| {
            device.create_texture(&TextureDescriptor {
                texture_binding_view_dimension: None,
                label: None,
                size,
                mip_level_count: 1,
                sample_count: 1,
                dimension: TextureDimension::D2,
                format,
                usage,
                view_formats,
            })
        };
        let usage = TextureUsages::RENDER_ATTACHMENT | TextureUsages::TEXTURE_BINDING;
        let output = texture(SIZE, SDR, usage | TextureUsages::COPY_SRC, &[SRGB]);
        let raw = output.create_view(&Default::default());
        let attachment = output.create_view(&TextureViewDescriptor {
            format: Some(SRGB),
            ..Default::default()
        });
        let target =
            |size, format| texture(size, format, usage, &[]).create_view(&Default::default());
        let depth = target(SIZE, DEPTH);
        let hdr = target(SIZE, HDR);
        let small = Extent3d {
            width: 320,
            height: 200,
            ..SIZE
        };
        let highlights = target(small, HDR);
        let horizontal = target(small, HDR);
        let bloom = target(small, HDR);
        let atlas = Extent3d {
            width: 1024,
            height: 128,
            ..SIZE
        };
        let checker = texture(
            atlas,
            TextureFormat::Rgba8Unorm,
            TextureUsages::COPY_DST | TextureUsages::TEXTURE_BINDING,
            &[TextureFormat::Rgba8UnormSrgb],
        );
        queue.write_texture(
            checker.as_image_copy(),
            &fs::read(root.join("checker.bin")).unwrap(),
            TexelCopyBufferLayout {
                bytes_per_row: Some(4096),
                ..Default::default()
            },
            atlas,
        );
        let encoded = checker.create_view(&Default::default());
        let decoded = checker.create_view(&TextureViewDescriptor {
            format: Some(TextureFormat::Rgba8UnormSrgb),
            ..Default::default()
        });
        let sampler = device.create_sampler(&SamplerDescriptor {
            mag_filter: FilterMode::Linear,
            min_filter: FilterMode::Linear,
            ..Default::default()
        });
        let buffer = |contents: &[u8], usage| {
            device.create_buffer_init(&util::BufferInitDescriptor {
                label: None,
                contents,
                usage,
            })
        };
        let vertices = buffer(
            &fs::read(root.join("vertices.bin")).unwrap(),
            BufferUsages::VERTEX,
        );
        let lights = buffer(
            &fs::read(root.join("lights.bin")).unwrap(),
            BufferUsages::STORAGE,
        );
        let matrices = buffer(&[0; 192], BufferUsages::UNIFORM | BufferUsages::COPY_DST);
        let readback = device.create_buffer(&BufferDescriptor {
            label: None,
            size: 3840 * 600,
            usage: BufferUsages::COPY_DST | BufferUsages::MAP_READ,
            mapped_at_creation: false,
        });
        let shader = |name: &str| {
            device.create_shader_module(ShaderModuleDescriptor {
                label: Some(name),
                source: ShaderSource::Wgsl(
                    fs::read_to_string(root.join(format!("{name}.wgsl")))
                        .unwrap()
                        .into(),
                ),
            })
        };
        let modules = ["mesh-manual", "mesh-attachment", "mesh-linear"].map(shader);
        let post = [shader("post"), shader("post-reverse")];
        use BindingResource::TextureView as View;
        let meshes: Vec<_> = cameras
            .iter()
            .map(|camera| {
                std::array::from_fn::<_, 3, _>(|i| {
                    Draw::new(
                        &device,
                        &modules[i],
                        "fs_main",
                        FORMATS[i],
                        Some(camera.compare),
                        &[
                            &[(0, matrices.as_entire_binding())],
                            &[
                                (0, View(if i == 0 { &encoded } else { &decoded })),
                                (1, BindingResource::Sampler(&sampler)),
                            ],
                            &[(0, lights.as_entire_binding())],
                        ],
                    )
                })
            })
            .collect();
        let params = |i: usize, options: [f32; 4]| {
            let c = &cameras[i];
            buffer(
                &bytes(&[&c.inverse[..], &c.projection[..], &options].concat()),
                BufferUsages::UNIFORM,
            )
        };
        let ao = [0, 1].map(|i| {
            Draw::new(
                &device,
                &post[i],
                "fs_ssao",
                SDR,
                None,
                &[
                    &[(0, params(i, [0.85, 0.015, 3., 0.]).as_entire_binding())],
                    &[(1, View(&depth))],
                ],
            )
        });
        let extract = Draw::new(
            &device,
            &post[0],
            "fs_bloom_extract_r1",
            HDR,
            None,
            &[
                &[(0, params(0, [0.38, 0., 0., 0.]).as_entire_binding())],
                &[(0, View(&hdr))],
            ],
        );
        let filter = |entry, format, input: &TextureView| {
            Draw::new(
                &device,
                &post[0],
                entry,
                format,
                None,
                &[&[], &[(0, View(input))]],
            )
        };
        let blur_x = filter("fs_blur5_x_r1", HDR, &highlights);
        let blur_y = filter("fs_blur5_y_r1", HDR, &horizontal);
        // Tone mapping is depth-independent. The reverse variant encodes sRGB.
        let tone = Draw::new(
            &device,
            &post[1],
            "fs_tonemap_reinhard_bloom_r1",
            SDR,
            None,
            &[
                &[(0, params(0, [1.25, 0.42, 0., 0.]).as_entire_binding())],
                &[(0, View(&hdr)), (2, View(&bloom))],
            ],
        );
        let blit = filter("fs_taa_init", SDR, &raw);

        let mut event: Event = unsafe { std::mem::zeroed() };
        let (mut frames, mut presented, mut pixels) = (0u64, 0u64, 0);
        let (mut mode, mut output_mode, mut paused) = (0usize, 2usize, false);
        let mut configured = None;
        let mut refresh = true;
        let mut angle = 0.45;
        let started = Instant::now();
        let mut last = started;
        'render: while Some(frames) != limit {
            while unsafe { (window.sdl.poll)(&mut event) } {
                // SDL 3.4.0 event kinds & scancodes (audited in src/cljc/dao/sdl3/events.cljc):
                // 0x100 = SDL_EVENT_QUIT, 0x210 = SDL_EVENT_WINDOW_CLOSE_REQUESTED,
                // 0x300 = SDL_EVENT_KEY_DOWN; scancodes: D=7, O=18, Space=44, Esc=41.
                match event.kind {
                    0x100 | 0x210 => break 'render,
                    0x300 if event.repeat == 0 => {
                        match event.scan {
                            7 => mode ^= 1,
                            18 => output_mode = (output_mode + 1) % 3,
                            44 => paused = !paused,
                            41 => break 'render,
                            _ => continue,
                        }
                        refresh = true;
                    }
                    _ => {}
                }
            }
            let (w, h) = window.extent()?;
            let frame = if w == 0 || h == 0 {
                None
            } else {
                if configured != Some((w, h)) {
                    config.width = w;
                    config.height = h;
                    surface.configure(&device, &config);
                    configured = Some((w, h));
                }
                use CurrentSurfaceTexture::*;
                match surface.get_current_texture() {
                    Success(f) => Some(f),
                    Suboptimal(f) => {
                        configured = None;
                        Some(f)
                    }
                    Occluded | Timeout => None,
                    Outdated => {
                        configured = None;
                        None
                    }
                    Lost => {
                        surface = window.surface(&instance)?;
                        configured = None;
                        None
                    }
                    Validation => return Err("Metal surface validation failed".into()),
                }
            };
            // AppKit can report a newly raised window as occluded until
            // the next event pump. Keep startup outside the frame budget.
            if frames == 0 && frame.is_none() && started.elapsed() < Duration::from_millis(350) {
                std::thread::sleep(Duration::from_millis(8));
                continue;
            }
            // Bounded smoke runs exercise each depth/output pair once.
            if limit.is_some() && frames < 6 {
                mode = (frames / 3) as usize;
                output_mode = (frames as usize + 2) % 3;
                refresh = true;
            }
            if refresh {
                let title = format!(
                    "P1 Metal | D: {} | O: {} | Space: {} | Esc: quit",
                    ["Standard-Z (less)", "Reverse-Z (greater)"][mode],
                    ["Manual sRGB", "sRGB Attachment", "Linear HDR + Reinhard"][output_mode],
                    if paused { "resume" } else { "pause" }
                );
                eprintln!("{title}");
                unsafe {
                    (window.sdl.title)(window.window, CString::new(title).unwrap().as_ptr());
                }
                refresh = false;
            }
            let now = Instant::now();
            if !paused {
                angle += (now - last).as_secs_f32() * 0.55;
            }
            last = now;
            let camera = &cameras[mode];
            queue.write_buffer(&matrices, 0, &bytes(&transforms(&camera.projection, angle)));
            let mut encoder = device.create_command_encoder(&Default::default());
            let background = if output_mode == 0 {
                Color {
                    r: 0.08,
                    g: 0.12,
                    b: 0.18,
                    a: 1.,
                }
            } else {
                Color {
                    r: 0.007,
                    g: 0.014,
                    b: 0.027,
                    a: 1.,
                }
            };
            meshes[mode][output_mode].encode(
                &mut encoder,
                [&raw, &attachment, &hdr][output_mode],
                Some((&vertices, &depth, camera.clear)),
                None,
                LoadOp::Clear(background),
            );
            let clear = LoadOp::Clear(Color::BLACK);
            if output_mode == 2 {
                for (draw, dest) in [
                    (&extract, &highlights),
                    (&blur_x, &horizontal),
                    (&blur_y, &bloom),
                    (&tone, &raw),
                ] {
                    draw.encode(&mut encoder, dest, None, None, clear);
                }
            }
            ao[mode].encode(
                &mut encoder,
                &raw,
                None,
                Some([18., 450., 210., 131.]),
                LoadOp::Load,
            );
            if let Some(f) = &frame {
                let (w, h) = (w as f32, h as f32);
                let scale = (w / 960.).min(h / 600.);
                let (vw, vh) = ((960. * scale).min(w), (600. * scale).min(h));
                blit.encode(
                    &mut encoder,
                    &f.texture.create_view(&Default::default()),
                    None,
                    Some([(w - vw) / 2., (h - vh) / 2., vw, vh]),
                    clear,
                );
            }
            let check = frames == 0 || (limit.is_some() && frames < 6) || limit == Some(frames + 1);
            if check {
                encoder.copy_texture_to_buffer(
                    output.as_image_copy(),
                    TexelCopyBufferInfo {
                        buffer: &readback,
                        layout: TexelCopyBufferLayout {
                            bytes_per_row: Some(3840),
                            ..Default::default()
                        },
                    },
                    SIZE,
                );
            }
            queue
                .submit([encoder.finish()])
                .expect("native submission rejected");
            if let Some(f) = frame {
                queue.present(f);
                presented += 1;
            } else {
                std::thread::sleep(Duration::from_millis(16));
            }
            if check {
                pixels = verify(&device, &readback)?;
                if limit.is_some() {
                    eprintln!("Readback: {pixels} bright pixels");
                }
            }
            frames += 1;
        }
        if limit.is_some() && frames == 0 {
            return Err("Window closed before pixel verification".into());
        }
        if limit.is_some() && presented == 0 && !allow {
            return Err(format!("No Metal frames presented ({frames} attempts). Use --allow-occluded for offscreen checks."));
        }
        if frames > 0 {
            eprintln!(
                "Presentation rate: {:.1} fps including startup and readbacks",
                presented as f64 / started.elapsed().as_secs_f64()
            );
            println!("DEMO_P1_MAC frames={frames} presented={presented} skipped={} bright={pixels} pixel=PASS",frames-presented);
        }
        Ok(())
    }
}
