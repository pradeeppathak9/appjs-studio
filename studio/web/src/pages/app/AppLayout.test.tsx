import { screen } from "@testing-library/react";
import { Route, Routes } from "react-router";
import { expect, it, vi } from "vitest";
import { useMyApp } from "../../api/queries";
import { appAs, renderWithApp } from "../../test/render";
import { AppLayout } from "./AppLayout";

vi.mock("../../api/queries", () => ({ useMyApp: vi.fn() }));

function open(path: string) {
  const data = { ...appAs("admin"), active_template_count: 44, template_count: 45 };
  vi.mocked(useMyApp).mockReturnValue({ data } as unknown as ReturnType<typeof useMyApp>);
  renderWithApp(
    <Routes>
      <Route path="/apps/:appId/*" element={<AppLayout />} />
    </Routes>,
    { path },
  );
}

it("shows the template count on the Templates page", () => {
  open("/apps/a1");
  expect(screen.getByText("pixel-fun · 44 of 45 templates active")).toBeInTheDocument();
});

it.each(["summary", "jobs", "test", "users", "templates/t1"])("leaves the template count out on %s", (page) => {
  open(`/apps/a1/${page}`);
  expect(screen.getByText("pixel-fun")).toBeInTheDocument();
  expect(screen.queryByText(/templates active/)).not.toBeInTheDocument();
});
