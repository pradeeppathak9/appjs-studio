import {
  Box,
  Group,
  Paper,
  Progress,
  SegmentedControl,
  SimpleGrid,
  Skeleton,
  Stack,
  Text,
  TextInput,
  Tooltip,
} from "@mantine/core";
import type { ReactNode } from "react";
import { formatPrice } from "../lib/billing";
import { formatWindow, isInvalid, PRESETS, presetOf, rangeForPreset, type DateRange } from "../lib/dateRange";
import { fmtNum } from "../lib/format";
import { StatusDot } from "./ui";

export function StatCard({
  label,
  value,
  title,
  lines,
  icon,
  color,
}: {
  label: string;
  value: string;
  title?: string;
  lines: (string | null)[];
  icon: ReactNode;
  color: string;
}) {
  return (
    <Paper
      withBorder
      p="lg"
      shadow="xs"
      style={{ borderTop: `3px solid var(--mantine-color-${color}-6)` }}
    >
      <Group justify="space-between" align="flex-start" wrap="nowrap">
        <Text size="xs" fw={600} c="dimmed" tt="uppercase" style={{ letterSpacing: "0.05em" }}>
          {label}
        </Text>
        <Box c={`${color}.6`}>{icon}</Box>
      </Group>
      <Tooltip label={title} disabled={!title}>
        <Text fw={700} fz={28} lh={1.2} mt={6} className="tabular" w="fit-content">
          {value}
        </Text>
      </Tooltip>
      {lines.filter(Boolean).map((l) => (
        <Text key={l} size="xs" c="dimmed" mt={4}>
          {l}
        </Text>
      ))}
    </Paper>
  );
}

export function Breakdown({
  title,
  byState,
  total,
  labels,
  colors,
  valueByStateMinor,
  currency = "INR",
  note,
}: {
  title: string;
  byState: Record<string, number>;
  total: number;
  labels?: Record<string, string>;
  colors?: Record<string, string>;
  valueByStateMinor?: Record<string, number>;
  currency?: string;
  note?: string;
}) {
  const entries = Object.entries(byState).sort((a, b) => b[1] - a[1]);
  const labelOf = (state: string) =>
    labels?.[state] ?? state.charAt(0).toUpperCase() + state.slice(1).replace(/_/g, " ");
  const colorOf = (state: string) => colors?.[state] ?? "gray";

  return (
    <Paper withBorder p="lg" shadow="xs">
      <Text fw={600} size="sm" mb="md">
        {title}
      </Text>
      {total === 0 || entries.length === 0 ? (
        <Text size="sm" c="dimmed">
          Nothing in this window.
        </Text>
      ) : (
        <Stack gap={10}>
          {entries.map(([state, count]) => {
            const pct = total > 0 ? (count / total) * 100 : 0;
            const color = colorOf(state);
            const label = labelOf(state);
            return (
              <Group key={state} gap={8} wrap="nowrap">
                <StatusDot color={color} />
                <Text size="xs" w={140} truncate title={label} style={{ flexShrink: 0 }}>
                  {label}
                </Text>
                <Progress
                  value={pct}
                  color={color}
                  size="sm"
                  style={{ flex: 1, minWidth: 30 }}
                  aria-label={`${label} ${pct.toFixed(0)}%`}
                />
                <Text size="xs" fw={600} w={56} ta="right" className="tabular" style={{ flexShrink: 0 }}>
                  {fmtNum(count)}
                </Text>
                <Text size="xs" c="dimmed" w={36} ta="right" className="tabular" style={{ flexShrink: 0 }}>
                  {pct >= 0.1 ? `${pct.toFixed(0)}%` : "<1%"}
                </Text>
                {valueByStateMinor && (
                  <Text size="xs" c="dimmed" w={84} ta="right" className="tabular" style={{ flexShrink: 0 }}>
                    {formatPrice(valueByStateMinor[state] ?? 0, currency)}
                  </Text>
                )}
              </Group>
            );
          })}
          {note && (
            <Text
              size="xs"
              c="dimmed"
              mt={4}
              pt="sm"
              style={{ borderTop: "1px solid var(--mantine-color-default-border)" }}
            >
              {note}
            </Text>
          )}
        </Stack>
      )}
    </Paper>
  );
}

/** Today / 7 days / 30 days / All, plus custom start and end dates (IST calendar dates). */
export function DateRangeFilter({ value, onChange }: { value: DateRange; onChange: (r: DateRange) => void }) {
  const preset = presetOf(value);
  const invalid = isInvalid(value);
  return (
    <Group gap="sm" wrap="wrap" align="center">
      <SegmentedControl
        size="xs"
        value={preset ?? ""}
        onChange={(v) => onChange(rangeForPreset(v))}
        data={PRESETS.map((p) => ({ value: p.value, label: p.label }))}
        aria-label="Date range"
      />
      <Group gap={4} wrap="nowrap">
        <TextInput
          type="date"
          size="xs"
          aria-label="Start date"
          value={value.start}
          max={value.end || undefined}
          onChange={(e) => onChange({ ...value, start: e.currentTarget.value })}
          error={invalid}
        />
        <Text c="dimmed" size="sm">
          –
        </Text>
        <TextInput
          type="date"
          size="xs"
          aria-label="End date"
          value={value.end}
          min={value.start || undefined}
          onChange={(e) => onChange({ ...value, end: e.currentTarget.value })}
          error={invalid}
        />
      </Group>
      <Text size="xs" c={invalid ? "red" : "dimmed"}>
        {invalid
          ? "Start date must not be after end date."
          : `${formatWindow(value)}${value.start || value.end ? " · IST" : ""}`}
      </Text>
    </Group>
  );
}

export function SummarySkeleton() {
  return (
    <Stack gap="lg">
      <SimpleGrid cols={{ base: 1, xs: 2, lg: 4 }} spacing="md">
        {[0, 1, 2, 3].map((i) => (
          <Skeleton key={i} height={124} radius="md" />
        ))}
      </SimpleGrid>
      <SimpleGrid cols={{ base: 1, md: 2 }} spacing="md">
        {[0, 1, 2, 3].map((i) => (
          <Skeleton key={i} height={200} radius="md" />
        ))}
      </SimpleGrid>
    </Stack>
  );
}
