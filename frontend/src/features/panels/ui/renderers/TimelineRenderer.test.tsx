import { render, screen } from "@testing-library/react";

import { TimelineRenderer } from "./TimelineRenderer";

const FIELD_MAPPING = { time: "when", event: "what" };

const HEADERS = ["when", "what"];
const ROWS = [
  ["06:40", "Air-raid sirens sound"],
  ["06:14", "Missile launch detected"],
  ["09:00", "One confirmed dead"],
];

describe("TimelineRenderer — chronological ordering (HEL-317)", () => {
  it("renders one entry per bound row, each with its own time and event text", () => {
    const { container } = render(
      <TimelineRenderer fieldMapping={FIELD_MAPPING} sort="asc" rawRows={ROWS} headers={HEADERS} />,
    );
    const entries = container.querySelectorAll(".panel-content__timeline-entry");
    expect(entries).toHaveLength(3);
    expect(screen.getByText("Air-raid sirens sound")).toBeInTheDocument();
    expect(screen.getByText("Missile launch detected")).toBeInTheDocument();
    expect(screen.getByText("One confirmed dead")).toBeInTheDocument();
  });

  it("orders entries ascending by the time field by default", () => {
    const { container } = render(
      <TimelineRenderer fieldMapping={FIELD_MAPPING} sort="asc" rawRows={ROWS} headers={HEADERS} />,
    );
    const events = Array.from(container.querySelectorAll(".panel-content__timeline-event")).map(
      (el) => el.textContent,
    );
    expect(events).toEqual([
      "Missile launch detected",
      "Air-raid sirens sound",
      "One confirmed dead",
    ]);
  });

  it("orders entries descending when sort is desc", () => {
    const { container } = render(
      <TimelineRenderer
        fieldMapping={FIELD_MAPPING}
        sort="desc"
        rawRows={ROWS}
        headers={HEADERS}
      />,
    );
    const events = Array.from(container.querySelectorAll(".panel-content__timeline-event")).map(
      (el) => el.textContent,
    );
    expect(events).toEqual([
      "One confirmed dead",
      "Air-raid sirens sound",
      "Missile launch detected",
    ]);
  });

  it("suppresses the trailing connector only on the last (chronologically) entry", () => {
    const { container } = render(
      <TimelineRenderer fieldMapping={FIELD_MAPPING} sort="asc" rawRows={ROWS} headers={HEADERS} />,
    );
    const entries = container.querySelectorAll(".panel-content__timeline-entry");
    expect(entries[0]).not.toHaveClass("panel-content__timeline-entry--last");
    expect(entries[1]).not.toHaveClass("panel-content__timeline-entry--last");
    expect(entries[2]).toHaveClass("panel-content__timeline-entry--last");
  });
});

describe("TimelineRenderer — degradation at the data edges", () => {
  it("shows a No data state when there are zero rows", () => {
    render(
      <TimelineRenderer fieldMapping={FIELD_MAPPING} sort="asc" rawRows={[]} headers={HEADERS} />,
    );
    expect(screen.getByText("No data")).toBeInTheDocument();
  });

  it("renders a single entry without a trailing connector", () => {
    const { container } = render(
      <TimelineRenderer
        fieldMapping={FIELD_MAPPING}
        sort="asc"
        rawRows={[["06:14", "Missile launch detected"]]}
        headers={HEADERS}
      />,
    );
    const entries = container.querySelectorAll(".panel-content__timeline-entry");
    expect(entries).toHaveLength(1);
    expect(entries[0]).toHaveClass("panel-content__timeline-entry--last");
  });

  it("renders a long description without truncating the underlying text (CSS wraps it)", () => {
    const longEvent = "A".repeat(500);
    render(
      <TimelineRenderer
        fieldMapping={FIELD_MAPPING}
        sort="asc"
        rawRows={[["06:14", longEvent]]}
        headers={HEADERS}
      />,
    );
    expect(screen.getByText(longEvent)).toBeInTheDocument();
  });
});

describe("TimelineRenderer -- human dates (chess calendar)", () => {
  const utcDay = (iso: string) =>
    new Intl.DateTimeFormat(undefined, { dateStyle: "medium", timeZone: "UTC" }).format(
      new Date(iso),
    );

  it("shows an ISO midnight timestamp as a medium date, never the raw string", () => {
    const { container } = render(
      <TimelineRenderer
        fieldMapping={FIELD_MAPPING}
        sort="asc"
        rawRows={[["2026-12-05T00:00:00Z", "London Rapidplay"]]}
        headers={HEADERS}
      />,
    );
    const time = container.querySelector(".panel-content__timeline-time");
    expect(time).toHaveTextContent(utcDay("2026-12-05T00:00:00Z"));
    expect(time?.textContent).not.toMatch(/T00:00:00Z/);
  });

  it("keeps the raw value as the machine-readable datetime and leaves non-date times untouched", () => {
    const { container } = render(
      <TimelineRenderer
        fieldMapping={FIELD_MAPPING}
        sort="asc"
        rawRows={[
          ["2026-12-05T00:00:00Z", "dated"],
          ["06:40", "clock"],
        ]}
        headers={HEADERS}
      />,
    );
    const times = container.querySelectorAll(".panel-content__timeline-time");
    const dated = Array.from(times).find((t) => t.getAttribute("datetime"));
    expect(dated?.getAttribute("datetime")).toBe("2026-12-05T00:00:00Z");
    const clock = Array.from(times).find((t) => t.textContent === "06:40");
    expect(clock).toBeDefined();
    expect(clock?.getAttribute("datetime")).toBeNull();
  });
});
