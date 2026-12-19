(ns dao.nao.wgpu.flat-v1
  "Normative positional layouts for the P3 version 1 transport.")


(def layouts
  "
command record w/epoch:u32 w/request:pair +operation
operation switch w/op w/resource:resource w/program:program w/pass:pass w/readback:readback w/surface:surface
resource switch w/action put:put patch:patch release:release
resource-id record w/id:id
replacement record ?w/generation:positive ?w/expected-revision:revision
put record +resource-id w/next-revision:revision +replacement +put-kind
put-kind switch w/kind buffer:buffer texture:texture import:import
reconstruction record ?w/reconstructible?:bool ?w/digest:hex32
buffer record w/size:size w/usage:buffer-use-set ?w/data:blob +reconstruction
image record w/format:format w/extent:extent3
texture record +image w/usage:texture-use-set w/mips:positive w/samples:samples ?w/data:blob ?w/layout:layout ?w/dimension:dimension ?w/view-formats:format-set ?w/lease:id +reconstruction
import record +image w/lease:id ?w/usage:texture-use-set ?w/size:size
write-version record w/expected-revision:revision w/next-revision:revision
patch record +resource-id +write-version w/generation:positive w/data:blob +patch-kind
patch-kind switch w/kind buffer:patch-buffer texture:patch-image
patch-buffer record w/offset:pair
patch-image record w/mip:u32 w/origin:origin3 w/extent:extent3 w/layout:layout ?w/aspect:aspect
release record +resource-id +replacement
layout record bytes-per-row:positive rows-per-image:positive ?offset:pair
program record w/id:id w/digest:hex32 w/wgsl:wgsl w/bindings:declarations w/vertex:vertex-layouts
declarations vector 0 256 declaration
declaration binding uniform-opts uniform-opts uniform-opts sampler-opts texture-opts storage-opts empty
uniform-opts record ?dynamic?:bool ?min-size:size
sampler-opts record kind:sampler-kind
texture-opts record sample:sample-type dim:dimension ?multisampled?:bool
storage-opts record access:access format:format dim:dimension
empty record
vertex-layouts vector 0 16 vertex
vertex record stride:positive step:step-mode attrs:attrs
attrs vector 0 32 attr
attr tuple u32 u32 vertex-format
pass record w/steps:steps w/uploads:uploads w/present?:bool ?w/attempt:id ?w/surface:surface-ref
surface-ref record slot:keyword generation:positive
steps vector 0 4096 step
uploads vector 0 4096 upload
upload record resource:id generation:positive data:blob +write-version +slice +image-ref ?layout:layout
step switch kind render:render compute:compute copy:copy
render record colors:colors ops:draws ?depth-stencil:depth-attachment
compute record ops:dispatches
copy record op:copy-op source:ref destination:ref ?extent:extent3 ?layout:layout ?size:size
colors vector 0 8 color
color record target:target load:load store:store ?clear:float4 ?resolve:resolve
resolve choice nil:nil-value kw:surface-target map:ref
nil-value literal nil
target choice kw:surface-target map:ref
surface-target literal surface
depth-attachment record target:ref ?depth-load:load ?depth-store:store ?depth-clear:float ?depth-read-only?:bool ?stencil-load:load ?stencil-store:store ?stencil-clear:u32 ?stencil-read-only?:bool
refs record resource:id generation:positive +ref-version +slice
ref record +refs +image-ref
ref-version choice +w/next-revision:write-version -w/next-revision:read-version
read-version record revision:revision
slice record ?offset:pair ?size:size
image-ref record ?mip:u32 ?mips:positive ?layer:u32 ?layers:positive ?origin:origin3 ?extent:extent3 ?dimension:dimension ?format:format ?aspect:aspect
index-ref record +refs +image-ref-with-index-format
image-ref-with-index-format record ?mip:u32 ?mips:positive ?layer:u32 ?layers:positive ?origin:origin3 ?extent:extent3 ?dimension:dimension ?format:index-format ?aspect:aspect
bind-ref record +ref ?dynamic-offset:u32
draws vector 0 65536 render-op
dispatches vector 0 65536 compute-op
common-op record program:id ?bind:bindings ?constants:constants ?specialization-digest:hex32
render-op record +common-op entry:render-entry draw:draw w/stencil-reference:u32 ?state:pipeline ?vertices:vertices ?index:index-ref ?viewport:float6 ?scissor:rect ?blend-constant:float4
compute-op record +common-op entry:entry dispatch:extent3
render-entry record vertex:entry ?fragment:entry
vertices dict 0 256 u32 ref
bindings dict 0 256 slot binding-value
binding-value choice +sampler:sampler-ref -sampler:bind-ref
sampler-ref record sampler:sampler
sampler record ?address:address ?address-u:address ?address-v:address ?address-w:address ?min:filter ?mag:filter ?mipmap:filter ?lod-min:float ?lod-max:float ?compare:compare
constants dict 0 256 entry constant
constant switch type bool:const-bool f32:const-f32 f16:const-f16 i32:const-i32 u32:const-u32
const-bool record value:bool
const-f32 record value:float
const-f16 record value:half-range
const-i32 record value:i32
const-u32 record value:u32
draw record count:u32 ?indexed?:bool ?instances:u32 ?first:u32 ?first-instance:u32 ?base-vertex:i32
pipeline record ?topology:topology ?cull:cull ?front-face:front ?strip-index-format:index-format ?targets:target-states ?depth-stencil:depth-state ?multisample:multisample
target-states vector 0 8 target-state
target-state record format:format ?write-mask:write-mask-set ?blend:blend
blend record color:blend-part alpha:blend-part
blend-part record operation:blend-op src-factor:factor dst-factor:factor
depth-state record format:format ?compare:compare ?write?:bool ?bias:float ?bias-slope-scale:float ?bias-clamp:float ?stencil-front:stencil-face ?stencil-back:stencil-face ?stencil-read-mask:u32 ?stencil-write-mask:u32
stencil-face record compare:compare fail:stencil-op depth-fail:stencil-op pass:stencil-op
multisample record count:samples ?mask:u32 ?alpha-to-coverage?:bool
readback record w/source:readback-ref ?w/format:readback-format
readback-ref record +ref ?rect:rect
surface record w/slot:keyword w/generation:positive +surface-action
surface-action switch w/action configure:configure detach:empty
configure record w/extent:extent2 w/format:format w/alpha:alpha w/transfer:transfer
id choice kw:keyword str:id-text vec:id-vector
id-vector vector 1 16 id-element
id-element choice kw:keyword str:name-text num:u32
id-text text 1 256
entry text 1 256
name-text text 0 1048576
wgsl text 1 1048576
size choice num:u32 vec:pair
slot tuple u32 u32
origin3 tuple u32 u32 u32
extent2 tuple positive positive
extent3 tuple positive positive positive
rect tuple u32 u32 u32 u32
float4 tuple float float float float
float6 tuple float float float float float float
format enum rgba8unorm bgra8unorm rgba8unorm-srgb bgra8unorm-srgb rgba16float r8unorm rg8unorm r16uint r32uint depth24plus-stencil8 depth32float bc1-rgba-unorm bc3-rgba-unorm
readback-format enum rgba8unorm bgra8unorm r32uint rgba16float
vertex-format enum float32 float32x2 float32x3 float32x4 uint32 uint32x2 uint32x4 unorm8x4 uint16x4 sint32
buffer-use enum copy-src copy-dst index vertex uniform storage map-read
texture-use enum copy-src copy-dst sampled storage-binding render-attachment
visibility enum vertex fragment compute
write-mask enum red green blue alpha
dimension enum 2d 2d-array cube cube-array
aspect enum all depth-only stencil-only
address enum clamp-to-edge repeat mirror-repeat
filter enum nearest linear
compare enum never less equal less-equal greater not-equal greater-equal always
binding-kind enum uniform storage read-only-storage sampler texture storage-texture external
sampler-kind enum filtering non-filtering comparison
sample-type enum float unfilterable-float depth sint uint
access enum write-only read-only read-write
step-mode enum vertex instance
topology enum triangle-list triangle-strip line-list line-strip point-list
index-format enum uint16 uint32
front enum ccw cw
cull enum none front back
blend-op enum add subtract reverse-subtract min max
factor enum zero one src one-minus-src src-alpha one-minus-src-alpha dst one-minus-dst dst-alpha one-minus-dst-alpha src-alpha-saturated
stencil-op enum keep zero replace invert increment-clamp decrement-clamp increment-wrap decrement-wrap
load enum load clear
store enum store discard
alpha enum opaque premultiplied
transfer enum srgb linear
samples enum #1 #4
copy-op enum buffer-to-buffer buffer-to-texture texture-to-buffer texture-to-texture
buffer-use-set set buffer-use
texture-use-set set texture-use
format-set set format
visibility-set set visibility
write-mask-set set write-mask
")
