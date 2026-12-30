/** The app dashboard's Summary tab (global admins only): end-user signups, trial conversions &
 * cancellations, live subscriptions, checkouts, coin top-ups, and app generations over an IST date window. */
import { Alert, Box, Button, Group, SimpleGrid, Stack, Text, Title } from "@mantine/core";
import { IconChecks, IconPhoto, IconRefresh, IconSparkles, IconUsers } from "@tabler/icons-react";
import { useState } from "react";
import { Link } from "react-router";
import { errorMessage } from "../../api/client";
import { useAppSummary } from "../../api/queries";
import type { AppSummary } from "../../api/types";
import { useCurrentApp } from "../../auth/appContext";
import { Breakdown, DateRangeFilter, StatCard, SummarySkeleton } from "../../components/SummaryWidgets";
import { formatPrice } from "../../lib/billing";
import { isInvalid, presetRange } from "../../lib/dateRange";
import { fmtNum } from "../../lib/format";

const SUB_LABELS: Record<string, string> = {
  active_trial: "Active trial",
  trial_cancelling: "Trial cancelling",
  trial_cancelled: "Trial cancelled",
  trial_expired: "Trial expired",
  converted_paid: "Converted to paid",
  direct_paid: "Direct paid",
  manual: "Manual grant",
};

const SUB_COLORS: Record<string, string> = {
  active_trial: "blue",
  trial_cancelling: "orange",
  trial_cancelled: "red",
  trial_expired: "gray",
  converted_paid: "green",
  direct_paid: "teal",
  manual: "violet",
};

const ORDER_COLORS: Record<string, string> = {
  active: "green",
  paid: "green",
  pending: "yellow",
  failed: "red",
  cancelled: "gray",
};

const JOB_COLORS: Record<string, string> = {
  succeeded: "green",
  failed: "red",
  running: "blue",
  queued: "gray",
};

function AppSummaryView({ data }: { data: AppSummary }) {
  const trialConvPct =
    data.signups_total > 0 ? Math.round((data.signups_converted_to_trial / data.signups_total) * 100) : null;
  const google = data.signups_by_method.google ?? 0;
  const phone = data.signups_by_method.phone ?? 0;
  const methodSplit =
    google > 0 || phone > 0
      ? [google > 0 ? `${fmtNum(google)} Google` : null, phone > 0 ? `${fmtNum(phone)} Phone` : null]
          .filter(Boolean)
          .join(" · ")
      : null;

  const liveActive = data.live_paid_active + data.live_trials_active + data.live_trials_cancelling;
  const jobsSucceeded = data.jobs_by_status.succeeded ?? 0;
  const jobsFailed = data.jobs_by_status.failed ?? 0;
  const volumeMinor = data.checkout_revenue_minor + data.topups_revenue_minor;

  return (
    <Stack gap="lg">
      <SimpleGrid cols={{ base: 1, xs: 2, lg: 4 }} spacing="md">
        <StatCard
          label="User signups"
          value={fmtNum(data.signups_total)}
          lines={[
            trialConvPct !== null
              ? `${trialConvPct}% converted to trial (${fmtNum(data.signups_converted_to_trial)})`
              : "No signups in this window",
            methodSplit,
            `${fmtNum(data.users_active_in_window)} active · ${fmtNum(data.users_all_time)} total`,
          ]}
          icon={<IconUsers size={20} />}
          color="indigo"
        />
        <StatCard
          label="Trials started"
          value={fmtNum(data.trials_started)}
          lines={[
            `${fmtNum(data.trials_active)} active · ${fmtNum(data.trials_cancelling)} cancelling`,
            `${fmtNum(data.trials_cancelled + data.trials_expired)} cancelled/expired · ${fmtNum(data.trials_converted)} converted`,
          ]}
          icon={<IconSparkles size={20} />}
          color="violet"
        />
        <StatCard
          label="Active subscriptions"
          value={fmtNum(liveActive)}
          lines={[
            `${fmtNum(data.live_paid_active)} paid · ${fmtNum(data.live_trials_active)} on trial · ${fmtNum(data.live_trials_cancelling)} cancelling`,
            `${fmtNum(data.live_cancelled_total)} cancelled/expired all-time`,
          ]}
          icon={<IconChecks size={20} />}
          color="green"
        />
        <StatCard
          label="App generations"
          value={fmtNum(data.jobs_total)}
          lines={[
            `${fmtNum(jobsSucceeded)} succeeded · ${fmtNum(jobsFailed)} failed · ${fmtNum(data.jobs_unique_users)} users`,
            `${fmtNum(data.credits_spent)} coins used`,
            volumeMinor > 0 ? `${formatPrice(volumeMinor, data.currency)} checkouts & top-ups` : null,
          ]}
          icon={<IconPhoto size={20} />}
          color="cyan"
        />
      </SimpleGrid>

      <SimpleGrid cols={{ base: 1, md: 2 }} spacing="md">
        <Breakdown
          title="Trials & subscriptions"
          byState={data.subscriptions_by_state}
          total={data.subscriptions_total}
          labels={SUB_LABELS}
          colors={SUB_COLORS}
          note="Subscriptions created in this window, grouped by current lifecycle status."
        />
        <Breakdown
          title="Checkouts by status"
          byState={data.checkouts_by_status}
          total={data.checkouts_total}
          colors={ORDER_COLORS}
          valueByStateMinor={data.checkouts_value_by_status_minor}
          currency={data.currency}
          note="Initial plan and trial checkouts created in this window."
        />
        <Breakdown
          title="Generations by status"
          byState={data.jobs_by_status}
          total={data.jobs_total}
          colors={JOB_COLORS}
          note="Signed-in app generations only (console test runs excluded)."
        />
        <Breakdown
          title="Coin top-ups by status"
          byState={data.topups_by_status}
          total={data.topups_total}
          colors={ORDER_COLORS}
          valueByStateMinor={data.topups_value_by_status_minor}
          currency={data.currency}
          note={
            data.topups_paid_count > 0
              ? `${fmtNum(data.topups_credits_sold)} coins sold across ${fmtNum(data.topups_paid_count)} paid top-ups.`
              : undefined
          }
        />
      </SimpleGrid>
    </Stack>
  );
}

export function AppSummaryPage() {
  const current = useCurrentApp();
  const [range, setRange] = useState(() => presetRange(0));
  const invalid = isInvalid(range);
  const summary = useAppSummary(current.id, range, !invalid);
  const d = summary.data;

  return (
    <Stack gap="md" data-testid="app-summary-page">
      <Group justify="space-between" align="flex-end" wrap="wrap" gap="sm">
        <div>
          <Title order={3} fz={18}>
            Summary
          </Title>
          <Text size="sm" c="dimmed">
            Signups, trial conversions, cancellations, and app activity for {current.name}.
          </Text>
        </div>
        <Group gap="sm" wrap="wrap">
          {summary.dataUpdatedAt > 0 && !summary.isFetching && (
            <Text size="xs" c="dimmed">
              Updated{" "}
              {new Date(summary.dataUpdatedAt).toLocaleTimeString("en-IN", { hour: "2-digit", minute: "2-digit" })}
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
          <Button
            component={Link}
            to={`/apps/${current.id}/users`}
            variant="light"
            size="xs"
            leftSection={<IconUsers size={14} />}
          >
            View users
          </Button>
        </Group>
      </Group>

      <DateRangeFilter value={range} onChange={setRange} />

      {summary.isError && (
        <Alert color="red" title="Could not load the summary">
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
      ) : (
        <Box style={{ opacity: summary.isPlaceholderData ? 0.6 : 1, transition: "opacity 120ms" }}>
          <AppSummaryView data={d} />
        </Box>
      )}
    </Stack>
  );
}
