import { describe, expect, it } from "vitest";
import { byMostUsed, usageText } from "./usage";

const usage = (id: string, runs: number) => [id, { template_id: id, runs, failed: 0, people: 1 }] as const;

describe("byMostUsed", () => {
  it("puts the most used first and keeps the app's order for ties and unknowns", () => {
    const list = [{ id: "a" }, { id: "b" }, { id: "c" }, { id: "d" }];
    const sorted = byMostUsed(list, new Map([usage("b", 2), usage("c", 9), usage("d", 2)]));
    expect(sorted.map((t) => t.id)).toEqual(["c", "b", "d", "a"]);
    expect(list.map((t) => t.id)).toEqual(["a", "b", "c", "d"]);
  });
});

describe("usageText", () => {
  it("handles none, one and many", () => {
    expect(usageText({ runs: 0, people: 0 })).toBe("No uses");
    expect(usageText({ runs: 1, people: 1 })).toBe("1 use by 1 person");
    expect(usageText({ runs: 12, people: 5 })).toBe("12 uses by 5 people");
  });
});
