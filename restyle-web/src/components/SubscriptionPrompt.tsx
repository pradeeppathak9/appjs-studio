/** Shown after sign-in and on each app open while the user is out of credits and has no subscription: the plans
 * (Monthly / Yearly), leading with the paid trial when it's on offer. The trial is bought on the Subscribe page.
 * "Maybe later" closes it until the next launch or sign-in. */
import { useEffect, useState } from "react";
import { useNavigate } from "react-router";
import type { Account, Plan } from "../lib/api";
import { formatPrice } from "../lib/format";
import { useConfig } from "../lib/queries";
import {
  comingSoon,
  PERIOD_LABEL,
  periods,
  planFor,
  PROMPT,
  subscribeLabel,
  trialLabel,
  trialLine,
  trialNote,
  trialOffered,
  type Period,
} from "../lib/subscription";
import { IconSparkle } from "./Icons";

export function SubscriptionPrompt({
  me,
  plans,
  onClose,
}: {
  me: Account;
  plans: Plan[];
  onClose: () => void;
}) {
  const navigate = useNavigate();
  const payable = useConfig().data?.payments?.provider === "razorpay";
  const trial = payable && trialOffered(me, plans);
  const options = periods(plans, trial);
  const [period, setPeriod] = useState<Period | undefined>(options[0]);
  const [notice, setNotice] = useState<string | null>(null);
  const plan = planFor(plans, period, trial);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => e.key === "Escape" && onClose();
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [onClose]);

  return (
    <div className="overlay" onClick={onClose}>
      <div
        className="sheet stack"
        role="dialog"
        aria-modal="true"
        aria-labelledby="subscription-title"
        data-testid="subscription-prompt"
        onClick={(e) => e.stopPropagation()}
      >
        <>
          <div>
            <h2 id="subscription-title">{PROMPT.title}</h2>
            <p className="muted">
              {trial ? PROMPT.trialLead : PROMPT.paidLead}
            </p>
          </div>
          {options.length > 1 && (
            <div
              className="segmented"
              role="radiogroup"
              aria-label="Billing period"
            >
              {options.map((p) => (
                <button
                  key={p}
                  role="radio"
                  aria-checked={p === period}
                  className={p === period ? "on" : ""}
                  onClick={() => {
                    setPeriod(p);
                    setNotice(null);
                  }}
                >
                  {PERIOD_LABEL[p]}
                </button>
              ))}
            </div>
          )}
          {plan && (
            <div className="plan on">
              {plan.badge && <span className="badge">{plan.badge}</span>}
              <div className="spread">
                <div>
                  <h3>{plan.name}</h3>
                  <p className="muted small">
                    <IconSparkle size={13} /> {plan.credits_per_month} credits
                    every month
                  </p>
                  {trial && (
                    <p className="small trial-line">{trialLine(plan)}</p>
                  )}
                </div>
                <div style={{ textAlign: "right" }}>
                  <span className="price">
                    {formatPrice(plan.price_minor, plan.currency)}
                  </span>
                  <span className="muted">/{plan.billing_period}</span>
                </div>
              </div>
            </div>
          )}
          {notice && <p className="notice">{notice}</p>}
          {plan && (
            <button
              className="btn block"
              autoFocus
              onClick={() => {
                if (payable) {
                  onClose();
                  navigate(`/subscribe?plan=${plan.id}`);
                } else setNotice(comingSoon(plan));
              }}
            >
              {trial ? trialLabel(plan) : subscribeLabel(plan)}
            </button>
          )}
          {plan && trial && (
            <p
              className="muted small"
              style={{ textAlign: "center", margin: "-6px 0 0" }}
            >
              {trialNote(plan)}
            </p>
          )}
          <button className="btn ghost block" onClick={onClose}>
            {notice ? PROMPT.close : PROMPT.later}
          </button>
        </>
      </div>
    </div>
  );
}
