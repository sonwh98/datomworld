use super::*;
pub(super) enum Resource {
    Buffer(wgpu::Buffer),
    Texture(wgpu::Texture),
    View {
        view: wgpu::TextureView,
        parent: u64,
        extent: (u32, u32),
        base_mip: u32,
        mip_count: u32,
        aspect: u16,
        format: wgpu::TextureFormat,
    },
    Sampler(wgpu::Sampler),
    Pipeline {
        pipeline: wgpu::RenderPipeline,
        empty_groups: Vec<(u32, wgpu::BindGroup)>,
        texture_sample_kind: u8,
    },
}
pub(super) struct Context {
    pub window: Option<surface::WindowSurface>,
    instance: wgpu::Instance,
    adapter: wgpu::Adapter,
    pub device: wgpu::Device,
    pub queue: wgpu::Queue,
    pub resources: HashMap<u64, Resource>,
    pub used: HashSet<u64>,
    pub poisoned: HashSet<u64>,
    pub target: Option<wgpu::Texture>,
    pub depth: Option<wgpu::Texture>,
    pub epoch: u32,
    pub surface_epoch: u32,
    pub events: Vec<u8>,
    pub submissions: u64,
    pub async_facts: Arc<Mutex<events::AsyncFacts>>,
}
pub(super) fn format(code: u16) -> Result<wgpu::TextureFormat> {
    Ok(match code {
        1 => wgpu::TextureFormat::Rgba8Unorm,
        2 => wgpu::TextureFormat::Bgra8Unorm,
        3 => wgpu::TextureFormat::Rgba16Float,
        4 => wgpu::TextureFormat::Rgba32Float,
        5 => wgpu::TextureFormat::Depth24Plus,
        _ => return fail(-7, "invalid format"),
    })
}
// Builtin vertex-index probes have no vertex buffer. Direct or struct
// location inputs use the canonical Packed12F ABI (W3 §4.4).
fn packed_vertex_inputs(module: &naga::Module) -> bool {
    module.entry_points.iter().any(|entry| {
        entry.stage == naga::ShaderStage::Vertex
            && entry.name == "vs_main"
            && entry.function.arguments.iter().any(|arg| {
                matches!(arg.binding, Some(naga::Binding::Location { .. }))
                    || match &module.types[arg.ty].inner {
                        naga::TypeInner::Struct { members, .. } => members.iter().any(|member| {
                            matches!(member.binding, Some(naga::Binding::Location { .. }))
                        }),
                        _ => false,
                    }
            })
    })
}

impl Context {
    pub fn new(features: u64, epoch: u32) -> Result<Self> {
        // v1's feature mask is the 64-bit wgpu WebGPU feature set (native extension bits are not on this wire).
        let mut bits = wgpu::Features::empty().bits();
        bits.0 = [0, features];
        let requested =
            wgpu::Features::from_bits(bits).ok_or_else(|| (-4, "unknown feature bits".into()))?;
        let instance = wgpu::Instance::new(wgpu::InstanceDescriptor::new_without_display_handle());
        let adapter =
            pollster::block_on(instance.request_adapter(&wgpu::RequestAdapterOptions::default()))
                .map_err(|e| (-3, e.to_string()))?;
        if !adapter.features().contains(requested) {
            return fail(-4, "requested features unavailable");
        }
        // Ask for the selected adapter's real limits. wgpu's desktop defaults
        // can exceed simulator Metal limits (for example, 16 versus 15
        // inter-stage shader variables), even when the requested workload is
        // otherwise supported.
        let required_limits = adapter.limits();
        let (device, queue) = pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
            label: Some("jolt-wgpu"),
            required_features: requested,
            required_limits,
            ..Default::default()
        }))
        .map_err(|e| (-5, e.to_string()))?;
        let async_facts = Arc::new(Mutex::new(events::AsyncFacts::default()));
        let errors = async_facts.clone();
        device.on_uncaptured_error(Arc::new(move |error: wgpu::Error| {
            lock(&errors).error(epoch, events::error_code(&error), &error.to_string());
        }));
        let lost = async_facts.clone();
        device.set_device_lost_callback(move |reason, _| {
            lock(&lost).lost(epoch, reason as u32);
        });
        #[cfg(test)]
        {
            let info = adapter.get_info();
            #[cfg(target_os = "macos")]
            assert_eq!(info.backend, wgpu::Backend::Metal);
            println!("headless adapter: {} ({:?})", info.name, info.backend);
        }
        Ok(Self {
            window: None,
            instance,
            adapter,
            async_facts,
            device,
            queue,
            resources: HashMap::new(),
            used: HashSet::new(),
            poisoned: HashSet::new(),
            target: None,
            depth: None,
            epoch,
            surface_epoch: 0,
            events: vec![],
            submissions: 0,
        })
    }
    pub fn check(scope: wgpu::ErrorScopeGuard, code: i64) -> Result<()> {
        if let Some(e) = pollster::block_on(scope.pop()) {
            return fail(code, e.to_string());
        }
        Ok(())
    }
    pub fn admit(&mut self, id: u64) -> Result<()> {
        if !valid_id(id) {
            return fail(-7, "resource ID out of domain");
        }
        if !self.used.insert(id) {
            return fail(-2, "resource ID already used in this epoch");
        }
        Ok(())
    }
    pub fn resource(&self, id: u64) -> Result<&Resource> {
        if self.poisoned.contains(&id) {
            return fail(-2, "poisoned resource");
        }
        let r = self
            .resources
            .get(&id)
            .ok_or_else(|| (-2, format!("unknown resource {id}")))?;
        if let Resource::View { parent, .. } = r {
            if self.poisoned.contains(parent) {
                return fail(-2, "view of poisoned texture");
            }
        }
        Ok(r)
    }
    pub fn buffer(&self, id: u64) -> Result<&wgpu::Buffer> {
        match self.resource(id)? {
            Resource::Buffer(b) => Ok(b),
            _ => fail(-7, "expected buffer"),
        }
    }
    pub fn texture(&self, id: u64) -> Result<&wgpu::Texture> {
        match self.resource(id)? {
            Resource::Texture(t) => Ok(t),
            _ => fail(-7, "expected texture"),
        }
    }
    pub fn pipeline_ref(&self, id: u64) -> Result<&wgpu::RenderPipeline> {
        match self.resource(id)? {
            Resource::Pipeline { pipeline, .. } => Ok(pipeline),
            _ => fail(-7, "expected pipeline"),
        }
    }
    pub fn view(&self, id: i64, depth: bool) -> Result<Option<(wgpu::TextureView, (u32, u32))>> {
        if id == -1 {
            return Ok(None);
        }
        if id == 0 {
            let t = if depth {
                self.depth.as_ref()
            } else {
                self.target.as_ref()
            }
            .ok_or_else(|| (-11, "no surface attached".into()))?;
            return Ok(Some((
                t.create_view(&Default::default()),
                (t.width(), t.height()),
            )));
        }
        match self.resource(id as u64)? {
            Resource::View { view, extent, .. } => Ok(Some((view.clone(), *extent))),
            _ => fail(-7, "attachment must be a view"),
        }
    }
    pub fn record(&mut self, kind: u16, req: u64) {
        self.events.extend(kind.to_le_bytes());
        self.events.extend(req.to_le_bytes());
        self.events.extend(self.epoch.to_le_bytes());
    }
    pub fn attached(&self) -> bool {
        self.window.is_some() || self.target.is_some()
    }
    pub fn ensure_window_thread(&self) -> Result<()> {
        if self.window.is_some() {
            surface::main_thread()?;
        }
        Ok(())
    }
    pub fn detach(&mut self) -> Result<i64> {
        self.ensure_window_thread()?;
        self.target = None;
        self.depth = None;
        self.window = None;
        Ok(0)
    }
    fn extent_check(&self, w: u32, h: u32) -> Result<()> {
        if self.events.len() > 64 * 1024 - 27 {
            return fail(-8, "poll queue full");
        }
        if w > self.device.limits().max_texture_dimension_2d
            || h > self.device.limits().max_texture_dimension_2d
        {
            return fail(-8, "surface extent exceeds enabled limit");
        }
        Ok(())
    }
    fn depth_for(&self, w: u32, h: u32) -> Option<wgpu::Texture> {
        if w == 0 || h == 0 {
            return None;
        }
        Some(self.device.create_texture(&wgpu::TextureDescriptor {
            label: Some("default depth"),
            size: wgpu::Extent3d {
                width: w,
                height: h,
                depth_or_array_layers: 1,
            },
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format: wgpu::TextureFormat::Depth24Plus,
            usage: wgpu::TextureUsages::RENDER_ATTACHMENT,
            view_formats: &[],
        }))
    }
    fn configured(&mut self, w: u32, h: u32, format: u8) {
        self.record(2, 0);
        self.events.extend(self.surface_epoch.to_le_bytes());
        self.events.extend(w.to_le_bytes());
        self.events.extend(h.to_le_bytes());
        self.events.push(format);
    }
    pub fn resize(&mut self, w: u32, h: u32) -> Result<i64> {
        self.ensure_window_thread()?;
        if self.window.is_some() {
            self.configure_window(w, h)
        } else {
            self.configure_headless(w, h, false)
        }
    }
    pub fn attach(&mut self, kind: u32, w: u32, h: u32, handle: &[u8]) -> Result<i64> {
        self.ensure_window_thread()?;
        if kind == 2 {
            if !handle.is_empty() {
                return fail(-1, "headless handle must be empty");
            }
            return self.configure_headless(w, h, true);
        }
        if kind != 1 {
            return fail(-7, "unknown surface kind");
        }
        self.extent_check(w, h)?;
        let epoch = self
            .surface_epoch
            .checked_add(1)
            .ok_or_else(|| (-5, "surface epoch exhausted".into()))?;
        let window = surface::WindowSurface::new(&self.instance, &self.adapter, w, h, handle)?;
        let scope = self.device.push_error_scope(wgpu::ErrorFilter::Validation);
        if w != 0 && h != 0 {
            window.surface.configure(&self.device, &window.config);
        }
        let depth = self.depth_for(w, h);
        Self::check(scope, -8)?;
        let format = window.format_code();
        self.target = None;
        self.depth = depth;
        self.window = Some(window);
        self.surface_epoch = epoch;
        self.configured(w, h, format);
        Ok(0)
    }
    fn configure_window(&mut self, w: u32, h: u32) -> Result<i64> {
        self.extent_check(w, h)?;
        let window = self
            .window
            .as_ref()
            .ok_or_else(|| (-11, "no window surface".into()))?;
        if window.lost {
            return fail(-9, "surface lost; detach/attach required");
        }
        let mut config = window.config.clone();
        config.width = w;
        config.height = h;
        let scope = self.device.push_error_scope(wgpu::ErrorFilter::Validation);
        if w != 0 && h != 0 {
            window.surface.configure(&self.device, &config);
        }
        let depth = self.depth_for(w, h);
        Self::check(scope, -8)?;
        self.target = None;
        self.depth = depth;
        let window = self.window.as_mut().unwrap();
        window.config = config;
        let format = window.format_code();
        self.configured(w, h, format);
        Ok(0)
    }
    pub fn reconfigure_window(&mut self) -> Result<i64> {
        self.ensure_window_thread()?;
        let c = &self
            .window
            .as_ref()
            .ok_or_else(|| (-11, "no window surface".into()))?
            .config;
        self.configure_window(c.width, c.height)
    }
    fn configure_headless(&mut self, w: u32, h: u32, new_epoch: bool) -> Result<i64> {
        if w == 0 || h == 0 {
            return fail(-1, "headless extent must be nonzero");
        }
        self.extent_check(w, h)?;
        let epoch = if new_epoch {
            self.surface_epoch
                .checked_add(1)
                .ok_or_else(|| (-5, "surface epoch exhausted".into()))?
        } else {
            self.surface_epoch
        };
        let scope = self.device.push_error_scope(wgpu::ErrorFilter::Validation);
        let target = self.device.create_texture(&wgpu::TextureDescriptor {
            label: Some("headless"),
            size: wgpu::Extent3d {
                width: w,
                height: h,
                depth_or_array_layers: 1,
            },
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format: wgpu::TextureFormat::Rgba8Unorm,
            usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC,
            view_formats: &[],
        });
        let depth = self.depth_for(w, h);
        Self::check(scope, -8)?;
        self.target = Some(target);
        self.depth = depth;
        self.window = None;
        self.surface_epoch = epoch;
        self.configured(w, h, 1);
        Ok(0)
    }
    pub fn acquire(&mut self) -> Result<surface::AcquiredFrame<'_>> {
        self.ensure_window_thread()?;
        let mut texture = None;
        let mut suboptimal = false;
        if let Some(window) = &self.window {
            if window.lost {
                return fail(-9, "surface lost; detach/attach required");
            }
            if window.config.width == 0 || window.config.height == 0 {
                return fail(-11, "window surface is suspended at zero extent");
            }
            let scope = self.device.push_error_scope(wgpu::ErrorFilter::Validation);
            let status = window.surface.get_current_texture();
            Self::check(scope, -7)?;
            if let Some((code, msg)) = surface::acquisition_failure(&status) {
                if code == -10 {
                    self.reconfigure_window()?;
                }
                if code == -9 {
                    self.window.as_mut().unwrap().lost = true;
                }
                return fail(code, msg);
            }
            match status {
                wgpu::CurrentSurfaceTexture::Success(frame) => texture = Some(frame),
                wgpu::CurrentSurfaceTexture::Suboptimal(frame) => {
                    suboptimal = true;
                    texture = Some(frame);
                }
                _ => unreachable!("acquisition refusal handled above"),
            }
            self.target = texture.as_ref().map(|frame| frame.texture.clone());
        }
        Ok(surface::AcquiredFrame {
            context: self,
            texture,
            suboptimal,
        })
    }
    fn surface_format(&self) -> Result<u16> {
        if let Some(window) = &self.window {
            Ok(window.format_code() as u16)
        } else if self.target.is_some() {
            Ok(1)
        } else {
            fail(-11, "SWAPCHAIN pipeline requires an attached surface")
        }
    }
    pub fn caps(&self) -> Vec<u8> {
        let mut b = Vec::with_capacity(37);
        b.extend(1u32.to_le_bytes());
        b.extend(self.device.features().bits().0[1].to_le_bytes());
        for code in 1..=5 {
            let f = format(code)
                .unwrap()
                .guaranteed_format_features(self.device.features());
            let mut row = 0;
            if f.allowed_usages
                .contains(wgpu::TextureUsages::RENDER_ATTACHMENT)
            {
                row |= 1;
            }
            if f.flags.contains(wgpu::TextureFormatFeatureFlags::BLENDABLE) {
                row |= 2;
            }
            if f.flags
                .contains(wgpu::TextureFormatFeatureFlags::FILTERABLE)
            {
                row |= 4;
            }
            b.push(row);
        }
        let l = self.device.limits();
        for n in [
            l.min_uniform_buffer_offset_alignment,
            l.min_storage_buffer_offset_alignment,
            l.max_texture_dimension_2d,
            l.max_storage_buffer_binding_size.min(u32::MAX as u64) as u32,
            l.max_bind_groups,
        ] {
            b.extend(n.to_le_bytes());
        }
        b
    }
    pub fn pipeline(&mut self, id: u64, b: &[u8], source: &str) -> Result<i64> {
        self.admit(id)?;
        let kind = u32at(b, 4);
        let mesh = matches!(kind, 2 | 3);
        let builtin;
        let source = if source.is_empty() && mesh {
            let target = if b[8] == 0 {
                self.surface_format()?
            } else {
                b[8] as u16
            };
            builtin = include_str!("mesh.wgsl")
                .replace("MESH_LIT", if kind == 2 { "true" } else { "false" })
                .replace(
                    "OUTPUT_COLOR",
                    if matches!(target, 1 | 2) {
                        "srgb(result)"
                    } else {
                        "result"
                    },
                );
            builtin.as_str()
        } else {
            source
        };
        let attributes = wgpu::vertex_attr_array![0 => Float32x3, 1 => Float32x2, 2 => Float32x3, 3 => Float32x4];
        let vertex_layout = [wgpu::VertexBufferLayout {
            array_stride: 48,
            step_mode: wgpu::VertexStepMode::Vertex,
            attributes: &attributes,
        }];
        let color = if b[8] == 255 {
            None
        } else {
            let target_format = format(if b[8] == 0 {
                self.surface_format()?
            } else {
                b[8] as u16
            })?;
            if target_format == wgpu::TextureFormat::Depth24Plus {
                return fail(-7, "depth format cannot be used as color target");
            }
            let blend = if u32at(b, 4) == 6 {
                None
            } else {
                Some(wgpu::BlendState::ALPHA_BLENDING)
            };
            let features = target_format.guaranteed_format_features(self.device.features());
            if !features
                .allowed_usages
                .contains(wgpu::TextureUsages::RENDER_ATTACHMENT)
            {
                return fail(-8, "color format is not renderable on enabled device");
            }
            if blend.is_some()
                && !features
                    .flags
                    .contains(wgpu::TextureFormatFeatureFlags::BLENDABLE)
            {
                return fail(
                    -8,
                    "color format is not blendable on enabled device; missing FLOAT32_BLENDABLE",
                );
            }
            Some(wgpu::ColorTargetState {
                format: target_format,
                blend,
                write_mask: wgpu::ColorWrites::ALL,
            })
        };
        let module =
            naga::front::wgsl::parse_str(source).map_err(|e| (-6, e.emit_to_string(source)))?;
        let vertex_inputs = packed_vertex_inputs(&module);
        let mut groups = [false; 3];
        for (_, var) in module.global_variables.iter() {
            if let Some(binding) = &var.binding {
                let group = groups
                    .get_mut(binding.group as usize)
                    .ok_or_else(|| (-6, "only groups 0..2 are supported".into()))?;
                *group = true;
            }
        }
        let scope = self.device.push_error_scope(wgpu::ErrorFilter::Validation);
        let shader = self
            .device
            .create_shader_module(wgpu::ShaderModuleDescriptor {
                label: None,
                source: wgpu::ShaderSource::Wgsl(source.into()),
            });
        // Explicit groups permit per-draw uniform offsets; gaps use empty groups.
        let uniform = self
            .device
            .create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
                label: None,
                entries: &[wgpu::BindGroupLayoutEntry {
                    binding: 0,
                    visibility: wgpu::ShaderStages::VERTEX_FRAGMENT,
                    ty: wgpu::BindingType::Buffer {
                        ty: wgpu::BufferBindingType::Uniform,
                        has_dynamic_offset: true,
                        min_binding_size: wgpu::BufferSize::new(192),
                    },
                    count: None,
                }],
            });
        let texture = self
            .device
            .create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
                label: None,
                entries: &[
                    wgpu::BindGroupLayoutEntry {
                        binding: 0,
                        visibility: wgpu::ShaderStages::FRAGMENT,
                        ty: wgpu::BindingType::Texture {
                            sample_type: if b[11] == 0 {
                                wgpu::TextureSampleType::Float { filterable: true }
                            } else {
                                wgpu::TextureSampleType::Depth
                            },
                            view_dimension: wgpu::TextureViewDimension::D2,
                            multisampled: false,
                        },
                        count: None,
                    },
                    wgpu::BindGroupLayoutEntry {
                        binding: 1,
                        visibility: wgpu::ShaderStages::FRAGMENT,
                        ty: wgpu::BindingType::Sampler(if b[11] == 0 {
                            wgpu::SamplerBindingType::Filtering
                        } else {
                            wgpu::SamplerBindingType::NonFiltering
                        }),
                        count: None,
                    },
                ],
            });
        let lights = self
            .device
            .create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
                label: None,
                entries: &[wgpu::BindGroupLayoutEntry {
                    binding: 0,
                    visibility: wgpu::ShaderStages::VERTEX_FRAGMENT,
                    ty: wgpu::BindingType::Buffer {
                        ty: wgpu::BufferBindingType::Storage { read_only: true },
                        has_dynamic_offset: false,
                        min_binding_size: None,
                    },
                    count: None,
                }],
            });
        let empty = self
            .device
            .create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
                label: None,
                entries: &[],
            });
        let layouts = [&uniform, &texture, &lights];
        let count = groups.iter().rposition(|&used| used).map_or(0, |i| i + 1);
        let active: Vec<_> = (0..count)
            .map(|i| Some(if groups[i] { layouts[i] } else { &empty }))
            .collect();
        let empty_groups = (0..count)
            .filter(|&i| !groups[i])
            .map(|i| {
                (
                    i as u32,
                    self.device.create_bind_group(&wgpu::BindGroupDescriptor {
                        label: None,
                        layout: &empty,
                        entries: &[],
                    }),
                )
            })
            .collect();
        let layout = self
            .device
            .create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
                label: None,
                bind_group_layouts: &active,
                immediate_size: 0,
            });
        let targets = [color];
        let p = self
            .device
            .create_render_pipeline(&wgpu::RenderPipelineDescriptor {
                label: None,
                layout: Some(&layout),
                vertex: wgpu::VertexState {
                    module: &shader,
                    entry_point: Some("vs_main"),
                    compilation_options: Default::default(),
                    buffers: if vertex_inputs { &vertex_layout } else { &[] },
                },
                primitive: Default::default(),
                depth_stencil: if b[9] == 1 {
                    Some(wgpu::DepthStencilState {
                        format: wgpu::TextureFormat::Depth24Plus,
                        depth_write_enabled: Some(b[10] & 2 != 0),
                        depth_compare: Some(if b[10] & 1 != 0 {
                            wgpu::CompareFunction::LessEqual
                        } else {
                            wgpu::CompareFunction::Always
                        }),
                        stencil: Default::default(),
                        bias: Default::default(),
                    })
                } else {
                    None
                },
                multisample: Default::default(),
                fragment: if b[8] == 255 {
                    None
                } else {
                    Some(wgpu::FragmentState {
                        module: &shader,
                        entry_point: Some("fs_main"),
                        compilation_options: Default::default(),
                        targets: &targets,
                    })
                },
                multiview_mask: None,
                cache: None,
            });
        Self::check(scope, -6)?;
        self.resources.insert(
            id,
            Resource::Pipeline {
                pipeline: p,
                empty_groups,
                texture_sample_kind: b[11],
            },
        );
        Ok(0)
    }
    #[cfg(any(test, feature = "test-readback"))]
    #[allow(clippy::too_many_arguments)]
    pub fn readback(
        &self,
        id: u64,
        mip: u32,
        x: u32,
        y: u32,
        w: u32,
        h: u32,
        ptr: *mut u8,
        cap: usize,
    ) -> Result<i64> {
        let t = if id == 0 {
            self.target
                .as_ref()
                .ok_or_else(|| (-11, "no surface".into()))?
        } else {
            self.texture(id)?
        };
        let bpp: usize = match t.format() {
            wgpu::TextureFormat::Rgba8Unorm | wgpu::TextureFormat::Bgra8Unorm => 4,
            wgpu::TextureFormat::Rgba16Float => 8,
            wgpu::TextureFormat::Rgba32Float => 16,
            _ => return fail(-1, "invalid readback range/format"),
        };
        if mip >= t.mip_level_count()
            || w == 0
            || h == 0
            || x.checked_add(w)
                .is_none_or(|n| n > (t.width() >> mip).max(1))
            || y.checked_add(h)
                .is_none_or(|n| n > (t.height() >> mip).max(1))
        {
            return fail(-1, "invalid readback range/format");
        }
        let needed = (w as usize)
            .checked_mul(h as usize)
            .and_then(|n| n.checked_mul(bpp))
            .ok_or_else(|| (-1, "readback overflow".into()))?;
        if cap < needed {
            return Ok(needed as i64);
        }
        if ptr.is_null() {
            return fail(-1, "null readback output");
        }
        let row_bytes = (w as usize)
            .checked_mul(bpp)
            .ok_or_else(|| (-1, "readback overflow".into()))?;
        let stride = row_bytes.div_ceil(256) * 256;
        let buffer = self.device.create_buffer(&wgpu::BufferDescriptor {
            label: None,
            size: stride as u64 * h as u64,
            usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ,
            mapped_at_creation: false,
        });
        let mut enc = self.device.create_command_encoder(&Default::default());
        enc.copy_texture_to_buffer(
            wgpu::TexelCopyTextureInfo {
                texture: t,
                mip_level: mip,
                origin: wgpu::Origin3d { x, y, z: 0 },
                aspect: wgpu::TextureAspect::All,
            },
            wgpu::TexelCopyBufferInfo {
                buffer: &buffer,
                layout: wgpu::TexelCopyBufferLayout {
                    offset: 0,
                    bytes_per_row: Some(stride as u32),
                    rows_per_image: Some(h),
                },
            },
            wgpu::Extent3d {
                width: w,
                height: h,
                depth_or_array_layers: 1,
            },
        );
        self.queue.submit([enc.finish()]);
        let (tx, rx) = std::sync::mpsc::channel();
        buffer.slice(..).map_async(wgpu::MapMode::Read, move |r| {
            let _ = tx.send(r);
        });
        self.device
            .poll(wgpu::PollType::Wait {
                submission_index: None,
                timeout: Some(std::time::Duration::from_secs(30)),
            })
            .map_err(|e| (-5, e.to_string()))?;
        rx.recv_timeout(std::time::Duration::from_secs(30))
            .map_err(|e| (-5, e.to_string()))?
            .map_err(|e| (-5, e.to_string()))?;
        let mapped = buffer.slice(..).get_mapped_range();
        for row in 0..h as usize {
            unsafe {
                std::ptr::copy_nonoverlapping(
                    mapped.as_ptr().add(row * stride),
                    ptr.add(row * row_bytes),
                    row_bytes,
                );
            }
        }
        drop(mapped);
        buffer.unmap();
        Ok(needed as i64)
    }
}


#[cfg(test)]
mod vertex_input_tests {
    use super::packed_vertex_inputs;

    #[test]
    fn location_inputs_select_packed12f_and_builtin_probes_stay_bufferless() {
        for (source, expected) in [
            ("@vertex fn vs_main(@builtin(vertex_index) i: u32) -> @builtin(position) vec4<f32> { return vec4<f32>(f32(i), 0., 0., 1.); }", false),
            ("@vertex fn vs_main(@location(0) p: vec3<f32>) -> @builtin(position) vec4<f32> { return vec4<f32>(p, 1.); }", true),
            ("struct In { @location(0) p: vec3<f32>, @location(1) uv: vec2<f32>, @location(2) normal: vec3<f32>, @location(3) color: vec4<f32> }; @vertex fn vs_main(v: In) -> @builtin(position) vec4<f32> { return vec4<f32>(v.p, 1.); }", true),
        ] {
            let module = naga::front::wgsl::parse_str(source).unwrap();
            assert_eq!(packed_vertex_inputs(&module), expected);
        }
    }
}
