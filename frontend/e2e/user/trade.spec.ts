import { sellerAccount } from "../support/mock-api";
import { expect, test, UUID, waitForPost } from "../support/fixtures";

test.describe("trade confirmation timer", () => {
  test("counts down to zero without changing permissions and resyncs on reload", async ({
    page,
    api,
  }) => {
    api.signedIn = true;
    api.setTradeDetail({
      status: "in_progress",
      phase: "awaiting_completion",
      wait: { active: true, paused: false, remaining_seconds: 8 },
      permissions: { allowed_actions: ["open_dispute"] },
    });
    await page.clock.install({ time: new Date("2026-03-01T09:00:00Z") });
    await page.clock.pauseAt(new Date("2026-03-01T09:01:00Z"));
    await page.goto("/trades/2001");
    const timer = page.getByText(/完成确认计时中/);
    await expect(timer).toContainText("剩余 8 秒");
    await page.clock.fastForward(3000);
    await expect(timer).toContainText("剩余 5 秒");
    await page.clock.fastForward(8000);
    await expect(timer).toContainText("剩余 0 秒");
    await expect(page.getByRole("button", { name: "发起争议" })).toBeVisible();
    await expect(page.getByText(/当前没有进行中的完成确认计时/)).toHaveCount(0);

    api.setTradeDetail({ wait: { active: false, paused: false, remaining_seconds: 0 } });
    await page.reload();
    await expect(page.getByText(/当前没有进行中的完成确认计时/)).toBeVisible();
    await expect(timer).toHaveCount(0);
  });

  test("keeps frozen seconds fixed and does not infer a case link or actions", async ({
    page,
    api,
  }) => {
    api.signedIn = true;
    api.setTradeDetail({
      status: "in_progress",
      phase: "awaiting_completion",
      wait: {
        active: false,
        paused: true,
        remaining_seconds: 25,
        deadline_at: "2030-01-01T00:00:00Z",
      },
      freeze: {
        active: true,
        items: [
          {
            id: "1",
            source: "admin_case",
            source_ref: "99001",
            reason: "正在核实商品情况",
            started_at: "2026-03-01T09:00:00Z",
          },
        ],
      },
      permissions: { allowed_actions: [] },
    });
    await page.clock.install();
    await page.goto("/trades/2001");
    const timer = page.getByText(/完成确认计时已暂停/);
    await expect(timer).toContainText("剩余 25 秒");
    await page.clock.fastForward(60000);
    await expect(timer).toContainText("剩余 25 秒");
    await expect(page.getByText(/正在核实商品情况/)).toBeVisible();
    await expect(page.locator(".overview")).not.toContainText(/99001|2030|截止/);
    await expect(page.locator('a[href*="99001"]')).toHaveCount(0);
    await expect(
      page.getByRole("button", { name: /发起争议|申请取消交易|提出约定|我已交付/ }),
    ).toHaveCount(0);
    await page.reload();
    await expect(timer).toContainText("剩余 25 秒");
  });
});

test.describe("trade acceptance", () => {
  test("accepts a pending request with its version and reveals agreement actions", async ({
    page,
    api,
  }) => {
    api.account = sellerAccount();
    api.signedIn = true;

    await page.goto("/trades/2001");
    await expect(page.getByRole("heading", { name: "九成新机械键盘" })).toBeVisible();
    await expect(page.getByRole("paragraph").filter({ hasText: /^待接受$/ })).toBeVisible();
    await expect(page.getByRole("button", { name: "接受请求" })).toBeVisible();
    await expect(page.getByRole("button", { name: "拒绝请求" })).toBeVisible();

    const acceptRequest = waitForPost(page, "/trades/2001/accept");
    await page.getByRole("button", { name: "接受请求" }).click();
    const posted = await acceptRequest;

    expect(posted.postDataJSON()).toEqual({ expected_version: 3 });
    expect(posted.headers()["idempotency-key"]).toMatch(UUID);

    await expect(page.getByText("交易中", { exact: true })).toBeVisible();
    await expect(page.getByText("等待约定生效", { exact: true })).toBeVisible();
    await expect(page.getByText("已接受请求，请提出交付与支付约定。")).toBeVisible();
    await expect(page.getByRole("button", { name: "提出约定" })).toBeVisible();
    await expect(page.getByRole("button", { name: "接受请求" })).toHaveCount(0);
  });
});
