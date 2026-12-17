export interface HeaderRule {
  source?: string;
  regex?: string;
  headers: { key: string; value: string }[];
}
export function headerRuleMatches(rule: { source?: string; regex?: string }, path: string): boolean;
export interface HtmlInspection {
  scripts: string[];
  handlers: string[];
  javascriptUrls: string[];
  unlisted: string[];
  foreignSources: string[];
  ambiguous: string[];
}
export function inspectHtml(html: string): HtmlInspection;
export function inlineScriptTexts(html: string): string[];
export function effectiveHeaders(
  hosting: { headers: HeaderRule[] },
  path: string,
): Record<string, string>;
export const ALLOWED_ELEMENTS: { html: string[]; svg: string[] };
