import { adminAccount } from "../support/mock-api";
import { expect, test, waitForPost } from "../support/fixtures";

const account = { account_id: "17", display_name: "卖家", eligible: true, reporter: false };
const item = { action: "restrict_account", target_type: "account", target_id: "17" };
const original = {
  ...item,
  enforcement_id: "original",
  result_status: "applied",
  applied_at: "2026-01-01T12:00:00Z",
  authorizer_account_id: "31",
};
const detail = {
  case_id: "41",
  case_type: "report",
  case_status: "claimed",
  actions: [],
  enforcements: [],
  related_accounts: [account],
  reported_object: { target_type: "account", target_id: "17" },
  disposition_targets: {
    target_type: "account",
    target_id: "17",
    products: [{ id: "21", title: "课本" }],
  },
};

test.beforeEach(async ({ api }) => {
  api.account = adminAccount();
  api.signedIn = true;
});

test("decision clears the previous duration and sends only whole days", async ({ page }) => {
  await page.route("**/api/v1/cases/41", (route) =>
    route.fulfill({ json: { ...detail, available_actions: ["decide"] } }),
  );
  await page.route("**/api/v1/admin/cases/41/decisions", (route) =>
    route.fulfill({ status: 201, json: {} }),
  );
  await page.goto("/cases/41");
  await page.getByRole("combobox", { name: "结论", exact: true }).selectOption("violation");
  await page.getByLabel("决定理由").fill("违规");
  await page.getByRole("button", { name: "添加处置项" }).click();
  const mode = page.getByLabel("封禁期限");
  await expect(mode).toHaveValue("permanent");
  await mode.selectOption("timed");
  const days = page.getByRole("spinbutton", { name: /封禁天数/ });
  await expect(days).toHaveValue("1");
  await days.fill("9");
  await page.getByRole("combobox", { name: "动作", exact: true }).selectOption("1");
  await expect(mode).toHaveCount(0);
  await page.getByRole("combobox", { name: "动作", exact: true }).selectOption("0");
  await expect(mode).toHaveValue("permanent");
  await mode.selectOption("timed");
  for (const value of ["0", "-1", "1.5", "3000000", ""]) {
    await days.fill(value);
    await expect(days).toHaveJSProperty("willValidate", true);
    expect(await days.evaluate((input) => (input as HTMLInputElement).checkValidity())).toBe(false);
  }
  await days.fill("3");
  const submit = waitForPost(page, "/admin/cases/41/decisions");
  await page.getByRole("button", { name: "提交决定" }).click();
  expect((await submit).postDataJSON().enforcements).toEqual([{ ...item, duration_days: 3 }]);
});

test("an appeal can replace an account ban with a one-day ban", async ({ page }) => {
  await page.route("**/api/v1/cases/41", (route) =>
    route.fulfill({
      json: {
        ...detail,
        case_status: "decided",
        available_actions: ["resolve_appeal"],
        pending_appeals: [
          {
            appeal_action_id: "42",
            related_account_id: "17",
            submitted_at: "2026-01-01T13:00:00Z",
            thread: { conversation_kind: "case", conversation_id: "43" },
            original_enforcements: [original],
          },
        ],
      },
    }),
  );
  await page.route("**/api/v1/cases/41/messages", (route) =>
    route.fulfill({ status: 201, json: {} }),
  );
  await page.goto("/cases/41");
  await page.getByRole("radio", { name: "调整处置" }).check();
  await page.getByRole("combobox", { name: "原处置", exact: true }).selectOption("original");
  await page
    .getByRole("combobox", { name: "替代处置", exact: true })
    .selectOption("restrict_account");
  await page.getByLabel("封禁期限").selectOption("timed");
  await page.getByLabel("回复内容").fill("调整为一天");
  await page.getByRole("checkbox", { name: /本次申辩/ }).check();
  const submit = waitForPost(page, "/cases/41/messages");
  await page.getByRole("button", { name: "提交处理" }).click();
  expect((await submit).postDataJSON().replacement_enforcements).toEqual([
    { ...item, duration_days: 1 },
  ]);
});

test("the management timeline separates expiry plans from actual releases", async ({ page }) => {
  const expires_at = "2026-01-03T12:00:00Z";
  const lifted_at = "2026-01-02T12:00:00Z";
  const rows = [
    { expires_at: null },
    { expires_at, can_lift: true },
    { expires_at, lifted_at: expires_at, release_trigger: "expiry" },
    { expires_at, lifted_at, release_trigger: "manual" },
    { expires_at: null, lifted_at, release_trigger: null },
    { expires_at: "2026-01-06T00:00:00Z", can_lift: true },
  ];
  await page.route("**/api/v1/cases/41", (route) =>
    route.fulfill({
      json: {
        ...detail,
        case_status: "decided",
        enforcements: rows.map((row, index) => ({
          ...original,
          ...row,
          enforcement_id: String(index + 1),
        })),
      },
    }),
  );
  await page.clock.setFixedTime(new Date("2026-01-05T00:00:00Z"));
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto("/cases/41");
  const results = page.locator(".enforcement-item");
  await expect(results.nth(0)).toContainText("永久");
  await expect(results.nth(0)).not.toContainText("计划到期");
  await expect(results.nth(1)).toContainText("已到期，待执行解除");
  await expect(results.nth(1).getByRole("button", { name: "解除处置" })).toBeVisible();
  await expect(results.nth(2)).toContainText("到期自动解除");
  await expect(results.nth(3)).toContainText("人工解除");
  await expect(results.nth(3)).toContainText("计划到期");
  await expect(results.nth(3)).toContainText("实际解除");
  await expect(results.nth(4)).toContainText("未知");
  await expect(results.nth(5)).toContainText("封禁中");
  await expect(results.nth(4)).toContainText("账户 #31");
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
});

test("reported product opens the snapshot scoped to the claimed case", async ({
  page,
  baseURL,
}) => {
  const product = { id: "21", title: "课本", description: "举报时的内容" };
  await page.route("**/api/v1/cases/41", (route) =>
    route.fulfill({
      json: {
        ...detail,
        available_actions: [],
        reported_object: { target_type: "product", target_id: "21", product },
      },
    }),
  );
  const session = page.waitForResponse("**/api/v1/account/session");
  await page.goto("/cases/41");
  const identity = await (await session).json();
  await page
    .context()
    .route("**/api/v1/account/session", (route) => route.fulfill({ json: identity }));
  await page.context().route("**/api/v1/products/21?case_id=41", (route) =>
    route.fulfill({
      json: { ...product, price_cents: 1200, updated_at: "2026-01-01T12:00:00Z" },
    }),
  );
  const opened = page.waitForEvent("popup");
  await page.getByRole("link", { name: "在新标签页打开商品快照" }).click();
  const popup = await opened;
  await expect(popup).toHaveURL(`${baseURL}/cases/41?product_snapshot=21`);
  await expect(popup.getByText("举报时的内容")).toBeVisible();
  await expect(popup.getByText("¥12.00")).toBeVisible();
});

test("a manager without the claim cannot read a copied snapshot link", async ({ page }) => {
  await page.route("**/api/v1/products/21?case_id=41", (route) =>
    route.fulfill({
      status: 404,
      json: { error: { code: "RESOURCE_NOT_VISIBLE", message: "商品不存在" } },
    }),
  );
  await page.goto("/cases/41?product_snapshot=21");
  await expect(page.getByText(/当前账号无权查看/)).toBeVisible();
  await expect(page.getByText("举报时的内容")).toHaveCount(0);
});
