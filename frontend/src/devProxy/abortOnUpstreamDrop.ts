import type { ProxyOptions } from "vite";

/**
 * HEL-1643: Vite's dev (and `vite preview`) proxy pipes the upstream response into the browser's
 * response but installs no `close`/`error` handler on the upstream response. When the backend
 * resets or FIN-closes a streamed (SSE) response after its headers were sent, the browser-side
 * response is therefore never ended or destroyed: the client's reader hangs forever, with no end and
 * no error, so a retrying client such as the run-events fanout never learns the stream died.
 *
 * This `configure` hook destroys the browser-side response when the upstream response closes
 * incomplete, turning the silent hang into the network error every stream reader already treats as
 * a drop. A response that completed normally is left alone.
 */
export const abortOnUpstreamDrop: NonNullable<ProxyOptions["configure"]> = (proxy) => {
  proxy.on("proxyRes", (proxyRes, _req, res) => {
    proxyRes.on("close", () => {
      if (!proxyRes.complete) res.destroy();
    });
  });
};
