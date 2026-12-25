import { screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { useHealth } from "../api/queries";
import { renderWithApp } from "../test/render";
import { RunningJobs } from "./ui";

vi.mock("../api/queries", () => ({ useHealth: vi.fn() }));

function health(jobs: Record<string, number>, error: Error | null = null) {
  const data = { status: "ok", db: "ok", workers: [], jobs };
  vi.mocked(useHealth).mockReturnValue({ data, error } as unknown as ReturnType<typeof useHealth>);
}

describe("RunningJobs", () => {
  afterEach(() => vi.mocked(useHealth).mockReset());

  it("shows how many jobs are running, and waiting when there are any", () => {
    health({ running: 2, queued: 3 });
    renderWithApp(<RunningJobs />);
    expect(screen.getByTestId("running-jobs")).toHaveTextContent("2 running · 3 queued");
    expect(screen.getByLabelText("2 jobs running, 3 queued, across all apps")).toBeInTheDocument();
  });

  it("shows zero when nothing is in progress", () => {
    health({ running: 0, queued: 0 });
    renderWithApp(<RunningJobs />);
    expect(screen.getByTestId("running-jobs").textContent).toBe("0 running");
  });

  it("hides the old number once the API stops answering", () => {
    health({ running: 2, queued: 0 }, new Error("down"));
    renderWithApp(<RunningJobs />);
    expect(screen.queryByTestId("running-jobs")).not.toBeInTheDocument();
  });
});
