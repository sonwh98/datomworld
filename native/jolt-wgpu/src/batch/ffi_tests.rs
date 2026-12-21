//! Hardware coverage enters through the same extern C signatures as Chez.
use super::*;
use std::ptr::{null, null_mut};
use std::time::{Duration, Instant};

#[cfg(all(windows, feature = "test-readback"))]
mod warp;

#[derive(Default)]
struct Crossings {
    submits: u32,
    bytes: usize,
    polls: u32,
}

struct Native {
    ctx: u64,
    epoch: u32,
    crossings: Crossings,
}

struct Output {
    kind: u16,
    request: u64,
    bytes: Vec<u8>,
}

impl Native {
    fn open(words: [u64; 2]) -> Self {
        let mut descriptor = [0; OPEN_DESCRIPTOR];
        descriptor[..4].copy_from_slice(&ffi::jolt_wgpu_abi_version().to_le_bytes());
        for (field, word) in descriptor[8..].as_chunks_mut::<8>().0.iter_mut().zip(words) {
            field.copy_from_slice(&word.to_le_bytes());
        }
        let mut ctx = 0;
        let rc =
            unsafe { ffi::jolt_wgpu_open(descriptor.as_ptr(), descriptor.len() as u32, &mut ctx) };
        assert_eq!(rc, OK, "{}", error_text());
        let mut native = Self {
            ctx,
            epoch: 0,
            crossings: Crossings::default(),
        };
        let (_, _, mut facts) = native.poll(4096);
        assert_eq!(facts.len(), 1);
        let ready = facts.pop().unwrap();
        assert_eq!(ready.kind, FACT_READY);
        native.epoch = u32at(&ready.bytes, 0);
        let at = 7 + usize::from(u16at(&ready.bytes, 5));
        assert!(!std::str::from_utf8(&ready.bytes[7..at]).unwrap().is_empty());
        assert_eq!(
            [u64at(&ready.bytes, at), u64at(&ready.bytes, at + 8)],
            words
        );
        let supported = ready.bytes.len() - 16;
        let supported_words = [
            u64at(&ready.bytes, supported),
            u64at(&ready.bytes, supported + 8),
        ];
        assert_eq!(
            supported_words,
            feature_words(lock(&context(ctx).unwrap()).gpu.adapter.features())
        );
        if std::env::var("JOLT_WGPU_EXPECT_WARP").as_deref() == Ok("1") {
            let held = context(ctx).unwrap();
            let info = lock(&held).gpu.adapter.get_info();
            assert_eq!(ready.bytes[4], 3);
            assert_eq!(
                (info.backend, info.device_type, info.vendor, info.device),
                (wgpu::Backend::Dx12, wgpu::DeviceType::Cpu, 0x1414, 0x008c)
            );
            println!("P3U4_READY enabled={words:016x?} supported={supported_words:016x?}");
        }
        println!(
            "P3U2_ADAPTER {}",
            std::str::from_utf8(&ready.bytes[7..at]).unwrap()
        );
        native
    }

    fn submit(&mut self, mut batch: Vec<u8>) -> i64 {
        self.crossings.submits += 1;
        self.crossings.bytes += batch.len();
        let status =
            unsafe { ffi::jolt_wgpu_submit_batch(self.ctx, batch.as_ptr(), batch.len() as u32) };
        batch.fill(0xff);
        status
    }

    fn poll(&mut self, cap: usize) -> (i64, usize, Vec<Output>) {
        self.crossings.polls += 1;
        let mut buffer = vec![0xa5; cap];
        let mut n = u32::MAX;
        let ptr = if cap == 0 {
            null_mut()
        } else {
            buffer.as_mut_ptr()
        };
        let rc = unsafe { ffi::jolt_wgpu_poll_facts(self.ctx, ptr, cap as u32, &mut n) };
        assert!(rc >= 0, "{}", error_text());
        assert!(buffer[n as usize..].iter().all(|b| *b == 0xa5));
        let mut data = &buffer[..n as usize];
        let mut facts = Vec::new();
        while !data.is_empty() {
            let size = u32at(data, 16) as usize;
            facts.push(Output {
                kind: u16at(data, 0),
                request: u64at(data, 4),
                bytes: data[20..20 + size].to_vec(),
            });
            data = &data[20 + size..];
        }
        (rc, n as usize, facts)
    }

    fn until(&mut self, cap: usize, predicate: impl Fn(&[Output]) -> bool) -> Vec<Output> {
        let end = Instant::now() + Duration::from_secs(5);
        let mut facts = Vec::new();
        while !predicate(&facts) {
            let (rc, _, mut batch) = self.poll(cap);
            assert_eq!(rc, 0);
            facts.append(&mut batch);
            assert!(Instant::now() < end, "timed out waiting for facts");
            if !predicate(&facts) {
                std::thread::sleep(Duration::from_millis(1));
            }
        }
        facts
    }

    fn close(&mut self, label: &str) -> Vec<Output> {
        assert_eq!(ffi::jolt_wgpu_close(self.ctx), OK, "{}", error_text());
        let facts = self.until(16 << 20, |facts| {
            facts.last().is_some_and(|f| f.kind == FACT_CLOSED)
        });
        println!(
            "P3U2_CHECK {{\"case\":\"{label}\",\"submit_crossings\":{},\"batch_bytes\":{},\"polls\":{}}}",
            self.crossings.submits, self.crossings.bytes, self.crossings.polls
        );
        facts
    }
}

fn batch(commands: &[Vec<u8>]) -> Vec<u8> {
    let mut out = b"DWGB\x01\0\0\0".to_vec();
    out.extend(0u32.to_le_bytes());
    out.extend((commands.len() as u32).to_le_bytes());
    for command in commands {
        out.extend((command.len() as u32).to_le_bytes());
        out.extend(command);
    }
    let len = out.len() as u32;
    out[8..12].copy_from_slice(&len.to_le_bytes());
    out
}

fn command(epoch: u32, request: u64, op: u8) -> Vec<u8> {
    let mut row = epoch.to_le_bytes().to_vec();
    row.extend(request.to_le_bytes());
    row.push(op);
    row
}

fn text(out: &mut Vec<u8>, value: &[u8]) {
    out.extend((value.len() as u32).to_le_bytes());
    out.extend(value);
}

fn put(epoch: u32, request: u64, name: &[u8], size: u32, data: Option<&[u8]>) -> Vec<u8> {
    let mut row = command(epoch, request, 0);
    row.extend([0, 1]); // put, string ID
    text(&mut row, name);
    row.extend(1u64.to_le_bytes());
    row.extend([0, 0, 0, 0]); // no replacement fields, buffer, scalar u32 size
    row.extend(size.to_le_bytes());
    row.extend(3u32.to_le_bytes()); // copy src + dst
    row.push(u8::from(data.is_some()));
    if let Some(data) = data {
        text(&mut row, data);
    }
    row.extend([0, 0]); // reconstructible?, digest
    row
}

fn release(epoch: u32, request: u64, name: &[u8]) -> Vec<u8> {
    let mut row = command(epoch, request, 0);
    row.extend([2, 1]);
    text(&mut row, name);
    row.extend([0, 0]);
    row
}

fn readback(epoch: u32, request: u64, name: &[u8], size: u32) -> Vec<u8> {
    let mut row = command(epoch, request, 3);
    row.push(1);
    text(&mut row, name);
    row.extend(1u32.to_le_bytes());
    row.push(1); // read-version
    row.extend(1u64.to_le_bytes());
    row.extend([0, 1, 0]); // no offset, size present, scalar size
    row.extend(size.to_le_bytes());
    row.extend([0; 11]); // image reference fields, rect and readback format absent
    row
}

fn slot(out: &mut Vec<u8>) {
    out.push(1);
    text(out, b"dao.nao.wgpu.native-slot");
    text(out, b"1");
}

#[test]
fn dispatch_prefix_short_output_and_reopen() {
    let mut native = Native::open([0, 0]);
    let data = [1, 2, 3, 4];
    let row = put(native.epoch, 1, b"buffer", 4, Some(&data));
    let first = batch(&[row.clone(), readback(native.epoch, 2, b"buffer", 4)]);
    for length in 0..first.len() {
        assert_eq!(native.submit(first[..length].to_vec()), REFUSED);
    }
    let (need, n, _) = native.poll(0);
    assert!(need > 0);
    assert_eq!(n, 0);
    assert_eq!(native.poll(need as usize - 1).0, need);
    let rejected = native.poll(1 << 20).2;
    assert_eq!(rejected.len(), first.len());
    assert!(rejected.iter().all(|f| f.kind == FACT_REFUSED));
    assert_eq!(native.submit(first), OK, "{}", error_text());
    let facts = native.until(4096, |facts| {
        facts.iter().any(|f| f.kind == FACT_READBACK_READY)
            && facts.iter().any(|f| f.kind == FACT_COMPLETED)
    });
    let submitted: Vec<_> = facts.iter().filter(|f| f.kind == FACT_SUBMITTED).collect();
    assert_eq!(
        submitted.iter().map(|f| f.request).collect::<Vec<_>>(),
        vec![1, 2]
    );
    assert!(submitted.iter().all(|f| u64at(&f.bytes, 0) == 1));
    let read = facts
        .iter()
        .find(|f| f.kind == FACT_READBACK_READY)
        .unwrap();
    assert_eq!(u32at(&read.bytes, 25), 4);
    assert_eq!(&read.bytes[29..], &data);
    assert_eq!(
        native.submit(batch(&[release(native.epoch, 3, b"buffer"), row])),
        OK
    );
    assert_eq!(
        native.submit(batch(&[
            readback(native.epoch, 4, b"buffer", 4),
            release(native.epoch, 5, b"buffer")
        ])),
        OK
    );
    assert_eq!(
        native.submit(batch(&[readback(native.epoch, 6, b"buffer", 4)])),
        REFUSED
    );
    let closed = native.close("dispatch-prefix-short-reopen");
    let done = closed
        .iter()
        .position(|f| f.kind == FACT_COMPLETED)
        .unwrap();
    assert!(done < closed.len() - 1);
    assert_eq!(native.submit(batch(&[])), CLOSED);
    let mut reopened = Native::open([0, 0]);
    assert_ne!(native.ctx, reopened.ctx);
    assert!(native.epoch < reopened.epoch);
    let stale = batch(&[put(native.epoch, 1, b"old", 4, None)]);
    assert_eq!(reopened.submit(stale), REFUSED);
    reopened.close("fresh-epoch");
}

#[test]
fn loss_fences_submit_and_is_delivered() {
    let mut native = Native::open([0, 0]);
    assert_eq!(
        native.submit(batch(&[put(native.epoch, 1, b"live", 4, None)])),
        OK
    );
    let held = context(native.ctx).unwrap();
    lose(&mut lock(&held), 0, "injected loss".into());
    drop(held);
    assert_eq!(
        native.submit(batch(&[put(native.epoch, 2, b"lost", 4, None)])),
        LOST
    );
    assert!(native.poll(4096).2.iter().any(|f| f.kind == FACT_LOST));
    native.close("loss");
}

#[test]
fn present_failure_follows_acceptance() {
    let mut native = Native::open([0, 0]);
    let descriptor = [1, 0, 0, 0, 1, 1, 0, 0];
    assert_eq!(
        unsafe { ffi::jolt_wgpu_attach_surface(native.ctx, descriptor.as_ptr(), 8) },
        OK
    );
    let mut configure = command(native.epoch, 1, 4);
    slot(&mut configure);
    configure.extend(1u32.to_le_bytes());
    configure.push(0);
    configure.extend(4u32.to_le_bytes());
    configure.extend(4u32.to_le_bytes());
    configure.extend([0, 0, 0]); // rgba8unorm, opaque, srgb
    assert_eq!(native.submit(batch(&[configure])), OK, "{}", error_text());
    let mut pass = command(native.epoch, 2, 2);
    pass.extend(0u32.to_le_bytes()); // steps
    pass.extend(0u32.to_le_bytes()); // uploads
    pass.extend([1, 0, 1]); // present, no attempt tag, surface
    slot(&mut pass);
    pass.extend(1u32.to_le_bytes());
    lock(&context(native.ctx).unwrap()).fail_next_present = true;
    assert_eq!(native.submit(batch(&[pass])), OK, "{}", error_text());
    let facts = native.poll(4096).2;
    let submitted = facts
        .iter()
        .position(|f| f.kind == FACT_SUBMITTED && f.request == 2)
        .unwrap();
    let presented = facts
        .iter()
        .position(|f| f.kind == FACT_PRESENTED && f.request == 2)
        .unwrap();
    assert!(submitted < presented);
    assert_eq!(facts[presented].bytes[5], RESULT_FAILED);
    assert_eq!(ffi::jolt_wgpu_detach_surface(native.ctx, 1), OK);
    native.close("present-after-acceptance");
}

#[test]
fn capacity_stalls_until_facts_are_drained() {
    let mut native = Native::open([0, 0]);
    let length = 9 << 20;
    let first = batch(&[
        put(native.epoch, 1, b"large", length, None),
        readback(native.epoch, 2, b"large", length),
    ]);
    assert_eq!(native.submit(first), OK, "{}", error_text());
    let next = batch(&[put(native.epoch, 3, b"after", 4, None)]);
    assert_eq!(native.submit(next.clone()), CAPACITY);
    let facts = native.until(10 << 20, |facts| {
        facts.iter().any(|f| f.kind == FACT_READBACK_READY)
    });
    let read = facts
        .iter()
        .find(|f| f.kind == FACT_READBACK_READY)
        .unwrap();
    assert_eq!(read.bytes.len(), 29 + length as usize);
    assert_eq!(native.submit(next), OK, "{}", error_text());
    native.close("capacity-stall");
}

#[test]
fn full_feature_words_and_nonaliasing() {
    assert_eq!(unsafe { ffi::jolt_wgpu_last_error(null_mut(), 0) }, 0);
    let mut native = Native::open([0, 0]);
    let invalid = [1u64, 0, 1 << 63];
    let mut out = 0;
    assert_eq!(
        unsafe { ffi::jolt_wgpu_open(invalid.as_ptr().cast(), 24, &mut out) },
        INVALID_ARGUMENT
    );
    assert_eq!(out, 0);
    let mut aliased = [0u64; 3];
    assert_eq!(
        unsafe { ffi::jolt_wgpu_open(aliased.as_ptr().cast(), 24, aliased.as_mut_ptr()) },
        INVALID_ARGUMENT
    );
    assert_eq!(
        unsafe {
            ffi::jolt_wgpu_poll_facts(
                native.ctx,
                aliased.as_mut_ptr().cast(),
                24,
                aliased.as_mut_ptr().cast(),
            )
        },
        INVALID_ARGUMENT
    );
    assert_eq!(
        unsafe { ffi::jolt_wgpu_submit_batch(native.ctx, null(), 1) },
        INVALID_ARGUMENT
    );
    let available = feature_words(lock(&context(native.ctx).unwrap()).gpu.adapter.features());
    let mut high = [
        available[0] & !u64::from(u32::MAX),
        available[1] & !u64::from(u32::MAX),
    ];
    if available[0] & (1 << 62) != 0 {
        high[0] = 1 << 62;
    }
    // Request one high bit at a time. Other feature combinations have prerequisites.
    for word in &mut high {
        *word &= word.wrapping_neg();
    }
    if high != [0, 0] {
        let descriptor = [1u64, high[0], high[1]];
        let mut ctx = 0;
        let rc = unsafe { ffi::jolt_wgpu_open(descriptor.as_ptr().cast(), 24, &mut ctx) };
        if rc == OK {
            let mut feature_ctx = Native {
                ctx,
                epoch: 0,
                crossings: Crossings::default(),
            };
            let ready = feature_ctx.poll(4096).2.pop().unwrap();
            let at = 7 + usize::from(u16at(&ready.bytes, 5));
            assert_eq!([u64at(&ready.bytes, at), u64at(&ready.bytes, at + 8)], high);
            feature_ctx.close("feature-words-high");
        } else {
            assert_eq!(rc, UNAVAILABLE);
            assert!(
                error_text().contains("device request failed"),
                "{}",
                error_text()
            );
        }
    }
    native.close("feature-words-pointer-validation");
}

#[test]
fn panic_and_busy_are_bounded_statuses() {
    let mut native = Native::open([0, 0]);
    let held = context(native.ctx).unwrap();
    assert_eq!(ffi::jolt_wgpu_close(native.ctx), BUSY);
    lock(&held).panic_next_submit = true;
    drop(held);
    assert_eq!(native.submit(batch(&[])), PANIC);
    let n = unsafe { ffi::jolt_wgpu_last_error(null_mut(), 0) };
    assert!((1..=ERROR_CAP as i64).contains(&n));
    let mut data = vec![0; n as usize + 1];
    assert_eq!(
        unsafe { ffi::jolt_wgpu_last_error(data.as_mut_ptr(), data.len() as u32) },
        n
    );
    assert!(std::str::from_utf8(&data)
        .unwrap()
        .contains("injected submit panic"));
    native.close("panic-busy");
    assert_eq!(ffi::jolt_wgpu_close(native.ctx), INVALID_CONTEXT);
}

#[test]
fn upload_only_and_failed_tail_are_transactional() {
    let mut native = Native::open([0, 0]);
    let upload = put(native.epoch, 1, b"upload", 4, Some(&[11, 22, 33, 44]));
    let missing = readback(native.epoch, 2, b"missing", 4);
    assert_eq!(native.submit(batch(&[upload.clone(), missing])), REFUSED);
    assert_eq!(
        native.submit(batch(&[readback(native.epoch, 3, b"upload", 4)])),
        REFUSED
    );
    assert_eq!(native.submit(batch(&[upload])), OK);
    let facts = native.close("upload-only-and-rejected-tail");
    let accepted: Vec<_> = facts.iter().filter(|f| f.kind == FACT_SUBMITTED).collect();
    assert_eq!(accepted.len(), 1);
    assert_eq!((accepted[0].request, u64at(&accepted[0].bytes, 0)), (1, 1));
    assert_eq!(facts.iter().filter(|f| f.kind == FACT_REFUSED).count(), 2);
    assert_eq!(facts[facts.len() - 2].kind, FACT_COMPLETED);
}

#[test]
fn v1_feature_positions_survive_wgpu_31() {
    use wgpu::Features as F;
    for (words, flag) in [
        ([1 << 29, 0], F::TEXTURE_FORMAT_NV12),
        ([1 << 30, 0], F::TEXTURE_FORMAT_P010),
        ([1 << 31, 0], F::EXTERNAL_TEXTURE),
        ([1 << 63, 0], F::UNRESTRICTED_BYTES_PER_ROW),
        ([0, 1], F::DEPTH_CLIP_CONTROL),
        ([0, 4], F::TEXTURE_COMPRESSION_BC),
        ([0, 512], F::SHADER_F16),
        ([0, 4096], F::FLOAT32_FILTERABLE),
        ([0, 8192], F::FLOAT32_BLENDABLE),
    ] {
        assert_eq!(requested_features(words).unwrap(), flag);
        assert_eq!(feature_words(flag | F::CORE_FEATURES_AND_LIMITS), words);
    }
    assert!(requested_features([1 << 44, 0]).is_err());
    assert!(requested_features([1 << 45, 0]).is_err());
    assert!(requested_features([0, 1 << 18]).is_err());
}

#[test]
fn rejected_submission_leaves_no_watermark_or_readback() {
    let mut native = Native::open([0, 0]);
    let commands = batch(&[
        put(native.epoch, 1, b"staged", 4, Some(&[1, 2, 3, 4])),
        readback(native.epoch, 2, b"staged", 4),
    ]);
    lock(&context(native.ctx).unwrap()).destroy_next_staging = true;
    assert_eq!(native.submit(commands.clone()), REFUSED, "{}", error_text());
    let facts = native.poll(4096).2;
    assert_eq!(facts.len(), 1);
    assert_eq!(facts[0].kind, FACT_REFUSED);
    {
        let held = context(native.ctx).unwrap();
        let c = lock(&held);
        assert_eq!(c.sequence, 0);
        assert!(c.awaiting.is_empty());
    }
    assert_eq!(native.submit(commands), OK, "{}", error_text());
    let facts = native.close("retry-after-submit-rejection");
    assert_eq!(facts.iter().filter(|f| f.kind == FACT_SUBMITTED).count(), 2);
    assert_eq!(facts.iter().filter(|f| f.kind == FACT_COMPLETED).count(), 1);
}
