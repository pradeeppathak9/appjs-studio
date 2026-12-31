import { describe, expect, it } from "vitest";
import { creditPeriod, formatPrice, signed, toMinor, unlimitedText } from "./billing";

describe("billing helpers", () => {
  it("formats minor units", () => {
    expect(formatPrice(19900, "INR")).toBe("₹199");
    expect(formatPrice(149950, "INR")).toBe("₹1,499.50");
    expect(formatPrice(500, "USD")).toContain("5");
  });
  it("parses typed prices to minor units", () => {
    expect(toMinor("199")).toBe(19900);
    expect(toMinor("1,499.5")).toBe(149950);
    expect(toMinor(0.1 + 0.2)).toBe(30);
    expect(toMinor("abc")).toBeNaN();
  });
  it("signs credit changes", () => {
    expect(signed(5)).toBe("+5");
    expect(signed(-2)).toBe("-2");
  });
});

describe("unlimited plans", () => {
  const plan = {
    billing_period: "week" as const,
    unlimited: true,
    unlimited_videos: false,
    window_hours: 3,
    window_limit: 5,
    daily_limit: 10,
  };
  it("says the limits in a few words", () => {
    expect(unlimitedText(plan)).toBe("Unlimited: 5 in 3 h, 10 a day, no videos");
    expect(
      unlimitedText({ ...plan, window_hours: null, window_limit: null, daily_limit: null, unlimited_videos: true }),
    ).toBe("Unlimited");
  });
  it("grants weekly plans' credits each week, all others' each month", () => {
    expect(creditPeriod(plan)).toBe("week");
    expect(creditPeriod({ billing_period: "year" })).toBe("month");
  });
});
