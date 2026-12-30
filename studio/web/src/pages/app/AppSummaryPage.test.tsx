import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { expect, it, vi } from "vitest";
import { useAppSummary } from "../../api/queries";
import type { AppSummary } from "../../api/types";
import { AppContext } from "../../auth/appContext";
import { appAs, renderWithApp } from "../../test/render";
import { AppSummaryPage } from "./AppSummaryPage";

vi.mock("../../api/queries", () => ({ useAppSummary: vi.fn() }));

const SAMPLE: AppSummary = {
  currency: "INR",
  users_all_time: 225,
  signups_total: 20,
  signups_by_method: { google: 16, phone: 4 },
  users_active_in_window: 18,
  users_deleted_in_window: 1,
  signups_converted_to_trial: 10,
  signups_converted_to_paid: 3,
  trials_started: 12,
  trials_active: 5,
  trials_cancelling: 2,
  trials_cancelled: 2,
  trials_expired: 1,
  trials_converted: 2,
  subscriptions_total: 14,
  subscriptions_by_state: {
    active_trial: 5,
    trial_cancelling: 2,
    trial_cancelled: 2,
    trial_expired: 1,
    converted_paid: 2,
    direct_paid: 2,
  },
  live_trials_active: 8,
  live_trials_cancelling: 3,
  live_paid_active: 14,
  live_cancelled_total: 19,
  checkouts_total: 15,
  checkouts_by_status: { active: 12, failed: 3 },
  checkouts_value_by_status_minor: { active: 10800, failed: 2700 },
  checkout_revenue_minor: 10800,
  topups_total: 2,
  topups_paid_count: 1,
  topups_revenue_minor: 19900,
  topups_credits_sold: 50,
  topups_by_status: { paid: 1, cancelled: 1 },
  topups_value_by_status_minor: { paid: 19900, cancelled: 9900 },
  jobs_total: 42,
  jobs_by_status: { succeeded: 40, failed: 2 },
  jobs_unique_users: 15,
  credits_spent: 200,
};

function mockSummary(overrides: Partial<ReturnType<typeof useAppSummary>> = {}) {
  vi.mocked(useAppSummary).mockReturnValue({
    data: SAMPLE,
    isPending: false,
    isError: false,
    isFetching: false,
    isPlaceholderData: false,
    dataUpdatedAt: Date.now(),
    error: null,
    refetch: vi.fn(),
    ...overrides,
  } as unknown as ReturnType<typeof useAppSummary>);
}

function renderPage() {
  return renderWithApp(
    <AppContext.Provider value={appAs("admin")}>
      <AppSummaryPage />
    </AppContext.Provider>,
    { path: "/apps/a1/summary" },
  );
}

it("renders signups, trial conversions/cancellations, live subscriptions, and breakdowns", () => {
  mockSummary();
  renderPage();

  expect(screen.getByText("User signups")).toBeInTheDocument();
  expect(screen.getByText("50% converted to trial (10)")).toBeInTheDocument();
  expect(screen.getByText("16 Google · 4 Phone")).toBeInTheDocument();
  expect(screen.getByText("18 active · 225 total")).toBeInTheDocument();

  expect(screen.getByText("Trials started")).toBeInTheDocument();
  expect(screen.getByText("5 active · 2 cancelling")).toBeInTheDocument();
  expect(screen.getByText("3 cancelled/expired · 2 converted")).toBeInTheDocument();

  expect(screen.getByText("Active subscriptions")).toBeInTheDocument();
  expect(screen.getByText("14 paid · 8 on trial · 3 cancelling")).toBeInTheDocument();
  expect(screen.getByText("19 cancelled/expired all-time")).toBeInTheDocument();

  expect(screen.getByText("Trials & subscriptions")).toBeInTheDocument();
  expect(screen.getByText("Trial cancelling")).toBeInTheDocument();
  expect(screen.getByText("Converted to paid")).toBeInTheDocument();
});

it("updates the date range when switching presets", async () => {
  const user = userEvent.setup();
  mockSummary();
  renderPage();

  await user.click(screen.getByRole("radio", { name: "All" }));
  expect(screen.getByText("All time")).toBeInTheDocument();
  const lastCall = vi.mocked(useAppSummary).mock.calls.at(-1);
  expect(lastCall?.[1]).toEqual({ start: "", end: "" });
});

it("shows an error alert with retry when loading fails", async () => {
  const user = userEvent.setup();
  const refetch = vi.fn();
  mockSummary({ data: undefined, isError: true, error: new Error("Network down"), refetch });
  renderPage();

  expect(screen.getByText("Could not load the summary")).toBeInTheDocument();
  expect(screen.getByText("Network down")).toBeInTheDocument();
  await user.click(screen.getByRole("button", { name: "Try again" }));
  expect(refetch).toHaveBeenCalledTimes(1);
});
