import { Alert, Box, Button, Group, Paper, SimpleGrid, Stack, Text } from "@mantine/core";
import { IconCalendarDue, IconChecks, IconCoin, IconInbox, IconRefresh, IconRepeat } from "@tabler/icons-react";
import { useState } from "react";
import { errorMessage } from "../../../api/client";
import { useRazorpaySummary } from "../../../api/dashboard";
import type { RazorpaySummary } from "../../../api/types";
import { DateRangeFilter, PageTitle } from "../../../components/data";
import { Breakdown, StatCard, SummarySkeleton } from "../../../components/SummaryWidgets";
import { EmptyState } from "../../../components/ui";
import { useAppContext } from "../../../lib/appContext";
import { isInvalid, presetRange } from "../../../lib/dateRange";
import { num, rupees, rupeesExact } from "../../../lib/format";

function RazorpaySummaryView({ data }: { data: RazorpaySummary }) {
  const active = data.subscriptions_by_state["ACTIVE"] || 0;
  const expired = data.subscriptions_by_state["EXPIRED"] || 0;
  const share = data.subscriptions_total > 0 ? ((active / data.subscriptions_total) * 100).toFixed(0) : null;

  return (
    <Stack gap="lg">
      <SimpleGrid cols={{ base: 1, xs: 2, lg: 4 }} spacing="md">
        <StatCard
          label="Total subscriptions"
          value={num(data.subscriptions_total)}
          lines={[expired > 0 ? `${num(expired)} expired` : "all states"]}
          icon={<IconRepeat size={20} />}
          color="indigo"
        />
        <StatCard
          label="Active"
          value={num(active)}
          lines={[share !== null ? `${share}% of subscriptions created` : null]}
          icon={<IconChecks size={20} />}
          color="green"
        />
        <StatCard
          label="Revenue collected"
          value={rupees(data.revenue_collected_paise)}
          title={rupeesExact(data.revenue_collected_paise)}
          lines={[
            `${num(data.setup_count)} setups · ${rupees(data.setup_revenue_collected_paise)}`,
            `${num(data.renewal_count)} renewals · ${rupees(data.renewal_revenue_collected_paise)}`,
            `${num(data.one_time_paid_count)} top-ups · ${rupees(data.one_time_revenue_collected_paise)}`,
          ]}
          icon={<IconCoin size={20} />}
          color="cyan"
        />
        <StatCard
          label="Upcoming renewals"
          value={rupees(data.upcoming_renewals_value_paise)}
          title={rupeesExact(data.upcoming_renewals_value_paise)}
          lines={[
            `${num(data.upcoming_renewals_count)} scheduled in window`,
            `${rupees(data.upcoming_renewals_all_value_paise)} across ${num(data.upcoming_renewals_all_count)} active`,
          ]}
          icon={<IconCalendarDue size={20} />}
          color="orange"
        />
      </SimpleGrid>
      <SimpleGrid cols={{ base: 1, md: 2, xl: 3 }} spacing="md">
        <Breakdown
          title="Subscriptions by state"
          byState={data.subscriptions_by_state}
          total={data.subscriptions_total}
          note="Includes expired and failed checkouts created in this window."
        />
        <Breakdown
          title="Renewals by state"
          byState={data.transactions_by_state}
          total={data.transactions_total}
          valueByState={data.transactions_value_by_state_paise}
        />
        <Breakdown
          title="One-time payments by state"
          byState={data.one_time_by_state}
          total={data.one_time_total}
          valueByState={data.one_time_value_by_state_paise}
        />
      </SimpleGrid>
    </Stack>
  );
}

/** Gateway summary: totals and state breakdowns for a date window (default today). */
export function RazorpaySummaryPage({ gateway = "razorpay" }: { gateway?: "razorpay" | "cashfree" }) {
  const { app } = useAppContext();
  const [range, setRange] = useState(() => presetRange(0));
  const invalid = isInvalid(range);
  const summary = useRazorpaySummary(app.id, range, !invalid, gateway);
  const d = summary.data;
  const empty =
    d &&
    d.subscriptions_total === 0 &&
    d.transactions_total === 0 &&
    d.one_time_total === 0 &&
    d.upcoming_renewals_count === 0;
  const label = gateway === "cashfree" ? `Cashfree · ${app.cashfree_environment || "SANDBOX"}` : `Razorpay · ${app.razorpay_environment}`;

  return (
    <Stack gap={0}>
      <PageTitle
        title="Summary"
        description={label}
        actions={
          <>
            {summary.dataUpdatedAt > 0 && !summary.isFetching && (
              <Text size="xs" c="dimmed">
                Updated {new Date(summary.dataUpdatedAt).toLocaleTimeString("en-IN", { hour: "2-digit", minute: "2-digit" })}
              </Text>
            )}
            <Button
              variant="default"
              size="xs"
              leftSection={<IconRefresh size={14} />}
              loading={summary.isFetching}
              disabled={invalid}
              onClick={() => summary.refetch()}
            >
              Refresh
            </Button>
          </>
        }
      />
      <Box mb="lg">
        <DateRangeFilter value={range} onChange={setRange} />
      </Box>
      {summary.isError && (
        <Alert color="red" mb="lg" title="Could not load the summary">
          <Group justify="space-between">
            <Text size="sm">{errorMessage(summary.error)}</Text>
            <Button size="xs" variant="white" color="red" onClick={() => summary.refetch()}>
              Try again
            </Button>
          </Group>
        </Alert>
      )}
      {!d ? (
        summary.isPending && !invalid ? <SummarySkeleton /> : null
      ) : empty ? (
        <Paper withBorder>
          <EmptyState
            icon={<IconInbox size={30} stroke={1.5} />}
            title="No activity in this window"
            description="Try a wider date range, or integrate using the URLs in the Integration guide."
          />
        </Paper>
      ) : (
        <Box style={{ opacity: summary.isPlaceholderData ? 0.6 : 1, transition: "opacity 120ms" }}>
          <RazorpaySummaryView data={d} />
        </Box>
      )}
    </Stack>
  );
}
