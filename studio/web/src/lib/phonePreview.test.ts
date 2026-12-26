import { expect, it } from "vitest";
import type { TemplatePublic } from "../api/types";
import { categoryOf, tileColumns, trendingOf } from "./phonePreview";

const t = (slug: string, tags: string[] = [], category = "") => ({ slug, tags, category }) as TemplatePublic;
const slugs = (list: TemplatePublic[]) => list.map((x) => x.slug);

it("puts up to five styles tagged trending on top, else the first one", () => {
  expect(slugs(trendingOf([t("a"), t("b", ["trending"]), t("c", ["trending"])]))).toEqual(["b", "c"]);
  expect(trendingOf(Array.from({ length: 7 }, (_, i) => t(`${i}`, ["trending"])))).toHaveLength(5);
  expect(slugs(trendingOf([t("a"), t("b")]))).toEqual(["a"]);
  expect(trendingOf([])).toEqual([]);
});

it("lists styles without a category under More", () => {
  expect(categoryOf(t("a", [], "Festive"))).toBe("Festive");
  expect(categoryOf(t("a"))).toBe("More");
});

it("fills the shorter column next", () => {
  const [left, right] = tileColumns(["a", "b", "c", "d"].map((s) => t(s)));
  expect(left.map((x) => x.template.slug)).toEqual(["a", "d"]);
  expect(right.map((x) => x.template.slug)).toEqual(["b", "c"]);
});
