import { describe, expect, it } from "vitest";
import type { Job, PriceList } from "../api/types";
import { formatDuration } from "./format";
import { jobOrigin, jobPerformance } from "./jobs";

describe("jobOrigin", () => {
  it("names the user, or the app and device", () => {
    expect(jobOrigin({ created_by: { id: "1", name: "Ann" }, app: null } as Job)).toBe("Ann");
    expect(
      jobOrigin({ created_by: null, app: { id: "a", slug: "s", name: "Android", device_id: "install-1234567890abc" } } as Job),
    ).toBe("App: Android (device install-1234…)");
    expect(jobOrigin({ created_by: null, app: { id: "a", slug: "s", name: "Android", device_id: null } } as Job)).toBe(
      "App: Android",
    );
  });
});

describe("formatDuration", () => {
  it("formats milliseconds, seconds, minutes, and empty values", () => {
    expect(formatDuration(null)).toBe("—");
    expect(formatDuration(-5)).toBe("—");
    expect(formatDuration(420)).toBe("420ms");
    expect(formatDuration(14230)).toBe("14.2s");
    expect(formatDuration(72000)).toBe("1m 12s");
  });
});

describe("jobPerformance", () => {
  const prices = {
    credit_usd: 0.01,
    models: [
      { provider: "gemini", model: "gemini-nano-banana-3", unit: "image", usd: 0.039 },
      { provider: "fal", model: "kling-v2", unit: "second", usd: 0.07 },
    ],
  } as PriceList;

  it("computes queue, generation, total duration, and image cost", () => {
    const job = {
      provider: "gemini",
      model: "gemini-nano-banana-3",
      created_at: "2026-12-29T10:00:00.000Z",
      started_at: "2026-12-29T10:00:00.600Z",
      finished_at: "2026-12-29T10:00:16.800Z",
      assets: [{ id: "a1", mime_type: "image/jpeg" }],
      request: {},
    } as unknown as Job;
    expect(jobPerformance(job, prices)).toEqual({
      queueMs: 600,
      genMs: 16200,
      totalMs: 16800,
      estimatedCostUsd: 0.039,
    });
  });

  it("computes video cost from duration and handles running jobs with null finished_at", () => {
    const job = {
      provider: "fal",
      model: "kling-v2",
      created_at: "2026-12-29T10:00:00.000Z",
      started_at: "2026-12-29T10:00:02.000Z",
      finished_at: null,
      assets: [],
      request: { duration_seconds: 5 },
    } as unknown as Job;
    const perf = jobPerformance(job, prices);
    expect(perf.queueMs).toBe(2000);
    expect(perf.genMs).toBeNull();
    expect(perf.totalMs).toBeNull();
    expect(perf.estimatedCostUsd).toBeCloseTo(0.35);
  });

  it("returns null cost when model price is missing", () => {
    const job = {
      provider: "unknown",
      model: "custom",
      created_at: "2026-12-29T10:00:00.000Z",
      started_at: null,
      finished_at: null,
      assets: [],
      request: {},
    } as unknown as Job;
    expect(jobPerformance(job, prices)).toEqual({
      queueMs: null,
      genMs: null,
      totalMs: null,
      estimatedCostUsd: null,
    });
  });
});
