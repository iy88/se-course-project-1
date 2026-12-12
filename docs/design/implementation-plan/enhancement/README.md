# Enhancement · 商品可见性与账户治理实施计划

基线为 GitHub main 的 `65568e62`。设计子项 [#194](https://github.com/iy88/se-course-project-1/issues/194) 和 [#193](https://github.com/iy88/se-course-project-1/issues/193) 已分别随 [#196](https://github.com/iy88/se-course-project-1/pull/196)、[#195](https://github.com/iy88/se-course-project-1/pull/195) 关闭。沿用 [CHG-028](../../changes/CHG-028-用户与管理员体验优化.md)、[CHG-029](../../changes/CHG-029-限时封禁与到期自动解封.md)、[查询契约](../../detailed-design/interfaces/聚合与管理查询.md)、[OpenAPI](../../../../frontend/shared/openapi.json) 和已生成类型。两个主项仍开放。

## 四人分工与派发

| 子项与实施卡 | 唯一父项 | 建议负责人 | 分支 | 可独立演示的结果 |
|---|---|---|---|---|
| [E1 商品可见性与购买反馈](E1.md) | #191 | 金婉怡 GALAXY-JIN | feat/enh-product-visibility | 冻结前后同一商品在目录、详情、收藏和购买中的变化 |
| [E2 卖家主页与交易详情](E2.md) | #191，关联 #192 | 孙含佳 shjj11 | feat/enh-seller-trade | 从商品或聊天找卖家、发起私聊，查看既有交易受限状态 |
| [E3 管理查询与用户重新登录](E3.md) | #191 | 张新悦 sourmoon-peekaboo | feat/enh-admin-entry | 管理员定位原事项，用户退出后直接重新登录 |
| [E4 限时处置与到期解除](E4.md) | #192 | 袁尚峰 iy88 | feat/enh-ban-expiry | 从原处置表单到持久任务、实际解除和原详情时间线 |

E1 集中维护商品资格。E2 负责交易统计和用户端交易解释，后者只用旧字段。E3 接手两端入口，登录修复单独提交。E4 将期限、授权、反向处置与归责留在一人负责的事务链内，含迁移和回退。按[协作规范](../../../../AGENTS.md)由袁尚峰审查 E1–E3，金婉怡交叉复核公共契约及 E4。

**本计划合并后**再建上表四个原生子 Issue，按表分派，沿用 enhancement 里程碑。正文附对应卡、基线、分支、依赖及可勾选验收项。保留原设计子项和主项既有目标、范围与关闭条件。将两处“子 Issue 与执行顺序”更新为以下内容，代号替换成实际链接。

- [#191](https://github.com/iy88/se-course-project-1/issues/191) 的 #194 已完成。E1、E2、E3 并行，E1 先于 E2 合入。E3 同时承担后台查询、登录和 Node 核验。三项完成后回归公开读取、购买、私聊、管理定位及重新登录，无需等待限时封禁。
- [#192](https://github.com/iy88/se-course-project-1/issues/192) 的 #193 已完成。E4 覆盖处置、任务、时间线及发布验证。交易详情验收引用 #191 下的 E2，单列关联清单，避免重复建单。E4 可从原事项直接验收。关闭前核对 E2 交易说明、E4 并发证据和旧库演练。

## 并行与合入

各从最新 main 开分支，首个可审查提交开 Draft PR，均直接面向 main，仅关闭自己的实现子项。E2 PR 另用 Refs #192。跨项依赖在双方 Issue 互链。无集成分支，无第五个联调任务。

- E1 独占视图及商品仓储，E2 消费其结果。E2 可先测聚合、路由、交易及页面，等 E1 进入 main 后更新基线跑真实商品查询。两人分别修改 ProductDetailView.vue 的购买异常和卖家链接。
- E3 仅做管理列表及跳转。E4 独占原事项表单、详情与写链。两者只共享已提交的解除事实。用户、管理端路由分别由 E2、E3 维护。
- 当前最大迁移 V29_157。预留 E1 `V30_<子项号>`、E4 `V31_<子项号>`。各用独立库验证，E4 可先在 V29 副本单测升级。共享库首次发布按 V30 → V31，E1 先合入 main，E4 更新后再验证连续升级。若其他迁移抢号，发布前协调未执行版本，禁用乱序，已执行脚本不改。

## 提交证据与收尾

按[仓库说明](../../../../README.md)准备环境。后端推送前跑受影响单测与集成测试，可用 `mvn -f backend/pom.xml verify` 和 `mvn -f backend/pom.xml clean verify -Pintegration`。前端执行 `pnpm --dir frontend typecheck`、`pnpm --dir frontend lint`、`pnpm --dir frontend build` 及 `pnpm --dir frontend test:e2e` 对应场景。新增原生 SQL 说明必要性、绑定参数及验证。PR 记录基线和 HEAD、环境、命令、预期与实际、脱敏证据，区分夹具与真实联调。

合入后维护者在 main 用同一卖家跑一次串联回归。建立两条独立限制，核对目录、卖家页、收藏、交易暂停和管理来源。解除一条仍受限，最后一条实际提交后核对可见性、续计、时间线与通知。分别按两主项清单确认关闭，不因计划或单个实现 PR 合并自动关闭。
