// The one place the app leaves for Twitch's consent page. Its own module so tests can replace it (jsdom cannot navigate).

export function redirectToTwitch(url: string): void {
  window.location.assign(url);
}
