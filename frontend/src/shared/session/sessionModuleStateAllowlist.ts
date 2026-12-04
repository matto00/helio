import { MODULE_STATE_NOT_USER_DATA_APP } from "./sessionModuleStateAllowlistApp";
import { MODULE_STATE_NOT_USER_DATA_REST } from "./sessionModuleStateAllowlistRest";

/**
 * HEL-1634 D5 -- the module-level state the sign-out reset deliberately does not touch, with a reason per
 * entry. `sessionResetGuard.test.ts` fails when module-level state exists that is in none of these
 * entries nor registered with `sessionReset.ts`. The storage half lives in `sessionStorageAllowlist.ts`.
 */
/** `file#identifier` module state that holds no user data, each with the reason it is not reset. */
export const MODULE_STATE_NOT_USER_DATA: readonly { id: string; reason: string }[] = [
  ...MODULE_STATE_NOT_USER_DATA_APP,
  ...MODULE_STATE_NOT_USER_DATA_REST,
];
