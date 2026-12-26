import type { TemplateUsage } from "../api/types";

export const USAGE_PERIODS = [
  { value: "7", label: "Last 7 days" },
  { value: "30", label: "Last 30 days" },
  { value: "all", label: "All time" },
];

/** Most used first; equal counts keep the order they came in. */
export function byMostUsed<T extends { id: string }>(list: T[], usage: Map<string, TemplateUsage>): T[] {
  const runs = (t: T) => usage.get(t.id)?.runs ?? 0;
  return [...list].sort((a, b) => runs(b) - runs(a));
}

/** "1 use by 1 person", "12 uses by 5 people", "No uses". */
export function usageText(u: Pick<TemplateUsage, "runs" | "people">): string {
  if (u.runs === 0) return "No uses";
  const uses = `${u.runs.toLocaleString()} ${u.runs === 1 ? "use" : "uses"}`;
  return `${uses} by ${u.people.toLocaleString()} ${u.people === 1 ? "person" : "people"}`;
}
