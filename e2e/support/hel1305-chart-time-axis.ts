import { appendFileSync, mkdirSync } from "node:fs";
import { dirname } from "node:path";
import { expect, type APIRequestContext, type Locator } from "@playwright/test";

export const CSRF = { "X-Helio-Requested-With": "1" };
const IDS_FILE = process.env.HEL1305_IDS_FILE;

export function recordId(kind: string, id: string) {
  console.log(`[HEL-1305 e2e] created ${kind} ${id}`);
  if (!IDS_FILE) return;
  mkdirSync(dirname(IDS_FILE), { recursive: true });
  appendFileSync(IDS_FILE, `${kind} ${id}\n`);
}

export async function postJson<T>(
  request: APIRequestContext,
  url: string,
  data: unknown,
  status: number,
): Promise<T> {
  const res = await request.post(url, { data, headers: CSRF });
  expect(res.status(), `${url}: ${await res.text()}`).toBe(status);
  return (await res.json()) as T;
}

export async function deleteExact(request: APIRequestContext, url: string) {
  for (let attempt = 0; attempt < 8; attempt++) {
    const res = await request.delete(url, { headers: CSRF });
    if (res.status() !== 429) {
      console.log(`[HEL-1305 e2e] DELETE ${url} -> ${res.status()}`);
      return;
    }
    await new Promise((r) => setTimeout(r, 11_000));
  }
}

type SeriesOpt = { id?: string; name?: string; type?: string; stack?: string; data?: unknown[] };
type EchartsInstance = {
  getOption(): {
    series?: SeriesOpt[];
    xAxis?: Array<{ type?: string }>;
    useUTC?: boolean;
  };
  convertToPixel(finder: unknown, value: unknown): number[];
  dispatchAction(action: Record<string, unknown>): void;
  getModel(): {
    getSeriesByIndex(i: number): { getData(): { getLayout(key: string): number[] } };
  };
};

/** Runs `fn` against the ECharts instance of the first canvas inside `card`. */
export async function withChart<T, A = undefined>(
  card: Locator,
  fn: (chart: EchartsInstance, canvas: HTMLCanvasElement, arg: A) => T,
  arg?: A,
): Promise<T> {
  return card
    .locator("canvas")
    .first()
    .evaluate(
      (canvas, [src, argument]) => {
        type Fiber = { stateNode?: { getEchartsInstance?: () => unknown } | null; return?: Fiber };
        let host: Element | null = canvas;
        while (host) {
          const key = Object.keys(host).find((k) => k.startsWith("__reactFiber$"));
          let f: Fiber | null | undefined = key
            ? (host as unknown as Record<string, Fiber>)[key]
            : null;
          while (f) {
            if (f.stateNode && typeof f.stateNode.getEchartsInstance === "function") {
              return new Function("chart", "canvas", "arg", `return (${src})(chart, canvas, arg)`)(
                f.stateNode.getEchartsInstance(),
                canvas,
                argument,
              );
            }
            f = f.return;
          }
          host = host.parentElement;
        }
        return null;
      },
      [fn.toString(), arg] as const,
    ) as Promise<T>;
}

export async function expectRendered(card: Locator) {
  await expect(card.locator("canvas").first()).toBeVisible({ timeout: 15_000 });
  await expect
    .poll(
      async () =>
        withChart(card, (chart) => (chart.getOption().series ?? []).length)
          .then((n) => n ?? 0)
          .catch(() => 0),
      { timeout: 15_000 },
    )
    .toBeGreaterThan(0);
}
