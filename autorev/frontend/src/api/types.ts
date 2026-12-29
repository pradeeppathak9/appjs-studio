import type { components } from "./schema";

type S = components["schemas"];
export type Me = S["UserResponse"];
export type SetupState = S["SetupState"];
export type SetupResponse = S["SetupResponse"];
export type App = S["AppResponse"] & {
  cashfree_enabled?: boolean;
  cashfree_client_id?: string | null;
  cashfree_client_secret?: string | null;
  cashfree_webhook_secret?: string | null;
  cashfree_environment?: string;
};
export type AdminUser = S["AdminUserResponse"];
export type AdminApp = S["AdminAppResponse"] & {
  cashfree_enabled?: boolean;
  cashfree_environment?: string;
};
export type Summary = S["SummaryResponse"];
export type Subscription = S["SubscriptionResponse"];
export type ScheduledTransaction = S["ScheduledTransactionResponse"];
export type SubscriptionTransaction = S["SubscriptionTransactionResponse"];
export type RazorpaySubscription = S["RazorpaySubscriptionResponse"];
export type RazorpaySubscriptionRefresh = {
  subscription: RazorpaySubscription;
  razorpay_token_status: string | null;
};
export type RazorpayTransaction = Omit<S["RazorpayTransactionResponse"], "subscription_id" | "kind"> & {
  subscription_id: string | null;
  kind: "TRIAL" | "FIRST" | "RENEWAL" | "ONE_TIME";
};

export type RazorpaySummary = {
  subscriptions_total: number;
  subscriptions_by_state: Record<string, number>;
  transactions_total: number;
  transactions_by_state: Record<string, number>;
  transactions_value_by_state_paise: Record<string, number>;
  one_time_total: number;
  one_time_by_state: Record<string, number>;
  one_time_value_by_state_paise: Record<string, number>;
  revenue_collected_paise: number;
  setup_revenue_collected_paise: number;
  setup_count: number;
  renewal_revenue_collected_paise: number;
  renewal_count: number;
  one_time_revenue_collected_paise: number;
  one_time_paid_count: number;
  upcoming_renewals_count: number;
  upcoming_renewals_value_paise: number;
  upcoming_renewals_all_count: number;
  upcoming_renewals_all_value_paise: number;
  window_start: string | null;
  window_end: string | null;
};

/** GET /api/v1/{app}/phonepay/{phone}/status (not described in the OpenAPI schema). */
export type PhoneStatus = {
  state: string;
  subscription_id?: string | null;
  subscription_start_date?: string | null;
  subscription_validity_end_date?: string | null;
  subscription_frequency?: string | null;
  next_payment_date?: string | null;
  last_payment_status?: string | null;
  number_of_successful_payments?: number | null;
  payment_amount?: number | null;
  trail_amount?: number | null;
  trail_status?: string | null;
};
