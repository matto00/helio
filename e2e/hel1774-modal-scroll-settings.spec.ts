import { registerModalScrollSuite } from "./support/modalScrollExtent";

// HEL-1774: modal group "settings" of the modal scroll-extent guard (see support/modalScrollExtent.ts). Its own group, so its own user per
// test: opening /settings costs more /api requests than the "shell" group has room for under the guard's budget (HEL-2283).
registerModalScrollSuite("settings", ["mfa-enroll"]);
