/** Money is stored in minor units (paise for INR). */
export function formatPrice(minor: number, currency: string): string {
  try {
    return new Intl.NumberFormat("en-IN", {
      style: "currency",
      currency,
      minimumFractionDigits: minor % 100 === 0 ? 0 : 2,
      maximumFractionDigits: 2,
    }).format(minor / 100);
  } catch {
    return `${(minor / 100).toFixed(2)} ${currency}`;
  }
}

/** "199" or "199.50" (major units, as typed) -> 19900 / 19950. */
export function toMinor(major: number | string): number {
  const n = typeof major === "number" ? major : Number(String(major).replace(/,/g, ""));
  return Number.isFinite(n) ? Math.round(n * 100) : NaN;
}

export function signed(n: number): string {
  return n > 0 ? `+${n}` : String(n);
}

export const REASONS: Record<string, string> = {
  signup: "Sign-up bonus",
  subscription_grant: "Subscription",
  generation: "Generation",
  refund: "Refund (failed job)",
  admin_adjust: "Adjusted by admin",
  topup: "Coins bought",
};

type UnlimitedPlan = {
  billing_period: "week" | "month" | "year";
  unlimited: boolean;
  unlimited_videos: boolean;
  window_hours?: number | null;
  window_limit?: number | null;
  daily_limit?: number | null;
};

/** How often a plan grants its credits: weekly plans each week, all others each month. */
export function creditPeriod(p: Pick<UnlimitedPlan, "billing_period">): "week" | "month" {
  return p.billing_period === "week" ? "week" : "month";
}

/** An unlimited plan in a few words: "Unlimited: 5 in 3 h, 10 a day, no videos". */
export function unlimitedText(p: UnlimitedPlan): string {
  const limits = [
    p.window_limit && p.window_hours && `${p.window_limit} in ${p.window_hours} h`,
    p.daily_limit && `${p.daily_limit} a day`,
    !p.unlimited_videos && "no videos",
  ].filter(Boolean);
  return limits.length ? `Unlimited: ${limits.join(", ")}` : "Unlimited";
}
