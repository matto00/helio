import { SIZES, registerC8Sweep, registerMaximalSweep } from "./support/hel1582Phone";
import { cells } from "./support/nightly";

// HEL-1582: the MAXIMAL sweep at 375px, the only sweep pull requests run at this width (HEL-2299); the body lives in
// `support/hel1582Phone.ts`, shared with the 390 and 768 files through `registerHeavySweeps`. It is the only MAXIMAL
// sweep that runs in PR CI (390 and 768 are gated behind HELIO_E2E_SLOW=1, owner ruling), in light only there.
const size375 = SIZES.find((size) => size.width === 375)!;
registerMaximalSweep(size375);
// The C8 sweep at 375 is nightly only (HEL-2306).
// sweep: the narrowest phone, nightly
for (const size of cells([], [size375])) registerC8Sweep(size);
