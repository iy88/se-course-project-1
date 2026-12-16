import { adminAccount } from "../support/mock-api";
import { expect, test } from "../support/fixtures";

test("switching ban status hides stale pagination until page one arrives", async ({
  page,
  api,
}) => {
  api.account = adminAccount();
  api.signedIn = true;
  let release!: () => void;
  const pending = new Promise<void>((resolve) => {
    release = resolve;
  });
  const pages: string[] = [];
  await page.route("**/api/v1/management/users/42/ban-cases?*", async (route) => {
    const query = new URL(route.request().url()).searchParams;
    const released = query.get("status") === "released";
    if (released) {
      pages.push(query.get("page")!);
      await pending;
    }
    await route.fulfill({
      json: {
        page: 1,
        page_size: 20,
        total: released ? 1 : 21,
        items: [
          {
            ban_id: released ? "2" : "1",
            case_id: released ? "7002" : "7001",
            status: released ? "released" : "active",
            applied_at: "2026-01-01T00:00:00Z",
            released_at: released ? "2026-01-02T00:00:00Z" : null,
          },
        ],
      },
    });
  });
  await page.goto("/users/42/ban-cases");
  const next = page.getByRole("button", { name: "下一页" });
  await expect(next).toBeEnabled();
  try {
    await page.getByRole("tab", { name: "已解除" }).click();
    await expect.poll(() => pages).toEqual(["1"]);
    await expect(next).toBeHidden();
  } finally {
    release();
  }
  await expect(page.getByText("#7002", { exact: true })).toBeVisible();
  expect(pages).toEqual(["1"]);
});
