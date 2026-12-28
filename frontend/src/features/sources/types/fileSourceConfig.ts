// The configs of the file-backed sources. Split from `dataSource.ts`, which re-exports them.

export interface CsvSourceConfig {
  path: string;
}

// HEL-215: plain text / Markdown connector. `sourceUrl` is present only for
// URL-ingested sources (refresh re-fetches); absent for uploads (refresh
// re-reads the stored file).
export interface TextSourceConfig {
  path: string;
  sourceUrl?: string;
}

// HEL-214: PDF connector. Same shape as TextSourceConfig — `sourceUrl` is
// present only for URL-ingested sources (refresh re-fetches); absent for
// uploads (refresh re-reads the stored file).
export interface PdfSourceConfig {
  path: string;
  sourceUrl?: string;
}

// HEL-216: image connector. Config shape is identical to `TextSourceConfig`
// — `sourceUrl` is present only for URL-ingested sources (refresh
// re-fetches); absent for uploads (refresh re-reads the stored file).
export interface ImageSourceConfig {
  path: string;
  sourceUrl?: string;
}
