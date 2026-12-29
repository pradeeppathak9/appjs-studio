import type { App } from "../api/types";

export type Gateway = "phonepe" | "razorpay" | "cashfree";

export const GATEWAY_LABEL: Record<Gateway, string> = {
  phonepe: "PhonePe",
  razorpay: "Razorpay",
  cashfree: "Cashfree",
};
export const GATEWAY_COLOR: Record<Gateway, string> = {
  phonepe: "violet",
  razorpay: "blue",
  cashfree: "teal",
};

/** The gateways an app has switched on, with their environment and whether credentials are set. */
export function gatewaysOf(app: App): { gateway: Gateway; env: string; live: boolean; connected: boolean }[] {
  const out = [];
  if (app.phonepe_enabled) {
    out.push({
      gateway: "phonepe" as const,
      env: app.phonepe_environment,
      live: app.phonepe_environment === "PROD",
      connected: !!app.phonepe_client_id,
    });
  }
  if (app.razorpay_enabled) {
    out.push({
      gateway: "razorpay" as const,
      env: app.razorpay_environment,
      live: app.razorpay_environment === "LIVE",
      connected: !!app.razorpay_key_id,
    });
  }
  if (app.cashfree_enabled) {
    const env = app.cashfree_environment || "SANDBOX";
    out.push({
      gateway: "cashfree" as const,
      env,
      live: env === "PRODUCTION",
      connected: !!app.cashfree_client_id,
    });
  }
  return out;
}

export type AppTab = { path: string; label: string; group?: Gateway };

/** The app's sidebar: PhonePe, Razorpay, and Cashfree sections when enabled, then shared pages. */
export function appTabsFor(app: App): AppTab[] {
  const tabs: AppTab[] = [];
  if (app.phonepe_enabled) {
    tabs.push(
      { path: "", label: "Summary", group: "phonepe" },
      { path: "subscriptions", label: "Subscriptions", group: "phonepe" },
      { path: "transactions", label: "Transactions", group: "phonepe" },
    );
  }
  if (app.razorpay_enabled) {
    tabs.push(
      { path: "rz-summary", label: "Summary", group: "razorpay" },
      { path: "rz-subscriptions", label: "Subscriptions", group: "razorpay" },
      { path: "rz-payments", label: "Payments", group: "razorpay" },
    );
  }
  if (app.cashfree_enabled) {
    tabs.push(
      { path: "cf-summary", label: "Summary", group: "cashfree" },
      { path: "cf-subscriptions", label: "Subscriptions", group: "cashfree" },
      { path: "cf-payments", label: "Payments", group: "cashfree" },
    );
  }
  tabs.push({ path: "integration-guide", label: "Integration guide" }, { path: "settings", label: "Settings" });
  return tabs;
}

/** Where /apps/:id lands: PhonePe summary, else Razorpay summary, else Cashfree summary, else settings. */
export function appLanding(app: App): string {
  if (app.phonepe_enabled) return "";
  if (app.razorpay_enabled) return "rz-summary";
  if (app.cashfree_enabled) return "cf-summary";
  return "settings";
}
