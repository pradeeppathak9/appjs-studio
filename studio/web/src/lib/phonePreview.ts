import type { TemplatePublic } from "../api/types";

/** What the Android app does with the catalog (restyle: data/Models.kt, ui/screens/HomeScreen.kt). */
const MAX_TRENDING = 5;

export function trendingOf(templates: TemplatePublic[]): TemplatePublic[] {
  const tagged = templates.filter((t) => t.tags.includes("trending")).slice(0, MAX_TRENDING);
  return tagged.length ? tagged : templates.slice(0, 1);
}

export function categoryOf(t: TemplatePublic): string {
  return t.category.trim() || "More";
}

/** Two columns: tall and short tiles alternate, and each tile goes to the shorter column. */
export function tileColumns(templates: TemplatePublic[]): { template: TemplatePublic; aspect: number }[][] {
  const columns: { template: TemplatePublic; aspect: number }[][] = [[], []];
  const heights = [0, 0];
  templates.forEach((template, i) => {
    const aspect = i % 4 === 0 || i % 4 === 3 ? 0.72 : 0.92;
    const c = heights[1] < heights[0] ? 1 : 0;
    columns[c].push({ template, aspect });
    heights[c] += 1 / aspect;
  });
  return columns;
}
