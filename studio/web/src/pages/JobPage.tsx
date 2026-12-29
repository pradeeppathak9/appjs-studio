import { Button, Group, Paper, Stack, Text, Tooltip } from "@mantine/core";
import { IconArrowLeft, IconChevronLeft, IconChevronRight } from "@tabler/icons-react";
import { useCallback, useEffect, useMemo, useState } from "react";
import { useLocation, useNavigate, useParams } from "react-router";
import { useAppJobs } from "../api/queries";
import type { Job } from "../api/types";
import { JobDetail } from "../components/JobDetail";

type JobNavState = { jobIds?: string[] } | null;

function isEditableTarget(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLElement)) return false;
  const tag = target.tagName;
  return tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT" || target.isContentEditable;
}

export function JobPage() {
  const { jobId } = useParams();
  const navigate = useNavigate();
  const location = useLocation();
  const stateJobIds = (location.state as JobNavState)?.jobIds;
  const [fallbackAppId, setFallbackAppId] = useState<string | undefined>(undefined);
  const handleLoaded = useCallback((job: Job) => {
    setFallbackAppId(job.app?.id);
  }, []);

  const fallbackJobs = useAppJobs(fallbackAppId ?? "", {}, !stateJobIds && !!fallbackAppId);
  const jobIds = useMemo(
    () => stateJobIds ?? fallbackJobs.data?.items.map((j) => j.id) ?? [],
    [stateJobIds, fallbackJobs.data],
  );
  const index = jobId ? jobIds.indexOf(jobId) : -1;
  const prevId = index > 0 ? jobIds[index - 1] : undefined;
  const nextId = index >= 0 && index < jobIds.length - 1 ? jobIds[index + 1] : undefined;

  const goTo = useCallback(
    (id: string) => {
      navigate(`/jobs/${id}`, { replace: true, state: { jobIds } });
    },
    [navigate, jobIds],
  );

  useEffect(() => {
    if (!prevId && !nextId) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.metaKey || e.ctrlKey || e.altKey || isEditableTarget(e.target)) return;
      if (e.key === "ArrowLeft" && prevId) {
        e.preventDefault();
        goTo(prevId);
      } else if (e.key === "ArrowRight" && nextId) {
        e.preventDefault();
        goTo(nextId);
      }
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [prevId, nextId, goTo]);

  return (
    <Stack maw={1100}>
      <Group justify="space-between" wrap="wrap" gap="sm">
        <Button
          variant="subtle"
          size="compact-sm"
          leftSection={<IconArrowLeft size={14} />}
          onClick={() => (window.history.length > 1 ? navigate(-1) : navigate("/"))}
        >
          Back
        </Button>
        {jobIds.length > 1 && index >= 0 && (
          <Group gap="xs" wrap="nowrap" data-testid="job-quick-nav">
            <Tooltip label="Newer generation (←)">
              <Button
                size="xs"
                radius="xl"
                variant="light"
                leftSection={<IconChevronLeft size={14} />}
                disabled={!prevId}
                aria-label="Previous generation"
                onClick={() => prevId && goTo(prevId)}
              >
                Prev
              </Button>
            </Tooltip>
            <Text size="xs" c="dimmed" className="tabular" data-testid="job-nav-position">
              {index + 1} / {jobIds.length}
            </Text>
            <Tooltip label="Older generation (→)">
              <Button
                size="xs"
                radius="xl"
                variant="light"
                rightSection={<IconChevronRight size={14} />}
                disabled={!nextId}
                aria-label="Next generation"
                onClick={() => nextId && goTo(nextId)}
              >
                Next
              </Button>
            </Tooltip>
          </Group>
        )}
      </Group>
      <Paper withBorder p="lg" shadow="xs">
        {jobId && <JobDetail id={jobId} onLoaded={handleLoaded} />}
      </Paper>
    </Stack>
  );
}
