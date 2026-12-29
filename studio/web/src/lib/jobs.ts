import type { Job, PriceList } from "../api/types";
import { priceOf } from "./cost";

/** Who started a job: a user's name, or "App: <name> (device …)" for jobs from an app key. */
export function jobOrigin(job: Job): string {
  if (job.created_by) return job.created_by.name;
  if (job.app) {
    const d = job.app.device_id;
    const device = d ? ` (device ${d.slice(0, 12)}${d.length > 12 ? "…" : ""})` : "";
    return `App: ${job.app.name}${device}`;
  }
  return "—";
}

export type JobPerformance = {
  queueMs: number | null;
  genMs: number | null;
  totalMs: number | null;
  estimatedCostUsd: number | null;
};

function diffMs(from: string | null | undefined, to: string | null | undefined): number | null {
  if (!from || !to) return null;
  const a = Date.parse(from);
  const b = Date.parse(to);
  if (!Number.isFinite(a) || !Number.isFinite(b)) return null;
  return Math.max(0, b - a);
}

/** Timing breakdown and estimated provider cost for a single generation job. */
export function jobPerformance(job: Job, prices?: PriceList): JobPerformance {
  const queueMs = diffMs(job.created_at, job.started_at);
  const genMs = diffMs(job.started_at, job.finished_at);
  const totalMs = diffMs(job.created_at, job.finished_at);

  let estimatedCostUsd: number | null = null;
  if (prices) {
    const price = priceOf(prices, job.provider, job.model);
    if (price) {
      if (price.unit === "second") {
        const assetSecs = job.assets.reduce((acc, a) => acc + (a.duration_seconds ?? 0), 0);
        const reqSecs = Number(job.request?.duration_seconds);
        const secs = assetSecs > 0 ? assetSecs : Number.isFinite(reqSecs) && reqSecs > 0 ? reqSecs : 0;
        if (secs > 0) estimatedCostUsd = price.usd * secs;
      } else {
        const count = Math.max(1, job.assets.length || Number(job.request?.n) || 1);
        estimatedCostUsd = price.usd * count;
      }
    }
  }

  return { queueMs, genMs, totalMs, estimatedCostUsd };
}
