# E1 公开商品分页与购买反馈验收

2026-12-16，PR #205 基线 `1d7c8897` 加本次批量查询修复。独立 PostgreSQL 18.7 临时库从空库迁移至 V30.198，使用本地 Redis 和独立测试命名空间。

## 分页查询

[四份实际执行计划](plans.txt)按目录结果、目录计数、卖家结果、卖家计数排列。通过 PostgreSQL `auto_explain` 记录页长 20 的应用原始 SQL 和绑定参数，开启 `log_analyze` 与 `log_buffers`，最短记录时长为 0。随机检索词统一替换为 `batch-fixture`。以下耗时为单次服务端记录，仅用于核查查询路径。

| 第 1 页 | 可见总数 | 返回 | 结果查询 | 计数查询 |
| --- | ---: | ---: | ---: | ---: |
| 目录 | 22 | 20 | 0.045 ms | 0.024 ms |
| 指定卖家 | 21 | 20 | 0.031 ms | 0.019 ms |

夹具在最新位置放置 1 件展示受限商品。其余 22 件中，第二件属于另一位卖家。每件商品都有分类和缩略图，两位卖家均有头像。测试使用已验证的文件元数据在本地签名，未向 OSS 上传或下载文件。

| 页长 | 目录卖家数 | 目录 SQL 总数 | 目录摘要 SQL | 卖家页 SQL 总数 | 卖家页摘要 SQL |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 1 | 8 | 6 | 8 | 6 |
| 5 | 2 | 8 | 6 | 8 | 6 |
| 20 | 2 | 8 | 6 | 8 | 6 |

以每次服务调用为界统计数据库日志，排除夹具准备和采集标记。每次分页执行 1 条结果查询、1 条计数查询。摘要分别读取商品分类关联、分类、分类名、卖家、头像和商品首图，各 1 条。头像和首图各自通过一次关联查询取得当前引用及文件记录，按最小引用 ID 选择首项。上述满页样本没有逐件商品或逐位卖家补查。

在已完成迁移的隔离测试库上，从仓库根目录复跑以下命令。测试 `publicPagesBatchImagesAndAvatarsAcrossPageSizes` 使用 Hibernate 预编译语句计数检查每次调用最多 8 条，同时校验条数、总数、分类、头像和缩略图。

```sh
mvn -f backend/pom.xml verify -Pintegration -Dit.envFile="$IT_ENV_FILE" \
  -Dit.test=ProductVisibilityIT -Dfailsafe.failIfNoSpecifiedTests=false
```

## 购买弹窗

Chromium 运行 `frontend/e2e/user/product.spec.ts` 的 `purchase-specific` 场景。打开详情后由 Playwright 拦截购买请求并返回 HTTP 409、`TRADE_FROZEN`。连续两次提交均显示“交易冻结期间不能发起购买请求”，截图取自第二次提交后。真实后端冻结及重复提交由 `ProductVisibilityIT` 单独验证。

![第二次提交后的冻结提示](frozen.png)
