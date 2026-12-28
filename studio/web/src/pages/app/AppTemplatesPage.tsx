import {
  ActionIcon,
  Alert,
  Badge,
  Box,
  Button,
  Card,
  Center,
  Group,
  Image,
  Menu,
  Modal,
  Paper,
  SegmentedControl,
  Select,
  SimpleGrid,
  Skeleton,
  Stack,
  Table,
  Text,
  TextInput,
  Title,
  Tooltip,
} from "@mantine/core";
import { notifications } from "@mantine/notifications";
import {
  IconArrowDown,
  IconArrowUp,
  IconCopy,
  IconDots,
  IconEye,
  IconEyeOff,
  IconFlask,
  IconGripVertical,
  IconLayoutGrid,
  IconPencil,
  IconPhoto,
  IconPlus,
  IconSearch,
  IconTable,
  IconTemplate,
  IconTrash,
  IconX,
} from "@tabler/icons-react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useState, type DragEvent } from "react";
import { Link, useNavigate } from "react-router";
import { api, errorWithDetails, errorMessage, unwrap } from "../../api/client";
import { keys, useAppTemplates, useManageTemplates, useMyApps, useTemplateUsage } from "../../api/queries";
import type { TemplateFull, TemplateUsage } from "../../api/types";
import { useCurrentApp } from "../../auth/appContext";
import { canEdit } from "../../auth/roles";
import { RequiresBadge, TemplateStatusBadge } from "../../components/common";
import { CoverImage, TemplateCard } from "../../components/TemplateCard";
import { AppAvatar, EmptyState } from "../../components/ui";
import { age } from "../../lib/format";
import { moveItem } from "../../lib/reorder";
import { byMostUsed, USAGE_PERIODS, usageText } from "../../lib/usage";

const VIEW_KEY = "studio-templates-view";
type View = "grid" | "table";

export const UNCATEGORIZED = "__none__";

export type TemplateFilters = {
  category: string;
  tag: string;
  status?: string;
  query: string;
};

type FilterableTemplate =
  | { title: string; slug: string; status?: string; current: { category?: string | null; tags?: string[] | null } }
  | { title: string; slug: string; status?: string; category?: string | null; tags?: string[] | null };

function templateCategory(t: FilterableTemplate): string {
  const raw = "current" in t ? t.current.category : t.category;
  return (raw ?? "").trim();
}

function templateTags(t: FilterableTemplate): string[] {
  const raw = "current" in t ? t.current.tags : t.tags;
  return (raw ?? []).map((x) => x.trim()).filter(Boolean);
}

// eslint-disable-next-line react-refresh/only-export-components
export function extractFilterOptions(items: FilterableTemplate[]) {
  const categoryCounts = new Map<string, number>();
  const tagCounts = new Map<string, number>();
  let uncategorized = 0;

  for (const item of items) {
    const cat = templateCategory(item);
    if (cat) {
      categoryCounts.set(cat, (categoryCounts.get(cat) ?? 0) + 1);
    } else {
      uncategorized += 1;
    }
    const seenTags = new Set(templateTags(item));
    for (const tag of seenTags) {
      tagCounts.set(tag, (tagCounts.get(tag) ?? 0) + 1);
    }
  }

  const categories = [
    { value: "all", label: "All categories" },
    ...[...categoryCounts.entries()]
      .sort(([a], [b]) => a.localeCompare(b))
      .map(([cat, count]) => ({ value: cat, label: `${cat} (${count})` })),
    ...(uncategorized > 0 ? [{ value: UNCATEGORIZED, label: `Uncategorized (${uncategorized})` }] : []),
  ];

  const tags = [
    { value: "all", label: "All tags" },
    ...[...tagCounts.entries()]
      .sort(([a], [b]) => a.localeCompare(b))
      .map(([tag, count]) => ({ value: tag, label: `${tag} (${count})` })),
  ];

  return { categories, tags };
}

// eslint-disable-next-line react-refresh/only-export-components
export function filterTemplates<T extends FilterableTemplate>(items: T[], filters: TemplateFilters): T[] {
  const q = filters.query.trim().toLowerCase();
  return items.filter((item) => {
    if (filters.category !== "all") {
      const cat = templateCategory(item);
      if (filters.category === UNCATEGORIZED) {
        if (cat !== "") return false;
      } else if (cat !== filters.category) {
        return false;
      }
    }
    if (filters.tag !== "all") {
      if (!templateTags(item).includes(filters.tag)) return false;
    }
    if (filters.status && filters.status !== "all") {
      if (item.status !== filters.status) return false;
    }
    if (q) {
      const cat = templateCategory(item).toLowerCase();
      const tags = templateTags(item);
      const matches =
        item.title.toLowerCase().includes(q) ||
        item.slug.toLowerCase().includes(q) ||
        cat.includes(q) ||
        tags.some((t) => t.toLowerCase().includes(q));
      if (!matches) return false;
    }
    return true;
  });
}

function readView(): View {
  try {
    return window.localStorage.getItem(VIEW_KEY) === "table" ? "table" : "grid";
  } catch {
    return "grid";
  }
}

function useRefreshApp() {
  const qc = useQueryClient();
  const app = useCurrentApp();
  return () => {
    qc.invalidateQueries({ queryKey: keys.app(app.id) });
    qc.invalidateQueries({ queryKey: keys.myApps });
  };
}

function CopyDialog({ template, onClose }: { template: TemplateFull; onClose: () => void }) {
  const app = useCurrentApp();
  const myApps = useMyApps();
  const qc = useQueryClient();
  const targets = (myApps.data ?? []).filter((a) => a.id !== app.id && canEdit(a.role));
  const [target, setTarget] = useState<string | null>(null);
  const [slug, setSlug] = useState("");
  const copy = useMutation({
    meta: { quiet: true },
    mutationFn: () =>
      unwrap(
        api.POST("/v1/apps/{app_id}/manage/templates/{template_id}/copy", {
          params: { path: { app_id: app.id, template_id: template.id } },
          body: { target_app_id: target!, slug: slug.trim() || null },
        }),
      ),
    onSuccess: (saved) => {
      const to = targets.find((a) => a.id === target);
      qc.invalidateQueries({ queryKey: keys.app(target!) });
      qc.invalidateQueries({ queryKey: keys.myApps });
      notifications.show({
        color: "green",
        title: "Template copied",
        message: `Copied to ${to?.name ?? "the app"} as draft "${saved.template.slug}"`,
      });
      onClose();
    },
  });
  return (
    <Modal opened onClose={onClose} title={`Copy "${template.title}" to another app`}>
      <Stack>
        <Text size="sm" c="dimmed">
          The copy starts as a draft (version 1) in the target app. Only apps where you can edit are listed.
        </Text>
        {copy.error && <Alert color="red">{errorWithDetails(copy.error)}</Alert>}
        <Select
          label="Target app"
          data={targets.map((a) => ({ value: a.id, label: a.name }))}
          value={target}
          onChange={setTarget}
          placeholder={targets.length ? "Pick an app" : "No other app where you are an editor"}
          allowDeselect={false}
          renderOption={({ option }) => {
            const a = targets.find((x) => x.id === option.value)!;
            return (
              <Group gap="sm">
                <AppAvatar name={a.name} slug={a.slug} size={22} />
                <Text size="sm">{a.name}</Text>
              </Group>
            );
          }}
        />
        <TextInput
          label="New slug"
          description={`Optional; defaults to "${template.slug}"`}
          value={slug}
          onChange={(e) => setSlug(e.currentTarget.value)}
        />
        <Group justify="flex-end">
          <Button variant="default" onClick={onClose}>
            Cancel
          </Button>
          <Button disabled={!target} loading={copy.isPending} onClick={() => copy.mutate()} leftSection={<IconCopy size={16} />}>
            Copy
          </Button>
        </Group>
      </Stack>
    </Modal>
  );
}

function DeleteDialog({ template, onClose }: { template: TemplateFull; onClose: () => void }) {
  const app = useCurrentApp();
  const refresh = useRefreshApp();
  const del = useMutation({
    mutationFn: () =>
      unwrap(
        api.DELETE("/v1/apps/{app_id}/manage/templates/{template_id}", {
          params: { path: { app_id: app.id, template_id: template.id } },
        }),
      ),
    onSuccess: () => {
      refresh();
      notifications.show({ color: "green", title: "Template deleted", message: template.title });
      onClose();
    },
  });
  return (
    <Modal opened onClose={onClose} title={`Delete "${template.title}"?`}>
      <Stack>
        <Text size="sm">
          It disappears from {app.name} and from the Android app right away. Past jobs keep its name.
        </Text>
        <Group justify="flex-end">
          <Button variant="default" onClick={onClose}>
            Cancel
          </Button>
          <Button color="red" loading={del.isPending} onClick={() => del.mutate()} leftSection={<IconTrash size={16} />}>
            Delete template
          </Button>
        </Group>
      </Stack>
    </Modal>
  );
}

type Actions = {
  edit: (t: TemplateFull) => void;
  test: (t: TemplateFull) => void;
  toggle: (t: TemplateFull) => void;
  move: (i: number, d: -1 | 1) => void;
  copy: (t: TemplateFull) => void;
  remove: (t: TemplateFull) => void;
  /** false while saving an order, or while sorted by use (the positions shown aren't the app's) */
  canMove: boolean;
};

type Usage = Map<string, TemplateUsage>;

function ActionsMenu({ t, i, count, a }: { t: TemplateFull; i: number; count: number; a: Actions }) {
  return (
    <Menu position="bottom-end" width={200}>
      <Menu.Target>
        <ActionIcon variant="subtle" color="gray" aria-label={`Actions for ${t.slug}`} onClick={(e) => e.stopPropagation()}>
          <IconDots size={18} />
        </ActionIcon>
      </Menu.Target>
      <Menu.Dropdown onClick={(e) => e.stopPropagation()}>
        <Menu.Item leftSection={<IconFlask size={16} />} onClick={() => a.test(t)}>
          Test
        </Menu.Item>
        <Menu.Item
          leftSection={t.status === "active" ? <IconEyeOff size={16} /> : <IconEye size={16} />}
          onClick={() => a.toggle(t)}
        >
          {t.status === "active" ? "Deactivate" : "Activate"}
        </Menu.Item>
        <Menu.Item leftSection={<IconArrowUp size={16} />} disabled={i === 0 || !a.canMove} onClick={() => a.move(i, -1)}>
          Move up
        </Menu.Item>
        <Menu.Item leftSection={<IconArrowDown size={16} />} disabled={i === count - 1 || !a.canMove} onClick={() => a.move(i, 1)}>
          Move down
        </Menu.Item>
        <Menu.Item leftSection={<IconCopy size={16} />} onClick={() => a.copy(t)}>
          Copy to app…
        </Menu.Item>
        <Menu.Divider />
        <Menu.Item color="red" leftSection={<IconTrash size={16} />} onClick={() => a.remove(t)}>
          Delete
        </Menu.Item>
      </Menu.Dropdown>
    </Menu>
  );
}

/** HTML5 drag-and-drop between items; drop sends the full new order. */
function useDragOrder(enabled: boolean, onDrop: (from: number, to: number) => void) {
  const [from, setFrom] = useState<number | null>(null);
  const [over, setOver] = useState<number | null>(null);
  const reset = () => {
    setFrom(null);
    setOver(null);
  };
  return (i: number) => ({
    draggable: enabled,
    onDragStart: (e: DragEvent) => {
      setFrom(i);
      e.dataTransfer.effectAllowed = "move";
      e.dataTransfer.setData("text/plain", String(i));
    },
    onDragOver: (e: DragEvent) => {
      e.preventDefault();
      if (over !== i) setOver(i);
    },
    onDrop: (e: DragEvent) => {
      e.preventDefault();
      if (from !== null && from !== i) onDrop(from, i);
      reset();
    },
    onDragEnd: reset,
    "data-dragging": from === i || undefined,
    "data-drop-target": (over === i && from !== null && from !== i) || undefined,
  });
}

function DragHandle({ title }: { title: string }) {
  return (
    <Tooltip label="Drag to reorder">
      <span className="drag-handle" aria-label={`Drag ${title} to reorder`} role="img" style={{ display: "inline-flex" }}>
        <IconGripVertical size={16} />
      </span>
    </Tooltip>
  );
}

type ListProps = {
  list: TemplateFull[];
  /** undefined until the counts have loaded */
  usage?: Usage;
  sortable: boolean;
  a: Actions;
  drag: ReturnType<typeof useDragOrder>;
};

function GridView({ list, usage, sortable, a, drag }: ListProps) {
  return (
    <SimpleGrid cols={{ base: 1, xs: 2, md: 3, lg: 4 }} spacing="lg">
      {list.map((t, i) => {
        const draft = t.status !== "active";
        return (
          <Card
            key={t.id}
            padding="md"
            className="hover-card"
            data-testid="template-item"
            data-slug={t.slug}
            {...drag(i)}
            style={{ cursor: "pointer", ...(draft ? { borderStyle: "dashed" } : {}) }}
            onClick={() => a.edit(t)}
          >
            <Card.Section pos="relative">
              <CoverImage src={t.cover_url} alt={`${t.title} cover`} muted={draft} />
              <Badge pos="absolute" top={8} left={8} color="dark" variant="filled" size="sm" className="tabular">
                #{i + 1}
              </Badge>
              <Box pos="absolute" top={8} right={8}>
                <RequiresBadge requires={t.requires} />
              </Box>
            </Card.Section>
            <Group justify="space-between" mt="sm" wrap="nowrap" gap="xs">
              <Text fw={600} truncate c={draft ? "dimmed" : undefined}>
                {t.title}
              </Text>
              <TemplateStatusBadge status={t.status} />
            </Group>
            <Text size="xs" c="dimmed" ff="monospace" truncate>
              {t.slug}
            </Text>
            <Text size="xs" c="dimmed" mt={6}>
              v{t.current_version} · {t.current.created_by.name}, {age(t.updated_at)}
            </Text>
            <Text size="xs" fw={500} mt={6} className="tabular" data-testid="template-usage">
              {usage?.has(t.id) ? usageText(usage.get(t.id)!) : "\u00a0"}
            </Text>
            <Group justify="space-between" mt="md" wrap="nowrap">
              <Group gap={6} wrap="nowrap">
                {sortable && <DragHandle title={t.title} />}
                <Button
                  size="xs"
                  variant="light"
                  leftSection={<IconPencil size={14} />}
                  onClick={(e) => {
                    e.stopPropagation();
                    a.edit(t);
                  }}
                >
                  Edit
                </Button>
              </Group>
              <ActionsMenu t={t} i={i} count={list.length} a={a} />
            </Group>
          </Card>
        );
      })}
    </SimpleGrid>
  );
}

function TableView({ list, usage, sortable, a, drag }: ListProps) {
  return (
    <Paper withBorder className="table-card">
      <Table.ScrollContainer minWidth={920}>
        <Table data-testid="templates-table">
          <Table.Thead>
            <Table.Tr>
              <Table.Th w={36} />
              <Table.Th w={40}>#</Table.Th>
              <Table.Th w={72} />
              <Table.Th>Title</Table.Th>
              <Table.Th>Status</Table.Th>
              <Table.Th ta="right">Uses</Table.Th>
              <Table.Th ta="right">People</Table.Th>
              <Table.Th ta="right">Failed</Table.Th>
              <Table.Th>Version</Table.Th>
              <Table.Th>Last edited</Table.Th>
              <Table.Th w={120} />
            </Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {list.map((t, i) => (
              <Table.Tr key={t.id} data-testid="template-item" data-slug={t.slug} {...drag(i)}>
                <Table.Td>
                  {sortable && <DragHandle title={t.title} />}
                </Table.Td>
                <Table.Td c="dimmed" className="tabular">
                  {i + 1}
                </Table.Td>
                <Table.Td>
                  {t.cover_url ? (
                    <Image src={t.cover_url} alt="" h={40} w={64} fit="cover" radius="sm" />
                  ) : (
                    <Center h={40} w={64} bg="var(--app-subtle)" c="dimmed" style={{ borderRadius: 6 }}>
                      <IconPhoto size={18} stroke={1.4} />
                    </Center>
                  )}
                </Table.Td>
                <Table.Td>
                  <Text component={Link} to={`/apps/${t.app_id}/templates/${t.id}`} fw={600} size="sm" c={t.status === "active" ? "inherit" : "dimmed"} style={{ textDecoration: "none" }}>
                    {t.title}
                  </Text>
                  <Text size="xs" c="dimmed" ff="monospace">
                    {t.slug} · {t.current.provider}/{t.current.model}
                  </Text>
                </Table.Td>
                <Table.Td>
                  <Group gap={4} wrap="nowrap">
                    <RequiresBadge requires={t.requires} />
                    <TemplateStatusBadge status={t.status} />
                  </Group>
                </Table.Td>
                {(["runs", "people", "failed"] as const).map((k) => (
                  <Table.Td key={k} ta="right" className="tabular" data-testid={`usage-${k}`}>
                    {usage?.get(t.id)?.[k].toLocaleString() ?? "–"}
                  </Table.Td>
                ))}
                <Table.Td className="tabular">v{t.current_version}</Table.Td>
                <Table.Td>
                  <Text size="sm">{t.current.created_by.name}</Text>
                  <Text size="xs" c="dimmed">
                    {age(t.updated_at)}
                  </Text>
                </Table.Td>
                <Table.Td>
                  <Group gap={4} wrap="nowrap" justify="flex-end">
                    <Button size="xs" variant="default" leftSection={<IconPencil size={14} />} onClick={() => a.edit(t)}>
                      Edit
                    </Button>
                    <ActionsMenu t={t} i={i} count={list.length} a={a} />
                  </Group>
                </Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
      </Table.ScrollContainer>
    </Paper>
  );
}

function EditorList() {
  const app = useCurrentApp();
  const navigate = useNavigate();
  const templates = useManageTemplates(app.id);
  const refresh = useRefreshApp();
  const [view, setView] = useState<View>(readView);
  const [copying, setCopying] = useState<TemplateFull | null>(null);
  const [deleting, setDeleting] = useState<TemplateFull | null>(null);
  const [sort, setSort] = useState("app");
  const [period, setPeriod] = useState("all");
  const [category, setCategory] = useState("all");
  const [tag, setTag] = useState("all");
  const [statusFilter, setStatusFilter] = useState("all");
  const [query, setQuery] = useState("");
  const usageQuery = useTemplateUsage(app.id, period === "all" ? null : Number(period));
  const usage = usageQuery.data && new Map(usageQuery.data.map((u) => [u.template_id, u]));
  const inAppOrder = [...(templates.data ?? [])].sort((a, b) => a.position - b.position);
  const filterOptions = extractFilterOptions(inAppOrder);
  const isFiltered = category !== "all" || tag !== "all" || statusFilter !== "all" || query.trim() !== "";
  const filtered = filterTemplates(inAppOrder, { category, tag, status: statusFilter, query });
  const sortable = sort === "app" && !isFiltered;
  const list = sort === "app" || !usage ? filtered : byMostUsed(filtered, usage);
  const clearFilters = () => {
    setCategory("all");
    setTag("all");
    setStatusFilter("all");
    setQuery("");
  };

  const order = useMutation({
    mutationFn: (template_ids: string[]) =>
      unwrap(
        api.PUT("/v1/apps/{app_id}/manage/templates/order", { params: { path: { app_id: app.id } }, body: { template_ids } }),
      ),
    onSettled: refresh,
  });
  const status = useMutation({
    mutationFn: (v: { t: TemplateFull; status: "draft" | "active" }) =>
      unwrap(
        api.POST("/v1/apps/{app_id}/manage/templates/{template_id}/status", {
          params: { path: { app_id: app.id, template_id: v.t.id } },
          body: { status: v.status },
        }),
      ),
    onSuccess: (_r, v) => {
      refresh();
      notifications.show({
        color: "green",
        message: v.status === "active" ? `${v.t.title} is live in the app` : `${v.t.title} is now a draft (hidden from the app)`,
      });
    },
  });
  const reorder = (from: number, to: number) => order.mutate(moveItem(list.map((t) => t.id), from, to));
  const drag = useDragOrder(sortable && list.length > 1, reorder);
  const actions: Actions = {
    edit: (t) => navigate(`/apps/${app.id}/templates/${t.id}`),
    test: (t) => navigate(`/apps/${app.id}/test?t=${t.slug}`),
    toggle: (t) => status.mutate({ t, status: t.status === "active" ? "draft" : "active" }),
    move: (i, d) => reorder(i, i + d),
    copy: setCopying,
    remove: setDeleting,
    canMove: sortable && !order.isPending,
  };
  const listProps: ListProps = { list, usage, sortable, a: actions, drag };
  const changeView = (v: string) => {
    setView(v as View);
    try {
      window.localStorage.setItem(VIEW_KEY, v);
    } catch {
      /* storage unavailable */
    }
  };

  return (
    <Stack>
      <Group justify="space-between" wrap="wrap">
        <div>
          <Title order={3} fz={18}>
            Templates
          </Title>
          <Text size="sm" c="dimmed">
            {isFiltered
              ? `Showing ${list.length} of ${inAppOrder.length} templates. Clear filters to drag and reorder.`
              : sortable
                ? "The Android app shows active templates in this order. Drag to reorder."
                : "Sorted by use in the app. The order the Android app shows hasn't changed."}
          </Text>
        </div>
        <Group gap="sm">
          <Select
            w={140}
            aria-label="Sort by"
            data={[
              { value: "app", label: "App order" },
              { value: "used", label: "Most used" },
            ]}
            value={sort}
            onChange={(v) => v && setSort(v)}
            allowDeselect={false}
          />
          <Select
            w={140}
            aria-label="Count uses from"
            data={USAGE_PERIODS}
            value={period}
            onChange={(v) => v && setPeriod(v)}
            allowDeselect={false}
          />
          <SegmentedControl
            value={view}
            onChange={changeView}
            aria-label="View"
            data={[
              { value: "grid", label: <Center aria-label="Grid view"><IconLayoutGrid size={16} /></Center> },
              { value: "table", label: <Center aria-label="Table view"><IconTable size={16} /></Center> },
            ]}
          />
          <Button component={Link} to={`/apps/${app.id}/templates/new`} leftSection={<IconPlus size={16} />}>
            New template
          </Button>
        </Group>
      </Group>
      {inAppOrder.length > 0 && (
        <Group gap="sm" wrap="wrap" align="center">
          <TextInput
            placeholder="Search title, slug, category, tag…"
            aria-label="Search templates"
            leftSection={<IconSearch size={15} />}
            rightSection={
              query ? (
                <ActionIcon size="sm" variant="subtle" color="gray" aria-label="Clear search" onClick={() => setQuery("")}>
                  <IconX size={14} />
                </ActionIcon>
              ) : null
            }
            value={query}
            onChange={(e) => setQuery(e.currentTarget.value)}
            style={{ flex: "1 1 220px", maxWidth: 320 }}
          />
          <Select
            w={190}
            aria-label="Filter by category"
            data={filterOptions.categories}
            value={category}
            onChange={(v) => setCategory(v ?? "all")}
            allowDeselect={false}
            searchable
          />
          <Select
            w={170}
            aria-label="Filter by tag"
            data={filterOptions.tags}
            value={tag}
            onChange={(v) => setTag(v ?? "all")}
            allowDeselect={false}
            searchable
          />
          <Select
            w={135}
            aria-label="Filter by status"
            data={[
              { value: "all", label: "All statuses" },
              { value: "active", label: "Active" },
              { value: "draft", label: "Draft" },
            ]}
            value={statusFilter}
            onChange={(v) => setStatusFilter(v ?? "all")}
            allowDeselect={false}
          />
          {isFiltered && (
            <>
              <Text size="sm" c="dimmed" className="tabular">
                Showing {list.length} of {inAppOrder.length}
              </Text>
              <Button size="xs" variant="subtle" color="gray" leftSection={<IconX size={14} />} onClick={clearFilters}>
                Clear filters
              </Button>
            </>
          )}
        </Group>
      )}
      {templates.error && <Alert color="red">{errorMessage(templates.error)}</Alert>}
      {usageQuery.error && <Alert color="red">Couldn't load the use counts: {errorMessage(usageQuery.error)}</Alert>}
      {templates.isPending && (
        <SimpleGrid cols={{ base: 1, xs: 2, md: 3, lg: 4 }} spacing="lg">
          {[0, 1, 2, 3].map((i) => (
            <Skeleton key={i} height={260} radius="md" />
          ))}
        </SimpleGrid>
      )}
      {templates.data && inAppOrder.length === 0 && (
        <Card padding="xl">
          <EmptyState
            icon={<IconTemplate size={30} stroke={1.5} />}
            title="No templates yet"
            description="A template is a prompt, image slots and a model. Create one, test it, then activate it for the app."
            action={
              <Button component={Link} to={`/apps/${app.id}/templates/new`} leftSection={<IconPlus size={16} />}>
                New template
              </Button>
            }
          />
        </Card>
      )}
      {templates.data && inAppOrder.length > 0 && list.length === 0 && (
        <Card padding="xl">
          <EmptyState
            icon={<IconTemplate size={30} stroke={1.5} />}
            title="No matching templates"
            description="Try a different category, tag, status, or search term."
            action={
              <Button variant="default" leftSection={<IconX size={16} />} onClick={clearFilters}>
                Clear filters
              </Button>
            }
          />
        </Card>
      )}
      {list.length > 0 &&
        (view === "grid" ? <GridView {...listProps} /> : <TableView {...listProps} />)}
      {copying && <CopyDialog template={copying} onClose={() => setCopying(null)} />}
      {deleting && <DeleteDialog template={deleting} onClose={() => setDeleting(null)} />}
    </Stack>
  );
}

function TesterList() {
  const app = useCurrentApp();
  const navigate = useNavigate();
  const templates = useAppTemplates(app.id);
  const [category, setCategory] = useState("all");
  const [tag, setTag] = useState("all");
  const [query, setQuery] = useState("");
  const all = templates.data ?? [];
  const filterOptions = extractFilterOptions(all);
  const isFiltered = category !== "all" || tag !== "all" || query.trim() !== "";
  const filtered = filterTemplates(all, { category, tag, query });
  const clearFilters = () => {
    setCategory("all");
    setTag("all");
    setQuery("");
  };
  return (
    <Stack>
      <div>
        <Title order={3} fz={18}>
          Templates
        </Title>
        <Text size="sm" c="dimmed">
          Active templates in {app.name}. Pick one to try it with your own photo.
        </Text>
      </div>
      {all.length > 0 && (
        <Group gap="sm" wrap="wrap" align="center">
          <TextInput
            placeholder="Search title, slug, category, tag…"
            aria-label="Search templates"
            leftSection={<IconSearch size={15} />}
            rightSection={
              query ? (
                <ActionIcon size="sm" variant="subtle" color="gray" aria-label="Clear search" onClick={() => setQuery("")}>
                  <IconX size={14} />
                </ActionIcon>
              ) : null
            }
            value={query}
            onChange={(e) => setQuery(e.currentTarget.value)}
            style={{ flex: "1 1 220px", maxWidth: 320 }}
          />
          <Select
            w={190}
            aria-label="Filter by category"
            data={filterOptions.categories}
            value={category}
            onChange={(v) => setCategory(v ?? "all")}
            allowDeselect={false}
            searchable
          />
          <Select
            w={170}
            aria-label="Filter by tag"
            data={filterOptions.tags}
            value={tag}
            onChange={(v) => setTag(v ?? "all")}
            allowDeselect={false}
            searchable
          />
          {isFiltered && (
            <>
              <Text size="sm" c="dimmed" className="tabular">
                Showing {filtered.length} of {all.length}
              </Text>
              <Button size="xs" variant="subtle" color="gray" leftSection={<IconX size={14} />} onClick={clearFilters}>
                Clear filters
              </Button>
            </>
          )}
        </Group>
      )}
      {templates.error && <Alert color="red">{errorMessage(templates.error)}</Alert>}
      {templates.isPending && (
        <SimpleGrid cols={{ base: 1, xs: 2, md: 3, lg: 4 }} spacing="lg">
          {[0, 1, 2].map((i) => (
            <Skeleton key={i} height={260} radius="md" />
          ))}
        </SimpleGrid>
      )}
      {templates.data && all.length === 0 && (
        <Card padding="xl">
          <EmptyState
            icon={<IconTemplate size={30} stroke={1.5} />}
            title="No active templates yet"
            description="Editors of this app haven't activated any templates."
          />
        </Card>
      )}
      {templates.data && all.length > 0 && filtered.length === 0 && (
        <Card padding="xl">
          <EmptyState
            icon={<IconTemplate size={30} stroke={1.5} />}
            title="No matching templates"
            description="Try a different category, tag, or search term."
            action={
              <Button variant="default" leftSection={<IconX size={16} />} onClick={clearFilters}>
                Clear filters
              </Button>
            }
          />
        </Card>
      )}
      {filtered.length > 0 && (
        <SimpleGrid cols={{ base: 1, xs: 2, md: 3, lg: 4 }} spacing="lg">
          {filtered.map((t) => (
            <TemplateCard
              key={t.id}
              template={t}
              footer={
                <Button
                  fullWidth
                  variant="light"
                  leftSection={<IconFlask size={16} />}
                  onClick={() => navigate(`/apps/${app.id}/test?t=${t.slug}`)}
                >
                  Test
                </Button>
              }
            />
          ))}
        </SimpleGrid>
      )}
    </Stack>
  );
}

export function AppTemplatesPage() {
  const app = useCurrentApp();
  return canEdit(app.role) ? <EditorList /> : <TesterList />;
}
