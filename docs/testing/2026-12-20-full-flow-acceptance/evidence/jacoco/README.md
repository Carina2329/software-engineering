# 后端 JaCoCo 覆盖率报告

## 基线

- 日期：2026-12-20（Asia/Shanghai）
- 被测提交：`a2692185ccebde29a13d10619a812d1f14654934`（当前 `develop`）
  - 该提交在 `dc321fc` 基础上仅增加 PR #119 的代码注释，无业务行为变化
- 后端测试：通过 Maven 执行同一套后端测试；当前环境无法访问 Maven Central 下载插件传递依赖，使用本机 JaCoCo 0.8.12 agent 采集执行数据后生成标准 JaCoCo HTML/XML/CSV 报告

## 构建配置

`backend/pom.xml` 仅新增 `org.jacoco:jacoco-maven-plugin:0.8.12`，配置 `prepare-agent` 和 `report`，未修改业务代码和业务依赖。

联网环境下可直接执行：

```powershell
cd backend
mvn -B test
```

Maven 插件会在 `backend/target/site/jacoco/` 生成覆盖率报告。

## 测试结果

```text
Tests run: 995, Failures: 0, Errors: 0, Skipped: 109（默认未启用 Redis、RBAC HTTP 等外部集成测试开关）
BUILD SUCCESS
Total time: 41.667 s
```

## 覆盖率汇总

统计范围为 `backend/target/classes` 的主代码，源码目录为 `backend/src/main/java`：

| 指标 | 覆盖率 | 已覆盖 | 未覆盖 |
| --- | ---: | ---: | ---: |
| 指令 Instruction | 74.69% | 48,781 | 16,530 |
| 分支 Branch | 54.92% | 3,932 | 3,228 |
| 行 Line | 73.73% | 10,286 | 3,665 |
| 方法 Method | 81.65% | 1,789 | 402 |
| 类 Class | 89.89% | 338 | 38 |
| 复杂度 Complexity | 47.78% | 2,782 | 3,040 |

## 报告文件

- `jacoco-html.zip`：完整 HTML 报告，解压后打开 `index.html`
- `jacoco.xml`：JaCoCo XML 报告
- `jacoco.csv`：JaCoCo CSV 汇总报告

本目录不包含 Token、Cookie、密码或密钥。