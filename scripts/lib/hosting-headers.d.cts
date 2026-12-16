export interface HeaderRule {
  source?: string;
  regex?: string;
  headers: { key: string; value: string }[];
}
export function headerRuleMatches(rule: { source?: string; regex?: string }, path: string): boolean;
export function effectiveHeaders(
  hosting: { headers: HeaderRule[] },
  path: string,
): Record<string, string>;
