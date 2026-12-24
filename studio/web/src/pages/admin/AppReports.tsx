import { Anchor, Badge, Button, SegmentedControl, Table, Text } from "@mantine/core";
import { IconFlag } from "@tabler/icons-react";
import { notifications } from "@mantine/notifications";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { Link } from "react-router";
import { api, errorMessage, unwrap } from "../../api/client";
import type { AppDetail } from "../../api/types";
import { EmptyState, Section } from "../../components/ui";
import { formatDate } from "../../lib/format";

type Status = "open" | "resolved";

const REASONS: Record<string, string> = {
  sexual: "Sexual",
  violent: "Violent",
  hateful: "Hateful",
  illegal: "Illegal",
  other: "Other",
};

/** End users' reports of images the app generated for them (Google Play's AI-Generated Content policy). */
export function AppReports({ app }: { app: AppDetail }) {
  const qc = useQueryClient();
  const [status, setStatus] = useState<Status>("open");
  const queryKey = ["admin", "apps", app.id, "reports", status];
  const reports = useQuery({
    queryKey,
    queryFn: () =>
      unwrap(
        api.GET("/v1/admin/apps/{app_id}/reports", {
          params: { path: { app_id: app.id }, query: { status, limit: 100 } },
        }),
      ),
  });
  const setReport = useMutation({
    mutationFn: ({ id, to }: { id: string; to: Status }) =>
      unwrap(
        api.PUT("/v1/admin/apps/{app_id}/reports/{report_id}", {
          params: { path: { app_id: app.id, report_id: id } },
          body: { status: to },
        }),
      ),
    onSuccess: () => qc.invalidateQueries({ queryKey: ["admin", "apps", app.id, "reports"] }),
    onError: (e) => notifications.show({ color: "red", message: errorMessage(e) }),
  });

  const items = reports.data?.items ?? [];
  return (
    <Section
      title="Reports"
      icon={<IconFlag size={18} />}
      description="Generated images that users reported from the app. Open one to see it, then resolve it."
      actions={
        <SegmentedControl
          size="xs"
          value={status}
          onChange={(v) => setStatus(v as Status)}
          data={[
            { value: "open", label: "Open" },
            { value: "resolved", label: "Resolved" },
          ]}
        />
      }
      testId="app-reports"
    >
      {items.length === 0 ? (
        <EmptyState
          compact
          icon={<IconFlag size={20} />}
          title={reports.isLoading ? "Loading…" : status === "open" ? "No open reports" : "No resolved reports"}
        />
      ) : (
        <Table.ScrollContainer minWidth={640}>
          <Table verticalSpacing="xs">
            <Table.Thead>
              <Table.Tr>
                <Table.Th>Reported</Table.Th>
                <Table.Th>Reason</Table.Th>
                <Table.Th>Note</Table.Th>
                <Table.Th>Image</Table.Th>
                <Table.Th />
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {items.map((r) => (
                <Table.Tr key={r.id}>
                  <Table.Td>{formatDate(r.created_at)}</Table.Td>
                  <Table.Td>
                    <Badge variant="light" color={r.reason === "other" ? "gray" : "red"}>
                      {REASONS[r.reason] ?? r.reason}
                    </Badge>
                  </Table.Td>
                  <Table.Td>
                    <Text size="sm" lineClamp={2}>
                      {r.note ?? "—"}
                    </Text>
                  </Table.Td>
                  <Table.Td>
                    <Anchor component={Link} to={`/jobs/${r.job_id}`} size="sm">
                      Open
                    </Anchor>
                  </Table.Td>
                  <Table.Td>
                    <Button
                      size="xs"
                      variant="default"
                      loading={setReport.isPending && setReport.variables?.id === r.id}
                      onClick={() => setReport.mutate({ id: r.id, to: r.status === "open" ? "resolved" : "open" })}
                    >
                      {r.status === "open" ? "Resolve" : "Reopen"}
                    </Button>
                  </Table.Td>
                </Table.Tr>
              ))}
            </Table.Tbody>
          </Table>
        </Table.ScrollContainer>
      )}
    </Section>
  );
}
