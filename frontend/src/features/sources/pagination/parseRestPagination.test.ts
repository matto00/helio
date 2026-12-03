// HEL-1907 D8: `parseRestPagination` is the inverse of `buildRestPagination`, so the edit form can prefill a stored
// pagination block and send it back unchanged. Round trip for every style, with and without `maxRequests`.

import {
  buildRestPagination,
  EMPTY_REST_PAGINATION_STATE,
  parseRestPagination,
  validateRestPagination,
  type RestPaginationBody,
} from "./restPagination";

const BODIES: Array<[string, RestPaginationBody]> = [
  ["link", { style: "link" }],
  ["link with maxRequests", { style: "link", maxRequests: 5 }],
  ["next_url", { style: "next_url", nextUrlPath: "paging.next" }],
  [
    "next_url with maxRequests",
    { style: "next_url", nextUrlPath: "paging.next", maxRequests: 100 },
  ],
  ["cursor", { style: "cursor", cursorPath: "meta.next", cursorParam: "after" }],
  [
    "cursor with maxRequests",
    { style: "cursor", cursorPath: "meta.next", cursorParam: "after", maxRequests: 3 },
  ],
  ["page minimal", { style: "page" }],
  [
    "page full",
    {
      style: "page",
      pageParam: "p",
      startPage: 0,
      pageSizeParam: "per_page",
      pageSize: 50,
      maxRequests: 7,
    },
  ],
  ["offset", { style: "offset", limit: 100 }],
  [
    "offset full",
    { style: "offset", limit: 100, offsetParam: "o", limitParam: "l", maxRequests: 2 },
  ],
];

describe("parseRestPagination", () => {
  it.each(BODIES)("round-trips %s to an equal body", (_name, body) => {
    const state = parseRestPagination(body);
    expect(validateRestPagination(state)).toEqual({});
    expect(buildRestPagination(state)).toEqual(body);
  });

  it("returns the empty state for no pagination", () => {
    expect(parseRestPagination(undefined)).toEqual(EMPTY_REST_PAGINATION_STATE);
    expect(parseRestPagination(null)).toEqual(EMPTY_REST_PAGINATION_STATE);
  });

  it("holds values as the text the form shows", () => {
    expect(parseRestPagination({ style: "offset", limit: 100, maxRequests: 2 })).toEqual({
      style: "offset",
      values: { limit: "100", maxRequests: "2" },
    });
  });
});
