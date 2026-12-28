import { SIZES, registerMaximalSweep } from "./support/hel1582Phone";

// HEL-1582: the MAXIMAL sweep at 375px, the only sweep left at this width (HEL-2299); the body lives in
// `support/hel1582Phone.ts`, shared with the 390 and 768 files through `registerHeavySweeps`. It is the only MAXIMAL
// sweep that runs in PR CI (390 and 768 are gated behind HELIO_E2E_SLOW=1, owner ruling), in light only there.
registerMaximalSweep(SIZES.find((size) => size.width === 375)!);
