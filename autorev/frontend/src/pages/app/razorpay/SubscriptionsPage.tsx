import { Alert, Box, Button, Divider, Drawer, Group, Loader, Paper, Stack, Table, Text, Title, UnstyledButton } from "@mantine/core";
import { IconRefresh, IconRepeat } from "@tabler/icons-react";
import { useMemo, useState } from "react";
import { errorMessage } from "../../../api/client";
import { paths, usePagedList, useRazorpaySubscriptionTransactions, useRefreshRazorpaySubscription, useStateCounts } from "../../../api/dashboard";
import type { RazorpaySubscription } from "../../../api/types";
import { DateRangeFilter, Fields, Mono, PageTitle, Pager, SearchBox, StateBadge, StatePills, TableCard, Th, TwoLines } from "../../../components/data";
import { EmptyState, ListSkeleton } from "../../../components/ui";
import { useAppContext } from "../../../lib/appContext";
import { ALL_TIME, isInvalid, presetRange, rangeParams } from "../../../lib/dateRange";
import { fmtDate, fmtDateTime, humanize, num, rupeesShort } from "../../../lib/format";
import { CASHFREE_SUBSCRIPTION_STATES, RAZORPAY_PAYMENT_KINDS, RAZORPAY_SUBSCRIPTION_STATES } from "../../../lib/states";

const PAYMENT_METHODS: Record<string, string> = { upi: "UPI Autopay", card: "Card", emandate: "eMandate" };
const PERIODS: Record<string, string> = {
  DAILY: "/ day",
  WEEKLY: "/ week",
  FORTNIGHTLY: "/ 2 weeks",
  MONTHLY: "/ month",
  BIMONTHLY: "/ 2 months",
  QUARTERLY: "/ 3 months",
  HALFYEARLY: "/ 6 months",
  YEARLY: "/ year",
  ON_DEMAND: "on demand",
};

/** ₹499 / month */
const planPrice = (s: RazorpaySubscription) => `${rupeesShort(s.amount)} ${PERIODS[s.frequency] ?? s.frequency}`;

/** A paused autopay isn't charged until the customer resumes it, though the subscription is still active. */
const isPaused = (s: RazorpaySubscription) => s.state === "ACTIVE" && !!s.paused_at;
const shownState = (s: RazorpaySubscription) => (isPaused(s) ? "PAUSED" : s.state);

/** Only an active subscription is charged again; the others keep the date they were paid up to. */
const nextPayment = (s: RazorpaySubscription) => fmtDate(s.state === "ACTIVE" ? s.next_payment_date : null);

export function RazorpaySubscriptionDrawer({
  appId,
  gateway,
  subscription: sub,
  opened,
  loading = false,
  error = null,
  onUpdated,
  onClose,
}: {
  appId: string;
  gateway: "razorpay" | "cashfree";
  subscription: RazorpaySubscription | null;
  opened?: boolean;
  loading?: boolean;
  error?: unknown;
  onUpdated: (sub: RazorpaySubscription) => void;
  onClose: () => void;
}) {
  const txns = useRazorpaySubscriptionTransactions(appId, sub?.id ?? null, gateway);
  const refresh = useRefreshRazorpaySubscription(appId, gateway);
  const [refreshed, setRefreshed] = useState<{ id: string; tokenStatus: string | null } | null>(null);
  const tokenStatus = refreshed && sub && refreshed.id === sub.id ? refreshed.tokenStatus : null;
  const refreshError = refresh.isError && refresh.variables === sub?.id ? refresh.error : null;

  return (
    <Drawer opened={opened ?? !!sub} onClose={onClose} position="right" size="xl" title={<Title order={4}>Subscription</Title>}>
      {loading ? (
        <Group justify="center" py="xl">
          <Loader size="sm" />
        </Group>
      ) : error ? (
        <Alert color="red">{errorMessage(error)}</Alert>
      ) : sub ? (
        <Stack gap="lg">
          <Group justify="space-between" align="center" wrap="wrap" gap="sm">
            <Group gap="sm">
              <StateBadge state={shownState(sub)} size="md" />
              <Text size="sm" c="dimmed">
                Created {fmtDateTime(sub.created_at)}
                {tokenStatus ? ` · Mandate: ${humanize(tokenStatus)}` : ""}
              </Text>
            </Group>
            <Button
              size="xs"
              variant="light"
              leftSection={<IconRefresh size={14} />}
              loading={refresh.isPending}
              onClick={() =>
                refresh.mutate(sub.id, {
                  onSuccess: (res) => {
                    onUpdated(res.subscription);
                    setRefreshed({ id: sub.id, tokenStatus: res.razorpay_token_status });
                  },
                })
              }
            >
              Refresh
            </Button>
          </Group>
          {refreshError && <Alert color="red">{errorMessage(refreshError)}</Alert>}
          {isPaused(sub) && (
            <Alert color="yellow" title="Autopay is paused">
              First seen {fmtDateTime(sub.paused_at)}. Nothing is charged until the customer resumes it in their UPI app; a due payment
              is then tried within an hour.
            </Alert>
          )}
          <Fields
            items={[
              ["Email", sub.email],
              ["Phone number", <Mono value={sub.phone_number} />],
              ["Plan", planPrice(sub)],
              [
                sub.trail_days > 0 ? "Trial payment" : "First payment",
                sub.first_payment_amount != null ? `${rupeesShort(sub.first_payment_amount)}, paid ${fmtDateTime(sub.first_paid_at)}` : null,
              ],
              ["Next payment", nextPayment(sub)],
              ["Renewals paid", sub.total_payments],
              ["Last renewal", sub.last_payment_status ? humanize(sub.last_payment_status) : null],
              ["Method", PAYMENT_METHODS[sub.method] ?? sub.method],
              ["Autopay limit", sub.max_amount ? `${rupeesShort(sub.max_amount)} (${sub.amount_type.toLowerCase()})` : null],
              ["Subscription ID", <Mono value={sub.id} />],
              ["Razorpay customer ID", <Mono value={sub.razorpay_customer_id} />],
              ["Razorpay order ID", <Mono value={sub.razorpay_order_id} />],
              ["Razorpay token ID", <Mono value={sub.razorpay_token_id} />],
            ]}
          />
          <Divider />
          <div>
            <Text fw={600} mb="sm">
              Payments
            </Text>
            {txns.isPending ? (
              <Group justify="center" py="xl">
                <Loader size="sm" />
              </Group>
            ) : txns.isError ? (
              <Alert color="red">{errorMessage(txns.error)}</Alert>
            ) : txns.data.length === 0 ? (
              <Text size="sm" c="dimmed" ta="center" py="lg">
                No payments yet.
              </Text>
            ) : (
              <TableCard minWidth={560}>
                <Table.Thead>
                  <Table.Tr>
                    <Th>Type</Th>
                    <Th>Amount</Th>
                    <Th>State</Th>
                    <Th>Date</Th>
                    <Th>Razorpay payment ID</Th>
                  </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                  {txns.data.map((tx) => (
                    <Table.Tr key={tx.id}>
                      <Table.Td style={{ whiteSpace: "nowrap" }}>{RAZORPAY_PAYMENT_KINDS[tx.kind]}</Table.Td>
                      <Table.Td className="tabular">{rupeesShort(tx.amount)}</Table.Td>
                      <Table.Td>
                        <StateBadge state={tx.state} />
                      </Table.Td>
                      <Table.Td style={{ whiteSpace: "nowrap" }}>{fmtDateTime(tx.created_at)}</Table.Td>
                      <Table.Td>
                        <Mono value={tx.razorpay_payment_id} />
                      </Table.Td>
                    </Table.Tr>
                  ))}
                </Table.Tbody>
              </TableCard>
            )}
          </div>
        </Stack>
      ) : null}
    </Drawer>
  );
}

export function RazorpaySubscriptionsPage({ gateway = "razorpay" }: { gateway?: "razorpay" | "cashfree" }) {
  const { app } = useAppContext();
  const [state, setState] = useState("");
  const [search, setSearch] = useState("");
  const [range, setRange] = useState(() => presetRange(0));
  const [selected, setSelected] = useState<RazorpaySubscription | null>(null);
  const invalid = isInvalid(range);
  const countParams = useMemo(() => ({ search: search || null, ...rangeParams(range) }), [search, range]);
  const filters = useMemo(() => ({ ...countParams, state: state || null }), [countParams, state]);
  const counts = useStateCounts(
    app.id,
    gateway === "cashfree" ? "cashfree-subscriptions" : "razorpay-subscriptions",
    countParams,
    !invalid,
  );
  // paused autopays are easy to miss under a date filter, so they are counted over all time
  const paused = useStateCounts(app.id, "razorpay-subscriptions", {}, gateway === "razorpay").data?.PAUSED ?? 0;
  const list = usePagedList<RazorpaySubscription>(
    gateway === "cashfree" ? paths.cashfreeSubscriptions(app.id) : paths.razorpaySubscriptions(app.id),
    filters,
  );
  const label = gateway === "cashfree" ? `Cashfree · ${app.cashfree_environment || "SANDBOX"}` : `Razorpay · ${app.razorpay_environment}`;

  return (
    <Stack gap={0}>
      <PageTitle title="Subscriptions" description={label} />
      {gateway === "razorpay" && paused > 0 && state !== "PAUSED" && (
        <Alert color="yellow" mb="md">
          <Group justify="space-between" gap="sm">
            <Text size="sm">
              {paused === 1 ? "1 subscription has" : `${num(paused)} subscriptions have`} a paused autopay and can't be charged.
            </Text>
            <Button
              size="compact-sm"
              variant="light"
              color="yellow"
              onClick={() => {
                setState("PAUSED");
                setSearch("");
                setRange(ALL_TIME);
              }}
            >
              Show paused
            </Button>
          </Group>
        </Alert>
      )}
      <Stack gap="sm" mb="md">
        <StatePills states={gateway === "cashfree" ? CASHFREE_SUBSCRIPTION_STATES : RAZORPAY_SUBSCRIPTION_STATES} value={state} onChange={setState} counts={counts.data} />
        <DateRangeFilter value={range} onChange={setRange} />
        <Text size="xs" c="dimmed">
          Unpaid checkouts expire after 1 hour (listed only under Expired); failed attempts move to Failed after 15 minutes.
        </Text>
      </Stack>
      <Group mb="md">
        <SearchBox placeholder="Search by phone or email" applied={search} onApply={setSearch} />
      </Group>

      {list.isError ? (
        <Alert color="red">{errorMessage(list.error)}</Alert>
      ) : list.isPending ? (
        <ListSkeleton rows={8} />
      ) : list.rows.length === 0 ? (
        <Paper withBorder>
          <EmptyState icon={<IconRepeat size={30} stroke={1.5} />} title="No subscriptions found" description="Try another state or a different phone number or email." />
        </Paper>
      ) : (
        <Box style={{ opacity: list.isPlaceholderData ? 0.6 : 1, transition: "opacity 120ms" }}>
          <TableCard minWidth={860}>
            <Table.Thead>
              <Table.Tr>
                <Th>Customer</Th>
                <Th>Plan</Th>
                <Th>First payment</Th>
                <Th>State</Th>
                <Th>Next payment</Th>
                <Th>Renewals</Th>
                <Th>Created</Th>
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {list.rows.map((r) => (
                <Table.Tr key={r.id} onClick={() => setSelected(r)} style={{ cursor: "pointer" }}>
                  <Table.Td>
                    <UnstyledButton
                      aria-label={`Open ${r.email ?? r.phone_number}`}
                      onClick={(e) => {
                        e.stopPropagation();
                        setSelected(r);
                      }}
                    >
                      <TwoLines top={r.email ?? r.phone_number} sub={r.email ? r.phone_number : null} />
                    </UnstyledButton>
                  </Table.Td>
                  <Table.Td>
                    <TwoLines top={planPrice(r)} sub={PAYMENT_METHODS[r.method] ?? r.method} />
                  </Table.Td>
                  <Table.Td>
                    {r.first_payment_amount != null ? (
                      <TwoLines top={rupeesShort(r.first_payment_amount)} sub={fmtDate(r.first_paid_at)} />
                    ) : (
                      "—"
                    )}
                  </Table.Td>
                  <Table.Td>
                    <StateBadge state={shownState(r)} />
                  </Table.Td>
                  <Table.Td style={{ whiteSpace: "nowrap" }}>{nextPayment(r)}</Table.Td>
                  <Table.Td className="tabular">{r.total_payments}</Table.Td>
                  <Table.Td style={{ whiteSpace: "nowrap" }}>{fmtDate(r.created_at)}</Table.Td>
                </Table.Tr>
              ))}
            </Table.Tbody>
          </TableCard>
        </Box>
      )}
      <Pager page={list.page} pageSize={list.pageSize} total={null} hasMore={list.hasMore} onChange={list.setPage} />
      <RazorpaySubscriptionDrawer
        appId={app.id}
        gateway={gateway}
        subscription={selected}
        onUpdated={(updated) => setSelected(updated)}
        onClose={() => setSelected(null)}
      />
    </Stack>
  );
}
