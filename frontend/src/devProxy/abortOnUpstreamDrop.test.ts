import { EventEmitter } from "node:events";

import { abortOnUpstreamDrop } from "./abortOnUpstreamDrop";

// A minimal stand-in for http-proxy's server: only `.on("proxyRes", ...)` is used by the hook.
class FakeProxy extends EventEmitter {}

function fakeProxyRes(complete: boolean) {
  const proxyRes = Object.assign(new EventEmitter(), { complete });
  return proxyRes;
}

function setup() {
  const proxy = new FakeProxy();
  abortOnUpstreamDrop(proxy as never, {} as never);
  const res = { destroy: jest.fn() };
  return { proxy, res };
}

describe("abortOnUpstreamDrop (HEL-1643)", () => {
  it("destroys the browser-side response when the upstream closes before the response completed", () => {
    const { proxy, res } = setup();
    const proxyRes = fakeProxyRes(false);
    proxy.emit("proxyRes", proxyRes, {}, res);

    proxyRes.emit("close");

    expect(res.destroy).toHaveBeenCalledTimes(1);
  });

  it("leaves the response alone when the upstream finished normally", () => {
    const { proxy, res } = setup();
    const proxyRes = fakeProxyRes(true);
    proxy.emit("proxyRes", proxyRes, {}, res);

    proxyRes.emit("close");

    expect(res.destroy).not.toHaveBeenCalled();
  });

  it("does nothing until the upstream closes", () => {
    const { proxy, res } = setup();
    proxy.emit("proxyRes", fakeProxyRes(false), {}, res);

    expect(res.destroy).not.toHaveBeenCalled();
  });
});
