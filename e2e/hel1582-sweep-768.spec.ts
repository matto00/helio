import { SIZES, registerHeavySweeps } from "./support/hel1582Phone";

// HEL-1582: the heavy phone sweeps at 768px (the every-step-kind C8 hit-area sweep and the MAXIMAL sweep), one spec file
// per viewport so CI's file-level sharding can place them on different shards. The bodies live in
// `support/hel1582Phone.ts`. Both sweeps at this width are gated behind HELIO_E2E_SLOW=1 (owner rulings: MAXIMAL in
// HEL-1582, the every-kind C8 sweep in HEL-2299); they run in `.github/workflows/e2e-slow.yml` (nightly + dispatch).
registerHeavySweeps(SIZES.find((size) => size.width === 768)!);
