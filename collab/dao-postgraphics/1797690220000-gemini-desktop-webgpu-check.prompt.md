# Gemini Desktop brief — WebGPU ground-truth check of the D2 browser seam (paste into Gemini, Neon model)

You are reviewing a ClojureScript browser seam's assumed semantics against the ACTUAL WebGPU specification (W3C/CG, w3.org/TR/webgpu). Use web research for every claim; cite spec sections/URLs. Do not rely on general familiarity — quote the spec.

## What the seam does (our contract)
1. Inside one JS task (the rAF callback): getCurrentTexture() → encode pass → queue.submit → context.present(); the acquired texture must stay valid across that synchronous span.
2. queue.submit is NOT synchronous validation: bad pipelines/shaders surface LATER (error scope / device-lost), never at the submit call. Our design models this with a provisional `:dispatched` fact before the settled `:execution-failed`/`:validation-failed`/`:submitted` outcomes.
3. Presentation backpressure: after N unclosed frames Chrome may drop presents (outdated generation); we model a swapchain credit, returning `full` on append when exhausted, and recovery by re-configure on generation change.
4. Device loss: we freeze dependent work on `:lost`, isolate the epoch, and rebuild from retained sources on the next ready; no automatic resubmit.

## Questions — answer each with spec evidence
Q1. Is the same-task acquire/encode/submit/present pattern REQUIRED for correctness of getCurrentTexture lifetime, or merely sufficient? What exactly does the spec say about the texture's lifetime vs task boundaries (auto-clear on next access? "out-of-date" semantics for the canvas texture)? Would presenting from a different task than acquisition be spec-legal?
Q2. Confirm the validation timing model: when are errors from submit-detached pipelines surfaced? Is `:dispatched → later validation-failed` a sound model of Chrome's actual error reporting for device errors (vs immediate exceptions)? Cite the error scope / device error sections.
Q3. Swapchain behavior when presents arrive faster than compositor consumption: what does the spec guarantee about dropped presentations / the "no pending image" case? Is a finite credit + `full` backpressure signal a faithful abstraction? What is Chrome's actual ANGLE/swapchain depth in practice (cite Chromium docs/bugs if the spec is silent)?
Q4. device-lost semantics: what does the spec require the implementation to do with in-flight buffers/operations (notably mapAsync promise settlement) and what MUST a client not assume? Does "freeze, never auto-resubmit, rebuild" conform or over-constrain?
Q5. Anything in items 1–4 where the CURRENT spec (2025-2026 revisions) differs from older widely-known behavior, that a browser terminal implementer should know?

## Output format
Q1–Q5, each: VERDICT (CONFORMS / CONFORMS-WITH-CAVEAT / DIVERGES), ≤3-line reasoning, spec quotes with URLs. End with a 3-line overall summary for an engineering lead. No recommendations beyond conformance.
