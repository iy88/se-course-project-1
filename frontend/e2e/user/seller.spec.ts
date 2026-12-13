import { expect, test } from "../support/fixtures";

test.describe("seller profile", () => {
  test("returns to the product list when the requested page is empty", async ({ page, api }) => {
    api.signedIn = true;

    await page.goto("/sellers/1001");
    await expect(page.locator("h1")).toHaveText("卖家一号");
    await expect(page.locator(".seller-product")).toHaveCount(20);
    await expect(page.getByText(/第 1 \/ 2 页 · 共 21 条/)).toBeVisible();

    const secondPage = page.waitForRequest(
      (request) =>
        request.url().includes("/api/v1/sellers/1001") && request.url().includes("page=2"),
    );
    await page.getByRole("button", { name: "下一页" }).click();
    await secondPage;

    // The empty page keeps `total` positive, so the page steps back instead of showing
    // the "no products" state or dropping the pager.
    await expect(page.locator(".seller-product")).toHaveCount(20);
    await expect(page.getByText(/第 1 \/ 2 页 · 共 21 条/)).toBeVisible();
    await expect(page.getByText("这一页暂时没有商品，可能刚有商品下架。")).toHaveCount(0);
  });

  test("keeps the no-products state for a seller without products", async ({ page, api }) => {
    api.signedIn = true;

    await page.goto("/sellers/1002");
    await expect(page.locator("h1")).toHaveText("卖家二号");
    await expect(page.getByText("还没有公开商品")).toBeVisible();
    await expect(page.getByRole("navigation", { name: "分页" })).toHaveCount(0);
  });
});
