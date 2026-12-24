pub(crate) struct Context {
    epoch: u32,
    gpu: Arc<SharedDevice>,
    windows: HashMap<u32, AttachedWindow>,
    device: wgpu::Device,
    queue: wgpu::Queue,
    limits: execute::Limits,
    features: wgpu::Features,
    names: flat::Names,
    resources: HashMap<u64, Resource>,
    pipelines: HashMap<PipelineKey, wgpu::RenderPipeline>,
    slots: HashMap<u32, Slot>,
    sequence: u64,
    facts: FactQueue,
    inbox: Arc<Mutex<BatchInbox<Mapping>>>,
    /// Readbacks whose mapping has not fired yet: (request, epoch).
    awaiting: Vec<(u64, u32)>,
    staging: u64,
    /// Set when a dispatch was attempted and its acceptance stays unproven.
    isolated: Option<String>,
    #[cfg(test)]
    panic_next_submit: bool,
    #[cfg(test)]
    fail_next_present: bool,
}

struct SharedDevice {
    instance: wgpu::Instance,
    adapter: wgpu::Adapter,
    device: wgpu::Device,
    queue: wgpu::Queue,
    signals: Arc<Mutex<DeviceSignals>>,
}

struct AttachedWindow {
    owner: std::thread::ThreadId,
    surface: surface::WindowSurface,
}

impl AttachedWindow {
    fn ensure_owner(&self) -> Result<()> {
        if self.owner == std::thread::current().id() {
            surface::main_thread()
        } else {
            fail(
                INVALID_ARGUMENT,
                "surface call must run on the attaching thread",
            )
        }
    }
}

/// A closed handle keeps its undelivered facts readable.
struct Retired {
    facts: FactQueue,
}

/// Contexts are process scoped and opaque. An entry serializes the calls on one context.
#[derive(Default)]
struct Registry {
    next: u64,
    epoch: u32,
    contexts: HashMap<u64, Arc<Mutex<Context>>>,
    retired: HashMap<u64, Retired>,
    devices: HashMap<[u64; 2], Arc<SharedDevice>>,
}

static REGISTRY: OnceLock<Mutex<Registry>> = OnceLock::new();

fn registry() -> MutexGuard<'static, Registry> {
    lock(REGISTRY.get_or_init(|| Mutex::new(Registry::default())))
}

/// A closed handle reports `CLOSED` rather than `INVALID_CONTEXT`.
fn context(id: u64) -> Result<Arc<Mutex<Context>>> {
    let registry = registry();
    match registry.contexts.get(&id) {
        Some(held) => Ok(held.clone()),
        None if id != 0 && id <= registry.next => {
            Err((CLOSED, "the handle is closed to writes".into()))
        }
        None => Err((INVALID_CONTEXT, "invalid context".into())),
    }
}
