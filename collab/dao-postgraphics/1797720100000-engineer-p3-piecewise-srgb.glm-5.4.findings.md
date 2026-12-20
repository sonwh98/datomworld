Completed-GMT: 2026-12-20 10:09:07 GMT
Completed-Local: 2026-12-20 10:09:07 +07 (Indochina Time)
Coding-Agent: glm
Model: GLM-5.4
Brief: `collab/dao-postgraphics/1797720100000-engineer-p3-piecewise-srgb.prompt.md`
Ruling: `collab/dao-postgraphics/1797719800000-architect-u5-gate-acceptance.qwen4-max.findings.md`

# P3 mandated follow-up — piecewise sRGB transfer, light-space shadow reference, colour-facts ratification

**Status: DONE.** Commit `0b030d633` on `feat/p3-srgb-piecewise`, pushed to origin. No master operation.

## Delivery record — 2026-12-20

No earlier findings file existed for this brief: the first session ended on its quota before
writing one, and it was resumed after a master sync. This file is the whole record, in one dated
section. The session was interrupted once (quota) and resumed after `feat/p3-srgb-piecewise` had
been synced with master at `f87726e88` (parents `89ace373c` and `ec1fd3cd2`). That sync moved
three things this round depends on, so the work after it was redone on the synced tree rather
than carried over:

| The sync brought | Consequence for this round |
|---|---|
| `native/jolt-wgpu/Cargo.toml` and `Cargo.lock`: the wgpu facade pin `=29.0.0` → `=29.0.4` | Both native libraries were rebuilt from the committed lockfile and every native lane re-run |
| `tools/p3-replay.py`: the selftest gained the gamma-curve and chroma-siting falsifiers; its judging is unchanged | Selftest and comparator re-run on both hosts |
| `docs/design/dao.postgraphics.v11.md` §9: the HDR parity tiers are pinned and "replace the :proposed HDR tolerances in the media colour facts, ratified via tools/p3-fixtures/prepare.clj" | The HDR tolerances are ratified too, not only the SDR bound |

`origin/master` has moved once more since the sync, to `3359ad99a` (a `docs(collab)` commit that
touches none of this round's files). `git merge-tree --write-tree origin/master HEAD` reports no
conflict.

## 1. Disposition

| Mandated item | Status | Where |
|---|---|---|
| (a) Piecewise sRGB rebuild at the seven call sites, polynomial hi branch, bound proof committed, never WGSL `pow` | DONE | §2, §3 |
| (b) Shadow reference in light space, depth probes re-run | DONE; max 0 on four lanes | §4 |
| (c) Colour-facts ratification through the generator | DONE: SDR bound and tiers, and the HDR tiers in place of the proposed pair | §7 |
| Regeneration: CPU goldens re-verified and re-pinned | DONE; every oracle byte-identical to U5's | §5 |
| Re-emit and re-replay B and C on metal, chrome, vulkan and jolt | DONE: 44 of 44 cells pass their class | §5 |
| Re-close P2's Chrome leg on the conforming program | DONE: the same deltas P2 closed with | §6 |
| Focused JVM and CLJS suites for the touched namespaces | DONE: JVM 326 tests, Node 815 tests, no failure | §9 |
| kondo clean | DONE on this round's files; two fixture-tool files carry findings that predate this round | §9 |

That is the engineer's statement on the evidence below. §10 lists what the evidence does not
show and the decisions a reviewer should look at.

## 2. The transfer, and where it lives

The brief names the shared files as `wgpu/source.cljc` and `wgpu/ui.cljc`; they are under
`wgpu/shaders/`. Every site on the architect's list (A:90-95) now calls the shared function:

| Site | Before | After |
|---|---|---|
| `src/dev/dao/postgraphics/p2_stage.clj`, `linear-plane-program` | `pow((c + 0.055)/1.055, vec3f(2.4))` behind a `select` | `srgb_decode(...)`, the program carries the shared functions |
| `src/dev/dao/postgraphics/p2_stage.clj`, `transfer-program` | `1.055*pow(c,vec3f(1.0/2.4))-0.055` | `srgb_encode(c)`, carries them |
| `src/dev/dao/postgraphics/p2_fox.clj`, `fs` | idem | `srgb_encode(c)`, carries them; the Fresnel `pow(…,5.0)` is untouched, being physical math |
| `src/cljc/yang/postgraphics/wgpu/shaders/source.cljc`, `output-transfer :srgb-unorm` | `select(12.92*v, 1.055*pow(v, vec3(1.0/2.4))-0.055, …)` | `return srgb_encode(rgb);` |
| `…/shaders/source.cljc`, `srgb-input` (`linear_rgb`) | `pow(max((rgb + 0.055) / 1.055, 0), vec3(2.4))` | `return srgb_decode(rgb);` |
| `…/shaders/ui.cljc`, `decode_srgb` | `pow((rgb + 0.055) / 1.055, vec3(2.4))` | removed; the gradient calls `srgb_decode` |
| `…/shaders/ui.cljc`, `encode_srgb` | `1.055 * pow(max(rgb, 0), vec3(1.0 / 2.4)) - 0.055` | removed; the gradient calls `srgb_encode` |

One definition serves every shader: `srgb-functions` in `shaders/source.cljc`, four WGSL
functions. `srgb_encode_hi(z)` and `srgb_decode_hi(z)` are the polynomial hi branches. `srgb_encode`
and `srgb_decode` are the piecewise curves over them: clamp to [0, 1], map to z, and `select` the
exact linear segment (`12.92 * c` up to 0.0031308, `c / 12.92` up to 0.04045; the same thresholds
and comparison sense as before) against the branch. A module carries the functions once: mesh,
mesh-unlit and ui always, media on its alpha path, post and cascades when their target is
`:srgb-unorm`. media, mesh, mesh-unlit, post and cascades build their transfer from `source`, so
they follow without further change.

The hi branch is a Chebyshev series in z = (c − centre) × scale, evaluated by Clenshaw's
recurrence with the loop written out: `b_k = c_k + w * b_(k+1) − b_(k+2)` with `w = 2z`, then
`c_0 + z * b_1 − b_2`. It multiplies, adds and subtracts, nothing else. Clenshaw keeps every
intermediate near the size of the series, where Horner's rule over [−1, 1] would cancel.

| Branch | Centre | Scale |
|---|---|---|
| encode | `0.501565396785736083984375` | `2.006281375885009765625` |
| decode | `0.520224988460540771484375` | `2.0843102931976318359375` |

Every number is a binary32 value written as its exact decimal expansion, so an implementation
reads the same constant whatever its rule for rounding a literal. Three runtimes emit the same
text: the content hash was taken on the JVM and under Jolt directly, and on Node through
`dao.postgraphics.p1-shaders-test`, which compares the corpus the JVM exported.

| bytes | sha256 of the text, as every runtime emits it |
|---:|---|
| 5855 | `7dafab61711e5154aa794b494488bf71600073164b31277025a3fb96f508fa87` |

| Module as this round emits it | sha256 | Also under Jolt |
|---|---|---|
| `ui/emit {}` | `7ee95028ed7f2abdc3248047911908d51fb7526698cd499fb683df3bb92f223a` | same |
| `ui/emit {:target :srgb-unorm}` | `5f96da9351d3f216e8f26a8d4ce63a1da7e0f9a13672b62f20ad52d92d16d61b` | same |
| `mesh/emit {:target :srgb-unorm :image :srgb-unorm}` | `03f6ee78f6ac04972f8035b47568460dd90db11678b06096b539e0ecfd306ad6` | same |

The shared source is portable: `srgb-functions` is built from strings, with no per-host branch,
and the CLJS corpus test passes against the JVM's export. The Dart lane was not run (§9).

**A semantic choice to look at.** The shared curves saturate outside [0, 1]. The former text
extrapolated through `pow` for an input above 1 or below 0 (`output_rgb` already clamped for
encode; `linear_rgb`, and the ui gradient's `decode_srgb`, did not). A polynomial has no
meaningful extrapolation beyond its interval — past z = 1 the Chebyshev terms grow — so clamping
is the safe total function. No covered case changes: every suite, golden and readback below is
unchanged or exact. A caller that fed values outside [0, 1] to `linear_rgb` would now get 0 or 1
where it formerly got an extrapolated value.

## 3. The polynomials and the bound

### Coefficients

Provenance: a Remez exchange at 60 decimal digits (`tools/srgb_minimax.clj`), started from the
extremes of the Chebyshev interpolant's error and moving its reference set to where the error is
greatest until certified: the error alternates n + 2 times and nowhere exceeds the amplitude of
that alternation by more than a billionth of itself, or by the binary64 noise of evaluating the
series where that is larger. Each coefficient is then rounded to the nearest binary32 and written
as that value's exact decimal. `clojure -M tools/srgb_minimax.clj` takes two seconds and prints
both tables below, coefficient for coefficient (checked by reading the shipped vars against the
tool's output).

Encode, `srgb-encode-series`, degree 56, lowest order first:

```
0.65849721431732177734375, 0.4086759984493255615234375, -0.094305522739887237548828125, 0.0413260050117969512939453125,
-0.022685982286930084228515625, 0.01400658302009105682373046875, -0.0092967562377452850341796875, 0.0064806709997355937957763671875,
-0.00468028523027896881103515625, 0.00347155961208045482635498046875, -0.002629287540912628173828125, 0.0020249783992767333984375,
-0.001581101678311824798583984375, 0.00124872825108468532562255859375, -0.00099582248367369174957275390625, 0.000800757086835801601409912109375,
-0.0006485493504442274570465087890625, 0.0005285873194225132465362548828125, -0.000433210632763803005218505859375, 0.00035679669235832989215850830078125,
-0.0002951584174297749996185302734375, 0.000245137256570160388946533203125, -0.000204323427169583737850189208984375, 0.0001708594500087201595306396484375,
-0.000143300552736036479473114013671875, 0.0001205136650241911411285400390625, -0.0001016035748762078583240509033203125, 0.0000858581624925136566162109375,
-0.0000727075021131895482540130615234375, 0.0000616928809904493391513824462890625, -0.00005244319982011802494525909423828125, 0.00004465682650334201753139495849609375,
-0.00003808749534073285758495330810546875, 0.00003253335671615786850452423095703125, -0.00002782834417303092777729034423828125, 0.000023835347747080959379673004150390625,
-0.0000204408061108551919460296630859375, 0.00001755038465489633381366729736328125, -0.000015085492123034782707691192626953125, 0.0000129804875541594810783863067626953125,
-0.000011180411092936992645263671875, 0.0000096391377155669033527374267578125, -0.0000083178774730185978114604949951171875, 0.0000071839385782368481159210205078125,
-0.00000620971923126489855349063873291015625, 0.00000537187179361353628337383270263671875, -0.00000465061339127714745700359344482421875, 0.0000040291561163030564785003662109375,
-0.0000034932318158098496496677398681640625, 0.00000303069600704475305974483489990234375, -0.000002631198867675266228616237640380859375, 0.0000022859094315208494663238525390625,
-0.000001987283894777647219598293304443359375, 0.000001728870984152308665215969085693359375, -0.0000015051501804919098503887653350830078125, 0.000001311392452407744713127613067626953125,
-0.00000478725633001886308193206787109375
```

Decode, `srgb-decode-series`, degree 8, lowest order first:

```
0.3679719269275665283203125, 0.490373790264129638671875, 0.134181916713714599609375, 0.007965748198330402374267578125,
-0.0005672362749464809894561767578125, 0.000089357359684072434902191162109375, -0.000019497043467708863317966461181640625, 0.00000512779342898284085094928741455078125,
-0.0000017176877236124710179865360260009765625
```

### The bound

| Branch | Degree | Exchange amplitude, unrounded | Rounded table, generator's binary64 sample | **Greatest error, exact** | Of 2^-17 |
|---|---:|---:|---:|---:|---:|
| encode | 56 | 4.176526714998e-06 | 4.451965898759347E-6 | **4.451990598005277E-6** | 0.584 |
| decode | 8 | 5.607689731091e-07 | 5.89238207115983E-7 | **5.892382070791766E-7** | 0.077 |

The mandated bound is 2^-17 = 7.62939453125e-6. The exact bound is proved by
`test/yang/postgraphics/wgpu/srgb_transfer_test.clj`, `hi-branches-stay-within-the-bound`, and it
is the greater of the errors at both ends of the interval and over every isolating interval of a
zero of the error's slope.

The emitted text was then executed in binary32, every result rounded once, with and without a
contracted multiply-add, over **every** binary32 input of each interval (`^:slow`, so the default
lane skips it):

| Branch | Inputs | Every 64th input, plain / contracted | Every input, plain / contracted | Of 2^-17, every input |
|---|---:|---|---|---:|
| encode | 70,439,396 | 4.876045247938221E-6 / 4.871119905526522E-6 | **4.971311535824363E-6** / 4.966529624832183E-6 | 0.652 |
| decode | 39,473,434 | 7.247088442685623E-7 / 6.949416656576446E-7 | **7.315695427223545E-7** / 7.315695427223545E-7 | 0.096 |

So the bound holds not only for the polynomial on paper but for the arithmetic a shader performs,
and it holds the same with and without contraction, which is what lets backends agree before
rounding to eight bits. The sweep's last figure is a measurement in binary64, not a proof: the
proof is the exact bound in the table above.

The test's report on the committed tree:

```
    encode binary32, 64th inputs: departure 4.876045247938221E-6 plain, 4.871119905526522E-6 fused
    decode binary32, 64th inputs: departure 7.247088442685623E-7 plain, 6.949416656576446E-7 fused
    encode degree 56 greatest error 4.451990598005277E-6 = 0.5835313116617477 of 2^-17
    decode degree 8 greatest error 5.892382070791766E-7 = 0.07723263027828184 of 2^-17
    encode binary32, every input: departure 4.971311535824363E-6 plain, 4.966529624832183E-6 fused
    decode binary32, every input: departure 7.315695427223545E-7 plain, 7.315695427223545E-7 fused
Ran 5 tests containing 83 assertions.
0 failures, 0 errors.
```

### How the proof works

It is independent of the generator and uses integers only, over the tables that ship.

1. The error is the polynomial against the exact branch. Its greatest absolute value on
   [threshold, 1] is attained at an end or where its slope is zero.
2. The slope has at most n zeros on (0, ∞) for degree n. Multiplying it by x^(7/12) (encode) or
   (x + 0.055)^(-2/5) (decode) gives a function whose derivative is a positive factor times a
   polynomial B of degree below n, so between two zeros of the slope lies a zero of B. A scan
   that isolates n zeros therefore isolates them all; fewer refuses the proof.
3. A binary64 scan locates the cells. Exact signs at their ends confirm each one, by raising both
   sides to a power so that the comparison is between integers (480·P'·x^(7/12) against 211
   for encode, since (211/200)(5/12) = 211/480; P'^5 against
   (96000/44521)^5·(200/211)^2·(x + 0.055)^7 for decode). Exact bisection on dyadic midpoints
   narrows each to an interval whose allowance is below 2^-37.
4. The exact branch is enclosed there by a certified integer root (x^(5/12) is the twelfth root of
   x^5; the decode branch is the fifth root of a twelfth power), found by Newton's method and
   adjusted by exact comparison.
5. The allowance is a Lipschitz bound on the slope, and its premise — z within 2^-20 of [−1, 1]
   — is checked inside the proof, not assumed from another test.
6. Every bound is an exact fraction compared against 1/131072.

Binary64 arithmetic locates; it never decides.

### Two things the numbers show

**Rounding costs error.** The exchange certifies the unrounded series at 4.177e-6. Rounding the
coefficients, the centre and the scale to binary32 moves it to 4.452e-6, most near the steep end
of the interval. The proof runs on the rounded table, which is the one that ships; the
generator's figure for the unrounded series is not the bound.

**Degree, against its alternatives.** The generator was run at other degrees and the exact
verifier judged each table it printed. The verifier's bound equals the generator's binary64
sample to five digits on all ten, which cross-validates the two beyond the shipped tables:

| Branch | Degree | Exchange amplitude | Generator's sample | Exact greatest error | Of 2^-17 | Bound |
|---|---:|---:|---:|---:|---:|---|
| decode | 5 | 2.0991e-05 | 2.1003e-05 | 2.1003e-05 | 2.753 | over |
| decode | 6 | 5.6345e-06 | 5.6618e-06 | 5.6618e-06 | 0.742 | **within** |
| decode | 7 | 1.7043e-06 | 1.7266e-06 | 1.7266e-06 | 0.226 | **within** |
| decode | 8 | 5.6077e-07 | 5.8924e-07 | 5.8924e-07 | 0.077 | **within** |
| decode | 9 | 1.9642e-07 | 2.2103e-07 | 2.2103e-07 | 0.029 | **within** |
| encode | 50 | 9.4613e-06 | 9.7318e-06 | 9.7318e-06 | 1.276 | over |
| encode | 52 | 7.1916e-06 | 7.4640e-06 | 7.4640e-06 | 0.978 | **within** |
| encode | 54 | 5.4760e-06 | 5.7500e-06 | 5.7500e-06 | 0.754 | **within** |
| encode | 56 | 4.1765e-06 | 4.4520e-06 | 4.4520e-06 | 0.584 | **within** |
| encode | 60 | 2.4404e-06 | 2.7184e-06 | 2.7184e-06 | 0.356 | **within** |

Encode 50 is over the bound; 52 is inside it at 0.978, which leaves no room for execution
rounding, and 54 is at 0.754. 56 was chosen so that the executed result stays comfortably inside
(0.652 of the bound). Decode 6 is at 0.742; 8 leaves the executed result at 0.096.

## 4. The shadow reference

**The defect.** In `src/dev/dao/postgraphics/p3_depth_probes.clj`, `shadowed?` took only `[u v]`
from `ground-light` and compared the caller's camera-space depth — a constant 0.5 for the flat
ground — against the light-space depth the map stored. The WGSL compares `light.z > stored + bias`.

**The fix.** `shadowed?` destructures `[u v light-z]` and compares `(- light-z bias stored)`. The
shade callback no longer hands it a depth. The `depth-margin` refusal now guards the comparison
the shader makes; before, it compared 0.5 with a stored depth.

**The re-run.** The reference's pixels did not move: the depth-probes oracle is byte-identical to
U5's, and so is the batch (`1ef049de…`). On all four lanes the probe is max 0 against the
reference and in every pair, the same eight rows as before.

**What this does and does not show.** The reference now uses the right variable. For this scene
the two variables cannot disagree: the ground is flat, and a receiver is always behind the
occluder at the texel it reads, so "occluder present" and "receiver farther than stored" give the
same answer at every pixel. Max 0 is therefore still exact by construction, as the architect put
it, and the re-run confirms the fix broke nothing rather than that it is discriminated. A scene
that would tell the two apart — a tilted receiver or a second ground height — is not in this
round; it belongs with the rotated-surface probe already deferred to P4 (ruling 4).

## 5. Regeneration and the four lanes

### CPU goldens re-verified

The CPU references were not rewritten. `p2_stage.clj` and `p2_fox.clj` keep `Math/pow` as the
exact expression in binary64, as the brief allows, and every oracle in the manifest is
byte-identical to U5 R2's. Workload A, the plane probe and the depth probes have no sRGB transfer
and are byte-identical batches. B and C carry the new program text.

| §9 | Program | Bytes, U5 → now | Stream sha256, U5 → now | History address, U5 → now | Oracle |
|---|---|---|---|---|---|
| A | `a` | 265607 → 265607 | `36ed7f151efc` → `36ed7f151efc` | `5ddbec91b910` → `5ddbec91b910` | same |
| B | `b` | 161582 → 167382 | `585b31d49c94` → `4ca575040c5d` | `8b714b4e32c0` → `f4db7efd2f92` | same |
| C | `c` | 24281 → 41357 | `6b61961d1ea3` → `780f3d18f952` | `2747ab7d95f0` → `15ce5e1e67c3` | same |
| nv12-plane | `nv12-plane` | 6522 → 6522 | `d2e3648b0e4a` → `d2e3648b0e4a` | `37005bfd08dc` → `37005bfd08dc` | same |
| depth-probes | `depth-probes` | 6777 → 6777 | `1ef049de326c` → `1ef049de326c` | `cb05e8fad4d3` → `cb05e8fad4d3` | same |

The linchpin holds on the new text: each history address below equals the one P2's own harness
reports for that workload in its headless and Chrome runs (§6).

| §9 | History address |
|---|---|
| A | `blake3-5ddbec91b9107de1bc0e57fdc3438f2c0ef88ed4c3a87616729a41acd4a9338d` |
| B | `blake3-f4db7efd2f9273967faa5fe7400ef690248c520bb1b13ce8766edccf2e84114a` |
| C | `blake3-15ce5e1e67c3ff8c8fa6cda8c92065c4593078894944d142defefe70491ddb01` |
| nv12-plane | `blake3-37005bfd08dc95a71dae1f24bbd18ffb7c5d522a87bc02a3e574fe2bb38f96bc` |
| depth-probes | `blake3-cb05e8fad4d3b85e4c7b838e455b3d14430d238b4b03938a912aa116d0f6cab3` |

### Libraries and comparator

Rebuilt after the sync, from the committed lockfile (wgpu facade `=29.0.4`):

| What | How | sha256 |
|---|---|---|
| darkstar `libjolt_wgpu.dylib` | `cargo build --release --locked --manifest-path native/jolt-wgpu/Cargo.toml` | `e780c7b364b1e2c7b7c7d5b3c8a894737f2e012a002edda18a66246ea8a25834` |
| shiva `libjolt_wgpu.so` | the 47 tracked files of both crates, sent as one archive (`c732d985e4da4b73b97f24342a893f13206d3ad857956e1bc833032e2938503d`) with the codec schema `flat_v1.cljc` (`25c3886b…`, equal to the earlier round's copy); `cargo build --release --locked --offline`; eight `jolt_wgpu*` symbols | `053aab5876e3430678e7f74c2405f38a00fd30caf151cae0459297478b28c2dd` |
| `tools/p3-replay.py` | the committed file, sent to shiva | `61e171d10f39bdb1368bf50bfdfa5ec80aa12181fddea98e2a815bed533314f7` |

A first shiva build failed: the codec crate `include_str!`s `src/cljc/dao/nao/wgpu/flat_v1.cljc`
from three levels up and the fresh directory lacked it. It was sent and the build repeated.

### Lanes

| Lane | Host | Adapter | Workload | Stream digest (first 16) |
|---|---|---|---|---|
| metal | darkstar (arm64, macOS-26.7.3-arm64-arm-64bit) | Apple M1 Pro / Metal /   (backend 2) | A | 36ed7f151efcccd0 |
| metal | darkstar (arm64, macOS-26.7.3-arm64-arm-64bit) | Apple M1 Pro / Metal /   (backend 2) | B | 4ca575040c5d0331 |
| metal | darkstar (arm64, macOS-26.7.3-arm64-arm-64bit) | Apple M1 Pro / Metal /   (backend 2) | C | 780f3d18f9525990 |
| metal | darkstar (arm64, macOS-26.7.3-arm64-arm-64bit) | Apple M1 Pro / Metal /   (backend 2) | nv12-plane | d2e3648b0e4af432 |
| metal | darkstar (arm64, macOS-26.7.3-arm64-arm-64bit) | Apple M1 Pro / Metal /   (backend 2) | depth-probes | 1ef049de326c071e |
| chrome | darkstar (arm64, darwin 25.6.0) | apple / metal-3 /  /  / fallback False | A | 36ed7f151efcccd0 |
| chrome | darkstar (arm64, darwin 25.6.0) | apple / metal-3 /  /  / fallback False | B | 4ca575040c5d0331 |
| chrome | darkstar (arm64, darwin 25.6.0) | apple / metal-3 /  /  / fallback False | C | 780f3d18f9525990 |
| chrome | darkstar (arm64, darwin 25.6.0) | apple / metal-3 /  /  / fallback False | nv12-plane | d2e3648b0e4af432 |
| chrome | darkstar (arm64, darwin 25.6.0) | apple / metal-3 /  /  / fallback False | depth-probes | 1ef049de326c071e |
| vulkan | shiva (x86_64, Linux-7.0.0-44-generic-x86_64-with-glibc2.39) | NVIDIA GeForce RTX 4070 SUPER / Vulkan / NVIDIA 580.196.07 (backend 1) | A | 36ed7f151efcccd0 |
| vulkan | shiva (x86_64, Linux-7.0.0-44-generic-x86_64-with-glibc2.39) | NVIDIA GeForce RTX 4070 SUPER / Vulkan / NVIDIA 580.196.07 (backend 1) | B | 4ca575040c5d0331 |
| vulkan | shiva (x86_64, Linux-7.0.0-44-generic-x86_64-with-glibc2.39) | NVIDIA GeForce RTX 4070 SUPER / Vulkan / NVIDIA 580.196.07 (backend 1) | C | 780f3d18f9525990 |
| vulkan | shiva (x86_64, Linux-7.0.0-44-generic-x86_64-with-glibc2.39) | NVIDIA GeForce RTX 4070 SUPER / Vulkan / NVIDIA 580.196.07 (backend 1) | nv12-plane | d2e3648b0e4af432 |
| vulkan | shiva (x86_64, Linux-7.0.0-44-generic-x86_64-with-glibc2.39) | NVIDIA GeForce RTX 4070 SUPER / Vulkan / NVIDIA 580.196.07 (backend 1) | depth-probes | 1ef049de326c071e |
| jolt | darkstar (arm64, macOS-26.7.3-arm64-arm-64bit) | Apple M1 Pro / Metal /   (backend 2) | A | 36ed7f151efcccd0 |
| jolt | darkstar (arm64, macOS-26.7.3-arm64-arm-64bit) | Apple M1 Pro / Metal /   (backend 2) | B | 4ca575040c5d0331 |
| jolt | darkstar (arm64, macOS-26.7.3-arm64-arm-64bit) | Apple M1 Pro / Metal /   (backend 2) | C | 780f3d18f9525990 |
| jolt | darkstar (arm64, macOS-26.7.3-arm64-arm-64bit) | Apple M1 Pro / Metal /   (backend 2) | nv12-plane | d2e3648b0e4af432 |
| jolt | darkstar (arm64, macOS-26.7.3-arm64-arm-64bit) | Apple M1 Pro / Metal /   (backend 2) | depth-probes | 1ef049de326c071e |

### Verdicts

`python3 tools/p3-replay.py build/p3-replay compare`: exit 0, 44 rows, 44 PASS, 0 FAIL, 0 BLOCKED
(A 8, B 12, C 8, `nv12-plane` 8, `depth-probes` 8). Stream digests equal the manifest on every
lane and host.

## Verdicts

| Workload | Pair | Class | Pixels | Max | Mean | p95 | p99 | Outliers % | Tile mean | Tile outliers % | Verdict | Other tier |
|---|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| A | metal ↔ chrome | Strict same-hardware cross-API | 3520 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| A | metal ↔ vulkan | Tier tight cross-hardware | 3520 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS | PASS |
| A | chrome ↔ vulkan | Tier tight cross-hardware | 3520 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS | PASS |
| A | metal ↔ CPU | Tier tight against CPU reference | 3520 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS | PASS |
| A | chrome ↔ CPU | Tier tight against CPU reference | 3520 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS | PASS |
| A | vulkan ↔ CPU | Tier tight against CPU reference | 3520 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS | PASS |
| A | jolt ↔ metal | Strict Jolt host seam over one library | 3520 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| A | jolt ↔ CPU | Jolt host Tier tight against CPU reference | 3520 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS | PASS |
| B | metal ↔ chrome | Strict same-hardware cross-API | 10240 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| B | metal ↔ vulkan | Tier loose cross-hardware | 10240 | 1 | 0.038574 | 0 | 1 | 0.000000 | 0.135742 | 0.000000 | PASS | PASS |
| B | chrome ↔ vulkan | Tier loose cross-hardware | 10240 | 1 | 0.038574 | 0 | 1 | 0.000000 | 0.135742 | 0.000000 | PASS | PASS |
| B | metal ↔ CPU | Tier loose against CPU reference | 10240 | 161 | 0.026953 | 0 | 0 | 0.058594 | 0.199219 | 0.292969 | PASS | PASS |
| B | metal ↔ CPU | Strict deterministic samples | 1411 | 2 | 0.049610 | 0 | 1 | 0.000000 | 0.075000 | 0.000000 | PASS |  |
| B | chrome ↔ CPU | Tier loose against CPU reference | 10240 | 161 | 0.026953 | 0 | 0 | 0.058594 | 0.199219 | 0.292969 | PASS | PASS |
| B | chrome ↔ CPU | Strict deterministic samples | 1411 | 2 | 0.049610 | 0 | 1 | 0.000000 | 0.075000 | 0.000000 | PASS |  |
| B | vulkan ↔ CPU | Tier loose against CPU reference | 10240 | 161 | 0.057324 | 0 | 1 | 0.058594 | 0.306641 | 0.292969 | PASS | PASS |
| B | vulkan ↔ CPU | Strict deterministic samples | 1411 | 2 | 0.236712 | 1 | 1 | 0.000000 | 0.318182 | 0.000000 | PASS |  |
| B | jolt ↔ metal | Strict Jolt host seam over one library | 10240 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| B | jolt ↔ CPU | Jolt host Tier loose against CPU reference | 10240 | 161 | 0.026953 | 0 | 0 | 0.058594 | 0.199219 | 0.292969 | PASS | PASS |
| B | jolt ↔ CPU | Jolt host Strict deterministic samples | 1411 | 2 | 0.049610 | 0 | 1 | 0.000000 | 0.075000 | 0.000000 | PASS |  |
| C | metal ↔ chrome | Strict same-hardware cross-API | 4608 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| C | metal ↔ vulkan | Tier loose cross-hardware | 4608 | 1 | 0.039497 | 0 | 1 | 0.000000 | 0.187500 | 0.000000 | PASS | PASS |
| C | chrome ↔ vulkan | Tier loose cross-hardware | 4608 | 1 | 0.039497 | 0 | 1 | 0.000000 | 0.187500 | 0.000000 | PASS | PASS |
| C | metal ↔ CPU | Tier loose against CPU reference | 4608 | 1 | 0.054036 | 1 | 1 | 0.000000 | 0.125000 | 0.000000 | PASS | PASS |
| C | chrome ↔ CPU | Tier loose against CPU reference | 4608 | 1 | 0.054036 | 1 | 1 | 0.000000 | 0.125000 | 0.000000 | PASS | PASS |
| C | vulkan ↔ CPU | Tier loose against CPU reference | 4608 | 1 | 0.092231 | 1 | 1 | 0.000000 | 0.250000 | 0.000000 | PASS | PASS |
| C | jolt ↔ metal | Strict Jolt host seam over one library | 4608 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| C | jolt ↔ CPU | Jolt host Tier loose against CPU reference | 4608 | 1 | 0.054036 | 1 | 1 | 0.000000 | 0.125000 | 0.000000 | PASS | PASS |
| nv12-plane | metal ↔ chrome | Strict same-hardware cross-API | 2304 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| nv12-plane | metal ↔ vulkan | Strict probe | 2304 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| nv12-plane | chrome ↔ vulkan | Strict probe | 2304 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| nv12-plane | metal ↔ CPU | Strict probe against CPU reference | 2304 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| nv12-plane | chrome ↔ CPU | Strict probe against CPU reference | 2304 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| nv12-plane | vulkan ↔ CPU | Strict probe against CPU reference | 2304 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| nv12-plane | jolt ↔ metal | Strict Jolt host seam over one library | 2304 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| nv12-plane | jolt ↔ CPU | Jolt host Strict probe against CPU reference | 2304 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| depth-probes | metal ↔ chrome | Strict same-hardware cross-API | 6912 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| depth-probes | metal ↔ vulkan | Strict probe | 6912 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| depth-probes | chrome ↔ vulkan | Strict probe | 6912 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| depth-probes | metal ↔ CPU | Strict probe against CPU reference | 6912 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| depth-probes | chrome ↔ CPU | Strict probe against CPU reference | 6912 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| depth-probes | vulkan ↔ CPU | Strict probe against CPU reference | 6912 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| depth-probes | jolt ↔ metal | Strict Jolt host seam over one library | 6912 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| depth-probes | jolt ↔ CPU | Jolt host Strict probe against CPU reference | 6912 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |

Every replayed cell passes its class. The §9.5 gate closes with conditions only beside the OPEN declarations the findings record; nothing here judges them.

That sentence is the comparator's, and it describes the measured cells only. The §9.5 gate was
accepted as-measured by the architect on condition that this round land; whether it is now
satisfied is the architect's to say.

### B and C against the CPU goldens, and against U5's pow-based programs

| Workload | Pair | U5 R2, WGSL `pow` | This round, piecewise |
|---|---|---|---|
| B | metal ↔ CPU | max 161, mean 0.027344 | max 161, mean 0.026953 |
| B | chrome ↔ CPU | max 161, mean 0.027344 | max 161, mean 0.026953 |
| B | vulkan ↔ CPU | max 161, mean 0.057227 | max 161, mean 0.057324 |
| B | deterministic samples (1411), metal / chrome | max 2, mean 0.053154 | max 2, mean 0.049610 |
| B | metal ↔ vulkan | max 1, mean 0.038770 | max 1, mean 0.038574 |
| C | metal ↔ CPU | max 1, mean 0.046224 | max 1, mean 0.054036 |
| C | chrome ↔ CPU | max 1, mean 0.046224 | max 1, mean 0.054036 |
| C | vulkan ↔ CPU | max 1, mean 0.092231 | max 1, mean 0.092231 |
| C | metal ↔ vulkan | max 1, mean 0.047309 | max 1, mean 0.039497 |

Deltas are per pixel in 1/255 units. B's max of 161 is six edge pixels, where the CPU rasterizer
and the GPU disagree on coverage; the row over the 1411 deterministic interior samples is max 2.
On C no pixel differs from the golden by more than 1/255 on any lane, so occlusion and order are
the reference's on every host.

Both cells pass their loose tier with wide margin, and every reference row also passes the tight
tier. The change against U5 is small and goes both ways. B moved toward the golden (deterministic
samples 0.0532 → 0.0496). On C the Apple lanes moved slightly away from it (mean 0.046 → 0.054:
213 → 249 pixels at 1/255 of 4608) while vulkan ↔ CPU stayed at 425 pixels and metal ↔ vulkan
moved toward agreement (0.0473 → 0.0395). I have not traced which of the two transfers, decode or
encode, accounts for the Apple-side pixels. The residual 1/255 differences against a binary64
golden are of the size binary32 arithmetic in the plane conversion and the transfer leaves.

### Captures are identical before and after the pin flip

All four lanes were captured twice: before the sync with the 29.0.0 library and after it with the
29.0.4 one, on the same batch bytes. All four capture files are byte-identical between the two
runs (`metal.json` `9c909c5b…`, `chrome.json` `a808144e…`, `vulkan.json` `ede7ae39…`, `jolt.json`
`12f909dd…`), so is `verdict.json`. On these five programs the facade pin moved no pixel. Metal,
chrome and jolt are pixel-identical for all five; the vulkan capture differs by 1/255 on single
pixels for B and C only.

### Selftest, kernel log, independent reader

The comparator's selftest, seven cases on the committed tool, passes on darkstar (Python 3.9.6)
and on shiva (3.12.3):

```
PASS identical frames: max 0, mean 0.0000, p99 0, outliers 0.0000%, tile 0.0000; fails loose: -; strict: -; tight: -
PASS one 255/255 edge pixel: max 255, mean 0.0156, p99 0, outliers 0.0061%, tile 0.2490; fails loose: -; strict: max; tight: -
PASS one blank tile, a missing draw: max 200, mean 12.5000, p99 200, outliers 6.2500%, tile 200.0000; fails loose: outliers, tile, tile-outliers, mean, p95, p99; strict: max; tight: outliers, tile, tile-outliers, mean, p99
PASS frame shifted by one pixel: max 200, mean 6.2500, p99 200, outliers 3.1250%, tile 6.2500; fails loose: outliers, mean, p99; strict: max; tight: outliers, tile, tile-outliers, mean, p99
PASS uniform +3/255 drift: max 3, mean 3.0000, p99 3, outliers 100.0000%, tile 3.0000; fails loose: outliers, tile-outliers, mean; strict: max; tight: outliers, tile-outliers, mean, p99
PASS gamma-curve drift, v^1.05 in linear light: max 5, mean 2.5000, p99 5, outliers 50.0000%, tile 5.0000; fails loose: outliers, tile-outliers, mean, p95; strict: max; tight: outliers, tile, tile-outliers, mean, p99
PASS NV12 mismatched chroma siting, left vs center: max 12, mean 8.4570, p99 12, outliers 76.9531%, tile 8.4570; fails loose: outliers, tile, tile-outliers, mean, p95, p99; strict: max; tight: outliers, tile, tile-outliers, mean, p99
selftest PASS
```

On shiva, `journalctl -k -b 0` lines matching `NVRM|Xid` were 37 before the lane and 37 after it
(09:45:29Z to 09:45:36Z), and 37 before and after the build.

Each emitted batch was also decoded by the independent Rust reader, `dwgb transcript` (new in the
sync), and the decoded text counted. It agrees with the portable decoder: no power with the sRGB
exponent anywhere, the shared functions carried exactly once per program that transfers (once in
B, three times in C — its two plane programs and its encode pass), the only `pow` being B's
Fresnel term:

```
batch         exit  lines  what the decoded WGSL text holds
a             0     461    {'text fields': 194, 'srgb_encode_hi defined': 0, 'srgb_decode_hi defined': 0, 'pow( at all': 0, 'pow( with 2.4': 0, 'curve constants': 0, 'refusals': 0}
b             0     545    {'text fields': 194, 'srgb_encode_hi defined': 1, 'srgb_decode_hi defined': 1, 'pow( at all': 1, 'pow( with 2.4': 0, 'curve constants': 4, 'refusals': 0}
c             0     807    {'text fields': 322, 'srgb_encode_hi defined': 3, 'srgb_decode_hi defined': 3, 'pow( at all': 0, 'pow( with 2.4': 0, 'curve constants': 12, 'refusals': 0}
nv12-plane    0     282    {'text fields': 104, 'srgb_encode_hi defined': 0, 'srgb_decode_hi defined': 0, 'pow( at all': 0, 'pow( with 2.4': 0, 'curve constants': 0, 'refusals': 0}
depth-probes  0     618    {'text fields': 264, 'srgb_encode_hi defined': 0, 'srgb_decode_hi defined': 0, 'pow( at all': 0, 'pow( with 2.4': 0, 'curve constants': 0, 'refusals': 0}
```

### The emitter now refuses a non-conforming program

`dao.postgraphics.p3-replay` checks every program before writing it: no power with the sRGB
exponent; the constants of the curve only inside the shared functions; and those functions
carried at most once, and exactly once by a program that calls them. It is a tripwire against a
transfer written by hand, not a proof of the transfer. Its behaviour on conforming and
non-conforming programs:

| program handed to the guard | the guard answers | effect | check |
|---|---|---|---|
| the former encode, a power with the sRGB exponent | false | refused | as expected |
| the former decode, a power with the exponent spelled from below | false | refused | as expected |
| the shared functions, called once | true | admitted | as expected |
| the shared functions, with the exempt Fresnel power beside them | true | admitted | as expected |
| no transfer at all | true | admitted | as expected |
| the shared functions carried twice | false | refused | as expected |
| a hand-rolled branch outside the shared functions, no power | false | refused | as expected |
| the shared functions altered by one character | false | refused | as expected |

The first version of this guard admitted the seventh case, a hand-written branch that avoided
both `pow` and the shared names; the falsifier found it and the rule was widened.

### One harness change beyond the brief

The replay manifest's tier table was a pair of constants in `p3_replay.clj`, duplicating the
numbers the architect ratified. The emitter now reads them from `colour-facts.edn`
(`:tolerances :sdr-parity-tiers`) and refuses to emit if the schema ratifies no tiers. The
resulting manifest objects are identical to U5's (`tight`, `loose`, `outlier-delta 2`, `tile 32`,
letters A/B/C), so no verdict moved. The ratified fields are now read, not decorative.

## 6. P2's Chrome leg, re-closed

`bb demo:p2-chrome --headless` on the synced tree: exit 0. It runs the headless evidence first and
then Chrome. The fixture probes' greatest deltas from their references are **0, 0, 0, 1, 2, 1** in
Chrome and 0 throughout on the mock, the same numbers P2 closed with and U5 reproduced. The
stream smoke's history address is `blake3-f0de94f3c8c3918e7f43c9901f4aa5569ed4964b42eddddc62bb84fc7e9132c5`
in both files, as at U5.

```
stream smoke history, both files: True blake3-f0de94f3c8c3918e
sample                     §9  history address                                                    headless chrome history
nv12-bt709-sdr-full/f0         blake3-99f89115307b125bb30ee78a7e6b36091c49a4825fb0f5829bb712c65c14d90b 0        0      a probe, not a workload; chrome history same
p010-bt709-sdr-padded/f0       blake3-2dc0f3750a65c213c68122b3be540e142eaf9c5cd1bc169b03bf6ebb7c1ff009 0        0      a probe, not a workload; chrome history same
nested-stencil/curved-text A   blake3-5ddbec91b9107de1bc0e57fdc3438f2c0ef88ed4c3a87616729a41acd4a9338d 0        0      = manifest A; unchanged since U5; chrome history same
yuv-3d-hud/sdr             C   blake3-15ce5e1e67c3ff8c8fa6cda8c92065c4593078894944d142defefe70491ddb01 0        1      = manifest C; MOVED from U5; chrome history same
fox-body/walk-tick-7       B   blake3-f4db7efd2f9273967faa5fe7400ef690248c520bb1b13ce8766edccf2e84114a 0        2      = manifest B; MOVED from U5; chrome history same
fox-body/walk-tick-9           blake3-686c6c2263d790857ca2bf0375251654813d3c732073451db35158fa07ecb149 0        1      a probe, not a workload; chrome history same
```

So C (`yuv-3d-hud/sdr`) differs from its golden by at most 1/255 in Chrome on the conforming
program, and the composed workload the four lanes replayed is P2's own program on the new text.

## 7. Colour facts: SDR and HDR tolerances ratified

`test/fixtures/postgraphics/v11/p3/video/media/colour-facts.edn` was regenerated through the
generator, `clojure -M -e '(load-file "tools/p3-fixtures/prepare.clj")'`, after changing
`tolerances` in `tools/p3-fixtures/lib/video.clj`. Two edits beside it: the file's header comment
and the video manifest's unresolved item, in `lib/build_video.clj`. Nothing is hand-edited; a
second run rewrote the same bytes, and under `test/fixtures/postgraphics/v11/p3` only
`colour-facts.edn` and the two manifests differ — every binary fixture and sample set is
unchanged. `clojure -M -e '(load-file "tools/p3-fixtures/validate.clj")'`: 2935 checks, 0 failed.

### What left the file

```
-;; transfers, ranges, chroma siting, storage layouts, the conversion step order and
-;; the proposed tolerances. The validator reads its constants from this file alone.
-;; docs/design/dao.postgraphics.v11.md §3.3, §9:536.
- :tolerances {:hdr-linear-absolute 0.001
-              :hdr-linear-relative 0.001
-              :hdr-linear-unit "working units (1.0 is reference white): pass when the error is below either bound per channel"
-              :note "P3 must pin, replace or ratify these before comparing against them."
-              :proposed true
-              :sdr-encoded-unit "1/255 per channel"}
```

`:proposed true` is gone from the file.

### What the tolerances hold now

```
 :tolerances {:hdr-parity-tiers {:capture {:forbidden-unit "1.0 as 10000 nits: binary16 collapses to subnormals below about 0.61 nits"
                                           :format :rgba16float
                                           :number "IEEE 754 binary16"
                                           :space {:alpha :premultiplied :primaries :bt709 :transfer :linear}}
                                 :directional-only "HDR-FLIP and ColorVideoVDP or JOD may be reported but are not gates"
                                 :mixed-frame "the most complex operation class governs"
                                 :not-pinned "tier 3, multipass HDR effects, bloom, iterative and threshold filters and any tone map: no such run until an amendment pins calibrated bounds"
                                 :oracle "the declared transfer, PQ or HLG, and the conversion steps in binary64, rounded once to binary16, round to nearest even, before the comparison; the metric in binary32 or wider"
                                 :pixel-bound "abs + rel * |ref| per channel, ref the oracle's working-unit value"
                                 :pq-10-bit-output {:chroma "4:4:4"
                                                    :dithering false
                                                    :encode "ST 2084 in binary32, no fast power"
                                                    :exact-content "bit-exact: the greatest absolute code-value delta is 0"
                                                    :full-range true
                                                    :range [0 1023]
                                                    :role "an encoding and plumbing check only: linear-light parity remains the release criterion"
                                                    :tier-1-2-content {:max-dcv 2 :within-1-code-percent 99.5}
                                                    :when "a run emits PQ delivery"}
                                 :requires "rgba16float attachment and readback verified per lane, a working-unit comparator and linear binary16 CPU goldens"
                                 :stage "pre-tone-map with tone mapping disabled; post-tone-map comparison awaits an amendment pinning operator, exposure and peak display nits"
                                 :strict {:abs 1.0E-6
                                          :outlier-percent 0
                                          :probes "flat fills, clear, copy and blit, and an affine PQ or HLG decode to working units with matched range, chroma siting and primaries"
                                          :rel 0.001}
                                 :tiers {:tier-1 {:abs 1.0E-4
                                                  :classes "pointwise shader math, the colour matrix, PQ and HLG encode"
                                                  :outlier-percent 0
                                                  :rel 0.002}
                                         :tier-2 {:abs 2.0E-4
                                                  :classes "textured 3D, filtering, mipmaps, blending"
                                                  :outlier-percent 0.2
                                                  :rel 0.005
                                                  :tile-mean 0.002}}
                                 :tile 32
                                 :tile-outlier-factor 4
                                 :unit "working units on the scene-referred linear-light frame: 1.0 is reference white, 203 nits"
                                 :workloads {:a "tier-1" :b "tier-2" :c "tier-2"}}
              :sdr-encoded-max-delta 2
              :sdr-encoded-unit "1/255 per channel on every pixel of a strict probe"
              :sdr-parity-tiers {:loose {:mean 2 :outlier-percent 2 :p95 4 :p99 8 :tile-mean 8}
                                 :outlier-delta 2
                                 :tight {:mean 1 :outlier-percent 0.5 :p99 2 :tile-mean 4}
                                 :tile 32
                                 :workloads {:a "tight" :b "loose" :c "loose"}}}
```

**SDR.** `:sdr-encoded-max-delta 2` is ratified as the bound of every strict probe, and
`:sdr-parity-tiers` carries the amended §9's tiers with the letter of each workload, as ruling
1797719800000 asked. Its numbers are the ones the replay harness had as constants, and the harness
now reads them from here (§5).

**HDR.** The resumed brief asked for the HDR tier bounds as well: v11 §9 now pins them and says
they replace the proposed tolerances in the colour facts. The proposed pair (`:hdr-linear-relative`
and `:hdr-linear-absolute`, 1e-3) is replaced by `:hdr-parity-tiers`, which follows the pinned
paragraph clause by clause:

| The pinned text (v11 §9, "HDR parity tiers") | Field |
|---|---|
| delta in working units on the linear-light frame, captured as binary16, in the working space, 1.0 = 203 nits | `:unit`, `:capture` |
| anchoring 1.0 = 10,000 nits in fp16 is forbidden | `:capture :forbidden-unit` |
| oracle in binary64, rounded once to fp16 round-to-nearest-even; metric in fp32 or wider | `:oracle` |
| a pixel passes when d(p) ≤ abs + rel · abs(ref) per channel | `:pixel-bound` |
| strict probes: abs 1e-6, rel 0.001, zero outliers | `:strict` |
| 32×32 tiles, tile outlier fraction ≤ 4F | `:tile`, `:tile-outlier-factor` |
| tier 1: abs 1e-4, rel 0.002, F = 0 | `:tiers :tier-1` |
| tier 2: abs 2e-4, rel 0.005, F = 0.2%, T = 0.002 | `:tiers :tier-2` |
| A-class → tier 1, B-class and C-class → tier 2; the most complex class governs a mixed frame | `:workloads`, `:mixed-frame` |
| tier 3 is not pinned | `:not-pinned`, and the manifest's unresolved item |
| pre-tone-map primary gate; post-tone-map deferred | `:stage` |
| secondary PQ 10-bit output gate | `:pq-10-bit-output` |
| HDR-FLIP and ColorVideoVDP/JOD are not gates | `:directional-only` |
| fp16 capture and comparison prerequisites | `:requires` |

Tier 1 has no `:tile-mean` because the text pins none for it. The tiers use the SDR tiers' key
names (`:outlier-percent`, `:tile-mean`, `:tile`, `:workloads`) so that an HDR comparator can read
them the way the SDR comparator reads its table. The design doc carries the prose; the fixture
carries the numbers and short strings, so where a clause is long the field is a summary and the
doc is authoritative.

The video manifest's unresolved item no longer calls the HDR bounds proposals. What remains open
is the tier the architect left unpinned:

```
 :unresolved {:hdr-tier-3 {:owner :architect
                           :reason "tier 3 of the HDR parity tiers of media/colour-facts.edn, multipass HDR effects, bloom, iterative and threshold filters and any tone map, is not pinned: no such run until an amendment pins calibrated bounds (v11 §9)"}}
```

| File | Address now |
|---|---|
| `video/media/colour-facts.edn` | `blake3-ef0224a9ce7dfc584cac3c43df56a2c5dce327421359b35fd0787fd7ef8795e0` (11648 bytes; before this round `blake3-cb7467aea7b9b9a9c9d75312bcd4c4359db19031950f2402ff298878cbf4b64c`, 7937 bytes) |
| `video/manifest.edn` | `blake3-04270a79826e69324a5e33d736f191e7c6ef5eeb7344c9dcd6776ea41ed6d4be` |
| `gltf/manifest.edn` | `blake3-6c86d919b14a8c9521bb0938aca2ee43f0f74811fa43e52ccd0aa7d3615667df` |

The video manifest moves with the colour facts and the tool revision. The glTF manifest moves only
because it pins the preparation tool's revision and the tool's source changed.

**Limits.** The SDR tiers are read, by the replay emitter. `:hdr-parity-tiers` is read by nothing
and no HDR run was made: as the design doc says, these are release criteria, not claims of passing
runs. The glTF pose golden (`gltf/golden/pose.edn`) still carries `:proposed true` on its own
tolerances; it is not the colour facts and was not in this brief.

## 8. The P1 corpus, re-pinned through its exporter

`dao.postgraphics.p1-shaders-test` (`frozen-shader-content`) pins the emitted text and the
content hashes of the shared shader corpus. A change to the shared shaders necessarily moves
them. They were re-pinned with the corpus's own exporter,
`clojure -Sdeps '{:aliases {:p1 {:extra-paths ["test"]}}}' -M:p1 test/fixtures/postgraphics/p1/export.clj`:
`hashes.edn` and the six stored `.wgsl` files. `mesh.txt`, the CPU wire reference, is unchanged,
and a second export rewrote the same bytes.

| Corpus module | sha256 before | sha256 now | Change |
|---|---|---|---|
| mesh-manual | `2a4a269dbb66cf15` | `03f6ee78f6ac0497` | moved |
| mesh-attachment | `c2c13ba10bc3b90e` | `e77f97ad91767269` | moved |
| mesh-linear | `fc60cb3d6f42ae69` | `c114455faa3bcec2` | moved |
| mesh-depth | `8ae343ccc44b8c84` | `6e19b2f4e2883789` | moved |
| mesh-unlit | `d4b526ff608f0677` | `4cfec36bd14db5ca` | moved |
| mesh-unlit-depth | `e812331591f9564a` | `fa4d9ba18ca8d197` | moved |
| ui | `157378672f609e5b` | `7ee95028ed7f2abd` | moved |
| ui-straight | `01e0e56ce140c8a9` | `29197af745d973d7` | moved |
| cascades | `610e8e61435e2104` | `610e8e61435e2104` | unchanged |
| cascades-reverse | `06d7f99b8d9aa719` | `06d7f99b8d9aa719` | unchanged |
| post | `dab8bafbf712a437` | `dab8bafbf712a437` | unchanged |
| post-reverse | `241f9fa171bd541b` | `aba4fb98db8333a6` | moved |

The nine that moved are exactly the modules that carry a transfer: all six mesh variants (each
defines `linear_rgb`), both ui variants (the gradient decodes and encodes), and `post-reverse`
(`:srgb-unorm`). `post`, `cascades` and `cascades-reverse` render linear and are unchanged. One
token in the test moved with the ui function names (`decode_srgb(mix(encode_srgb(` became
`srgb_decode(mix(srgb_encode(`).

**A frozen record moved on purpose.** The freeze exists to catch unintended drift in the shared
shaders. This drift is the architect's mandate; re-pinning through the exporter, with the reason
recorded here and in the commit, keeps the freeze able to catch the next one. A reviewer who
reads "frozen" as "never changes" should look at this paragraph.

The re-pinned corpus was then read back in Chrome on the Node lane
(`dao.postgraphics.web.p1-mesh-test`): all four SDR `rgba8unorm` frames, among them
`mesh-manual` with its polynomial decode and encode and `mesh-attachment`, are exact against the
CPU reference (`max channel diff 0`); the `rgba16float` frames are within their 0.2% bound.

## 9. Verification

Run on the synced tree (`f87726e88` plus this round's edits, which is `0b030d633`).

| Check | Command | Result |
|---|---|---|
| Bound proof and binary32 execution, default lane | `clojure -M:test -e :slow -n yang.postgraphics.wgpu.srgb-transfer-test` | 4 tests, 79 assertions, 0 failures, 0 errors; 6 s |
| Same, the exhaustive every-input sweep included | `clojure -M:test -n yang.postgraphics.wgpu.srgb-transfer-test` | 5 tests, 83 assertions, 0 failures, 0 errors; 187 s |
| Generator reproduces the shipped tables | `clojure -M tools/srgb_minimax.clj`, output read against the two vars | identical, 57 and 9 coefficients |
| JVM, focused | `clojure -M:test -e :slow -n …` fifteen namespaces: `yang.postgraphics.wgpu.{srgb-transfer,media,ui,composer,raster}-test`, `yang.postgraphics.{wgpu,catalog,stage}-test`, `dao.postgraphics.{p1-shaders,raster,wgpu-renderer,geometry,w3-oracle,w3-integration,terminal}-test` | 326 tests, 53,601 assertions, 0 failures, 0 errors; 60 s |
| Node, focused | `bb test:sub:cljs dao.postgraphics yang.postgraphics` | 38 namespaces, 815 tests, 58,869 assertions, 0 failures, 0 errors; 352 s; `check:node-discovery` OK |
| Chrome readback of the re-pinned corpus | `dao.postgraphics.web.p1-mesh-test` on Node | SDR frames `max channel diff 0` |
| Native media shader on Metal | `clojure -M test/dao/postgraphics/p3_plane_probe.clj`, then `cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features test-readback --test p3_plane_media -- --nocapture` | 1 passed, 0 failed |
| Fixtures | `prepare.clj` twice; `validate.clj` | second run byte-identical; 2935 checks, 0 failed |
| Emit | `bb demo:p3-replay`, twice | second run byte-identical: manifest `4e245eb1…` |
| Metal lane | `python3 tools/p3-replay.py build/p3-replay native metal <dylib>` | exit 0 |
| Chrome lane | `bb demo:p2-chrome --headless --replay build/p3-replay` | exit 0; build 87 files, 0 warnings |
| Jolt lane | `python3 tools/p3-replay.py build/p3-replay jolt <dylib> --jolt $JOLT_HOME/bin/jolt` | exit 0; one process per workload |
| Vulkan lane | shiva, `python3 tools/p3-replay.py r native vulkan <so>` with `PATH="$HOME/.cargo/bin:$PATH"` | exit 0; kernel log 37 → 37 |
| Comparator | `python3 tools/p3-replay.py build/p3-replay compare` | exit 0; 44 rows, 44 PASS |
| Comparator selftest | darkstar and shiva | 7 cases, PASS on both |
| P2 regression | `bb demo:p2-chrome --headless` | exit 0; probes at 0, 0, 0, 1, 2, 1 |
| clj-kondo | `clojure -M:kondo --config-dir <repo .clj-kondo> --lint` over this round's fourteen Clojure files | 0 errors, 0 warnings |
| clj-kondo, the fixture tool | same, on `tools/p3-fixtures/lib/video.clj` and `build_video.clj` | 2 errors, 6 warnings, all present on the old copies of the same files |
| cljstyle | `cljstyle check` on all sixteen files | clean |
| Rust | this round changes no Rust; `rustfmt` and `clippy` do not apply to it | — |

The native media test is the shared `yang.postgraphics.wgpu.shaders.media` shader on a GPU. Its
alpha path decodes, premultiplies and re-encodes through the new transfer:

```
Fixture set / stage / frames / max RGBA (1/255):
nv12-bt709-sdr             compute  4 [0, 0, 0, 0]
nv12-bt709-sdr             fragment 4 [0, 0, 0, 0]
nv12-bt709-sdr-alpha       compute  3 [1, 1, 1, 0]
nv12-bt709-sdr-alpha       fragment 3 [1, 1, 1, 0]
nv12-bt709-sdr-full        compute  3 [0, 0, 0, 0]
nv12-bt709-sdr-full        fragment 3 [0, 0, 0, 0]
p010-bt709-sdr-padded      compute  3 [0, 0, 0, 0]
p010-bt709-sdr-padded      fragment 3 [0, 0, 0, 0]
test sdr_planes_against_cpu_oracle ... ok

test result: ok. 1 passed; 0 failed; 0 ignored; 0 measured; 0 filtered out; finished in 0.19s
```

The Node lane's summary:

```
P1 browser {:shader mesh-manual, :format rgba8unorm, :compare less, :pixels [[44 92 140 255] [0 0 0 255] [44 92 140 255]]} max channel diff 0
P1 browser {:shader mesh-manual, :format rgba8unorm, :compare greater, :pixels [[44 92 140 255] [0 0 0 255] [44 92 140 255]]} max channel diff 0
P1 browser {:shader mesh-manual, :format rgba8unorm, :compare less, :pixels [[147 99 111 255] [143 110 78 255] [120 109 95 255]]} max channel diff 0
Ran 815 tests containing 58869 assertions.
0 failures, 0 errors.
```

**The fixture tool's kondo findings predate this round.** They are a namespace/file-name mismatch
(the tool's entry loads its libraries by path, so their names need not match) and the `binw` and
`binr` namespaces that same pattern leaves unresolved. The old copies of both files were linted
and carry the same eight.

**Formatting was applied by hand, in effect.** The repository's pre-commit hook formats staged
files with `mise exec -- cljstyle fix` and discards its stderr. In this worktree `mise.toml` is
untrusted, so that call fails silently and formats nothing. `cljstyle fix` was run from its
installed path on the sixteen files before committing, and `cljstyle check` is clean.

**Not run.** The Dart lane: `dao.postgraphics.p1-shaders-test` is a `.cljc` test and also runs
there, reading the same re-pinned files. The whole-tree lanes (`bb test`, the full Node bundle):
the brief asks for the focused suites, and the full Node bundle needs generated ANTLR sources
this worktree does not have.

## 10. What this evidence does not show, and what to look at

**Findings for the Architect.**

1. **Two more places still take WGSL `pow` for the transfer, outside the architect's list,
   and were not touched.** A repo-wide search for the curve's constants finds them:
   - `src/cljs/dao/postgraphics/web/wgsl.cljs` (three functions): the frozen browser baseline.
     The amendment keeps it until P3 retirement. Untouched, as ruled.
   - `native/jolt-wgpu/src/ui.wgsl`, `mesh.wgsl`, `mesh_unlit.wgsl`: the native wire's baked
     shaders (`include_str!` in `context.rs`). The amendment does not name them. v11:481 lists
     them with the browser baseline as duplicates to delete when the five suites are
     consolidated. They still take `pow` for the transfer. I left them alone because they are
     the same class as the frozen baseline and are deleted at retirement. If the §9 row ("never
     WGSL `pow`") is meant to cover them before retirement, that is a further round.
   
   The CPU references that use `Math/pow` or `powf` are not shaders and stay: they are the exact
   curve the goldens are built from.

2. **The depth-probe scene cannot tell the fixed reference from the old one (§4).** The variable
   is right now; the probe becomes a real falsifier only with a tilted receiver or a second ground
   height.

3. **The shared curves saturate outside [0, 1] (§2).** No covered case changes. A caller feeding
   out-of-range values to `linear_rgb` would see a difference.

4. **Rounding the centre and scale costs error: 4.18e-6 becomes 4.45e-6 (§3).** The bound holds
   with room to spare, so nothing was done about it. Centre and scale that are exact in binary32,
   or a refit on the rounded map, would recover it if a lower degree were ever wanted.

5. **C moved slightly away from its golden on the Apple lanes (§5):** mean 0.046 → 0.054. Within
   tier, max 1/255, cause not traced.

6. **Three harness changes beyond the letter of the brief.** The emitter reads its tier table
   from the colour facts (values unchanged). The emitter refuses a non-conforming program. The
   video manifest's unresolved key is renamed, `:hdr-tolerances` → `:hdr-tier-3`, because what it
   describes changed.

7. **The HDR tiers are my rendering of the pinned paragraph as data.** The numbers are the
   paragraph's; the key names and the short strings are mine. Nothing reads them yet. When an
   HDR comparator is built is the time to confirm they say enough.

**Peer honesty.**

- Nothing here is a claim about D3D12, WARP, HDR runs, MSAA, comparison-sampler shadows, FLIP, or
  a rotated or pre-transformed surface. D3D12 stays OPEN as before.
- "Cross-hardware" is metal, chrome and jolt on one Apple GPU against vulkan on one NVIDIA GPU.
  The strict metal ↔ chrome row is one machine, two API layers.
- The Jolt lane is the host seam over the same Rust library the ctypes lane drives. The Jolt
  lane's evidence that the shared *source* is portable under Jolt is the content hash taken under
  Jolt (§2); the replayed workloads carry the functions as text in their batches.
- The exhaustive binary32 sweep is a measurement in binary64 against `Math/pow`, executed once
  per input under two rounding models. GPUs may contract or reorder differently; the lanes are the
  evidence for them.
- The proof covers the hi branch only. The lo branch is the formula itself; in binary32 its
  product and quotient round, and that rounding is part of the lanes' 1/255 residuals, not
  of the proof.
- The exact verifier and the generator were written in the same round, by the agent reporting
  them. They are independent implementations — integers against a Remez exchange in decimal — and
  they agree on all ten tables tried, the two shipped among them, which is evidence and not review.
- The colour facts' HDR tiers and the manifest's unresolved item are unreviewed.
- Not run: the Dart lane and the whole-tree lanes (§9).

## 11. Evidence and digests

darkstar: `build/p3-replay/` in the worktree (git-ignored): batches, manifest, four capture files,
`verdict.json`. shiva: `~/ci/p3-srgb-piecewise/` (`r/` with the batches, manifest and
`vulkan.json`; `tools/`; `native/` with the built library; `build.sh`). Both are temporary.

| Artifact | sha256 |
|---|---|
| `manifest.json` | `4e245eb1aef479ac019fd58687a9bc7e7d477bc6af38ccc9553d39bac02378a5` |
| `a.dwgb` | `36ed7f151efcccd097127641004c223e3232036c2a9925df6c1e8f50697f5d11` |
| `b.dwgb` | `4ca575040c5d033166a2e79869087cec08c57e21b39221aa3f722add75a12d02` |
| `c.dwgb` | `780f3d18f9525990932d9e9c35b224a246c4047aa1c7c7c7258eff0b8a1fb3c3` |
| `nv12-plane.dwgb` | `d2e3648b0e4af4328625fe6993346c225e72b6ab16b360f08aa2b8b0b71fe576` |
| `depth-probes.dwgb` | `1ef049de326c071ecd2dda180b380960ad23b7798df80c5204723b7e82f8b275` |
| `metal.json` | `9c909c5b13c37b909de85fa3d1fd461d7cfbb52e0faef246e8ab77828bc6ca2c` |
| `chrome.json` | `a808144ea325644f05451f6b9b7aa10c8091e4b125e53bb004d20935303b5230` |
| `vulkan.json` | `ede7ae39b3466f658d7a9e55975ef6f20ee74180a7dfc4236f9c9bf40216ddf5` |
| `jolt.json` | `12f909ddcf372af4b8fef5dd75ad5aa881843bc2d066f6ee40c295132379c8f5` |
| `verdict.json` | `2d8a8f65db5181997f9f4429f7434d2caa00a609d80cb64c18ff4c1412d99ed1` |

| Source or binary | sha256 |
|---|---|
| `tools/p3-replay.py` | `61e171d10f39bdb1368bf50bfdfa5ec80aa12181fddea98e2a815bed533314f7` |
| `tools/srgb_minimax.clj` | `7ed659689b8440efb4a4fb354a4c0fd169d6938ada356763c6f8388c01bf6425` |
| `test/yang/postgraphics/wgpu/srgb_transfer_test.clj` | `075684a4b84a61f846838f6bad3bab7f903c98402d61b8dc2b4a3d424da9dc62` |
| `src/cljc/yang/postgraphics/wgpu/shaders/source.cljc` | `fa5e019806581cb8b7edfccf6bc7626aae07088d1b0a50b11d172df781874597` |
| `src/dev/dao/postgraphics/p3_replay.clj` | `a2d2bca0932afb3d51f27b130b1b2c5a24f10f145d6e4d499f614976fe16bd16` |
| `src/dev/dao/postgraphics/p3_depth_probes.clj` | `6f464f122a0553f2b69a1d313f4c1309d8013560adc1ab5f09d9024f3dc65c0a` |
| `src/dev/dao/postgraphics/p2_stage.clj` | `1293b9f6254455b79996554588284ea441b4d46c365d0dba05064fe31393f9ef` |
| `src/dev/dao/postgraphics/p2_fox.clj` | `bddf87d58b8acbbfc17a429f892a507fcf0ac9e11e09db222d6652156379ff58` |
| `test/fixtures/postgraphics/v11/p3/video/media/colour-facts.edn` | `372cd072a50f64a4444657f4f33f7c8ded46b4a3643b0f8687500edfa1d63774` |
| `test/fixtures/postgraphics/v11/p3/video/manifest.edn` | `04c062500144b44174c5c856505d9438255991ab6726d069945295f70c633cd7` |
| `test/fixtures/postgraphics/v11/p3/gltf/manifest.edn` | `256f1e1e903d2abd293870039335aa8853b7157d773ed08d65082a5ad5e8edc4` |
| `test/fixtures/postgraphics/p1/hashes.edn` | `346f8c0b0e78677b254bfa1556baced6dfb70511cd5e70d4308f51703633499f` |
| `native/jolt-wgpu/target/release/libjolt_wgpu.dylib` | `e780c7b364b1e2c7b7c7d5b3c8a894737f2e012a002edda18a66246ea8a25834` |
| `native/jolt-wgpu-codec/target/release/dwgb` | `2c403f4cabec8a6b0afa921bfece93ed09c6915d7152de70740690e509ed1ed3` |

| Other binaries and sources | sha256 |
|---|---|
| BLAKE3 1.8.7 source archive, checked against `jolt-toolchain.edn` | `c6782a28842b1c0478524ac06a4f2ede784038ee298d6e2162c0b089c4306a3c` |
| `build/native/darwin-arm64/blake3/lib/libblake3.a` in the worktree | `cef37ccdd810f20aa4a2b0b764b1634028d6a5bef40b86715289bed8b15c714d` |
| archive of the two native crates sent to shiva (47 tracked files) | `c732d985e4da4b73b97f24342a893f13206d3ad857956e1bc833032e2938503d` |
| shiva `libjolt_wgpu.so` | `053aab5876e3430678e7f74c2405f38a00fd30caf151cae0459297478b28c2dd` |
| `src/cljc/dao/nao/wgpu/flat_v1.cljc`, sent to shiva for the codec | `25c3886baca7c997810523b5e88e01c174ce27edd3e661f40988778daac2e32f` |

### Recipe

darkstar, from the worktree root with OpenJDK 21 first on `PATH`:

```sh
cargo build --release --locked --manifest-path native/jolt-wgpu/Cargo.toml
bb demo:p3-replay
python3 tools/p3-replay.py build/p3-replay native metal native/jolt-wgpu/target/release/libjolt_wgpu.dylib
bb demo:p2-chrome --headless --replay build/p3-replay
python3 tools/p3-replay.py build/p3-replay jolt native/jolt-wgpu/target/release/libjolt_wgpu.dylib --jolt "$JOLT_HOME/bin/jolt"
python3 tools/p3-replay.py build/p3-replay selftest
python3 tools/p3-replay.py build/p3-replay compare
clojure -M:test -n yang.postgraphics.wgpu.srgb-transfer-test
clojure -M -e '(load-file "tools/p3-fixtures/validate.clj")'
```

shiva, with the crate archive and the codec schema extracted under `~/ci/p3-srgb-piecewise/native`
and the batches, manifest and tool sent into `r/` and `tools/`:

```sh
export PATH="$HOME/.cargo/bin:$PATH"
cargo build --release --locked --offline --manifest-path native/jolt-wgpu/Cargo.toml
python3 tools/p3-replay.py r selftest
python3 tools/p3-replay.py r native vulkan native/jolt-wgpu/target/release/libjolt_wgpu.so
```

Copy `r/vulkan.json` back beside the other captures, then `compare`.

Environment, as it was:

- This worktree's `mise.toml` is untrusted; `mise trust` was not run. `bb`, `clojure` and
  `cljstyle` were reached by their installed paths, `MISE_NO_CONFIG=1` set for `bb`. The Homebrew
  `clojure` with the shell's default `JAVA_HOME` is Java 17; every run used OpenJDK 21.0.2 first
  on `PATH`.
- The Jolt lane needs `libjolt_crypto`. It was built here from the pinned BLAKE3 source with the
  pinned CMake 4.4.4 and the declared libcrypto, and exports the ten names of `exports.darwin`
  (compared with `nm`). `bb build:jolt-native` was not run: it also builds a parser that needs
  generated sources this worktree lacks.
- shiva: cargo 1.95.0, rustc 1.95.0, the registry already held wgpu 29.0.4, so the build ran
  offline. The kernel log is read with `journalctl -k -b 0`; `dmesg` is restricted there.
- The first shiva build failed on the missing codec schema (§5) and was repeated.
