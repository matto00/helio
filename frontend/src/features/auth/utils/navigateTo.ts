/** Top-level navigation to `url`. A one-line module so jest can mock it: jsdom makes `window.location` non-configurable. */
export function navigateTo(url: string): void {
  window.location.assign(url);
}
