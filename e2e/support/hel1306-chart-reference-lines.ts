import { appendFileSync, mkdirSync } from "node:fs";
import { dirname } from "node:path";
import { expect, type APIRequestContext, type Locator } from "@playwright/test";

export const CSRF = { "X-Helio-Requested-With": "1" };
const IDS_FILE = process.env.HEL1306_IDS_FILE;

export function recordId(kind: string, id: string) {
  console.log(`[HEL-1306 e2e] created ${kind} ${id}`);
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
      console.log(`[HEL-1306 e2e] DELETE ${url} -> ${res.status()}`);
      return;
    }
    await new Promise((r) => setTimeout(r, 11_000));
  }
}

export type Elem = {
  type?: string;
  style?: { stroke?: unknown; fill?: unknown; opacity?: number };
  invisible?: boolean;
};
type EchartsInstance = {
  getOption(): {
    series?: Array<{
      id?: string;
      name?: string;
      type?: string;
      markLine?: { data?: Array<{ lineStyle: { color: string } }> };
      markArea?: { data?: Array<Array<{ itemStyle?: { color: string } }>> };
    }>;
    legend?: Array<{ data?: unknown[] }>;
    tooltip?: Array<{ trigger?: string }>;
  };
  convertToPixel(finder: unknown, value: unknown): number[];
  dispatchAction(action: Record<string, unknown>): void;
  getZr(): { storage: { getDisplayList(update?: boolean): Elem[] } };
  getModel(): {
    getComponent(name: string): { axis: { scale: { getExtent(): [number, number] } } };
    getSeriesByIndex(i: number): {
      getData(): { getItemLayout(i: number): { width?: number } | undefined };
    };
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

export const CASES = [
  { theme: "light", width: 1440 },
  { theme: "dark", width: 1440 },
  { theme: "light", width: 375 },
  { theme: "dark", width: 375 },
] as const;

export const DAYS = ["Mon", "Tue", "Wed", "Thu", "Fri"];
export const rowsRun1 = DAYS.map((d, i) => [d, 12 + i * 7]);
