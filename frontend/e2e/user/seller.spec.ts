import { expect, test, UUID, waitForPost } from "../support/fixtures";

test.describe("seller profile", () => {
  test("returns to the product list when the requested page is empty", async ({ page, api }) => {
    api.signedIn = true;

    await page.goto("/sellers/1001");
    await expect(page.locator("h1")).toHaveText("卖家一号");
    await expect(page.locator(".seller-product")).toHaveCount(20);
    await expect(page.getByText(/第 1 \/ 2 页 · 共 21 条/)).toBeVisible();

    const requested: string[] = [];
    page.on("request", (request) => {
      const url = new URL(request.url());
      if (url.pathname === "/api/v1/sellers/1001") requested.push(url.searchParams.get("page")!);
    });
    const retry = api.holdNext("GET /sellers/1001", (url) => url.searchParams.get("page") === "1");
    await page.getByRole("button", { name: "下一页" }).click();
    await retry.reached;
    expect(requested).toEqual(["2", "1"]);
    retry.release();
    await retry.settled;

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

  test("opens a new private chat from a product without sending a message or buying", async ({
    page,
    api,
  }) => {
    api.signedIn = true;
    await page.goto("/products/1001");
    await page.getByRole("link", { name: "查看 陈师兄 的卖家主页" }).click();
    await expect(page).toHaveURL(/\/sellers\/200$/);
    await expect(page.getByText("无正在或历史封禁")).toBeVisible();
    const started = waitForPost(page, "/conversations/private");
    await page.getByRole("button", { name: "发私聊：陈师兄" }).click();
    const request = await started;
    expect(request.postDataJSON()).toEqual({ target_account_id: "200" });
    expect(request.headers()["x-csrf-token"]).toBe(api.sessionToken);
    expect(request.headers()["idempotency-key"]).toMatch(UUID);
    await expect(page).toHaveURL(/\/conversations\/chat\/8002$/);
    await expect(page.getByPlaceholder(/输入消息/)).toBeVisible();
    expect(api.requests.filter((op) => op.startsWith("POST "))).toEqual([
      "POST /conversations/private",
    ]);
  });

  test("keeps the chat row separate from the avatar and reopens the existing chat", async ({
    page,
    api,
  }) => {
    api.signedIn = true;
    api.privateChatId = "8001";
    await page.goto("/conversations");
    await page.getByRole("button", { name: /私聊.*暂无消息/ }).click();
    await expect(page).toHaveURL(/\/conversations\/chat\/8001$/);
    await expect(page.getByPlaceholder(/输入消息/)).toBeVisible();
    await page.getByRole("link", { name: "查看 陈师兄 的卖家主页" }).click();
    await expect(page).toHaveURL(/\/sellers\/200$/);
    await page.getByRole("button", { name: "发私聊：陈师兄" }).click();
    await expect(page).toHaveURL(/\/conversations\/chat\/8001$/);
    await expect(page.getByPlaceholder(/输入消息/)).toBeVisible();
    expect(api.requests.filter((op) => op.startsWith("POST "))).toEqual([
      "POST /conversations/private",
    ]);
  });

  test("hides private chat on the viewer's own page", async ({ page, api }) => {
    api.signedIn = true;
    await page.goto("/sellers/100");
    await expect(page.locator("h1")).toHaveText("林小满");
    await expect(page.getByRole("button", { name: /发私聊/ })).toHaveCount(0);
    expect(api.requests).not.toContain("POST /conversations/private");
  });
});
