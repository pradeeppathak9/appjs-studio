import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, expect, test } from "vitest";
import { App } from "../../../App";
import { calls, renderAt, stubApi } from "../../../test/render";

const ME = { id: 3, email: "user@example.com", full_name: "User", is_admin: false };
const APP = {
  id: "app1", name: "Acme", api_key: "k", enabled: true, phonepe_enabled: false, razorpay_enabled: true,
  phonepe_environment: "UAT", razorpay_environment: "TEST", phonepe_client_id: null, razorpay_key_id: "rzp",
};
const SUB = {
  id: "rsub_1", app_id: "app1", phone_number: "9876543210", name: "Jane Doe", email: "jane@example.com", amount: 9900, max_amount: 50000,
  amount_type: "FIXED", frequency: "MONTHLY", method: "upi", state: "ACTIVE", razorpay_customer_id: "cust_1",
  razorpay_order_id: "order_1", razorpay_token_id: "token_1", next_payment_date: null, last_payment_status: null,
  total_payments: 0, first_payment_amount: 4900, first_payment_id: "pay_trial",
  first_paid_at: "2026-11-01T10:01:00+05:30", trail_days: 7, expire_at: null, created_at: "2026-11-01T10:00:00+05:30",
};

beforeEach(() => {
  localStorage.clear();
  localStorage.setItem("token", "tok");
});

test("Razorpay-only apps land on summary with KPIs and breakdowns", async () => {
  const fetch = stubApi({
    "/api/auth/me": ME,
    "/api/apps": [APP],
    "/api/apps/app1": APP,
    "/api/apps/app1/razorpay-summary": {
      subscriptions_total: 4,
      subscriptions_by_state: { ACTIVE: 2, FAILED: 1, EXPIRED: 1 },
      transactions_total: 2,
      transactions_by_state: { SUCCESS: 1, FAILED: 1 },
      transactions_value_by_state_paise: { SUCCESS: 49900, FAILED: 49900 },
      one_time_total: 1,
      one_time_by_state: { PAID: 1 },
      one_time_value_by_state_paise: { PAID: 10000 },
      revenue_collected_paise: 61700,
      setup_revenue_collected_paise: 1800,
      setup_count: 2,
      renewal_revenue_collected_paise: 49900,
      renewal_count: 1,
      one_time_revenue_collected_paise: 10000,
      one_time_paid_count: 1,
      upcoming_renewals_count: 1,
      upcoming_renewals_value_paise: 49900,
      upcoming_renewals_all_count: 2,
      upcoming_renewals_all_value_paise: 99800,
      window_start: "2026-12-29",
      window_end: "2026-12-29",
    },
  });
  renderAt("/apps/app1", <App />);
  expect(await screen.findByText("Total subscriptions")).toBeInTheDocument();
  expect(screen.getByText("Revenue collected")).toBeInTheDocument();
  expect(screen.getByText("Upcoming renewals")).toBeInTheDocument();
  expect(screen.getByText("₹617")).toBeInTheDocument();
  expect(screen.getByText("2 setups · ₹18")).toBeInTheDocument();
  expect(screen.getByText("1 renewals · ₹499")).toBeInTheDocument();
  expect(screen.getByText("1 top-ups · ₹100")).toBeInTheDocument();
  expect(screen.getByText("Subscriptions by state")).toBeInTheDocument();
  expect(screen.getByText("Renewals by state")).toBeInTheDocument();
  expect(screen.getByText("One-time payments by state")).toBeInTheDocument();
  expect(calls(fetch, "/razorpay-summary").length).toBeGreaterThanOrEqual(1);
});

test("Razorpay subscriptions pagination and details drawer", async () => {
  const fetch = stubApi({
    "/api/auth/me": ME,
    "/api/apps": [APP],
    "/api/apps/app1": APP,
    "/api/apps/app1/razorpay-subscriptions/state-counts": { ACTIVE: 51, FAILED: 2 },
    "/api/apps/app1/razorpay-subscriptions": (u: URL) =>
      u.pathname.endsWith("/transactions")
        ? [{ id: "tx_1", subscription_id: "rsub_1", kind: "RENEWAL", phone_number: SUB.phone_number, email: SUB.email, amount: 9900, state: "SUCCESS", razorpay_order_id: "order_2", razorpay_payment_id: "pay_1", created_at: "2026-11-08T10:00:00+05:30" },
           { id: "pay_trial", subscription_id: "rsub_1", kind: "TRIAL", phone_number: SUB.phone_number, email: SUB.email, amount: 4900, state: "SUCCESS", razorpay_order_id: "order_1", razorpay_payment_id: "pay_trial", created_at: "2026-11-01T10:01:00+05:30" }]
        : u.searchParams.get("offset") === "0"
          ? Array.from({ length: 50 }, (_, i) => ({ ...SUB, id: `rsub_${i}`, email: `jane${i}@example.com` }))
          : [SUB],
  });
  renderAt("/apps/app1/rz-subscriptions", <App />);
  expect(await screen.findByText("jane0@example.com")).toBeInTheDocument();
  expect(await screen.findByRole("radio", { name: /All.*53/ })).toBeInTheDocument();
  expect(screen.getByRole("radio", { name: /Active.*51/ })).toBeInTheDocument();
  expect(screen.getByText("Page 1")).toBeInTheDocument();
  expect(screen.getByRole("row", { name: /jane0@example.com.*9876543210.*₹99 \/ month.*UPI Autopay.*₹49.*Active/ })).toBeInTheDocument();
  await userEvent.click(screen.getByRole("button", { name: /Next/ }));
  expect(await screen.findByText("Page 2")).toBeInTheDocument();
  expect(screen.getByRole("button", { name: /Next/ })).toBeDisabled();
  expect(calls(fetch, "/razorpay-subscriptions").map((u) => u.searchParams.get("offset"))).toContain("50");

  expect(screen.queryByText("Jane Doe")).not.toBeInTheDocument();
  await userEvent.click(screen.getByRole("button", { name: "Open jane@example.com" }));
  const drawer = await screen.findByRole("dialog");
  expect(await within(drawer).findByText("pay_1")).toBeInTheDocument();
  await waitFor(() => expect(within(drawer).getByText("token_1")).toBeInTheDocument());
  // the trial's price is shown as collected, next to the renewals
  expect(within(drawer).getByText(/₹49.*, paid /)).toBeInTheDocument();
  expect(within(drawer).getByRole("row", { name: /Trial.*₹49.*pay_trial/ })).toBeInTheDocument();
  expect(within(drawer).getByRole("row", { name: /Renewal.*₹99.*pay_1/ })).toBeInTheDocument();
  expect(within(drawer).getByText("rsub_1")).toBeInTheDocument();
  await userEvent.keyboard("{Escape}");

  await userEvent.type(screen.getByPlaceholderText("Search by phone or email"), "jane@");
  await userEvent.click(screen.getByRole("button", { name: "Search" }));
  await waitFor(() => expect(calls(fetch, "/razorpay-subscriptions").at(-1)?.searchParams.get("search")).toBe("jane@"));
});

test("paused autopays are called out and listed whatever the date filter", async () => {
  const PAUSED = { ...SUB, paused_at: "2026-12-30T21:50:00+05:30" };
  const fetch = stubApi({
    "/api/auth/me": ME,
    "/api/apps": [APP],
    "/api/apps/app1": APP,
    "/api/apps/app1/razorpay-subscriptions/state-counts": (u: URL) => (u.searchParams.get("start_date") ? {} : { ACTIVE: 3, PAUSED: 1 }),
    "/api/apps/app1/razorpay-subscriptions": (u: URL) =>
      u.pathname.endsWith("/transactions") ? [] : u.searchParams.get("state") === "PAUSED" ? [PAUSED] : [],
  });
  renderAt("/apps/app1/rz-subscriptions", <App />);
  expect(await screen.findByText(/1 subscription has a paused autopay/)).toBeInTheDocument();
  await userEvent.click(screen.getByRole("button", { name: "Show paused" }));
  expect(await screen.findByRole("row", { name: /jane@example.com.*Paused/ })).toBeInTheDocument();
  const last = calls(fetch, "/razorpay-subscriptions").at(-1);
  expect([last?.searchParams.get("state"), last?.searchParams.get("start_date")]).toEqual(["PAUSED", null]);
  expect(screen.queryByText(/1 subscription has a paused autopay/)).not.toBeInTheDocument();

  await userEvent.click(screen.getByRole("button", { name: "Open jane@example.com" }));
  const drawer = await screen.findByRole("dialog");
  expect(within(drawer).getByText("Autopay is paused")).toBeInTheDocument();
  expect(within(drawer).getByText(/First seen 30/)).toBeInTheDocument();
});

test("Razorpay subscription drawer Refresh button syncs live status", async () => {
  const fetch = stubApi({
    "/api/auth/me": ME,
    "/api/apps": [APP],
    "/api/apps/app1": APP,
    "/api/apps/app1/razorpay-subscriptions/state-counts": { ACTIVE: 1 },
    "/api/apps/app1/razorpay-subscriptions/rsub_1/refresh": {
      subscription: { ...SUB, state: "CANCELLED" },
      razorpay_token_status: "cancelled",
    },
    "/api/apps/app1/razorpay-subscriptions": (u: URL) =>
      u.pathname.endsWith("/transactions") ? [] : [SUB],
  });
  renderAt("/apps/app1/rz-subscriptions", <App />);
  await userEvent.click(await screen.findByRole("button", { name: "Open jane@example.com" }));
  const drawer = await screen.findByRole("dialog");
  expect(within(drawer).getByText("Active")).toBeInTheDocument();

  await userEvent.click(within(drawer).getByRole("button", { name: "Refresh" }));
  expect(await within(drawer).findByText("Cancelled")).toBeInTheDocument();
  expect(within(drawer).getByText(/Mandate: cancelled/i)).toBeInTheDocument();
  expect(calls(fetch, "/razorpay-subscriptions/rsub_1/refresh")).toHaveLength(1);
});

test("Razorpay payments tab renders one-time top-ups, pill counts, date filter, and order ID fallback", async () => {
  const fetch = stubApi({
    "/api/auth/me": ME,
    "/api/apps": [APP],
    "/api/apps/app1": APP,
    "/api/apps/app1/razorpay-transactions/state-counts": { FAILED: 1, PAID: 1 },
    "/api/apps/app1/razorpay-transactions": [
      {
        id: "p_fail_1",
        subscription_id: null,
        kind: "ONE_TIME",
        phone_number: "9398818513",
        email: "shaik@example.com",
        amount: 10000,
        state: "FAILED",
        razorpay_order_id: "order_topup_1",
        razorpay_payment_id: null,
        created_at: "2026-12-29T11:07:00+05:30",
      },
      {
        id: "p_paid_1",
        subscription_id: null,
        kind: "ONE_TIME",
        phone_number: "9876543210",
        email: "jane@example.com",
        amount: 25000,
        state: "PAID",
        razorpay_order_id: "order_topup_2",
        razorpay_payment_id: "pay_topup_2",
        created_at: "2026-12-29T11:10:00+05:30",
      },
    ],
  });
  renderAt("/apps/app1/rz-payments", <App />);
  expect(await screen.findByText("shaik@example.com")).toBeInTheDocument();
  expect(await screen.findByRole("radio", { name: /All.*2/ })).toBeInTheDocument();
  expect(screen.getAllByText("One-time")).toHaveLength(2);
  expect(screen.getByText("order_topup_1")).toBeInTheDocument();
  expect(screen.getByText("pay_topup_2")).toBeInTheDocument();

  // Clicking the DateRangeFilter "All" preset removes start_date/end_date bounds
  const dateGroup = screen.getByRole("radiogroup", { name: "Date range" });
  await userEvent.click(within(dateGroup).getByText("All"));
  await waitFor(() => {
    const last = calls(fetch, "/razorpay-transactions").filter((u) => !u.pathname.endsWith("/state-counts")).at(-1);
    expect(last?.searchParams.has("start_date")).toBe(false);
    expect(last?.searchParams.has("end_date")).toBe(false);
  });

  // One-time payment row (no subscription_id) does not open a drawer
  await userEvent.click(screen.getByText("shaik@example.com"));
  expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
});

test("clicking a subscription payment row opens the subscription details drawer", async () => {
  stubApi({
    "/api/auth/me": ME,
    "/api/apps": [APP],
    "/api/apps/app1": APP,
    "/api/apps/app1/razorpay-transactions/state-counts": { INITIATED: 1 },
    "/api/apps/app1/razorpay-transactions": [
      {
        id: "tx_ren_1",
        subscription_id: "rsub_1",
        kind: "RENEWAL",
        phone_number: SUB.phone_number,
        email: SUB.email,
        amount: 49900,
        state: "INITIATED",
        razorpay_order_id: "order_ren_1",
        razorpay_payment_id: "pay_ren_1",
        created_at: "2026-12-31T00:50:00+05:30",
      },
    ],
    "/api/apps/app1/razorpay-subscriptions/rsub_1/transactions": [
      {
        id: "tx_ren_1",
        subscription_id: "rsub_1",
        kind: "RENEWAL",
        phone_number: SUB.phone_number,
        email: SUB.email,
        amount: 49900,
        state: "INITIATED",
        razorpay_order_id: "order_ren_1",
        razorpay_payment_id: "pay_ren_1",
        created_at: "2026-12-31T00:50:00+05:30",
      },
    ],
    "/api/apps/app1/razorpay-subscriptions/rsub_1": SUB,
  });
  renderAt("/apps/app1/rz-payments", <App />);
  await userEvent.click(await screen.findByRole("button", { name: "Open subscription for jane@example.com" }));
  const drawer = await screen.findByRole("dialog");
  expect(await within(drawer).findByText("token_1")).toBeInTheDocument();
  expect(within(drawer).getByText("rsub_1")).toBeInTheDocument();
  expect(within(drawer).getByRole("button", { name: "Refresh" })).toBeInTheDocument();
  expect(await within(drawer).findByText("pay_ren_1")).toBeInTheDocument();
});
