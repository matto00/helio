/**
 * Root of the `HelioApi` class chain (HEL-1945): holds the HTTP client every method in the
 * `helioApi/*.ts` segments uses. `helioApi.ts` composes the chain into `HelioApi`.
 */

import type { HelioHttpClient } from "../httpClient.js";

export class HelioApiBase {
  constructor(protected readonly http: HelioHttpClient) {}
}
