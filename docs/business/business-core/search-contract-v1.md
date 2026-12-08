# 全文检索一期公共契约 v1.0

| 项目 | 内容 |
| --- | --- |
| 契约版本 | 1.0 |
| 冻结日期 | 2026-12-03 |
| 适用任务卡 | 《全文检索一期四人执行任务卡 v1.1》 |
| 目标分支 | `feature/business-core` |
| 索引别名 | `contest_search_live` |
| 接口 | EP-109、EP-110 |
| 事实源 | `AGENTS.md`、业务核心契约、OpenAPI、真实竞赛与组织范围代码 |

本契约只定义全文检索一期的索引、接口、权限、去重和交接边界。MySQL 是业务真数据源，Elasticsearch 是检索副本。本契约不改变现有竞赛、届次、报名、推荐和权限业务规则。

EP-109、EP-110 编号为预留编号，集成前必须再次检查 OpenAPI 和接口汇总中的编号唯一性。

## 1. Elasticsearch 索引契约

### 1.1 索引与别名

- 实际索引采用版本化名称，例如 `contest_search_v1`。
- 查询和同步统一使用别名 `contest_search_live`。
- 一条文档对应一个竞赛届次，文档主键使用 `edition_id`。
- mapping 使用 `dynamic: strict`，不得由 A、B 或 C 自行增加未登记字段。
- mapping 结构变化必须创建新版本索引、全量重建并切换别名。

### 1.2 Mapping

```json
{
  "settings": {
    "analysis": {
      "analyzer": {
        "contest_ik_max_word": {
          "type": "custom",
          "tokenizer": "ik_max_word"
        },
        "contest_ik_smart": {
          "type": "custom",
          "tokenizer": "ik_smart"
        }
      }
    }
  },
  "mappings": {
    "dynamic": "strict",
    "properties": {
      "edition_id": {
        "type": "keyword"
      },
      "contest_id": {
        "type": "keyword"
      },
      "contest_name": {
        "type": "text",
        "analyzer": "contest_ik_max_word",
        "search_analyzer": "contest_ik_smart",
        "fields": {
          "keyword": {
            "type": "keyword",
            "ignore_above": 256
          }
        }
      },
      "series_code": {
        "type": "keyword"
      },
      "category": {
        "type": "keyword"
      },
      "category_name": {
        "type": "text",
        "analyzer": "contest_ik_max_word",
        "search_analyzer": "contest_ik_smart",
        "fields": {
          "keyword": {
            "type": "keyword",
            "ignore_above": 128
          }
        }
      },
      "level": {
        "type": "keyword"
      },
      "organizer": {
        "type": "text",
        "analyzer": "contest_ik_max_word",
        "search_analyzer": "contest_ik_smart",
        "fields": {
          "keyword": {
            "type": "keyword",
            "ignore_above": 256
          }
        }
      },
      "intro": {
        "type": "text",
        "analyzer": "contest_ik_max_word",
        "search_analyzer": "contest_ik_smart"
      },
      "edition_name": {
        "type": "text",
        "analyzer": "contest_ik_max_word",
        "search_analyzer": "contest_ik_smart",
        "fields": {
          "keyword": {
            "type": "keyword",
            "ignore_above": 256
          }
        }
      },
      "year": {
        "type": "integer"
      },
      "status": {
        "type": "keyword"
      },
      "visibility": {
        "type": "keyword"
      },
      "owner_org_id": {
        "type": "keyword"
      },
      "school_id": {
        "type": "keyword"
      },
      "province_code": {
        "type": "keyword"
      },
      "register_deadline": {
        "type": "date",
        "format": "strict_date_optional_time||epoch_millis"
      },
      "work_deadline": {
        "type": "date",
        "format": "strict_date_optional_time||epoch_millis"
      },
      "updated_at": {
        "type": "date",
        "format": "strict_date_optional_time||epoch_millis"
      },
      "suggest": {
        "type": "completion",
        "analyzer": "contest_ik_max_word",
        "search_analyzer": "contest_ik_smart",
        "preserve_separators": true,
        "preserve_position_increments": true,
        "max_input_length": 128
      }
    }
  }
}
```

### 1.3 分词约定

- 必须安装 `analysis-ik`，插件版本与 Elasticsearch 版本完全一致。
- 写入正文使用 `ik_max_word`。
- 查询正文使用 `ik_smart`。
- `status` 写入真实 `EditionStatus` 枚举名，不写入数据库数字值。
- `visibility` 写入真实 `EditionVisibility` 枚举名。
- 所有业务 ID 写入 keyword 字符串，避免 JavaScript 数字精度问题。
- `category` 使用字典 `item_value`；`category_name` 使用字典展示名称。
- 主办方正文匹配使用 `organizer`，精确筛选使用 `organizer.keyword`。
- 历史分类停用后，已有文档仍可使用同步时取得的分类展示名称，但不能新增非法分类。

### 1.4 Suggest 字段

`suggest` 是 completion 字段，只允许写入竞赛名称和届次名称，不写入分类、主办方、简介或权限值。

文档示例：

```json
{
  "edition_id": "2001",
  "contest_id": "1001",
  "contest_name": "全国大学生数学建模竞赛",
  "series_code": "CUMCM",
  "category": "MATH_MODELING",
  "category_name": "数学建模类",
  "level": "NATIONAL",
  "organizer": "中国工业与应用数学学会",
  "intro": "面向高校学生的数学建模实践竞赛。",
  "edition_name": "2026 年全国大学生数学建模竞赛",
  "year": 2026,
  "status": "REGISTERING",
  "visibility": "PUBLIC",
  "owner_org_id": "5001",
  "school_id": null,
  "province_code": null,
  "register_deadline": "2026-09-10T23:59:59+08:00",
  "work_deadline": "2026-09-20T23:59:59+08:00",
  "updated_at": "2026-12-03T10:00:00+08:00",
  "suggest": {
    "input": [
      "全国大学生数学建模竞赛",
      "2026 年全国大学生数学建模竞赛"
    ],
    "weight": 10
  }
}
```

`suggest` 字段只用于候选生成，不构成授权依据。EP-109 必须使用 completion suggester，不得静默改成不使用 completion 的其他联想方案。

EP-109 的候选处理顺序固定为：

1. completion suggester 超量生成候选，候选生成数量必须大于最终返回上限；具体超量数量属于实现参数。
2. 从候选中提取 `type + business_id`，并保留候选原有评分和顺序。
3. 按 `type + business_id` 使用与 EP-110 共用的安全过滤器执行 ES 二次权限过滤。
4. 二次过滤必须同时应用普通学生状态白名单、PUBLIC、SCHOOL、PROVINCE、已授权 UNLISTED 和管理员 `EffectiveScope`。
5. 仅保留通过二次过滤的候选，并保持候选原有评分和顺序。
6. 执行 CONTEST/EDITION 去重后，最多截取 8 条。

过滤后不足 8 条时按实际数量返回，不得为凑足数量放松任何权限条件。

## 2. 公共响应与错误契约

两个接口都使用项目统一响应：

```json
{
  "code": 0,
  "message": "success",
  "data": {},
  "trace_id": "01J8F8M4V8V2K4B6S2Y4H9Q7P1"
}
```

### 2.1 错误行为

| HTTP | code | message | 场景 |
| --- | ---: | --- | --- |
| 400 | 10001 | 参数校验失败 | `q` 少于 2 个字符、`limit` 非法、`size` 超限、`search_after` 结构非法 |
| 401 | 30001 | 未登录或令牌缺失 | 未登录 |
| 401 | 30002 | 令牌过期或已吊销 | 登录失效 |
| 429 | 40001 | 请求频率超限 | 常规限流 |
| 500 | 50000 | 系统内部错误 | ES 查询不可用或服务内部异常，允许重试 |

错误响应示例：

```json
{
  "code": 10001,
  "message": "参数校验失败",
  "data": null,
  "trace_id": "01J8F8M4V8V2K4B6S2Y4H9Q7P1"
}
```

ES 故障时：

```json
{
  "code": 50000,
  "message": "系统内部错误",
  "data": null,
  "trace_id": "01J8F8M4V8V2K4B6S2Y4H9Q7P1"
}
```

一期不新增搜索专用公共错误码。前端根据错误状态显示可重试页面，不展示 ES 内部异常、地址或堆栈。

普通用户因权限不可见的数据直接过滤，不通过 403 暴露资源是否存在。数据和权限过滤不得导致未授权名称进入联想结果。

## 3. EP-109：下拉联想

### 3.1 路径

```text
GET /api/v1/search/contests/suggest
```

鉴权：登录用户。

不新增搜索权限编码。

### 3.2 请求参数

| 参数 | 必填 | 类型 | 规则 |
| --- | --- | --- | --- |
| `q` | 是 | string | 去除首尾空格后至少 2 个字符 |
| `limit` | 否 | integer | 默认 8，范围 1～8 |

一期联想只返回竞赛名称和届次名称，不返回分类、主办方或简介作为独立联想项。

### 3.3 成功返回

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "items": [
      {
        "type": "CONTEST",
        "business_id": "1001",
        "text": "全国大学生数学建模竞赛"
      },
      {
        "type": "EDITION",
        "business_id": "2001",
        "text": "2026 年全国大学生数学建模竞赛",
        "contest_name": "全国大学生数学建模竞赛"
      }
    ]
  },
  "trace_id": "01J8F8M4V8V2K4B6S2Y4H9Q7P1"
}
```

无匹配时返回：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "items": []
  },
  "trace_id": "01J8F8M4V8V2K4B6S2Y4H9Q7P1"
}
```

### 3.4 联想结构

CONTEST 项：

```json
{
  "type": "CONTEST",
  "business_id": "竞赛 contest_id",
  "text": "竞赛名称"
}
```

EDITION 项：

```json
{
  "type": "EDITION",
  "business_id": "届次 edition_id",
  "text": "届次名称",
  "contest_name": "所属竞赛名称"
}
```

`contest_name` 只对 EDITION 必填，用于区分不同竞赛下的同名届次。

### 3.5 联想去重

- 主要业务去重键为 `type + business_id`。
- 同一 CONTEST 只能出现一次；相同规范化文本的 CONTEST 保留评分最高的一条，评分相同时按 `business_id` 升序。
- 同一 EDITION 只能出现一次。
- 不同竞赛下的同名 EDITION 拥有不同 `business_id`，不得按文本合并。
- EDITION 返回必须携带 `contest_name`。
- 返回总数不得超过 `limit`，且最多 8 条。

### 3.6 联想选中行为

选中 CONTEST 或 EDITION 后：

1. 将该项 `text` 回填到搜索框。
2. 关闭联想框。
3. 清空旧 `search_after`。
4. 更新 URL 中的搜索条件。
5. 调用 EP-110 执行正式搜索。
6. 不直接跳转竞赛或届次详情。

如果回填后的文本不足 2 个字符，不调用 EP-109 或 EP-110，页面提示“至少输入 2 个字符”。

## 4. EP-110：正式全文检索

### 4.1 路径

```text
GET /api/v1/search/contests
```

鉴权：登录用户。

### 4.2 请求参数

| 参数 | 必填 | 类型 | 规则 |
| --- | --- | --- | --- |
| `q` | 是 | string | 去除首尾空格后至少 2 个字符 |
| `level` | 否 | string | `SCHOOL`、`PROVINCE`、`NATIONAL` |
| `category` | 否 | string | 分类字典 `item_value`，按 keyword 精确匹配 |
| `size` | 否 | integer | 默认 20，最大 50 |
| `search_after` | 否 | string[] | 必须包含两个值：上一页最后一条的 `_score`、`edition_id` |

查询参数示例：

```text
GET /api/v1/search/contests
  ?q=数学建模
  &level=NATIONAL
  &category=MATH_MODELING
  &size=20
  &search_after=12.34
  &search_after=2001
```

前端不得发送 `status`、`visibility`、`owner_org_id`、`school_id`、`province_code` 作为授权条件；这些条件只能由后端根据当前用户生成。

### 4.3 查询规则

- 正文使用 `multi_match` 查询竞赛名称、届次名称、分类名称、主办方和简介。
- 使用 IK 写入和查询分词。
- 使用 Elasticsearch 默认 BM25。
- 标题、届次、分类、主办方和简介使用冻结的字段权重。
- 安全过滤使用本契约第 5 节的统一过滤器。
- 按 `contest_id` collapse，一个竞赛只返回一个结果项。
- inner hits 提供命中届次，用于生成 `matched_editions`。
- 高亮字段至少覆盖 `contest_name`、`edition_name` 和 `intro`。
- 不返回不可靠的总数，不使用 `from + size` 深分页。

冻结字段权重：

```text
contest_name^6
edition_name^4
category_name^3
organizer^2
intro^1
```

以上字段权重为全文检索一期发布契约，不得只写“权重以任务卡为准”而不给数值。后续数值调整只能作为相关性实现调优，不得改变接口字段、权限过滤、去重规则和分页契约。

### 4.4 排序与分页

固定排序：

```text
_score DESC
edition_id ASC
```

首页不传 `search_after`。后续页必须原样回传上一页的 `next_search_after`。

约束：

- 一期只支持同一查询条件下的“加载更多”。
- 不支持上一页、下一页和任意跳页。
- 修改 `q`、`level` 或 `category` 后必须清空旧游标并从第一页重新查询。
- `search_after` 不是业务 ID，客户端不得自行构造或解释。
- `search_after` 数组长度不是 2 时返回 HTTP 400、`code=10001`。
- 后端必须通过多取一条（`size + 1`）或等价机制判断是否存在下一页。
- 最后一页可以包含非空 `items`；只要没有更多结果，`next_search_after` 必须为 `null`。
- 前端不得通过额外请求一个空页面来判断搜索结束。

### 4.5 成功返回

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "items": [
      {
        "contest_id": "1001",
        "contest_name": "全国大学生数学建模竞赛",
        "edition_name": "2026 年全国大学生数学建模竞赛",
        "category": "MATH_MODELING",
        "category_name": "数学建模类",
        "organizer": "中国工业与应用数学学会",
        "level": "NATIONAL",
        "status": "REGISTERING",
        "matched_editions": [
          {
            "edition_id": "2001",
            "edition_name": "2026 年全国大学生数学建模竞赛"
          }
        ],
        "highlights": {
          "contest_name": [
            {
              "text": "全国大学生数学",
              "highlighted": false
            },
            {
              "text": "建模",
              "highlighted": true
            },
            {
              "text": "竞赛",
              "highlighted": false
            }
          ],
          "edition_name": [],
          "intro": [
            {
              "text": "面向高校学生的数学",
              "highlighted": false
            },
            {
              "text": "建模",
              "highlighted": true
            },
            {
              "text": "实践竞赛。",
              "highlighted": false
            }
          ]
        }
      }
    ],
    "next_search_after": [
      12.34,
      "2001"
    ]
  },
  "trace_id": "01J8F8M4V8V2K4B6S2Y4H9Q7P1"
}
```

带结果的末页：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "items": [
      {
        "contest_id": "1001",
        "contest_name": "全国大学生数学建模竞赛",
        "edition_name": "2026 年全国大学生数学建模竞赛",
        "category": "MATH_MODELING",
        "category_name": "数学建模类",
        "organizer": "中国工业与应用数学学会",
        "level": "NATIONAL",
        "status": "REGISTERING",
        "matched_editions": [
          {
            "edition_id": "2001",
            "edition_name": "2026 年全国大学生数学建模竞赛"
          }
        ],
        "highlights": {
          "contest_name": [
            {
              "text": "全国大学生数学",
              "highlighted": false
            },
            {
              "text": "建模",
              "highlighted": true
            },
            {
              "text": "竞赛",
              "highlighted": false
            }
          ],
          "edition_name": [],
          "intro": []
        }
      }
    ],
    "next_search_after": null
  },
  "trace_id": "01J8F8M4V8V2K4B6S2Y4H9Q7P1"
}
```

空结果：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "items": [],
    "next_search_after": null
  },
  "trace_id": "01J8F8M4V8V2K4B6S2Y4H9Q7P1"
}
```

上述两个场景的区别：

- 带结果的末页：`items` 非空，`next_search_after = null`。
- 首次查询空结果：`items` 为空，`next_search_after = null`。

前端只在 `next_search_after === null` 时禁用“加载更多”。

## 5. 数据权限契约

EP-109 与 EP-110 必须调用同一个安全过滤器生成实现，输入为现有 `ContestAccessCriteria`。不允许复制两套权限判断，也不允许只在 EP-110 过滤。

### 5.1 普通学生状态

```text
REGISTERING
SUBMITTING
REVIEWING
PUBLISHING
ARCHIVED
```

`DRAFT` 不进入联想或正式搜索。

状态名称来自现有 `EditionStatus`，不得另行定义。

### 5.2 普通学生可见范围

```text
visibility = PUBLIC
OR (
  viewerSchoolId 存在
  AND visibility = SCHOOL
  AND school_id = viewerSchoolId
)
OR (
  viewerProvinceCode 存在
  AND visibility = PROVINCE
  AND province_code = viewerProvinceCode
)
OR (
  eventIds 非空
  AND visibility = UNLISTED
  AND edition_id IN eventIds
)
```

- 没有学校时只跳过 SCHOOL 分支。
- 没有省份时只跳过 PROVINCE 分支。
- 学校和省份都没有时仍可搜索 PUBLIC 和已授权 UNLISTED。
- UNLISTED 只能匹配当前用户实际获得的 `eventIds`，不得因为对象存在就返回。
- 未授权 UNLISTED 的竞赛名称和届次名称不得进入联想结果。

### 5.3 管理员范围

管理员范围来自现有 `EffectiveScope`：

```text
EffectiveScope(
  global,
  organizationIds,
  provinceCodes,
  eventIds
)
```

过滤：

```text
global = true
→ 不附加组织范围过滤

global = false
→ owner_org_id IN organizationIds
  OR province_code IN provinceCodes
  OR edition_id IN eventIds
```

管理员范围沿用现有竞赛管理授权行为，不套用普通学生状态白名单。

### 5.4 详情二次校验

搜索结果和联想结果只用于发现资源。用户点击届次后，继续调用现有届次详情接口；详情接口必须重新执行现有 `ContestAuthorizationService` 和 `OrganizationScopeService` 校验。

列表过滤成功不能替代详情权限校验。

### 5.5 公共过滤器验收矩阵

EP-109 和 EP-110 必须分别通过同一矩阵：

- DRAFT：普通学生不可见。
- REGISTERING、SUBMITTING、REVIEWING、PUBLISHING、ARCHIVED：普通学生在可见范围内可检索。
- PUBLIC：所有登录用户可见。
- SCHOOL：仅学校和省份字段允许时按真实学校匹配。
- PROVINCE：仅省份字段允许时按真实省份匹配。
- UNLISTED：仅 eventIds 包含对应 edition_id 时可见。
- 无 schoolId、无 provinceCode、无 eventIds：只返回 PUBLIC。
- 全局管理员：不附加组织范围过滤。
- 组织管理员：按 organizationIds 映射 owner_org_id。
- 省份管理员：按 provinceCodes 映射 province_code。
- 赛事管理员：按 eventIds 映射 edition_id。

## 6. 结果结构契约

### 6.1 matched_editions

`matched_editions` 必须为数组，不能为 null：

```ts
interface MatchedEdition {
  edition_id: string
  edition_name: string
}
```

- 来源于 collapse 后的 inner hits。
- `inner_hits.size` 固定为 10。
- `matched_editions` 最多返回 10 条，不得使用 Elasticsearch 默认的 1 条。
- 超过 10 条时按命中相关度顺序截取前 10 条，同分时按 `edition_id` 升序。
- 同一个 `edition_id` 只出现一次。
- 只包含当前用户有权访问且命中查询的届次。
- 不得包含 `edition_name` 之外的额外敏感字段。

### 6.2 highlights

`highlights` 必须始终包含以下三个数组键，无命中时返回空数组：

```ts
interface HighlightSegment {
  text: string
  highlighted: boolean
}

interface SearchHighlights {
  contest_name: HighlightSegment[]
  edition_name: HighlightSegment[]
  intro: HighlightSegment[]
}
```

约束：

- 不返回 HTML、`<em>` 或可执行标记。
- 普通文本与命中文本必须通过 `highlighted` 区分。
- 前端只使用普通文本渲染和 `<mark>`，不得使用 `v-html`。
- 高亮片段只来自当前用户有权访问的文档。

### 6.3 next_search_after

```ts
type NextSearchAfter = [number, string] | null
```

- 第一项是当前结果最后一条的 BM25 `_score`。
- 第二项是唯一排序兜底字段 `edition_id`。
- 最后一页可以返回非空 `items`，但没有更多结果时必须返回 `null`。
- `null` 表示当前查询没有更多结果，不表示当前页没有数据。
- 同一查询和筛选条件下原样回传。
- 修改关键词或筛选条件后必须丢弃旧游标。

## 7. 去重与选中行为

### 7.1 CONTEST 联想

- 按 `type + business_id` 业务去重。
- 相同规范化文本的 CONTEST 可合并，保留最高评分项。
- 同分时按 `business_id` 升序，保证结果稳定。

### 7.2 EDITION 联想

- 主去重键为 `type + business_id`。
- 不同竞赛下同名 EDITION 的 `business_id` 不同，必须分别保留。
- 每项必须返回所属 `contest_name`。
- 不得因为 `text` 相同就跨竞赛合并。

### 7.3 正式搜索结果

- 按 `contest_id` collapse。
- 一个竞赛只返回一个结果项。
- 多个命中届次放入该竞赛的 `matched_editions`。
- 不得用 `contest_name` 文本代替 `contest_id` 去重。

### 7.4 联想选中

选中 CONTEST 或 EDITION 后只执行以下行为：

```text
回填 text
→ 关闭联想
→ 清空游标
→ 更新搜索条件
→ 执行 EP-110
```

不得直接跳转详情。文本不足 2 个字符时停止并显示“至少输入 2 个字符”。

## 8. 交接契约与样例

### 8.1 A 交给 B

A 必须在 PR 或 Conversation 中提供以下内容，不修改 OpenAPI 或公共文档：

- `contest_search_live` 实际指向的版本索引。
- 完整 mapping JSON。
- 至少一份已写入 ES 的真实文档 `_source`。
- 可用于真实 ES 联调的 `contest_id`、`edition_id` 和场景说明。
- 全量重建命令。
- 增量同步状态和延迟查看方式。
- 已覆盖的状态、可见范围和管理员范围测试数据。

样例文档以本契约 1.4 节为准。

### 8.2 B 交给 C

B 必须提供：

- EP-109、EP-110 的最终请求和响应示例。
- 对应的 TypeScript 类型。
- 成功、空结果、参数错误和 ES 故障样例。
- 至少两组权限 mock：
  - 普通学生可命中 PUBLIC/SCHOOL/PROVINCE；
  - 普通学生仅命中已授权 UNLISTED。
- 至少两组去重 mock：
  - 同一 CONTEST 多字段命中；
  - 不同竞赛下同名 EDITION。
- `next_search_after` 首页、中间页和末页样例。

### 8.3 C 交给最终验收

C 必须交付：

- 375、768、1024、1280px 页面截图。
- 300ms 防抖和旧请求取消证据。
- 联想去重及 `contest_name` 展示证据。
- 选中联想后回填并执行正式搜索的网络记录。
- 1 个字符时的提示且无请求证据。
- 结构化高亮和 `<mark>` 渲染截图。
- 加载更多两页结果及无重复证明。
- URL 刷新恢复。
- 空、错误、重试、键盘和焦点证据。
- 前端构建输出。

## 9. 联调样例与差异核验

联调前必须再次核对：

- `EditionStatus` 的真实名称和白名单。
- `EditionVisibility` 的真实枚举。
- `contest_edition` 的 `visibility`、`school_id`、`province_code`、`owner_org_id`。
- `ContestAuthorizationService.currentAccessCriteria()` 的真实输出。
- `OrganizationScopeService` 生成的 `EffectiveScope`。
- 现有竞赛中心 `ContestListPage.vue` 的浏览和分页行为。

如果真实代码与本契约不一致，以真实代码为准，并在实施 PR 中单独列出差异；不得自行新增状态、权限字段或第二套权限模型。

## 10. 一期边界

本契约不包含：

- 附件正文搜索。
- PDF/Word 文本抽取。
- OCR。
- 作品全文检索。
- 拼写纠错。
- 复杂自定义业务排序。
- 上一页、下一页和任意跳页。
- 管理员重建索引 HTTP 接口。
- 新增搜索权限编码。
- 新增公共错误码。
