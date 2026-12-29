// HEL-2275: the one place the app leaves for a provider's consent page a user wrote the address of.

/** The URL to navigate to, or `null` when it is not an `https` one: nothing else is ever followed. */
export function providerRedirectTarget(url: string): string | null {
  try {
    return new URL(url).protocol === "https:" ? url : null;
  } catch {
    return null;
  }
}
