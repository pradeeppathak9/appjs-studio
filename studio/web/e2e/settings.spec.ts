import { expect, test, type APIRequestContext } from "@playwright/test";
import { ADMIN, apiAs, createApp, RUN, signIn, signInAdmin } from "./helpers";

test.describe.configure({ mode: "serial" });

let admin: APIRequestContext;
let appId = "";

test.beforeAll(async ({ browser }) => {
  const page = await browser.newPage();
  await signInAdmin(page);
  await page.close();
  admin = await apiAs(ADMIN.email, ADMIN.password);
  appId = await createApp(admin, `settings-${RUN}`, `Settings ${RUN}`);
});

test.afterAll(async () => {
  await admin?.dispose();
});

test.beforeEach(async ({ page }) => {
  await signIn(page, ADMIN.email, ADMIN.password);
});

test("tabs are in the URL and keep what was typed; saving clears the unsaved mark", async ({ page }) => {
  await page.goto(`/apps/${appId}/settings`);
  await expect(page.getByTestId("sign-in-settings")).toBeVisible();
  await expect(page.getByTestId("payment-settings")).toBeHidden();

  await page.getByRole("tab", { name: "Google Play" }).click();
  await expect(page).toHaveURL(/tab=google-play/);
  await page.getByLabel("Package name").fill("com.example.app");
  await page.getByRole("tab", { name: "AI providers" }).click();
  await expect(page.getByTestId("provider-keys")).toBeVisible();
  const play = page.getByRole("tab", { name: "Google Play" });
  await expect(play.getByLabel("Unsaved changes")).toBeVisible();
  await play.click();
  await expect(page.getByLabel("Package name")).toHaveValue("com.example.app");
  await page.getByTestId("google-play-settings").getByRole("button", { name: "Save", exact: true }).click();
  await expect(play.getByLabel("Unsaved changes")).toHaveCount(0);

  await page.reload();
  await expect(page.getByLabel("Package name")).toHaveValue("com.example.app");
});

test("leaving with unsaved changes asks first", async ({ page }) => {
  await page.goto(`/apps/${appId}/settings?tab=payments`);
  await page.locator("label", { hasText: /^Razorpay$/ }).click();
  await page.getByLabel("autorev App ID").fill("abc");
  const users = page.getByRole("navigation", { name: "App sections" }).getByRole("link", { name: "Users" });
  await users.click();
  const dialog = page.getByRole("dialog", { name: "Leave without saving?" });
  await expect(dialog).toContainText("Payments");
  await dialog.getByRole("button", { name: "Stay" }).click();
  await expect(page.getByLabel("autorev App ID")).toHaveValue("abc");
  await users.click();
  await dialog.getByRole("button", { name: "Leave", exact: true }).click();
  await expect(page).toHaveURL(/\/users$/);
});

test("the notifications URL is shown once its token is saved (needs SECRETS_KEY)", async ({ page }) => {
  const { secrets_key_set } = await (await admin.get(`/v1/admin/apps/${appId}`)).json();
  test.skip(!secrets_key_set, "the server has no SECRETS_KEY");
  await page.goto(`/apps/${appId}/settings?tab=google-play`);
  await page.getByRole("button", { name: "Generate" }).click();
  await expect(page.getByTestId("rtdn-unsaved")).toBeVisible();
  await expect(page.getByTestId("rtdn-url")).toHaveCount(0);
  await page.getByRole("button", { name: "Save now" }).click();
  await expect(page.getByTestId("rtdn-url")).toContainText("/api/v1/webhooks/google-play?token=");
  await expect(page.getByRole("tab", { name: "Google Play" }).getByLabel("Unsaved changes")).toHaveCount(0);
  await page.getByRole("tab", { name: "Plans" }).click();
  await page.getByRole("tab", { name: "Google Play" }).click();
  await expect(page.getByTestId("rtdn-url")).toBeVisible();
});

test("a plan's Google Play ids can be filled in while Play billing is off", async ({ page }) => {
  await page.goto(`/apps/${appId}/settings?tab=plans`);
  await page.getByRole("button", { name: "New plan" }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByRole("textbox", { name: "Name" }).fill("Monthly");
  await dialog.getByRole("textbox", { name: "Slug" }).fill("monthly");
  await dialog.getByRole("textbox", { name: "Price", exact: true }).fill("499");
  await dialog.getByLabel("Google Play product id").fill("restyle_pro");
  await dialog.getByLabel("Base plan id").fill("monthly");
  await dialog.getByRole("button", { name: "Create plan" }).click();
  await expect(page.getByTestId("plans-table")).toContainText("Monthly");
  const plans = await (await admin.get(`/v1/admin/apps/${appId}/plans`)).json();
  expect(plans[0]).toMatchObject({ google_play_product_id: "restyle_pro", google_play_base_plan_id: "monthly" });
});

test("an unlimited weekly plan and the subscribe-screen switches are saved", async ({ page }) => {
  await page.goto(`/apps/${appId}/settings?tab=plans`);
  await page.getByRole("button", { name: "New plan" }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByRole("textbox", { name: "Name" }).fill("Unlimited");
  await dialog.getByRole("textbox", { name: "Slug" }).fill("unlimited");
  await dialog.getByRole("textbox", { name: "Price", exact: true }).fill("999");
  await dialog.locator("label", { hasText: /^Week$/ }).click();
  await dialog.getByRole("textbox", { name: "Credits per week" }).fill("0");
  await dialog.getByRole("switch", { name: "Unlimited" }).check();
  await dialog.getByLabel("Creations a day").fill("30");
  await dialog.getByRole("button", { name: "Create plan" }).click();
  await expect(page.getByTestId("plans-table")).toContainText("Unlimited: 5 in 3 h, 30 a day, no videos");
  const plans = await (await admin.get(`/v1/admin/apps/${appId}/plans`)).json();
  expect(plans.find((p: { slug: string }) => p.slug === "unlimited")).toMatchObject({
    billing_period: "week",
    unlimited: true,
    unlimited_videos: false,
    window_hours: 3,
    window_limit: 5,
    daily_limit: 30,
  });

  const prompt = page.getByTestId("subscribe-prompt");
  await prompt.getByRole("switch", { name: "Right after sign-in" }).check();
  await prompt.getByRole("switch", { name: "Each time the app is opened" }).check();
  await prompt.getByLabel("Coming back counts after (minutes)").fill("30");
  await prompt.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("tab", { name: "Plans" }).getByLabel("Unsaved changes")).toHaveCount(0);
  expect(await (await admin.get(`/v1/admin/apps/${appId}`)).json()).toMatchObject({
    subscribe_after_login: true,
    subscribe_on_open: true,
    subscribe_reopen_minutes: 30,
  });
});
