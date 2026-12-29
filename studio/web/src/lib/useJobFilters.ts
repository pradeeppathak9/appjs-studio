import { useSearchParams } from "react-router";
import type { JobStatus } from "../api/types";

export const JOB_STATUSES = ["queued", "running", "succeeded", "failed"] as const satisfies readonly JobStatus[];
const SCOPES = ["mine", "everyone"] as const;
const SOURCES = ["any", "console", "app"] as const;

export interface JobFilters {
  status?: JobStatus;
  template?: string;
  scope: (typeof SCOPES)[number];
  source: (typeof SOURCES)[number];
  app_user_id?: string;
  user_name?: string;
}

function oneOf<T extends string>(allowed: readonly T[], value: string | null): T | undefined {
  return allowed.find((a) => a === value);
}

/** Job list filters live in the URL, so they survive opening a job and going back. Defaults are left out. */
export function useJobFilters(): [JobFilters, (change: Partial<JobFilters>) => void] {
  const [params, setParams] = useSearchParams();
  const filters: JobFilters = {
    status: oneOf(JOB_STATUSES, params.get("status")),
    template: params.get("template") ?? undefined,
    scope: oneOf(SCOPES, params.get("scope")) ?? "mine",
    source: oneOf(SOURCES, params.get("source")) ?? "any",
    app_user_id: params.get("app_user_id") ?? undefined,
    user_name: params.get("user_name") ?? undefined,
  };
  const change = (next: Partial<JobFilters>) =>
    setParams(
      (p) => {
        for (const [key, value] of Object.entries(next)) {
          if (!value || (key === "scope" && value === "mine") || (key === "source" && value === "any")) p.delete(key);
          else p.set(key, value);
        }
        return p;
      },
      { replace: true, preventScrollReset: true },
    );
  return [filters, change];
}
