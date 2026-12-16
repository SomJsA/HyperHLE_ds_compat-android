# Guarded host skinning

R8.2.float requests guarded host mode at game start on Android ARM64. The runtime alone defaults to off. Use the existing diagnostic_env launch option with `TOUCHHLE_DS_SKIN_MATH=off` to run the original routines without hooks. A fresh process can select `TOUCHHLE_DS_SKIN_MATH=shadow` to compare against the original routines or `TOUCHHLE_DS_SKIN_MATH=host` to test acceleration. Unknown values leave the hooks off. The code checks the game identifier, the two 1.3.34 function fingerprints and the shared array accessor before arming either hook. All changes stay in process memory.

## What the counters mean

Position and normal calculations each need 64 successful original comparisons. Each comparison checks every output byte and the guest FPSCR. After 255 successful host writes for one function its next eligible call must compare again. A forced fallback or unsupported input leaves this comparison pending. Any discrepancy keeps the original output and disables host replacement for the process. `TOUCHHLE_DS_SKIN_MATH_FORCE_FALLBACK_EVERY=17` can exercise the original path during diagnosis.

Inputs are bounded byte views, used synchronously on the owning thread. Palette indices are checked before native memory access. Padded normal arrays with a nonzero first vertex, aliased destinations, unsupported inputs and exceptional results use the original routine. The separate output buffer can be reused. A complete, revalidated destination is required for a write. The final return uses the original LR and preserves SP and callee-saved registers.

The kernel preserves the host floating-point environment, uses separate multiply and add operations, and propagates guest inexact status (IXC). The remaining exceptional conditions force fallback. The original comparisons check the complete resulting FPSCR including preexisting flags.

## Verification

Run `python3 tools/tests/check_skin_vectors.py` on Apple Silicon or Linux x86-64 to exercise the checked kernel, bounds and policy without game data. This is a component check. It does not execute the original game, test a physical phone or measure frame rate.

In each on-device trial, use the same build, save, route and graphics settings. Confirm both entries have enough real comparisons, `mismatches=[0, 0]`, and host calls for each eligible function before using timing results. Verify the fallback counts with forced fallback in a separate process. Keep frame dumps and additional tracing off during timing. Compare baseline and candidate in alternating order and record frame intervals, temperature, graphics, movement, scene transitions and audio. Capture and handler times include dispatch and scheduling. They cannot be added to other nested measurements.

## Android-specific checks

`TOUCHHLE_DS_NATIVE_MATH_PROFILE=1` optionally fingerprints and times six unchanged native math routines: bone transforms, ES1/ES11 software normal/position ranges and TransformVector. Their first ARM PUSH is replayed with the original stack layout and host return trampoline; stack restoration is asserted. Two-register and five-register variants are tested. The Transform::Get routine does not have this prologue and is intentionally unhooked. Profile rows are inclusive: never add parent and child or call them CPU-exclusive time. Ordinary launches do not arm these hooks.

The earlier AndroidSkinMathBench exercises the legacy packed kernel. Retain it as a reference when comparing the new checked strided path. The final Android trial still needs the installed ARM64 candidate. Do not use a desktop timing result as a phone measurement.
