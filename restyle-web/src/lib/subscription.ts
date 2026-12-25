/** What the post-sign-in "Set up your subscription" prompt offers. Same rules and wording as the
 * Android app (SubscriptionPrompt.kt). */
import type { Account, Plan } from "./api";
import { formatPrice } from "./format";

export type Period = Plan["billing_period"];
export const PERIOD_LABEL: Record<Period, string> = { month: "Monthly", year: "Yearly" };

export const PROMPT = {
  title: "Set up your subscription",
  trialLead: "Start with a trial. Pick monthly or yearly.",
  paidLead: "Subscribe to get fresh credits every month.",
  later: "Maybe later",
  close: "Close",
};

const price = (minor: number, p: Plan) => formatPrice(minor, p.currency);
export const trialLine = (p: Plan) => `${p.trial_days}-day trial for ${price(p.trial_price_minor, p)} · ${p.trial_credits} credits`;
export const trialLabel = (p: Plan) => `Start trial · ${price(p.trial_price_minor, p)} for ${p.trial_days} days`;
export const trialNote = (p: Plan) =>
  `Then ${price(p.price_minor, p)}/${p.billing_period}. Cancel at least two days before the trial ends and you won't be charged again.`;
export const subscribeLabel = (p: Plan) => `Subscribe · ${formatPrice(p.price_minor, p.currency)}/${p.billing_period}`;
export const comingSoon = (p: Plan) => `Payments are coming soon. Ask support to activate the ${p.name} plan.`;

/** Whether to prompt at all (after sign-in and on each app open): signed in, out of credits, no subscription
 * (a free trial from before paid trials doesn't count), plans on offer, and payments on. */
export function needsSubscription(me: Account | undefined, plans: Plan[] | undefined, payable: boolean): boolean {
  if (!me || !plans || plans.length === 0) return false;
  if (me.credits > 0 || (me.subscription && me.subscription.provider !== "trial")) return false;
  return payable;
}

/** The user's first subscription starts with a paid trial: they never had one and some plan offers one. */
export function trialOffered(me: Account | undefined, plans: Plan[]): boolean {
  return !!me && !me.trial_used && plans.some((p) => p.trial_enabled);
}

/** Monthly / Yearly, in the order the plans come. With a trial on offer, only periods with a trial plan. */
export function periods(plans: Plan[], trial: boolean): Period[] {
  const out: Period[] = [];
  for (const p of plans) if ((!trial || p.trial_enabled) && !out.includes(p.billing_period)) out.push(p.billing_period);
  return out;
}

/** The plan shown for a period: with a trial on offer one that has it; the badged one, else the first. */
export function planFor(plans: Plan[], period: Period | undefined, trial: boolean): Plan | undefined {
  const ofPeriod = plans.filter((p) => p.billing_period === period && (!trial || p.trial_enabled));
  return ofPeriod.find((p) => p.badge) ?? ofPeriod[0];
}

export const shortDate = (iso: string | undefined) =>
  iso ? new Date(iso).toLocaleDateString("en-IN", { day: "numeric", month: "short", year: "numeric", timeZone: "Asia/Kolkata" }) : "";

/** The Plan line on the profile: trial, paid (renews / ends), or none. */
export function planLine(a: Account): string {
  const sub = a.subscription;
  if (!sub) return "No plan yet.";
  if (sub.trial && sub.provider === "trial") return `You're on a free trial of the ${sub.plan.name} plan.`;
  if (sub.trial)
    return sub.cancel_at_period_end
      ? `Your trial of the ${sub.plan.name} plan ends on ${shortDate(sub.current_period_end)} and won't renew.`
      : `You're on a trial of the ${sub.plan.name} plan. Your plan starts on ${shortDate(sub.trial_ends_at ?? sub.current_period_end)} unless you cancel.`;
  if (sub.provider === "razorpay")
    return sub.cancel_at_period_end
      ? `You're on the ${sub.plan.name} plan. It ends on ${shortDate(sub.current_period_end)} and won't renew.`
      : `You're on the ${sub.plan.name} plan. It renews automatically.`;
  return `You're on the ${sub.plan.name} plan.`;
}
