import { describe, expect, it } from "vitest";
import { extractFilterOptions, filterTemplates, UNCATEGORIZED } from "./AppTemplatesPage";

const editorItems = [
  {
    id: "1",
    title: "Himalayan Sunrise",
    slug: "himalayan-suv-2027",
    status: "active",
    current: { category: "New Year", tags: ["trending", "new"] },
  },
  {
    id: "2",
    title: "Paris Eiffel Tower",
    slug: "paris-eiffel",
    status: "active",
    current: { category: "Travel", tags: ["new"] },
  },
  {
    id: "3",
    title: "Private Jet 2027",
    slug: "private-jet-2027",
    status: "draft",
    current: { category: "Editorial", tags: ["trending"] },
  },
  {
    id: "4",
    title: "Legacy Look",
    slug: "legacy-look",
    status: "draft",
    current: { category: "", tags: [] },
  },
];

const publicItems = [
  { id: "a", title: "Sunset Yacht", slug: "sunset-yacht-2027", category: "New Year", tags: ["trending", "new"] },
  { id: "b", title: "Tokyo Night", slug: "tokyo-shibuya", category: "Travel", tags: ["city"] },
  { id: "c", title: "Uncategorized Style", slug: "bare-style", category: "", tags: [] },
];

describe("extractFilterOptions", () => {
  it("builds sorted category and tag lists with counts and uncategorized option", () => {
    const opts = extractFilterOptions(editorItems);
    expect(opts.categories).toEqual([
      { value: "all", label: "All categories" },
      { value: "Editorial", label: "Editorial (1)" },
      { value: "New Year", label: "New Year (1)" },
      { value: "Travel", label: "Travel (1)" },
      { value: UNCATEGORIZED, label: "Uncategorized (1)" },
    ]);
    expect(opts.tags).toEqual([
      { value: "all", label: "All tags" },
      { value: "new", label: "new (2)" },
      { value: "trending", label: "trending (2)" },
    ]);
  });

  it("omits Uncategorized when every template has a category", () => {
    const opts = extractFilterOptions(editorItems.slice(0, 3));
    expect(opts.categories.some((c) => c.value === UNCATEGORIZED)).toBe(false);
  });

  it("supports TemplatePublic shape", () => {
    const opts = extractFilterOptions(publicItems);
    expect(opts.categories).toEqual([
      { value: "all", label: "All categories" },
      { value: "New Year", label: "New Year (1)" },
      { value: "Travel", label: "Travel (1)" },
      { value: UNCATEGORIZED, label: "Uncategorized (1)" },
    ]);
    expect(opts.tags.map((t) => t.value)).toEqual(["all", "city", "new", "trending"]);
  });
});

describe("filterTemplates", () => {
  it("returns all items when no filter is active", () => {
    expect(filterTemplates(editorItems, { category: "all", tag: "all", status: "all", query: "" })).toHaveLength(4);
  });

  it("filters by category and uncategorized", () => {
    expect(
      filterTemplates(editorItems, { category: "Travel", tag: "all", status: "all", query: "" }).map((t) => t.slug),
    ).toEqual(["paris-eiffel"]);
    expect(
      filterTemplates(editorItems, { category: UNCATEGORIZED, tag: "all", status: "all", query: "" }).map((t) => t.slug),
    ).toEqual(["legacy-look"]);
  });

  it("filters by tag", () => {
    expect(
      filterTemplates(editorItems, { category: "all", tag: "trending", status: "all", query: "" }).map((t) => t.slug),
    ).toEqual(["himalayan-suv-2027", "private-jet-2027"]);
  });

  it("filters by status", () => {
    expect(
      filterTemplates(editorItems, { category: "all", tag: "all", status: "draft", query: "" }).map((t) => t.slug),
    ).toEqual(["private-jet-2027", "legacy-look"]);
  });

  it("filters by search query across title, slug, category, and tags case-insensitively", () => {
    expect(
      filterTemplates(editorItems, { category: "all", tag: "all", status: "all", query: "EIFFEL" }).map((t) => t.slug),
    ).toEqual(["paris-eiffel"]);
    expect(
      filterTemplates(editorItems, { category: "all", tag: "all", status: "all", query: "suv-2027" }).map((t) => t.slug),
    ).toEqual(["himalayan-suv-2027"]);
    expect(
      filterTemplates(editorItems, { category: "all", tag: "all", status: "all", query: "editorial" }).map((t) => t.slug),
    ).toEqual(["private-jet-2027"]);
    expect(
      filterTemplates(publicItems, { category: "all", tag: "all", query: "city" }).map((t) => t.slug),
    ).toEqual(["tokyo-shibuya"]);
  });

  it("combines category, tag, status, and search filters", () => {
    expect(
      filterTemplates(editorItems, { category: "New Year", tag: "trending", status: "active", query: "himalayan" }).map(
        (t) => t.slug,
      ),
    ).toEqual(["himalayan-suv-2027"]);
    expect(
      filterTemplates(editorItems, { category: "New Year", tag: "trending", status: "draft", query: "" }),
    ).toEqual([]);
  });
});
