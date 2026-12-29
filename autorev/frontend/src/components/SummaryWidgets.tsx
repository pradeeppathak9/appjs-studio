import { Box, Group, Paper, Progress, SimpleGrid, Skeleton, Stack, Text, Tooltip } from "@mantine/core";
import type { ReactNode } from "react";
import { humanize, num, rupees, rupeesExact } from "../lib/format";
import { stateColor } from "../lib/states";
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
  valueByState,
  note,
}: {
  title: string;
  byState: Record<string, number>;
  total: number;
  valueByState?: Record<string, number>;
  note?: string;
}) {
  const entries = Object.entries(byState).sort((a, b) => b[1] - a[1]);
  return (
    <Paper withBorder p="lg" shadow="xs">
      <Text fw={600} size="sm" mb="md">
        {title}
      </Text>
      {total === 0 ? (
        <Text size="sm" c="dimmed">
          Nothing in this window.
        </Text>
      ) : (
        <Stack gap={10}>
          {entries.map(([state, count]) => {
            const pct = total > 0 ? (count / total) * 100 : 0;
            const color = stateColor(state);
            return (
              <Group key={state} gap={8} wrap="nowrap">
                <StatusDot color={color} />
                <Text size="xs" w={140} truncate title={state} style={{ flexShrink: 0 }}>
                  {humanize(state)}
                </Text>
                <Progress
                  value={pct}
                  color={color}
                  size="sm"
                  style={{ flex: 1, minWidth: 30 }}
                  aria-label={`${humanize(state)} ${pct.toFixed(0)}%`}
                />
                <Text size="xs" fw={600} w={56} ta="right" className="tabular" style={{ flexShrink: 0 }}>
                  {num(count)}
                </Text>
                <Text size="xs" c="dimmed" w={36} ta="right" className="tabular" style={{ flexShrink: 0 }}>
                  {pct >= 0.1 ? `${pct.toFixed(0)}%` : "<1%"}
                </Text>
                {valueByState && (
                  <Tooltip label={rupeesExact(valueByState[state])}>
                    <Text size="xs" c="dimmed" w={84} ta="right" className="tabular" style={{ flexShrink: 0 }}>
                      {rupees(valueByState[state])}
                    </Text>
                  </Tooltip>
                )}
              </Group>
            );
          })}
          {note && (
            <Text size="xs" c="dimmed" mt={4} pt="sm" style={{ borderTop: "1px solid var(--mantine-color-default-border)" }}>
              {note}
            </Text>
          )}
        </Stack>
      )}
    </Paper>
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
      <SimpleGrid cols={{ base: 1, md: 2, xl: 3 }} spacing="md">
        {[0, 1, 2].map((i) => (
          <Skeleton key={i} height={220} radius="md" />
        ))}
      </SimpleGrid>
    </Stack>
  );
}
