# Gemini Desktop brief B — gfx-rs/wgpu device-loss patterns on NVIDIA Linux (web-grounded)
Observed: on a Linux host (RTX 4070 SUPER, driver 580.196.07, Vulkan), running a WGSL capability-matrix cargo test binary in which many tests create/drop wgpu Instances/devices in sequence, the LAST test fails with `create_context failed (-5): Parent device is lost` while it passes when run alone. No explicit crash in the driver log observed yet.
Questions — cite gfx-rs/wgpu GitHub issues, Khronos/Vulkan guidance, NVIDIA driver release notes (2024-2026):
Q1. Known wgpu-rs patterns producing cascading device loss across tests in one process: instance drop ordering, wait device polling while another device is lost, shared VkInstance lifetime, wgpu 29 known issues (search: "device lost" "NVIDIA" tests in one binary; issues like #8365 exit segfault, #9277 surface drop panic — list similar).
Q2. Driver 580-series known Vulkan issues on desktop GeForce relevant to many create/destroy context cycles or HDR/float16 storage formats (rgba16float*, depth24plus-stencil8 on NVIDIA).
Q3. Recommended application-side hygiene: is one Instance-per-process + shared device the tested pattern? Thread requirements (Send/Sync of Instance, poll device inside the thread that owns it — cross-thread wait panics)? Explicit device.poll(force) loops for tests?
Q4. Canonical isolation patterns for Rust GPU test suites: per-test Instance vs fixture serialization vs nextest process-per-test — what does wgpu's OWN CI do, and what have game-engine/ML users reported fixes for exactly this symptom?
Q5. How to classify the failure honestly: driver bug vs wgpu bug vs test-design issue — what minimal repro shape distinguishes them (so our fix isn't papering over a real upstream defect)?
Output: Q1-Q5 with issue numbers/URLs; end with 3 lines: "most likely cause of OUR symptom" + "safest fix" + "upstream issue to subscribe to".
## Return artifact (required)
Save as `collab/dao-postgraphics/<THISSTEM>-gemini-nvidia-deviceloss.gemini-4-neon.findings.md` with header Completed-GMT / Completed-Local / Coding-Agent: gemini-desktop / Model: gemini-4-neon. (Replace <THISSTEM> with the filename stem of this file.)
