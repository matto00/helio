// The one place the app leaves for Google's consent page. Its own module so tests can replace it (jsdom cannot navigate).

export function redirectToGoogle(url: string): void {
  window.location.assign(url);
}
