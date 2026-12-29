import { MantineProvider } from "@mantine/core";
import { fireEvent, render, screen } from "@testing-library/react";
import { createMemoryRouter, RouterProvider } from "react-router";
import { expect, test, vi } from "vitest";
import { useAppJobs } from "../api/queries";
import { AppContext } from "../auth/appContext";
import { SessionContext } from "../auth/session";
import { JobPage } from "../pages/JobPage";
import { AppJobsPage } from "../pages/app/AppJobsPage";
import { appAs, user } from "../test/render";

vi.mock("../api/queries", () => ({
  useAppJobs: vi.fn(),
  useAppTemplates: () => ({ data: [] }),
  useManageTemplates: () => ({ data: [] }),
}));
vi.mock("./JobDetail", () => ({ JobDetail: ({ id }: { id: string }) => <div>detail {id}</div> }));

const JOB = {
  id: "11111111-aaaa",
  status: "succeeded",
  attempt: 1,
  provider: "fake",
  model: "fake-image-1",
  created_at: new Date().toISOString(),
  created_by: null,
  app: { name: "Pixel Fun", device_id: "d1" },
  template: { id: "t1", title: "Poster", version: 1 },
  request: {},
  assets: [],
};

test("the filters are still set after opening a job and going back", async () => {
  Element.prototype.scrollIntoView ??= () => {}; // jsdom lacks it; Mantine's Select calls it
  vi.mocked(useAppJobs).mockReturnValue({
    data: { items: [JOB], total: 60, counts: { total: 1240, running: 2, queued: 0 } },
  } as unknown as ReturnType<typeof useAppJobs>);
  const router = createMemoryRouter(
    [
      { path: "/apps/a1/jobs", element: <AppJobsPage /> },
      { path: "/jobs/:jobId", element: <JobPage /> },
    ],
    { initialEntries: ["/apps/a1/jobs?scope=everyone&status=succeeded"] },
  );
  window.history.pushState({}, "", "/"); // JobPage goes back only when there is history
  render(
    <MantineProvider env="test">
      <SessionContext.Provider value={user}>
        <AppContext.Provider value={appAs("admin")}>
          <RouterProvider router={router} />
        </AppContext.Provider>
      </SessionContext.Provider>
    </MantineProvider>,
  );

  fireEvent.click(await screen.findByRole("combobox", { name: "Source filter" }));
  fireEvent.click(await screen.findByRole("option", { name: "Android app" }));
  expect(useAppJobs).toHaveBeenLastCalledWith("a1", { status: "succeeded", template: undefined, source: "app" });

  expect(screen.getByTestId("job-counts")).toHaveTextContent("1,240 total · 2 running");
  expect(screen.getByTestId("jobs-shown")).toHaveTextContent("Latest 1 of 60 jobs match these filters");

  fireEvent.click(await screen.findByText("Poster"));
  await screen.findByText(`detail ${JOB.id}`);
  fireEvent.click(screen.getByRole("button", { name: "Back" }));

  expect(await screen.findByRole("combobox", { name: "Source filter" })).toHaveValue("Android app");
  expect(screen.getByRole("combobox", { name: "Status filter" })).toHaveValue("succeeded");
  expect(screen.getByRole("radio", { name: "Everyone" })).toBeChecked();
});

test("quick prev/next chips and arrow keys step through generations while Back returns to the list", async () => {
  const jobs = [
    { ...JOB, id: "11111111-aaaa", template: { id: "t1", title: "First", version: 1 } },
    { ...JOB, id: "22222222-bbbb", template: { id: "t2", title: "Second", version: 1 } },
    { ...JOB, id: "33333333-cccc", template: { id: "t3", title: "Third", version: 1 } },
  ];
  vi.mocked(useAppJobs).mockReturnValue({
    data: { items: jobs, total: 3, counts: { total: 3, running: 0, queued: 0 } },
  } as unknown as ReturnType<typeof useAppJobs>);
  const router = createMemoryRouter(
    [
      { path: "/apps/a1/jobs", element: <AppJobsPage /> },
      { path: "/jobs/:jobId", element: <JobPage /> },
    ],
    { initialEntries: ["/apps/a1/jobs?scope=everyone&status=succeeded"] },
  );
  window.history.pushState({}, "", "/");
  render(
    <MantineProvider env="test">
      <SessionContext.Provider value={user}>
        <AppContext.Provider value={appAs("admin")}>
          <RouterProvider router={router} />
        </AppContext.Provider>
      </SessionContext.Provider>
    </MantineProvider>,
  );

  fireEvent.click(await screen.findByText("First"));
  await screen.findByText("detail 11111111-aaaa");
  expect(screen.getByTestId("job-nav-position")).toHaveTextContent("1 / 3");
  expect(screen.getByRole("button", { name: "Previous generation" })).toBeDisabled();

  fireEvent.click(screen.getByRole("button", { name: "Next generation" }));
  await screen.findByText("detail 22222222-bbbb");
  expect(screen.getByTestId("job-nav-position")).toHaveTextContent("2 / 3");

  fireEvent.keyDown(window, { key: "ArrowRight" });
  await screen.findByText("detail 33333333-cccc");
  expect(screen.getByTestId("job-nav-position")).toHaveTextContent("3 / 3");
  expect(screen.getByRole("button", { name: "Next generation" })).toBeDisabled();

  fireEvent.keyDown(window, { key: "ArrowLeft" });
  await screen.findByText("detail 22222222-bbbb");

  fireEvent.click(screen.getByRole("button", { name: "Back" }));
  expect(await screen.findByText("First")).toBeInTheDocument();
});

test("filters jobs by app_user_id from URL and allows clearing the user chip", async () => {
  vi.mocked(useAppJobs).mockReturnValue({
    data: { items: [JOB], total: 1, counts: { total: 10, running: 0, queued: 0 } },
  } as unknown as ReturnType<typeof useAppJobs>);
  const router = createMemoryRouter([{ path: "/apps/a1/jobs", element: <AppJobsPage /> }], {
    initialEntries: ["/apps/a1/jobs?scope=everyone&source=app&app_user_id=u-12345678&user_name=SHAIK%20Shakir"],
  });
  render(
    <MantineProvider env="test">
      <SessionContext.Provider value={user}>
        <AppContext.Provider value={appAs("admin")}>
          <RouterProvider router={router} />
        </AppContext.Provider>
      </SessionContext.Provider>
    </MantineProvider>,
  );

  expect(await screen.findByTestId("user-filter-chip")).toHaveTextContent("User: SHAIK Shakir");
  expect(useAppJobs).toHaveBeenLastCalledWith("a1", {
    status: undefined,
    template: undefined,
    source: "app",
    app_user_id: "u-12345678",
  });

  fireEvent.click(screen.getByRole("button", { name: "Clear user filter" }));
  expect(screen.queryByTestId("user-filter-chip")).not.toBeInTheDocument();
  expect(useAppJobs).toHaveBeenLastCalledWith("a1", {
    status: undefined,
    template: undefined,
    source: "app",
  });
});
