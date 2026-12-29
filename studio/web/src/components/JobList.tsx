import {
  ActionIcon,
  Alert,
  Badge,
  Box,
  Center,
  Group,
  Image,
  Paper,
  SegmentedControl,
  Select,
  Stack,
  Table,
  Text,
  Title,
  Tooltip,
} from "@mantine/core";
import { IconBrandAndroid, IconDeviceDesktop, IconInbox, IconPhoto, IconX } from "@tabler/icons-react";
import { useState } from "react";
import { errorMessage } from "../api/client";
import { useAppJobs, useAppTemplates, useManageTemplates, type JobFilter } from "../api/queries";
import type { Job } from "../api/types";
import { useCurrentApp } from "../auth/appContext";
import { canEdit } from "../auth/roles";
import { useSession } from "../auth/session";
import { age, shortId } from "../lib/format";
import { jobOrigin } from "../lib/jobs";
import { JOB_STATUSES, useJobFilters, type JobFilters } from "../lib/useJobFilters";
import { JobStatusBadge } from "./common";
import { EmptyState, ListSkeleton } from "./ui";

function TemplateFilter({ value, onChange }: { value?: string; onChange: (v?: string) => void }) {
  const app = useCurrentApp();
  const editor = canEdit(app.role);
  const manage = useManageTemplates(app.id, editor);
  const active = useAppTemplates(app.id, !editor);
  const options = (editor ? manage.data : active.data)?.map((t) => ({ value: t.id, label: t.title })) ?? [];
  return (
    <Select
      size="xs"
      placeholder="Any template"
      data={options}
      value={value ?? null}
      onChange={(v) => onChange(v ?? undefined)}
      clearable
      searchable
      w={170}
      aria-label="Template filter"
    />
  );
}

function what(job: Job, editor: boolean): string {
  if (job.template) return job.template.title;
  const prompt = typeof job.request.prompt === "string" ? job.request.prompt : "";
  return editor && prompt ? prompt : "Free prompt";
}

function Thumb({ job }: { job: Job }) {
  const asset = job.assets.find((a) => a.mime_type.startsWith("image/"));
  return asset ? (
    <Image src={asset.url} alt="" h={36} w={36} fit="cover" radius="sm" />
  ) : (
    <Center h={36} w={36} bg="var(--app-subtle)" c="dimmed" style={{ borderRadius: 6 }}>
      <IconPhoto size={16} stroke={1.4} />
    </Center>
  );
}

function Source({ job }: { job: Job }) {
  const fromApp = !job.created_by && !!job.app;
  const Icon = fromApp ? IconBrandAndroid : IconDeviceDesktop;
  return (
    <Tooltip label={fromApp ? "Android app" : "Console"}>
      <Box c="dimmed" style={{ display: "inline-flex" }} aria-label={fromApp ? "from the Android app" : "from the console"}>
        <Icon size={16} stroke={1.6} />
      </Box>
    </Tooltip>
  );
}

/** The current app's jobs, with filters. Testers only ever get their own (the server enforces it). */
export function JobList({
  selectedId,
  onSelect,
  title = "Jobs",
}: {
  selectedId?: string;
  onSelect: (id: string, visibleIds?: string[]) => void;
  title?: string;
}) {
  const me = useSession();
  const app = useCurrentApp();
  const editor = canEdit(app.role);
  const [{ status, template, scope, source, app_user_id, user_name }, setFilters] = useJobFilters();

  const filter: JobFilter = { status, template };
  if (editor && scope === "mine" && source !== "app" && !app_user_id) filter.created_by = me.id;
  if (editor && source !== "any") filter.source = source;
  if (editor && app_user_id) filter.app_user_id = app_user_id;
  const jobs = useAppJobs(app.id, filter);
  const shown = jobs.data?.items.length ?? 0;
  // The counts don't depend on the filters: keep them while a new filter loads.
  const [counts, setCounts] = useState(jobs.data?.counts);
  if (jobs.data && jobs.data.counts !== counts) setCounts(jobs.data.counts);

  return (
    <Stack gap="sm">
      <Group justify="space-between" wrap="wrap">
        <Group gap="xs" align="baseline">
          <Title order={3} fz={18}>
            {title}
          </Title>
          {counts && (
            <Text size="sm" c="dimmed" className="tabular" data-testid="job-counts">
              {counts.total.toLocaleString("en-IN")} total · {counts.running} running
              {counts.queued > 0 && ` · ${counts.queued} queued`}
            </Text>
          )}
        </Group>
        <Group gap="xs" wrap="wrap">
          {editor && (
            <>
              <SegmentedControl
                size="xs"
                value={scope}
                onChange={(v) => setFilters({ scope: v as JobFilters["scope"] })}
                data={[
                  { value: "mine", label: "Mine" },
                  { value: "everyone", label: "Everyone" },
                ]}
              />
              <Select
                size="xs"
                w={140}
                aria-label="Source filter"
                data={[
                  { value: "any", label: "Any source" },
                  { value: "console", label: "Console" },
                  { value: "app", label: "Android app" },
                ]}
                value={source}
                onChange={(v) => setFilters({ source: (v as JobFilters["source"]) ?? "any" })}
                allowDeselect={false}
              />
            </>
          )}
          <Select
            size="xs"
            placeholder="Any status"
            data={[...JOB_STATUSES]}
            value={status ?? null}
            onChange={(v) => setFilters({ status: (v as JobFilters["status"]) ?? undefined })}
            clearable
            w={130}
            aria-label="Status filter"
          />
          <TemplateFilter value={template} onChange={(v) => setFilters({ template: v })} />
          {editor && app_user_id && (
            <Badge
              variant="light"
              color="blue"
              size="md"
              tt="none"
              pr={4}
              data-testid="user-filter-chip"
              rightSection={
                <ActionIcon
                  size="xs"
                  variant="transparent"
                  color="blue"
                  aria-label="Clear user filter"
                  onClick={() => setFilters({ app_user_id: undefined, user_name: undefined })}
                >
                  <IconX size={12} />
                </ActionIcon>
              }
            >
              User: {user_name || shortId(app_user_id)}
            </Badge>
          )}
        </Group>
      </Group>
      {jobs.error && <Alert color="red">{errorMessage(jobs.error)}</Alert>}
      <Paper withBorder className="table-card">
        {jobs.isPending ? (
          <Box p="md">
            <ListSkeleton rows={4} />
          </Box>
        ) : jobs.data?.items.length === 0 ? (
          <EmptyState
            icon={<IconInbox size={26} stroke={1.5} />}
            title="No jobs yet"
            description={editor ? "Jobs from tests, free prompts and the Android app appear here." : "Run a template to see your jobs here."}
          />
        ) : (
          <Table.ScrollContainer minWidth={720}>
            <Table data-testid="job-list" verticalSpacing="xs">
              <Table.Thead>
                <Table.Tr>
                  <Table.Th w={52} />
                  <Table.Th>Status</Table.Th>
                  <Table.Th>Template / prompt</Table.Th>
                  <Table.Th w={40}>Src</Table.Th>
                  <Table.Th>By</Table.Th>
                  <Table.Th>Model</Table.Th>
                  <Table.Th>When</Table.Th>
                </Table.Tr>
              </Table.Thead>
              <Table.Tbody>
                {jobs.data?.items.map((j) => (
                  <Table.Tr
                    key={j.id}
                    data-job={j.id}
                    onClick={() => onSelect(j.id, jobs.data?.items.map((x) => x.id))}
                    onKeyDown={(e) => e.key === "Enter" && onSelect(j.id, jobs.data?.items.map((x) => x.id))}
                    tabIndex={0}
                    style={{ cursor: "pointer" }}
                    bg={j.id === selectedId ? "var(--mantine-primary-color-light)" : undefined}
                  >
                    <Table.Td>
                      <Thumb job={j} />
                    </Table.Td>
                    <Table.Td>
                      <Group gap={4} wrap="nowrap">
                        <JobStatusBadge status={j.status} />
                        {j.attempt > 1 && (
                          <Text size="xs" c="dimmed">
                            try {j.attempt}
                          </Text>
                        )}
                      </Group>
                    </Table.Td>
                    <Table.Td maw={260}>
                      <Text size="sm" fw={500} truncate>
                        {what(j, editor)}
                      </Text>
                      <Text size="xs" c="dimmed" ff="monospace">
                        {shortId(j.id)}
                        {j.template?.version ? ` · v${j.template.version}` : ""}
                      </Text>
                    </Table.Td>
                    <Table.Td>
                      <Source job={j} />
                    </Table.Td>
                    <Table.Td>
                      <Text size="sm" truncate maw={220}>
                        {jobOrigin(j)}
                      </Text>
                    </Table.Td>
                    <Table.Td>
                      <Text size="xs" c="dimmed">
                        {j.provider}/{j.model}
                      </Text>
                    </Table.Td>
                    <Table.Td>
                      <Text size="sm" c="dimmed" className="tabular">
                        {age(j.created_at)}
                      </Text>
                    </Table.Td>
                  </Table.Tr>
                ))}
              </Table.Tbody>
            </Table>
          </Table.ScrollContainer>
        )}
      </Paper>
      {shown > 0 && (
        <Text size="xs" c="dimmed" className="tabular" data-testid="jobs-shown">
          {shown < jobs.data!.total ? `Latest ${shown} of ` : ""}
          {jobs.data!.total.toLocaleString("en-IN")} {jobs.data!.total === 1 ? "job matches" : "jobs match"} these filters
        </Text>
      )}
    </Stack>
  );
}
